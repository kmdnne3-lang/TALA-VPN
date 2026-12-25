// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.subscription

import android.content.Context
import com.tala.vpn.core.error.VpnError
import com.tala.vpn.core.error.VpnErrorCode
import com.tala.vpn.core.security.Redactor
import com.tala.vpn.profile.ProfileParser
import com.tala.vpn.profile.ProfileRepository
import com.tala.vpn.profile.db.ProfileDatabase
import com.tala.vpn.profile.db.SubEntity
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Wraps a real fetch failure as the taxonomy code SUBSCRIPTION_UNAVAILABLE. */
class SubscriptionException(val error: VpnError) : Exception(error.message)

/**
 * Subscription management.
 *
 * Fetch path rules (no accidental traffic leaks):
 *  - when a proxy address is provided by [proxyAddressProvider] (app layer:
 *    the local SOCKS listener while the tunnel is up), the download goes
 *    through that SOCKS proxy;
 *  - when no proxy is provided, the download is DIRECT — the app layer must
 *    therefore only return null while the engine is disconnected;
 *  - hosts resolving to private/loopback/link-local addresses are refused
 *    (SSRF protection) for direct fetches; private IP literals are refused
 *    always.
 *
 * Body parsing: whole-body base64 first (the common subscription encoding),
 * then per-line share links, each fed to [ProfileParser].
 *
 * Auto-update is a simple in-process periodic check (while the app lives);
 * no background worker APIs are involved.
 */
