// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.diagnostics

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import java.io.File

/**
 * Real status probes — everything here queries the actual system:
 *  - VPN consent state via VpnService.prepare();
 *  - shipped native libraries by scanning nativeLibraryDir;
 *  - active VPN interfaces from /proc/net/dev plus the VPN transport of
 *    any registered network.
 */
class ServiceStatusProbe(private val context: Context) {

    data class ProbeReport(
        val vpnPermissionGranted: Boolean,
        val nativeLibraries: List<String>,
        val activeVpnInterfaces: List<String>,
        val vpnNetworkActive: Boolean,
    )

    private val cm = context.getSystemService(ConnectivityManager::class.java)

    fun vpnPermissionGranted(): Boolean = runCatching {
        VpnService.prepare(context) == null
    }.getOrDefault(false)

    /**
     * All shared objects actually present in the APK's native lib dir.
     * Pass [onlyTala] = true to filter to the library base names our engine
     * integrations ship (aether/wayout/xray/hev and friends).
     */
    fun nativeLibraries(onlyTala: Boolean = false): List<String> {
        val dir = context.applicationInfo.nativeLibraryDir ?: return emptyList()
        val names = File(dir).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".so") }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()
        if (!onlyTala) return names
        return names.filter { name ->
            TALA_LIB_FRAGMENTS.any { frag -> name.contains(frag, ignoreCase = true) }
        }
    }

    /** Interfaces named tun/tap that really exist per /proc/net/dev. */
    fun activeVpnInterfaces(): List<String> = try {
        val lines = File("/proc/net/dev").readLines().drop(2)
        lines.mapNotNull { line ->
            val idx = line.indexOf(':')
            if (idx <= 0) null else line.substring(0, idx).trim()
        }.filter { it.startsWith("tun") || it.startsWith("tap") }
    } catch (e: Exception) {
        emptyList()
    }

    fun vpnNetworkActive(): Boolean = try {
        cm?.allNetworks?.any { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        } ?: false
    } catch (e: Exception) {
        false
    }

    fun probe(): ProbeReport = ProbeReport(
        vpnPermissionGranted = vpnPermissionGranted(),
        nativeLibraries = nativeLibraries(),
        activeVpnInterfaces = activeVpnInterfaces(),
        vpnNetworkActive = vpnNetworkActive(),
    )

    companion object {
        /** Base-name fragments of the libraries shipped by TALA engine modules. */
        val TALA_LIB_FRAGMENTS = listOf(
            "aether", "wayout", "xray", "hev", "tun2socks", "aimobix",
            "lantern", "psiphon", "tor", "wireguard", "boringtun", "gojni",
        )
    }
}
