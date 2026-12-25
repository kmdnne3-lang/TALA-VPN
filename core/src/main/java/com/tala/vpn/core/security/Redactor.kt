// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.core.security

/**
 * Log/trace redaction used by every engine adapter and the diagnostics
 * exporter. Pattern proven in AetherMobile's Xray log pipeline: secrets
 * are replaced before a line is ever stored or displayed.
 */
object Redactor {
    private val uuidRegex = Regex(
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
    )
    private val base64ish64 = Regex("[A-Za-z0-9+/=_-]{64,}")
    private val ipv4 = Regex("\\b(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\b")

    private val secretKeys = listOf(
        "password", "passwd", "pass", "uuid", "id=", "privateKey", "private_key",
        "secret", "token", "auth", "key", "psk", "credential", "cookie",
    )

    /** Apply in order: UUIDs → long opaque blobs → keyed values → IPv4 partial. */
    fun redact(line: String): String {
        var out = line
        out = uuidRegex.replace(out, "<uuid>")
        out = base64ish64.replace(out, "<opaque>")
        for (k in secretKeys) {
            val r = Regex("($k)\\s*[=: ]\\s*[^,;&\\s\"']+", RegexOption.IGNORE_CASE)
            out = r.replace(out, "$1=<redacted>")
        }
        out = ipv4.replace(out) { m ->
            val a = m.groupValues[1]
            val b = m.groupValues[2]
            "$a.b.x.x"
        }
        return out
    }

    /** Redact every line; keeps null-safety for nullable logs. */
    fun redactAll(lines: List<String>?): List<String> =
        lines?.map { redact(it) } ?: emptyList()
}
