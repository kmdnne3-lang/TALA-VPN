// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.vpn

/**
 * JNI bridge to hev-socks5-tunnel (the app's tun2socks component).
 * Proven native entry points, exactly as exported by upstream:
 *  - TProxyStartService(configPath, fd): Boolean
 *  - TProxyStopService()
 *  - TProxyGetStats(): LongArray?
 *  - TProxyIsRunning(): Boolean
 *
 * A missing native library must NEVER crash the app: [start] catches
 * UnsatisfiedLinkError and reports through [onError] / [consumeLastError].
 */
object HevTunnel {

    /** Invoked with a human-readable, non-secret error description. */
    @Volatile
    var onError: ((String) -> Unit)? = null

    @Volatile
    private var loaded = false

    @Volatile
    private var lastError: String? = null

    private fun ensureLoaded(): Boolean {
        if (loaded) return true
        synchronized(this) {
            if (loaded) return true
            return try {
                System.loadLibrary("hev-socks5-tunnel")
                loaded = true
                true
            } catch (e: UnsatisfiedLinkError) {
                recordError("native library hev-socks5-tunnel is missing: ${e.message}")
                false
            }
        }
    }

    private fun recordError(message: String) {
        lastError = message
        onError?.invoke(message)
    }

    /** Starts tun2socks against an established TUN file descriptor. */
    fun start(configPath: String, fd: Int): Boolean {
        if (!ensureLoaded()) return false
        return try {
            TProxyStartService(configPath, fd)
        } catch (t: Throwable) {
            recordError("TProxyStartService failed: ${t.message ?: t.javaClass.simpleName}")
            false
        }
    }

    /** Stops tun2socks; safe when the library was never loaded. */
    fun stop() {
        if (!loaded) return
        try {
            TProxyStopService()
        } catch (t: Throwable) {
            recordError("TProxyStopService failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    /** Live traffic counters or null when unavailable. */
    fun getStats(): LongArray? {
        if (!loaded) return null
        return try {
            TProxyGetStats()
        } catch (t: Throwable) {
            null
        }
    }

    fun isRunning(): Boolean {
        if (!loaded) return false
        return try {
            TProxyIsRunning()
        } catch (t: Throwable) {
            false
        }
    }

    /** Returns and clears the last recorded error. */
    fun consumeLastError(): String? {
        val err = lastError
        lastError = null
        return err
    }

    @JvmStatic
    private external fun TProxyStartService(configPath: String, fd: Int): Boolean

    @JvmStatic
    private external fun TProxyStopService()

    @JvmStatic
    private external fun TProxyGetStats(): LongArray?

    @JvmStatic
    private external fun TProxyIsRunning(): Boolean
}
