// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Snapshot of the active (non-VPN) network; every field is really measured. */
data class NetworkState(
    val online: Boolean = false,
    val network: Network? = null,
    val capabilities: NetworkCapabilities? = null,
    val isMetered: Boolean = false,
    val validated: Boolean = false,
    /** Global IPv6 is really available on the active network. */
    val ipv6Available: Boolean = false,
    /** A VPN transport is currently active on the system default network. */
    val vpnActive: Boolean = false,
)

/**
 * Real network observation via ConnectivityManager:
 *  - primary: [ConnectivityManager.registerNetworkCallback] with a request for
 *    INTERNET + NOT_VPN capability networks;
 *  - fallback: [ConnectivityManager.registerDefaultNetworkCallback];
 *  - IPv6: LinkProperties of the active network plus a /proc/net/if_inet6
 *    fallback (global 2000::/3 addresses only).
 */
class NetworkMonitor(private val context: Context) {

    private val cm = context.getSystemService(ConnectivityManager::class.java)

    private val _state = MutableStateFlow(NetworkState())
    val state: StateFlow<NetworkState> = _state

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var defaultCallback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (networkCallback != null) return
        refreshInitialSnapshot()

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                _state.update {
                    it.copy(online = true, network = network, ipv6Available = ipv6For(network))
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                _state.update {
                    it.copy(
                        online = true,
                        network = network,
                        capabilities = caps,
                        isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                        validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                        ipv6Available = ipv6For(network),
                    )
                }
            }

            override fun onLost(network: Network) {
                _state.update {
                    if (it.network == network) {
                        it.copy(
                            online = false,
                            network = null,
                            capabilities = null,
                            validated = false,
                            isMetered = false,
                            ipv6Available = hasGlobalIpv6InProc(),
                        )
                    } else {
                        it
                    }
                }
            }
        }
        runCatching { cm.registerNetworkCallback(request, cb) }
            .onSuccess { networkCallback = cb }

        // Fallback: default network callback (catches VPN transport changes).
        val dcb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                _state.update { it.copy(vpnActive = vpn) }
            }

            override fun onLost(network: Network) {
                _state.update { it.copy(vpnActive = false) }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(dcb) }
            .onSuccess { defaultCallback = dcb }
    }

    fun stop() {
        networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        defaultCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        networkCallback = null
        defaultCallback = null
    }

    private fun refreshInitialSnapshot() {
        val network = cm?.activeNetwork ?: return
        val caps = cm.getNetworkCapabilities(network)
        _state.update {
            it.copy(
                online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
                network = network,
                capabilities = caps,
                isMetered = caps?.let { c -> !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) } ?: false,
                validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
                ipv6Available = ipv6For(network) || hasGlobalIpv6InProc(),
                vpnActive = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
            )
        }
    }

    /** Real IPv6 probe: global (non link-local) IPv6 in the LinkProperties. */
    private fun ipv6For(network: Network?): Boolean {
        if (network == null || cm == null) return false
        val lp = runCatching { cm.getLinkProperties(network) }.getOrNull() ?: return false
        return lp.linkAddresses.any { link ->
            val addr = link.address
            addr is java.net.Inet6Address &&
                !addr.isLinkLocalAddress &&
                !addr.isLoopbackAddress &&
                !addr.isAnyLocalAddress
        }
    }

    /** /proc/net/if_inet6 fallback: any interface holding a global 2000::/3 address. */
    fun hasGlobalIpv6InProc(): Boolean = try {
        java.io.File("/proc/net/if_inet6").readLines().any { line ->
            val addr = line.trim().split(Regex("\\s+")).firstOrNull() ?: ""
            addr.length >= 4 && addr.firstOrNull()?.lowercaseChar() in listOf('2', '3')
        }
    } catch (e: Exception) {
        false
    }
}
