// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.xray

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Locates and versions the bundled Xray core.
 *
 * Proven pattern (AetherMobile): the official XTLS Xray-core Android
 * release binary is installed as `libxray.so` in jniLibs and exec'd
 * directly (`ProcessBuilder(bin, "run", "-c", config)`). Version is
 * measured by running the binary with `-version` under a short
 * timeout and parsing the first output line ("Xray <version> ...").
 * Everything is honest: a missing binary or an unparseable version
 * yields nulls, never placeholders.
 */
class XrayNative(private val context: Context) {

    val binaryName: String = "libxray.so"

    fun detect(): XrayStatus {
        val binary = executable()
        return XrayStatus(
            found = binary != null,
            path = binary?.absolutePath,
            version = binary?.let { readVersion(it) },
        )
    }

    data class XrayStatus(
        val found: Boolean,
        val path: String?,
        val version: String?,
    )

    fun executable(): File? {
        val dir = context.applicationInfo.nativeLibraryDir
        val binary = File(dir, binaryName)
        return if (binary.exists() && binary.isFile && binary.canExecute()) binary else null
    }

    /**
     * Runs `libxray.so -version` with a 2 s timeout and parses the first
     * line: `Xray 24.12.18 (Xray, Penetrates Everything.) ...` — the
     * second whitespace-separated token is the real version.
     */
    fun readVersion(binary: File): String? = runCatching {
        val proc = ProcessBuilder(binary.absolutePath, "-version")
            .redirectErrorStream(true)
            .start()
        val firstLine = proc.inputStream.bufferedReader().use { it.readLine() }
        val finished = proc.waitFor(VERSION_TIMEOUT_SEC, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return@runCatching null
        }
        parseVersionLine(firstLine)
    }.getOrNull()

    fun parseVersionLine(line: String?): String? {
        if (line.isNullOrBlank()) return null
        val tokens = line.trim().split(Regex("\\s+"))
        return if (tokens.size >= 2 && tokens[0].equals("Xray", ignoreCase = true)) {
            tokens[1].takeIf { it.isNotEmpty() }
        } else {
            null
        }
    }

    companion object {
        const val VERSION_TIMEOUT_SEC = 2L
    }
}
