// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.network

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.Random
import java.util.concurrent.TimeUnit
import kotlin.math.min
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * REAL throughput measurement against Cloudflare's public speed endpoints:
 *  - download: https://speed.cloudflare.com/__down?bytes=N
 *  - upload:   https://speed.cloudflare.com/__up (POST of N streamed bytes)
 *
 * When [proxyAddress] ("host:port", e.g. the local SOCKS listener) is set,
 * the traffic goes through the SOCKS proxy so the test runs through the
 * tunnel. Every reported number is computed from measured bytes/elapsed.
 */
class SpeedTester(
    baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build(),
    proxyAddress: String? = null,
) {
    data class SpeedResult(
        val bytes: Long,
        val elapsedMs: Long,
        /** Bits per second, computed from real measurement. */
        val bps: Double,
    ) {
        val mbps: Double get() = bps / 1_000_000.0
    }

    data class DownloadResult(
        val bytesDownloaded: Long,
        val elapsedMs: Long,
        val bps: Double,
        /** False when the stream ended early (still real bytes measured). */
        val complete: Boolean,
    )

    private val client: OkHttpClient =
        if (proxyAddress.isNullOrBlank()) {
            baseClient
        } else {
            val idx = proxyAddress.lastIndexOf(':')
            require(idx > 0) { "proxy address must be host:port" }
            val host = proxyAddress.substring(0, idx)
            val port = proxyAddress.substring(idx + 1).toInt()
            baseClient.newBuilder()
                .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, port)))
                .build()
        }

    /** Streams [bytes] (clamped to [MAX_BYTES], default 10 MB) and measures real throughput. */
    suspend fun download(bytes: Long = DEFAULT_BYTES): Result<DownloadResult> =
        withContext(Dispatchers.IO) {
            val requested = bytes.coerceIn(1, MAX_BYTES)
            runCatching {
                val request = Request.Builder()
                    .url("https://speed.cloudflare.com/__down?bytes=$requested")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code} from speed endpoint")
                    val src = response.body?.byteStream()
                        ?: throw IOException("empty response body")
                    val start = System.nanoTime()
                    var read = 0L
                    val buf = ByteArray(64 * 1024)
                    while (read < requested) {
                        val r = src.read(buf, 0, min(buf.size.toLong(), requested - read).toInt())
                        if (r < 0) break
                        read += r
                    }
                    val elapsedMs = (System.nanoTime() - start) / 1_000_000L
                    DownloadResult(
                        bytesDownloaded = read,
                        elapsedMs = elapsedMs,
                        bps = if (elapsedMs > 0) read * 8.0 / (elapsedMs / 1000.0) else 0.0,
                        complete = read >= requested,
                    )
                }
            }
        }

    /** Streams [bytes] of random data (generated, not fabricated results) and measures real throughput. */
    suspend fun upload(bytes: Long = DEFAULT_BYTES): Result<SpeedResult> =
        withContext(Dispatchers.IO) {
            val requested = bytes.coerceIn(1, MAX_BYTES)
            runCatching {
                val random = Random()
                val body = object : RequestBody() {
                    override fun contentType(): okhttp3.MediaType? =
                        "application/octet-stream".toMediaType()

                    override fun contentLength(): Long = requested

                    override fun writeTo(sink: BufferedSink) {
                        val chunk = ByteArray(64 * 1024)
                        var written = 0L
                        while (written < requested) {
                            val n = min(chunk.size.toLong(), requested - written).toInt()
                            random.nextBytes(chunk)
                            sink.write(chunk, 0, n)
                            written += n
                        }
                    }
                }
                val request = Request.Builder()
                    .url("https://speed.cloudflare.com/__up")
                    .header("User-Agent", USER_AGENT)
                    .post(body)
                    .build()
                val start = System.nanoTime()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code} from speed endpoint")
                }
                val elapsedMs = (System.nanoTime() - start) / 1_000_000L
                SpeedResult(
                    bytes = requested,
                    elapsedMs = elapsedMs,
                    bps = if (elapsedMs > 0) requested * 8.0 / (elapsedMs / 1000.0) else 0.0,
                )
            }
        }

    companion object {
        const val DEFAULT_BYTES: Long = 10_000_000L
        const val MAX_BYTES: Long = 100_000_000L
        private const val USER_AGENT = "TALA-VPN"
    }
}
