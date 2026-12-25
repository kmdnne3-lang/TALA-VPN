// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.xray

import android.content.Context
import com.tala.vpn.core.model.ParsedProfile
import com.tala.vpn.wayout.XrayChainLauncher

/**
 * The :xray-core implementation of WayOut's [XrayChainLauncher].
 *
 * Builds the serving config whose exit outbound carries
 * `sockopt.dialerProxy` pointing at the local Aether entry SOCKS
 * outbound tag ("chain-up", the proven WayOut OutboundBuilder chain
 * shape), starts the Xray process with that config, waits for the
 * inbound SOCKS greeting, and returns the final serving port.
 *
 * A crash callback is wired into the process: the launcher reports
 * unexpected deaths through [setExitDeathListener] so the calling
 * engine can fail the session honestly.
 */
class XrayChainLauncherImpl(context: Context) : XrayChainLauncher {

    private val process = XrayProcess(context)

    /** Optional death hook for the calling engine. */
    fun setExitDeathListener(onDeath: (exitCode: Int?) -> Unit) {
        process.setListener(object : XrayProcess.Listener {
            override fun onLog(line: String) = Unit
            override fun onUnexpectedDeath(exitCode: Int?) = onDeath(exitCode)
        })
    }

    override fun launchExit(profile: ParsedProfile, entrySocksPort: Int): Int {
        val servingPort = PortProbe.pickFreePort()
        val config = XrayConfigBuilder.buildConfig(
            servingPort = servingPort,
            profile = profile,
            entrySocksPort = entrySocksPort,
        )
        process.start(config.toString(), tag = "exit-${profile.id.take(TAG_MAX)}")

        // Readiness: the inbound must answer a real SOCKS5 greeting.
        val deadline = System.currentTimeMillis() + READINESS_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive()) {
                throw IllegalStateException(
                    "Xray exit process died during startup " +
                        "(log: ${process.logSnapshot().lastOrNull() ?: "no output"})",
                )
            }
            if (process.answersSocks(servingPort)) return servingPort
            try {
                Thread.sleep(POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IllegalStateException("Xray exit launch interrupted", e)
            }
        }
        stopExit()
        throw IllegalStateException(
            "Xray exit inbound never answered its SOCKS greeting on 127.0.0.1:$servingPort",
        )
    }

    override fun stopExit() {
        process.stop()
    }

    fun isAlive(): Boolean = process.isAlive()

    fun logSnapshot(): List<String> = process.logSnapshot()

    private companion object {
        const val READINESS_TIMEOUT_MS = 15_000L
        const val POLL_MS = 200L
        const val TAG_MAX = 24
    }
}
