// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.diagnostics

import android.content.Context
import com.tala.vpn.core.security.Redactor
import com.tala.vpn.security.KeystoreVault
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class DiagLevel { DEBUG, INFO, WARN, ERROR }

data class DiagLine(
    val ts: Long,
    val level: DiagLevel,
    val tag: String,
    val message: String,
)

/**
 * Thread-safe diagnostics log:
 *  - in-memory ring buffer ([capacity] lines, default 2000);
 *  - every line passes through Redactor.redact BEFORE it is stored anywhere;
 *  - mirrored append-only to `filesDir/diagnostics/tala-diag.log` in the
 *    crash-tolerant sealed format:
 *
 *        "TALALOG1\n"
 *        record := int32(length of ciphertext) || 12-byte IV || ciphertext
 *
 *    Each record's payload is `ts \u001f level \u001f tag \u001f message`,
 *    AES-256-GCM encrypted with the keystore master key via [KeystoreVault].
 *    A truncated/corrupt tail (crash mid-write) is parsed as far as it goes
 *    and then stops — earlier records stay readable.
 */
class DiagnosticsLogger(
    context: Context,
    private val vault: KeystoreVault,
    private val capacity: Int = DEFAULT_CAPACITY,
) {
    private val dir = File(context.filesDir, "diagnostics").apply { mkdirs() }
    private val logFile = File(dir, "tala-diag.log")
    private val buffer = ArrayDeque<DiagLine>(capacity)
    private val bufferLock = Any()
    private val fileLock = Any()

    fun log(level: DiagLevel, tag: String, message: String) {
        val line = DiagLine(
            ts = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = Redactor.redact(message),
        )
        synchronized(bufferLock) {
            if (buffer.size >= capacity) buffer.removeFirst()
            buffer.addLast(line)
        }
        appendEncrypted(line)
    }

    fun snapshot(): List<DiagLine> = synchronized(bufferLock) { buffer.toList() }

    fun recent(count: Int): List<DiagLine> = synchronized(bufferLock) {
        buffer.takeLast(count)
    }

    private fun appendEncrypted(line: DiagLine) {
        synchronized(fileLock) {
            runCatching {
                if (!logFile.exists() || logFile.length() == 0L) {
                    logFile.writeText(MAGIC + "\n")
                }
                val payload = listOf(
                    line.ts.toString(),
                    line.level.name,
                    line.tag,
                    line.message,
                ).joinToString(UNIT_SEPARATOR)
                val blob = vault.encrypt(payload.toByteArray(Charsets.UTF_8))
                val iv = blob.copyOfRange(0, IV_LENGTH)
                val ct = blob.copyOfRange(IV_LENGTH, blob.size)
                DataOutputStream(FileOutputStream(logFile, true).buffered()).use { out ->
                    out.writeInt(ct.size)
                    out.write(iv)
                    out.write(ct)
                    out.flush()
                }
            }
        }
    }

    /** Decrypts the whole persisted log; corrupt/truncated records are skipped. */
    suspend fun loadPersisted(): List<DiagLine> = withContext(Dispatchers.IO) {
        synchronized(fileLock) {
            val out = mutableListOf<DiagLine>()
            if (!logFile.exists()) return@withContext out
            runCatching {
                FileInputStream(logFile).use { fin ->
                    // header line
                    val header = readLineFrom(fin) ?: return@withContext out
                    if (header != MAGIC) return@withContext out
                    val din = DataInputStream(fin)
                    while (true) {
                        val len = try {
                            din.readInt()
                        } catch (e: Exception) {
                            break
                        }
                        if (len <= 0 || len > MAX_RECORD_BYTES) break
                        val iv = ByteArray(IV_LENGTH)
                        if (din.read(iv) != IV_LENGTH) break
                        val ct = ByteArray(len)
                        var read = 0
                        while (read < len) {
                            val r = din.read(ct, read, len - read)
                            if (r < 0) break
                            read += r
                        }
                        if (read < len) break
                        val blob = iv + ct
                        val plain = vault.decrypt(blob)?.toString(Charsets.UTF_8) ?: continue
                        val parts = plain.split(UNIT_SEPARATOR)
                        if (parts.size < 4) continue
                        out += DiagLine(
                            ts = parts[0].toLongOrNull() ?: continue,
                            level = runCatching { DiagLevel.valueOf(parts[1]) }.getOrDefault(DiagLevel.INFO),
                            tag = parts[2],
                            message = parts.drop(3).joinToString(UNIT_SEPARATOR),
                        )
                    }
                }
            }
            out
        }
    }

    private fun readLineFrom(fin: FileInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = fin.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString()
            sb.append(b.toChar())
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 2000
        const val MAGIC = "TALALOG1"
        const val IV_LENGTH = 12
        const val UNIT_SEPARATOR = "\u001f"
        const val MAX_RECORD_BYTES = 256 * 1024
    }
}
