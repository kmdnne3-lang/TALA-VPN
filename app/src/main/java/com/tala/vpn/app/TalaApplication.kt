// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app

import android.app.Application
import com.tala.vpn.app.graph.AppGraph

/**
 * Application entry point: builds the manual dependency graph once and
 * starts its monitoring loops (network observer, subscription auto-update,
 * connection-state diagnostics timeline).
 */
class TalaApplication : Application() {

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph.get(this)
        graph.start()
    }
}
