// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.xray

import android.content.Context
import com.tala.vpn.core.security.Redactor
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * A free loopback TCP port probe. Mirrors the proven "PortLease" shape:
 * bind a ServerSocket on 127.0.0.1 to test availability, close it
 * immediately, and hand the port to the process that will claim it.
 * There is an inherent TOCTOU window; the consumer therefore always
 * treats "bind failed" as a retryable failure, not a crash.
 */
object PortProbe {

    /** Preferred starting port for Xray's local inbound (upstream convention 18830). */
    const val PREFERRED_PORT = 18_830
    const val SCAN_RANGE = 60

    /**
     * The first free port in [preferred, preferred + [SCAN_RANGE]), or an
     * ephemeral port when the whole range is busy. Ports in [avoid] are skipped.
     */
    fun pickFreePort(preferred: Int = PREFERRED_PORT, avoid: Set<Int> = emptySet()): Int {
        for (i in 0 until SCAN_RANGE) {
            val port = preferred + i
            if (port in avoid) continue
            if (isFree(port)) return port
        }
        return ServerSocket(0).use { it.localPort }
    }

    /** True when 127.0.0.1:[port] accepts a bind right now. */
    fun isFree(port: Int): Boolean = runCatching {
        ServerSocket().use { s ->
            s.reuseAddress = false
            s.bind(InetSocketAddress("127.0.0.1", port))
            true
        }
    }.getOrDefault(false)
}

/**
 * Runs the bundled Xray core (`libxray.so`) as a child process — the
 * proven exec-binary pattern from AetherMobile:
 *
 *  * the official XTLS Android binary is exec'd directly:
 *    `ProcessBuilder(bin, "run", "-c", config)`;
 *  * the config JSON is written to `context.noBackupFilesDir/xray/config-<tag>.json`
 *    with owner-only permissions (it holds the user's server credentials)
 *    and DELETED on stop;
 *  * a dedicated reader thread drains stdout, every line passes through
 *    [Redactor] before it is stored (Xray errors name servers, UUIDs);
 *  * a crash watcher performs bounded automatic restarts (max 2);
 *  * stop: destroy → waitFor(3 s) → destroyForcibly → config deleted.
 *
 * Xray is a child of the app process, so its sockets carry the app's
 * UID and stay outside the VPN tunnel — a direct outbound can never
 * loop back into its own tunnel.
 */
class XrayProcess(private val context: Context) {

    interface Listener {
        /** Real stdout line, already redacted. */
        fun onLog(line: String)
        /** The process died without a requested stop (code may be null). */
        fun onUnexpectedDeath(exitCode: Int?)
    }

    private val native = XrayNative(context)
    private val lock = Any()

    private var process: Process? = null
    private var configFile: File? = null
    private var lastConfigJson: String? = null
    private var lastTag: String = DEFAULT_TAG
    private var restarts = 0
    private var intentionalStop = false

    @Volatile
    private var listener: Listener? = null

    private val ringLog = ArrayDeque<String>()

    val maxRestarts: Int = 2

    fun setListener(l: Listener) {
        listener = l
    }

    fun isAlive(): Boolean = synchronized(lock) { process?.isAlive == true }

    fun logSnapshot(): List<String> = synchronized(lock) { ringLog.toList() }

    fun restartCount(): Int = synchronized(lock) { restarts }

    /** True when this APK carries the Xray core at all. */
    fun available(): Boolean = native.executable() != null

    /**
     * Starts (or restarts) Xray with [configJson]. Throws when the core
     * is missing; a port conflict surfaces through the listener's death
     * callback (the caller re-picks a port via [PortProbe] and retries).
     */
    fun start(configJson: String, tag: String = DEFAULT_TAG) {
        val bin = native.executable()
            ?: throw IllegalStateException(
                "This APK does not contain the Xray core (libxray.so); " +
                    "run scripts/fetch-cores.sh and rebuild.",
            )
        synchronized(lock) {
            stopLocked()
            intentionalStop = false
            lastConfigJson = configJson
            lastTag = tag
            restarts = 0
            spawnLocked(bin, configJson, tag)
        }
    }

