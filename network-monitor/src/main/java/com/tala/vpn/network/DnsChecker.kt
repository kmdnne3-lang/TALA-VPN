// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.network

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * DNS leak detection: resolves a hostname twice, once through the system
 * resolver and once through explicit DoH (Cloudflare, JSON API
 * application/dns-json), then compares the real answer sets.
 *
 * A differing answer set means the system resolver is answering through a
 * different path than DoH — the reported fact, not a guess.
 */
data class DnsCheckResult(
    val hostname: String,
    val recordType: String,
    /** Real system-resolver answers (A/AAAA records as strings). */
    val systemAnswers: List<String>,
    /** Real DoH answers (the `data` field of each Answer record). */
    val dohAnswers: List<String>,
    /** Constant describing the system path. */
    val systemResolverUsed: String,
    /** The DoH endpoint actually queried. */
    val dohResolverUsed: String,
    /** True when both paths returned non-empty, differing answer sets. */
    val answersDiffer: Boolean,
    /** Non-null when either path failed; the reason, never a fabricated value. */
    val error: String?,
)

class DnsChecker(
    baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build(),
    proxyAddress: String? = null,
) {
    private val client: OkHttpClient =
        if (proxyAddress.isNullOrBlank()) {
            baseClient
        } else {
            val idx = proxyAddress.lastIndexOf(':')
            require(idx > 0) { "proxy address must be host:port" }
            baseClient.newBuilder()
                .proxy(
                    Proxy(
                        Proxy.Type.SOCKS,
                        InetSocketAddress(
                            proxyAddress.substring(0, idx),
                            proxyAddress.substring(idx + 1).toInt(),
                        ),
                    ),
                )
                .build()
        }

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun check(hostname: String, recordType: String = "A"): DnsCheckResult =
        withContext(Dispatchers.IO) {
            var error: String? = null

            val systemAnswers = try {
                InetAddress.getAllByName(hostname)
                    .mapNotNull { it.hostAddress }
                    .filter { it.isNotBlank() }
            } catch (e: Exception) {
                error = "system resolution failed: ${e.message ?: e.javaClass.simpleName}"
                emptyList()
            }

            val dohAnswers = try {
                dohResolve(hostname, recordType)
            } catch (e: Exception) {
                if (error == null) {
                    error = "doh resolution failed: ${e.message ?: e.javaClass.simpleName}"
                }
                emptyList()
            }

            val differs = systemAnswers.isNotEmpty() &&
                dohAnswers.isNotEmpty() &&
                systemAnswers.toSet() != dohAnswers.toSet()

            DnsCheckResult(
                hostname = hostname,
                recordType = recordType,
                systemAnswers = systemAnswers,
                dohAnswers = dohAnswers,
                systemResolverUsed = "system",
                dohResolverUsed = DOH_ENDPOINT,
                answersDiffer = differs,
                error = error,
            )
        }

    private fun dohResolve(hostname: String, recordType: String): List<String> {
        val url = "$DOH_ENDPOINT?name=${URLEncoder.encode(hostname, "UTF-8")}&type=$recordType"
        val request = Request.Builder()
            .url(url)
            .header("accept", "application/dns-json")
            .header("User-Agent", "TALA-VPN")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("DoH HTTP ${response.code}")
            val body = response.body?.string() ?: throw IOException("DoH empty body")
            val root = json.parseToJsonElement(body).jsonObject
            val answers = root["Answer"]?.jsonArray ?: return emptyList()
            return answers.mapNotNull { entry ->
                (entry as? JsonObject)?.get("data")?.let { (it as? JsonPrimitive)?.content }
            }.filter { it.isNotBlank() }
        }
    }

    companion object {
        const val DOH_ENDPOINT = "https://cloudflare-dns.com/dns-query"
    }
}
