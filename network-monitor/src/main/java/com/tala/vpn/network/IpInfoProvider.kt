// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.network

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * REAL public-IP / geo lookup:
 *  - primary: https://www.cloudflare.com/cdn-cgi/trace (parses ip=, loc=, warp=)
 *  - fallback: https://api.ipify.org for the IP, then https://ipwho.is/<ip>
 *    for country/city/ISP.
 *
 * A SOCKS [proxyAddress] ("host:port") makes the lookup run through the
 * tunnel. Values are never invented: on total failure fetch() returns null
 * and [lastError] carries the real reason.
 */
data class IpInfo(
    val ip: String,
    val country: String?,
    val city: String?,
    val isp: String?,
    /** Cloudflare trace warp value ("on"/"off"), null outside the trace source. */
    val warp: String? = null,
)

class IpInfoProvider(
    baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build(),
    proxyAddress: String? = null,
) {
    @Volatile
    var lastError: String? = null
        private set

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

    suspend fun fetch(): IpInfo? = withContext(Dispatchers.IO) {
        lastError = null
        fetchViaCloudflareTrace()?.let { return@withContext it }
        fetchViaIpifyAndIpwho()?.let { return@withContext it }
        if (lastError == null) lastError = "no lookup source succeeded"
        null
    }

    private fun fetchViaCloudflareTrace(): IpInfo? {
        val text = getBody("https://www.cloudflare.com/cdn-cgi/trace") ?: return null
        val map = text.lines()
            .mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
            }
            .toMap()
        val ip = map["ip"]
        if (ip.isNullOrBlank()) {
            lastError = "cloudflare trace did not contain an ip= line"
            return null
        }
        return IpInfo(
            ip = ip,
            country = map["loc"]?.takeIf { it.isNotBlank() },
            city = null,
            isp = null,
            warp = map["warp"]?.takeIf { it.isNotBlank() },
        )
    }

    private fun fetchViaIpifyAndIpwho(): IpInfo? {
        val ip = getBody("https://api.ipify.org")?.trim()
        if (ip.isNullOrBlank()) {
            lastError = "ipify lookup failed"
            return null
        }
        val who = getBody("https://ipwho.is/$ip") ?: return IpInfo(ip, null, null, null)
        return try {
            val obj = json.parseToJsonElement(who).jsonObject
            if ((obj["success"] as? JsonPrimitive)?.content == "false") {
                IpInfo(ip, null, null, null)
            } else {
                IpInfo(
                    ip = ip,
                    country = obj.string("country"),
                    city = obj.string("city"),
                    isp = (obj["connection"] as? JsonObject)?.string("isp"),
                )
            }
        } catch (e: Exception) {
            IpInfo(ip, null, null, null)
        }
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }

    private fun getBody(url: String): String? = try {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "TALA-VPN")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                lastError = "HTTP ${response.code} from $url"
                null
            } else {
                response.body?.string()
            }
        }
    } catch (e: IOException) {
        lastError = RedactSafe.sanitize(e.message ?: e.javaClass.simpleName)
        null
    } catch (e: Exception) {
        lastError = RedactSafe.sanitize(e.message ?: e.javaClass.simpleName)
        null
    }
}

/** Keeps provider error strings free of anything secret-looking. */
private object RedactSafe {
    fun sanitize(text: String): String = com.tala.vpn.core.security.Redactor.redact(text)
}
