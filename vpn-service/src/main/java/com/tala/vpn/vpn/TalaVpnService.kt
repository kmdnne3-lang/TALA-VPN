// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.tala.vpn.core.error.VpnError
import com.tala.vpn.core.error.VpnErrorCode
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The one and only VpnService of TALA VPN.
 *
 * Lifecycle:
 *  1. The connection manager sends an intent with action CONNECT plus the
 *     engine pipeline descriptor (local SOCKS port, MTU, IPv6, DNS servers,
 *     per-app mode + packages, kill switch, allow LAN).
 *  2. [establish] builds the TUN device (10.10.14.1/30, fc00::10:10:14:1/126
 *     when IPv6 is on, MTU clamped to 1280..9000, default routes, loop
 *     prevention by excluding our own package, kill switch via
 *     setBlocking(true), per-app allow/disallow lists).
 *  3. tun2socks (hev-socks5-tunnel) is started against the TUN fd with a
 *     generated YAML config pointing at 127.0.0.1:<socks port>.
 *  4. Traffic counters are polled from TProxyGetStats once per second and
 *     published through [stats] / [TunnelEvents.tunnelStats].
 *  5. Clean stop: tun2socks stopped (bounded join), TUN closed,
 *     foreground removed.
 *  6. [onRevoke] (system revoke / takeover by another VPN / kill switch)
 *     tears everything down immediately.
 */
class TalaVpnService : VpnService() {

    /** Fully described pipeline the service should host. */
    data class Descriptor(
        val socksPort: Int,
        val mtu: Int,
        val ipv6: Boolean,
        val dnsServers: List<String>,
        val perAppMode: String,
        val perAppPackages: List<String>,
        val killSwitch: Boolean,
        val allowLan: Boolean,
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tun: ParcelFileDescriptor? = null
    private var statsJob: Job? = null
    private var currentDescriptor: Descriptor? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Enter foreground immediately: an FGS must be shown without delay.
        goForeground(getString(com.tala.vpn.vpn.R.string.tala_vpn_state_connecting))
        when (intent?.action) {
            ACTION_CONNECT -> {
                val d = descriptorFromIntent(intent)
                currentDescriptor = d
                serviceScope.launch { startTunnel(d) }
            }
            ACTION_RESTART -> {
                val d = if (intent.hasExtra(EXTRA_SOCKS_PORT)) {
                    descriptorFromIntent(intent)
                } else {
                    currentDescriptor
                }
                if (d == null) {
                    serviceScope.launch { stopTunnelInternal() }
                } else {
                    currentDescriptor = d
                    serviceScope.launch {
                        stopTunnelInternal()
                        startTunnel(d)
                    }
                }
            }
            ACTION_DISCONNECT -> serviceScope.launch { stopTunnelInternal() }
            else -> serviceScope.launch { stopTunnelInternal() }
        }
        return START_NOT_STICKY
    }

    // ---------- TUN establishment ----------

