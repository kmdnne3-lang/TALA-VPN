// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.bridge

import android.content.Context
import android.content.Intent
import android.net.VpnService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Thin bridge between the engine adapters' `prepareHook: suspend () -> Boolean`
 * and the Activity's VpnService consent dialog launcher.
 *
 * DefaultConnectionManager resolves the consent dialog itself and exposes
 * [com.tala.vpn.engine.manager.DefaultConnectionManager.pendingPermission] /
 * onPermissionGranted / onPermissionDenied; the engine adapters, however,
 * call a suspend hook. When a hook needs the dialog, it parks the request
 * here; MainActivity launches the intent and calls [onPermissionResult].
 */
class PermissionBridge {

    /** The consent intent awaiting the user, or null. */
    private val _pending = MutableStateFlow<Intent?>(null)
    val pending: StateFlow<Intent?> = _pending

    @Volatile
    private var waiter: ((Boolean) -> Unit)? = null

    /** Returns true when the VPN permission is already granted. */
    fun isGranted(context: Context): Boolean = runCatching {
        VpnService.prepare(context) == null
    }.getOrDefault(false)

    /**
     * The real prepareHook wired into the engine adapters: returns true when
     * granted; otherwise stores the consent intent and suspends until the
     * activity reports the dialog outcome.
     */
    suspend fun ensureVpnPermission(context: Context): Boolean {
        val consent = runCatching { VpnService.prepare(context) }.getOrNull() ?: return true
        // Supersede any earlier waiter honestly (it will be answered false).
        waiter?.invoke(false)
        waiter = null
        _pending.value = consent
        return suspendCancellableCoroutine { cont ->
            waiter = { granted ->
                if (cont.isActive) cont.resume(granted)
            }
            cont.invokeOnCancellation {
                if (waiter != null) waiter = null
                _pending.value = null
            }
        }
    }

    /** Called by MainActivity after the consent dialog returns. */
    fun onPermissionResult(granted: Boolean) {
        _pending.value = null
        val w = waiter
        waiter = null
        w?.invoke(granted)
    }
}
