// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.diagnostics

import android.content.Context
import android.os.Build
import com.tala.vpn.core.security.Redactor
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class SessionEventType {
    CONNECT_STARTED,
    CONNECTED,
    DISCONNECTED,
    ERROR,
    ENGINE_STARTED,
    ENGINE_STOPPED,
    SUBSCRIPTION_UPDATED,
}

data class SessionEvent(
    val ts: Long,
    val type: SessionEventType,
    val engineId: String?,
    /** Always redacted before storage. */
    val detail: String?,
)

/**
 * Records the real session timeline and builds a shareable diagnostics
 * report. The report contains NO secrets: every free-text field is passed
 * through Redactor and only measured/environment values are included.
 */
class DiagnosticsRepository(
    private val logger: DiagnosticsLogger,
    /** Optional provider of engine state summaries (app layer wires this). */
    private val engineSummaryProvider: () -> List<String> = { emptyList() },
) {
    private val _events = MutableStateFlow<List<SessionEvent>>(emptyList())
    val events: StateFlow<List<SessionEvent>> = _events

    fun recordEvent(type: SessionEventType, engineId: String? = null, detail: String? = null) {
        val event = SessionEvent(
            ts = System.currentTimeMillis(),
            type = type,
            engineId = engineId,
            detail = detail?.let { Redactor.redact(it) },
        )
        _events.update { it + event }
        logger.log(
            when (type) {
                SessionEventType.ERROR -> DiagLevel.ERROR
                SessionEventType.CONNECTED -> DiagLevel.INFO
                else -> DiagLevel.INFO
            },
            "session",
            buildString {
                append(type.name)
                engineId?.let { append(" engine=$it") }
                event.detail?.let { append(" $it") }
            },
        )
    }

    /**
     * Builds the report into `cacheDir/reports/tala-diagnostics-<ts>.txt`
     * and returns the file. [context] is the caller's context (per contract).
     */
    fun exportReport(context: Context): File {
        val sb = StringBuilder()
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)

        sb.appendLine("TALA VPN diagnostics report")
        sb.appendLine("generated: ${df.format(Date())}")
        sb.appendLine()
        sb.appendLine("== environment ==")
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        sb.appendLine("app version: ${versionName ?: "unknown"}")
        sb.appendLine("android version: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("abi: ${Build.SUPPORTED_ABIS.joinToString(",")}")

        sb.appendLine()
        sb.appendLine("== vpn permission & native libraries ==")
        runCatching {
            val probe = ServiceStatusProbe(context)
            sb.appendLine("vpn permission granted: ${probe.vpnPermissionGranted()}")
            sb.appendLine("vpn interfaces active: ${probe.activeVpnInterfaces().joinToString(", ").ifEmpty { "none" }}")
            sb.appendLine("native libraries found: ${probe.nativeLibraries().joinToString(", ").ifEmpty { "none" }}")
        }

        sb.appendLine()
        sb.appendLine("== engine states ==")
        engineSummaryProvider().forEach { sb.appendLine(Redactor.redact(it)) }

        sb.appendLine()
        sb.appendLine("== session timeline ==")
        _events.value.forEach { e ->
            sb.appendLine("${df.format(Date(e.ts))} ${e.type} engine=${e.engineId ?: "-"} ${e.detail ?: ""}")
        }

        sb.appendLine()
        sb.appendLine("== recent diagnostics log (redacted) ==")
        logger.recent(RECENT_LOG_LINES).forEach { line ->
            sb.appendLine("${df.format(Date(line.ts))} [${line.level}] ${line.tag}: ${line.message}")
        }

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "tala-diagnostics-${System.currentTimeMillis()}.txt")
        file.writeText(sb.toString())
        return file
    }

    companion object {
        const val RECENT_LOG_LINES = 200
    }
}