    private suspend fun startTunnel(d: Descriptor) {
        if (TunnelEvents.tunnelUp.value) return

        // Refuse to raise the TUN in "allow-only" per-app mode with an
        // empty package set (that would silently route nothing).
        if (d.perAppMode == PER_APP_MODE_ALLOW && d.perAppPackages.isEmpty()) {
            failTunnel(
                VpnError(
                    VpnErrorCode.INVALID_PROFILE,
                    "per-app allow-only mode requires a non-empty package list",
                    hint = "per_app_allow_empty",
                ),
            )
            return
        }

        val clampedMtu = d.mtu.coerceIn(MIN_MTU, MAX_MTU)
        val builder = Builder()
            .setSession(SESSION_NAME)
            .setMtu(clampedMtu)
            .addAddress(TUN_V4_ADDRESS, TUN_V4_PREFIX)
        if (d.ipv6) {
            builder.addAddress(TUN_V6_ADDRESS, TUN_V6_PREFIX)
        }
        builder.addRoute("0.0.0.0", 0)
        if (d.ipv6) {
            builder.addRoute("::", 0)
        }
        for (dns in d.dnsServers) {
            try {
                builder.addDnsServer(dns)
            } catch (e: IllegalArgumentException) {
                TunnelEvents.publishError(
                    VpnError(VpnErrorCode.DNS_ERROR, "skipping invalid DNS server entry"),
                )
            }
        }

        // Loop prevention: our own traffic never re-enters the tunnel.
        try {
            builder.addDisallowedApplication(packageName)
        } catch (e: Exception) {
            failTunnel(
                VpnError(VpnErrorCode.ENGINE_INITIALIZATION_FAILED, "cannot exclude own package from tunnel"),
            )
            return
        }

        when (d.perAppMode) {
            PER_APP_MODE_BYPASS -> d.perAppPackages.forEach { pkg ->
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (e: Exception) {
                    TunnelEvents.publishError(
                        VpnError(VpnErrorCode.INVALID_PROFILE, "per-app package not installed: $pkg"),
                    )
                }
            }
            PER_APP_MODE_ALLOW -> d.perAppPackages.forEach { pkg ->
                try {
                    builder.addAllowedApplication(pkg)
                } catch (e: Exception) {
                    TunnelEvents.publishError(
                        VpnError(VpnErrorCode.INVALID_PROFILE, "per-app package not installed: $pkg"),
                    )
                }
            }
        }

        if (d.allowLan && !d.killSwitch) {
            builder.allowBypass()
        }
        // Kill switch: TUN raised in blocking mode; bypass routes are skipped.
        if (d.killSwitch) {
            builder.setBlocking(true)
        }

        val pfd: ParcelFileDescriptor? = try {
            builder.establish()
        } catch (e: Exception) {
            null
        }
        if (pfd == null) {
            failTunnel(
                VpnError(
                    VpnErrorCode.ENGINE_INITIALIZATION_FAILED,
                    "TUN establishment failed (permission revoked or another VPN active)",
                    hint = "grant_vpn_permission",
                ),
            )
            return
        }
        tun = pfd

        val configPath = writeHevConfig(d, clampedMtu)
        val started = HevTunnel.start(configPath.absolutePath, pfd.fd)
        if (!started) {
            val nativeMsg = HevTunnel.consumeLastError() ?: "hev-socks5-tunnel failed to start"
            runCatching { pfd.close() }
            tun = null
            failTunnel(
                VpnError(VpnErrorCode.NATIVE_LIBRARY_MISSING, nativeMsg, hint = "reinstall_app"),
            )
            return
        }

        startStatsPolling()
        TunnelEvents.publishError(null)
        TunnelEvents.publishUp(true)
        updateNotification(getString(com.tala.vpn.vpn.R.string.tala_vpn_state_connected))
    }