class SubscriptionRepository(
    private val db: ProfileDatabase,
    private val profiles: ProfileRepository,
    /** Returns "host:port" of the local SOCKS listener while the tunnel is up, else null. */
    private val proxyAddressProvider: () -> String? = { null },
    baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val dao = db.subscriptionDao()

    private val directClient: OkHttpClient = baseClient

    private val proxiedClient: OkHttpClient by lazy {
        val proxy = proxyAddressProvider()
        requireNotNull(proxy) { "no proxy address available" }
        val idx = proxy.lastIndexOf(':')
        require(idx > 0) { "proxy address must be host:port" }
        baseClient.newBuilder()
            .proxy(
                Proxy(
                    Proxy.Type.SOCKS,
                    InetSocketAddress(proxy.substring(0, idx), proxy.substring(idx + 1).toInt()),
                ),
            )
            .build()
    }

    fun observeSubscriptions(): Flow<List<SubEntity>> = dao.observeAll()

    suspend fun get(id: String): SubEntity? = dao.getById(id)

    suspend fun addSubscription(name: String, url: String): SubEntity {
        val trimmedUrl = url.trim()
        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
            throw IllegalArgumentException("subscription url must be an http(s) URL")
        }
        val sub = SubEntity(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { "subscription" },
            url = trimmedUrl,
            autoUpdateHours = DEFAULT_AUTO_UPDATE_HOURS,
            addedAt = System.currentTimeMillis(),
        )
        dao.upsert(sub)
        return sub
    }

    suspend fun setAutoUpdateHours(id: String, hours: Int) = dao.setAutoUpdateHours(id, hours)

    /** Removes the subscription and its linked profiles. */
    suspend fun removeSubscription(id: String) {
        db.profileDao().deleteBySubscription(id)
        dao.delete(id)
    }

    /**
     * Downloads and imports the subscription now. Returns the number of
     * newly stored profiles on success; failures carry a
     * [VpnError] with code SUBSCRIPTION_UNAVAILABLE.
     */
    suspend fun fetchNow(subId: String): Result<Int> = withContext(kotlinx.coroutines.Dispatchers.IO) {
        val sub = dao.getById(subId)
        if (sub == null) {
            return@withContext Result.failure(
                SubscriptionException(VpnError(VpnErrorCode.SUBSCRIPTION_UNAVAILABLE, "subscription $subId not found")),
            )
        }
        try {
            val proxy = proxyAddressProvider()
            val client = if (proxy != null) proxiedClient else directClient

            // Private-address guard (SSRF): private IP literals are refused always;
            // direct fetches additionally refuse any host that resolves locally
            // to a private/loopback/link-local address.
            val host = sub.url.substringAfter("://").substringBefore('/').substringBefore(':')
            if (isPrivateIpLiteral(host)) {
                throw IOException("subscription host is a private address literal; refused")
            }
            if (proxy == null) {
                val resolved = runCatching { InetAddress.getAllByName(host) }.getOrDefault(emptyArray())
                if (resolved.any { isPrivateAddress(it) }) {
                    throw IOException("subscription host resolves to a private address; refused")
                }
            }

            val request = Request.Builder()
                .url(sub.url)
                .header("User-Agent", "TALA-VPN")
                .build()
            val body = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                response.body?.string() ?: throw IOException("empty response body")
            }

            val links = extractLinks(body)
            if (links.isEmpty()) throw IOException("no share links found in subscription body")

            // Replace previously imported profiles of this subscription.
            db.profileDao().deleteBySubscription(subId)
            var count = 0
            links.forEach { link ->
                runCatching {
                    profiles.addFromParsed(ProfileParser.parse(link), category = "subscription", subscriptionId = subId)
                }.onSuccess { count++ }
            }
            if (count == 0) throw IOException("none of the ${links.size} links could be parsed")

            dao.upsert(
                sub.copy(lastUpdated = System.currentTimeMillis(), lastError = null, profileCount = count),
            )
            Result.success(count)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val error = VpnError(
                VpnErrorCode.SUBSCRIPTION_UNAVAILABLE,
                Redactor.redact(t.message ?: t.javaClass.simpleName),
            )
            dao.getById(subId)?.let { dao.upsert(it.copy(lastError = error.message)) }
            Result.failure(SubscriptionException(error))
        }
    }

    // ---------- in-app periodic auto-update ----------

    private var updateJob: Job? = null

    /** Starts the periodic due-check loop in the given (app-lifetime) scope. */
    fun startAutoUpdate(scope: CoroutineScope) {
        if (updateJob?.isActive == true) return
        updateJob = scope.launch {
            while (isActive) {
                runCatching { checkDue() }
                delay(CHECK_INTERVAL_MS)
            }
        }
    }

    fun stopAutoUpdate() {
        updateJob?.cancel()
        updateJob = null
    }

    private suspend fun checkDue() {
        val now = System.currentTimeMillis()
        dao.observeAll().first().forEach { sub ->
            if (sub.autoUpdateHours > 0) {
                val last = sub.lastUpdated ?: 0L
                if (now - last >= sub.autoUpdateHours * 3_600_000L) {
                    fetchNow(sub.id)
                }
            }
        }
    }

    // ---------- helpers ----------

    private fun isPrivateIpLiteral(host: String): Boolean {
        // Check the literal pattern FIRST so getByName never triggers DNS for hostnames.
        if (!host.matches(IPV4_LITERAL)) return false
        return try {
            isPrivateAddress(InetAddress.getByName(host))
        } catch (e: Exception) {
            false
        }
    }

    private fun isPrivateAddress(addr: InetAddress): Boolean =
        addr.isSiteLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isAnyLocalAddress ||
            addr.isMulticastAddress

    companion object {
        const val DEFAULT_AUTO_UPDATE_HOURS = 24
        const val CHECK_INTERVAL_MS = 60_000L
        private val SHARE_SCHEMES = listOf(
            "vless://", "vmess://", "trojan://", "ss://", "socks5://", "socks://", "wireguard://",
        )
        private val IPV4_LITERAL = Regex("^(\\d{1,3}(\\.\\d{1,3}){3})$")

        /**
         * Body decoding: whole-body base64 first (the common subscription
         * encoding), then per-line share links. Pure and unit-testable.
         */
        internal fun extractLinks(body: String): List<String> {
            val trimmed = body.trim()
            ProfileParser.decodeBase64Flex(trimmed)?.let { decoded ->
                val lines = decoded.lines()
                    .map { it.trim() }
                    .filter { isShareLink(it) }
                if (lines.isNotEmpty()) return lines
            }
            return trimmed.lines().map { it.trim() }.filter { isShareLink(it) }
        }

        private fun isShareLink(line: String): Boolean =
            SHARE_SCHEMES.any { line.startsWith(it) }
    }
}