    fun stop() {
        synchronized(lock) {
            intentionalStop = true
            stopLocked()
            lastConfigJson = null
        }
    }

    // ------------------------------------------------------------- internals

    private fun spawnLocked(bin: File, configJson: String, tag: String) {
        val dir = File(context.noBackupFilesDir, "xray").apply { mkdirs() }
        val file = File(dir, "config-$tag.json")
        file.writeText(configJson)
        // Owner-only permissions while the credentials exist on disk.
        runCatching {
            file.setReadable(false, false); file.setReadable(true, true)
            file.setWritable(false, false); file.setWritable(true, true)
            file.setExecutable(false, false)
        }
        configFile = file

        val builder = ProcessBuilder(bin.absolutePath, "run", "-c", file.absolutePath)
            .directory(dir)
            .redirectErrorStream(true)
        builder.environment().apply {
            put("XRAY_LOCATION_ASSET", dir.absolutePath)
            put("XRAY_LOCATION_CONFIG", dir.absolutePath)
            put("HOME", dir.absolutePath)
            put("TMPDIR", dir.absolutePath)
        }

        val proc = builder.start()
        process = proc

        Thread({
            readOutput(proc)
        }, "xray-log-$tag").apply { isDaemon = true }.start()

        Thread({
            watchCrash(proc)
        }, "xray-watch-$tag").apply { isDaemon = true }.start()
    }

    private fun readOutput(proc: Process) {
        try {
            proc.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val redacted = Redactor.redact(line)
                    synchronized(lock) {
                        if (ringLog.size >= RING_CAPACITY) ringLog.removeFirst()
                        ringLog.addLast(redacted)
                    }
                    listener?.onLog(redacted)
                }
            }
        } catch (_: Exception) {
            // stream torn down by stop()
        }
    }

    private fun watchCrash(proc: Process) {
        runCatching { proc.waitFor() }
        val unexpected = synchronized(lock) {
            val stillOurs = process === proc
            if (stillOurs) process = null
            stillOurs && !intentionalStop
        }
        if (!unexpected) return

        listener?.onUnexpectedDeath(runCatching { proc.exitValue() }.getOrNull())

        // Bounded automatic restart with the same config.
        val shouldRestart = synchronized(lock) {
            if (intentionalStop || lastConfigJson == null) return@synchronized false
            if (restarts >= maxRestarts) return@synchronized false
            restarts++
            true
        }
        if (shouldRestart) {
            val json = synchronized(lock) { lastConfigJson }
            val bin = native.executable()
            if (json != null && bin != null) {
                synchronized(lock) { spawnLocked(bin, json, lastTag) }
            }
        }
    }

    /** Must hold [lock]. */
    private fun stopLocked() {
        val proc = process
        process = null
        if (proc != null) {
            try {
                proc.destroy()
                if (!proc.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                    proc.destroyForcibly()
                    proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                runCatching { proc.destroyForcibly() }
            }
        }
        configFile?.let { runCatching { it.delete() } }
        configFile = null
    }

    /** Quick loopback SOCKS greeting probe used by the chain launcher. */
    internal fun answersSocks(port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), GREETING_TIMEOUT_MS)
            if (socket.localSocketAddress == socket.remoteSocketAddress) return false
            socket.soTimeout = GREETING_TIMEOUT_MS
            socket.getOutputStream().write(byteArrayOf(0x05, 0x01, 0x00))
            socket.getOutputStream().flush()
            val input = socket.getInputStream()
            input.read() == 0x05 && input.read() == 0x00
        }
    } catch (_: Exception) {
        false
    }

    companion object {
        const val DEFAULT_TAG = "tala"
        const val RING_CAPACITY = 512
        const val GREETING_TIMEOUT_MS = 1_000
    }
}