    private suspend fun stopTunnelInternal() {
        val wasUp = TunnelEvents.tunnelUp.value
        TunnelEvents.publishUp(false)
        statsJob?.cancel()
        withTimeoutOrNull(STOP_JOIN_TIMEOUT_MS) { statsJob?.join() }
        statsJob = null
        // tun2socks stop is a synchronous JNI call; keep it off the main thread.
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            HevTunnel.stop()
        }
        tun?.let { pfd -> runCatching { pfd.close() } }
        tun = null
        TunnelEvents.publishStats(null)
        if (wasUp) {
            updateNotification(getString(com.tala.vpn.vpn.R.string.tala_vpn_state_disconnected))
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun failTunnel(error: VpnError) {
        TunnelEvents.publishError(error)
        TunnelEvents.publishUp(false)
        updateNotification(getString(com.tala.vpn.vpn.R.string.tala_vpn_state_disconnected))
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------- stats ----------

    private fun startStatsPolling() {
        statsJob = serviceScope.launch {
            while (isActive && TunnelEvents.tunnelUp.value) {
                HevTunnel.getStats()?.let { stats ->
                    _stats.value = stats
                    TunnelEvents.publishStats(stats)
                }
                delay(1000)
            }
        }
    }

    // ---------- config ----------

    /**
     * YAML mirrors the shape used by v2rayNG/Aether for hev-socks5-tunnel:
     * tunnel (mtu, ipv4, ipv6) + socks5 (127.0.0.1:port, udp over 'udp')
     * + misc timeouts. Written to noBackupFilesDir so it is never backed up.
     */
    private fun writeHevConfig(d: Descriptor, clampedMtu: Int): File {
        val yaml = buildString {
            append("tunnel:\n")
            append("  mtu: $clampedMtu\n")
            append("  ipv4: $TUN_V4_ADDRESS\n")
            if (d.ipv6) {
                append("  ipv6: '$TUN_V6_ADDRESS'\n")
            }
            append("socks5:\n")
            append("  address: 127.0.0.1\n")
            append("  port: ${d.socksPort}\n")
            append("  udp: 'udp'\n")
            append("misc:\n")
            append("  connect-timeout: 10\n")
            append("  read-write-timeout: 300000\n")
            append("  log-level: warn\n")
        }
        val file = File(applicationContext.noBackupFilesDir, "tala_hev.yaml")
        file.parentFile?.mkdirs()
        file.writeText(yaml)
        return file
    }

    private fun descriptorFromIntent(intent: Intent): Descriptor {
        val port = intent.getIntExtra(EXTRA_SOCKS_PORT, DEFAULT_SOCKS_PORT)
        val mtu = intent.getIntExtra(EXTRA_MTU, MIN_MTU)
        val ipv6 = intent.getBooleanExtra(EXTRA_IPV6, false)
        val dns = intent.getStringArrayListExtra(EXTRA_DNS_SERVERS) ?: arrayListOf()
        val mode = intent.getStringExtra(EXTRA_PER_APP_MODE) ?: PER_APP_MODE_NONE
        val packages = intent.getStringArrayListExtra(EXTRA_PER_APP_PACKAGES) ?: arrayListOf()
        val killSwitch = intent.getBooleanExtra(EXTRA_KILL_SWITCH, false)
        val allowLan = intent.getBooleanExtra(EXTRA_ALLOW_LAN, false)
        return Descriptor(
            socksPort = port,
            mtu = mtu,
            ipv6 = ipv6,
            dnsServers = dns.filter { it.isNotBlank() },
            perAppMode = mode,
            perAppPackages = packages.filter { it.isNotBlank() },
            killSwitch = killSwitch,
            allowLan = allowLan,
        )
    }

    // ---------- notification ----------

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(com.tala.vpn.vpn.R.string.tala_vpn_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        nm.createNotificationChannel(channel)
    }

    private fun goForeground(text: String) {
        val notification = buildNotification(text)
        val type = if (Build.VERSION.SDK_INT >= 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pi = if (launchIntent != null) {
            PendingIntent.getActivity(
                this,
                0,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        } else {
            null
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(getString(com.tala.vpn.vpn.R.string.tala_vpn_notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pi)
            .build()
    }

    // ---------- system callbacks ----------

    /**
     * The VPN was revoked (user toggled another VPN, system kill switch or
     * consent withdrawn). Tear everything down immediately — traffic must
     * not silently continue outside the tunnel.
     */
    override fun onRevoke() {
        TunnelEvents.publishUp(false)
        runCatching { statsJob?.cancel() }
        runCatching { HevTunnel.stop() }
        tun?.let { runCatching { it.close() } }
        tun = null
        TunnelEvents.publishStats(null)
        TunnelEvents.publishError(
            VpnError(
                VpnErrorCode.KILL_SWITCH_BLOCKED,
                "VPN was revoked by the system or another VPN took over",
            ),
        )
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CONNECT = "com.tala.vpn.vpn.CONNECT"
        const val ACTION_DISCONNECT = "com.tala.vpn.vpn.DISCONNECT"
        const val ACTION_RESTART = "com.tala.vpn.vpn.RESTART"

        const val EXTRA_SOCKS_PORT = "com.tala.vpn.vpn.extra.SOCKS_PORT"
        const val EXTRA_MTU = "com.tala.vpn.vpn.extra.MTU"
        const val EXTRA_IPV6 = "com.tala.vpn.vpn.extra.IPV6"
        const val EXTRA_DNS_SERVERS = "com.tala.vpn.vpn.extra.DNS_SERVERS"
        const val EXTRA_PER_APP_MODE = "com.tala.vpn.vpn.extra.PER_APP_MODE"
        const val EXTRA_PER_APP_PACKAGES = "com.tala.vpn.vpn.extra.PER_APP_PACKAGES"
        const val EXTRA_KILL_SWITCH = "com.tala.vpn.vpn.extra.KILL_SWITCH"
        const val EXTRA_ALLOW_LAN = "com.tala.vpn.vpn.extra.ALLOW_LAN"

        const val PER_APP_MODE_NONE = "NONE"
        const val PER_APP_MODE_BYPASS = "BYPASS"
        const val PER_APP_MODE_ALLOW = "ALLOW"

        const val MIN_MTU = 1280
        const val MAX_MTU = 9000
        const val DEFAULT_SOCKS_PORT = 10808

        private const val SESSION_NAME = "TALA VPN"
        private const val TUN_V4_ADDRESS = "10.10.14.1"
        private const val TUN_V4_PREFIX = 30
        private const val TUN_V6_ADDRESS = "fc00::10:10:14:1"
        private const val TUN_V6_PREFIX = 126
        private const val CHANNEL_ID = "tala_vpn_state"
        private const val NOTIFICATION_ID = 41
        private const val STOP_JOIN_TIMEOUT_MS = 2000L

        /** Process-wide live traffic counters, identical to TunnelEvents.tunnelStats. */
        private val _stats = MutableStateFlow<LongArray?>(null)
        val stats: StateFlow<LongArray?> get() = _stats

        fun newConnectIntent(context: android.content.Context, descriptor: Descriptor): Intent =
            Intent(context, TalaVpnService::class.java).apply {
                setAction(ACTION_CONNECT)
                putExtra(EXTRA_SOCKS_PORT, descriptor.socksPort)
                putExtra(EXTRA_MTU, descriptor.mtu)
                putExtra(EXTRA_IPV6, descriptor.ipv6)
                putStringArrayListExtra(EXTRA_DNS_SERVERS, ArrayList(descriptor.dnsServers))
                putExtra(EXTRA_PER_APP_MODE, descriptor.perAppMode)
                putStringArrayListExtra(EXTRA_PER_APP_PACKAGES, ArrayList(descriptor.perAppPackages))
                putExtra(EXTRA_KILL_SWITCH, descriptor.killSwitch)
                putExtra(EXTRA_ALLOW_LAN, descriptor.allowLan)
            }

        fun newDisconnectIntent(context: android.content.Context): Intent =
            Intent(context, TalaVpnService::class.java).apply {
                setAction(ACTION_DISCONNECT)
            }

        fun newRestartIntent(context: android.content.Context, descriptor: Descriptor?): Intent =
            Intent(context, TalaVpnService::class.java).apply {
                setAction(ACTION_RESTART)
                descriptor?.let { d ->
                    putExtra(EXTRA_SOCKS_PORT, d.socksPort)
                    putExtra(EXTRA_MTU, d.mtu)
                    putExtra(EXTRA_IPV6, d.ipv6)
                    putStringArrayListExtra(EXTRA_DNS_SERVERS, ArrayList(d.dnsServers))
                    putExtra(EXTRA_PER_APP_MODE, d.perAppMode)
                    putStringArrayListExtra(EXTRA_PER_APP_PACKAGES, ArrayList(d.perAppPackages))
                    putExtra(EXTRA_KILL_SWITCH, d.killSwitch)
                    putExtra(EXTRA_ALLOW_LAN, d.allowLan)
                }
            }

        /** Convenience launcher used by the connection manager and UI. */
        fun startConnect(context: android.content.Context, descriptor: Descriptor) {
            ContextCompat.startForegroundService(context, newConnectIntent(context, descriptor))
        }

        fun startDisconnect(context: android.content.Context) {
            context.startService(newDisconnectIntent(context))
        }
    }
}
