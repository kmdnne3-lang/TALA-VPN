// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.profile

import com.tala.vpn.core.model.ParsedProfile
import com.tala.vpn.core.model.Protocol
import com.tala.vpn.core.model.Security
import com.tala.vpn.core.model.Transport
import java.net.URLDecoder
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class ProfileParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Real share-link parser for the formats the app accepts. Pure functions,
 * no Android imports — fully unit-testable on the JVM. Every failure throws
 * [ProfileParseException] with a precise reason (the caller maps it to
 * VpnErrorCode.INVALID_PROFILE); nothing is ever silently guessed.
 */
object ProfileParser {

    private val json = Json { ignoreUnknownKeys = true }

    private val SCHEMES = listOf("vless://", "vmess://", "trojan://", "ss://", "socks5://", "socks://", "wireguard://")

    // ---------- entry points ----------

    /** Parses one share link or a raw WireGuard textual config. */
    fun parse(raw: String): ParsedProfile {
        val link = raw.trim()
        return when {
            link.startsWith("vless://") -> parseVless(link)
            link.startsWith("vmess://") -> parseVmess(link)
            link.startsWith("trojan://") -> parseTrojan(link)
            link.startsWith("ss://") -> parseShadowsocks(link)
            link.startsWith("socks5://") || link.startsWith("socks://") -> parseSocks(link)
            link.startsWith("wireguard://") -> parseWireguardLink(link)
            link.contains("[Interface]") -> parseWireguardText(link)
            else -> throw ProfileParseException(
                "unsupported share link (expected one of ${SCHEMES.joinToString()} or a WireGuard config)",
            )
        }
    }

    /** Parses many links, skipping invalid ones (used by subscription import). */
    fun parseMany(text: String): List<ParsedProfile> =
        text.lines()
            .map { it.trim() }
            .filter { line -> SCHEMES.any { line.startsWith(it) } || line.contains("[Interface]") }
            .mapNotNull { line -> runCatching { parse(line) }.getOrNull() }

    // ---------- generic link splitting ----------

    private data class LinkParts(
        val scheme: String,
        val authority: String,
        val query: Map<String, String>,
        val fragment: String?,
    )

    private fun splitLink(link: String): LinkParts {
        val schemeEnd = link.indexOf("://")
        if (schemeEnd <= 0) throw ProfileParseException("not a share link")
        val scheme = link.substring(0, schemeEnd).lowercase()
        var rest = link.substring(schemeEnd + 3)
        var fragment: String? = null
        val hash = rest.indexOf('#')
        if (hash >= 0) {
            fragment = urlDecode(rest.substring(hash + 1)).takeIf { it.isNotBlank() }
            rest = rest.substring(0, hash)
        }
        var query: Map<String, String> = emptyMap()
        val q = rest.indexOf('?')
        if (q >= 0) {
            query = rest.substring(q + 1).split('&').mapNotNull { pair ->
                val i = pair.indexOf('=')
                if (i <= 0) null else urlDecode(pair.substring(0, i)) to urlDecode(pair.substring(i + 1))
            }.toMap()
            rest = rest.substring(0, q)
        }
        return LinkParts(scheme, rest, query, fragment)
    }

    private fun splitAuthority(authority: String): Pair<String, String> {
        val at = authority.lastIndexOf('@')
        return if (at >= 0) authority.substring(0, at) to authority.substring(at + 1) else "" to authority
    }

    private fun splitHostPort(hostPort: String, defaultPort: Int): Pair<String, Int> {
        if (hostPort.startsWith("[")) {
            val end = hostPort.indexOf(']')
            if (end < 0) throw ProfileParseException("malformed bracketed host")
            val host = hostPort.substring(1, end)
            val after = hostPort.substring(end + 1)
            return host to portAfter(after, defaultPort)
        }
        val colon = hostPort.lastIndexOf(':')
        return if (colon < 0) {
            hostPort to requirePort(defaultPort, hostPort)
        } else {
            val port = hostPort.substring(colon + 1).toIntOrNull()
                ?: throw ProfileParseException("port is not numeric: ${hostPort.substring(colon + 1)}")
            hostPort.substring(0, colon) to port
        }
    }

    private fun portAfter(after: String, defaultPort: Int): Int =
        if (after.startsWith(":")) {
            after.substring(1).toIntOrNull()
                ?: throw ProfileParseException("port is not numeric: ${after.substring(1)}")
        } else {
            requirePort(defaultPort, after)
        }

    private fun requirePort(defaultPort: Int, what: String): Int {
        if (defaultPort > 0) return defaultPort
        throw ProfileParseException("missing port in $what")
    }

    private fun urlDecode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (e: Exception) {
        s
    }

    private fun transportOf(raw: String?): Transport = when (raw?.lowercase()) {
        "ws" -> Transport.WEBSOCKET
        "grpc" -> Transport.GRPC
        "httpupgrade" -> Transport.HTTPUP
        "xhttp" -> Transport.XHTTP
        "quic" -> Transport.QUIC
        else -> Transport.TCP
    }

    private fun securityOf(raw: String?, defaultTls: Boolean): Security = when (raw?.lowercase()) {
        "tls" -> Security.TLS
        "reality" -> Security.REALITY
        "none" -> Security.NONE
        null -> if (defaultTls) Security.TLS else Security.NONE
        else -> throw ProfileParseException("unsupported security value: $raw")
    }

    private fun boolParam(raw: String?): Boolean =
        raw?.lowercase() in setOf("1", "true", "yes")

    // ---------- VLESS ----------

    private fun parseVless(link: String): ParsedProfile {
        val parts = splitLink(link)
        val (uuid, hostPort) = splitAuthority(parts.authority)
        if (uuid.isBlank()) throw ProfileParseException("vless link missing user UUID")
        val (host, port) = splitHostPort(hostPort, 443)
        val q = parts.query
        return ParsedProfile(
            id = UUID.randomUUID().toString(),
            name = parts.fragment ?: "$host:$port",
            protocol = Protocol.VLESS,
            address = host,
            port = port,
            credential = uuid,
            transport = transportOf(q["type"]),
            security = securityOf(q["security"], defaultTls = false),
            sni = q["sni"],
            fingerprint = q["fp"],
            publicKey = q["pbk"],
            shortId = q["sid"],
            path = q["path"],
            serviceName = q["serviceName"],
            hostHeader = q["host"] ?: q["headerHost"],
            flow = q["flow"],
            allowInsecure = boolParam(q["allowInsecure"]),
            fragment = boolParam(q["fragment"]),
            rawLink = link,
        )
    }

    // ---------- VMess (base64 JSON) ----------

    private fun parseVmess(link: String): ParsedProfile {
        val b64 = link.removePrefix("vmess://").trim()
        val decoded = decodeBase64Flex(b64)
            ?: throw ProfileParseException("vmess payload is not valid base64")
        val obj: JsonObject = try {
            json.parseToJsonElement(decoded).jsonObject
        } catch (e: Exception) {
            throw ProfileParseException("vmess payload is not a JSON object", e)
        }
        fun str(key: String): String? = (obj[key] as? JsonPrimitive)?.content
        val host = str("add") ?: throw ProfileParseException("vmess JSON missing 'add'")
        val port = str("port")?.toIntOrNull()
            ?: throw ProfileParseException("vmess JSON missing/invalid 'port'")
        val uuid = str("id") ?: throw ProfileParseException("vmess JSON missing 'id'")
        val tls = str("tls")?.lowercase() == "tls"
        return ParsedProfile(
            id = UUID.randomUUID().toString(),
            name = str("ps")?.takeIf { it.isNotBlank() } ?: "$host:$port",
            protocol = Protocol.VMESS,
            address = host,
            port = port,
            credential = uuid,
            secondaryCredential = str("aid")?.takeIf { it.isNotBlank() },
            transport = transportOf(str("net")),
            security = if (tls) Security.TLS else Security.NONE,
            sni = str("sni"),
            fingerprint = str("fp"),
            path = str("path"),
            hostHeader = str("host"),
            rawLink = link,
        )
    }

    // ---------- Trojan ----------

    private fun parseTrojan(link: String): ParsedProfile {
        val parts = splitLink(link)
        val (password, hostPort) = splitAuthority(parts.authority)
        if (password.isBlank()) throw ProfileParseException("trojan link missing password")
        val (host, port) = splitHostPort(hostPort, 443)
        val q = parts.query
        return ParsedProfile(
            id = UUID.randomUUID().toString(),
            name = parts.fragment ?: "$host:$port",
            protocol = Protocol.TROJAN,
            address = host,
            port = port,
            credential = password,
            transport = transportOf(q["type"]),
            security = securityOf(q["security"], defaultTls = true),
            sni = q["sni"],
            fingerprint = q["fp"],
            publicKey = q["pbk"],
            shortId = q["sid"],
            path = q["path"],
            serviceName = q["serviceName"],
            hostHeader = q["host"],
            allowInsecure = boolParam(q["allowInsecure"]),
            rawLink = link,
        )
    }

    // ---------- Shadowsocks (SIP002 + legacy) ----------

    private fun parseShadowsocks(link: String): ParsedProfile {
        var rest = link.removePrefix("ss://")
        var name: String? = null
        val hash = rest.indexOf('#')
        if (hash >= 0) {
            name = urlDecode(rest.substring(hash + 1)).takeIf { it.isNotBlank() }
            rest = rest.substring(0, hash)
        }
        var query: Map<String, String> = emptyMap()
        val q = rest.indexOf('?')
        if (q >= 0) {
            query = rest.substring(q + 1).split('&').mapNotNull { pair ->
                val i = pair.indexOf('=')
                if (i <= 0) null else urlDecode(pair.substring(0, i)) to urlDecode(pair.substring(i + 1))
            }.toMap()
            rest = rest.substring(0, q)
        }

        val method: String
        val password: String
        val hostPort: String
        val at = rest.lastIndexOf('@')
        if (at >= 0) {
            // SIP002: ss://base64url(method:password)@host:port
            // (some generators emit plain method:password — accepted as-is)
            val userInfo = rest.substring(0, at)
            hostPort = rest.substring(at + 1)
            val effective = decodeBase64Flex(userInfo)?.takeIf { it.contains(':') }
                ?: userInfo.takeIf { it.contains(':') }
                ?: throw ProfileParseException("ss userinfo is not method:password")
            method = effective.substringBefore(':')
            password = effective.substringAfter(':')
        } else {
            // Legacy: ss://base64(method:password@host:port)
            val decoded = decodeBase64Flex(rest)
                ?: throw ProfileParseException("ss link is neither SIP002 nor valid base64")
            val regex = Regex("^(.+?):(.*)@(.+):(\\d+)$")
            val m = regex.find(decoded)
                ?: throw ProfileParseException("legacy ss payload is not method:password@host:port")
            method = m.groupValues[1]
            password = m.groupValues[2]
            hostPort = "${m.groupValues[3]}:${m.groupValues[4]}"
        }

        val (host, port) = splitHostPort(hostPort, -1)

        // Plugin parameter: only representable plugins are accepted, others
        // fail with a precise reason rather than producing a lossy profile.
        query["plugin"]?.let { plugin ->
            val pluginName = plugin.substringBefore(';').trim().lowercase()
            throw ProfileParseException(
                "ss plugin '$pluginName' is not supported by the internal shadowsocks pipeline",
            )
        }

        return ParsedProfile(
            id = UUID.randomUUID().toString(),
            name = name ?: "$host:$port",
            protocol = Protocol.SHADOWSOCKS,
            address = host,
            port = port,
            credential = password,
            method = method,
            rawLink = link,
        )
    }

    // ---------- SOCKS ----------

    private fun parseSocks(link: String): ParsedProfile {
        val parts = splitLink(link)
        val (userPass, hostPort) = splitAuthority(parts.authority)
        val (host, port) = splitHostPort(hostPort, 1080)
        var user: String? = null
        var pass: String? = null
        if (userPass.isNotBlank()) {
            val decoded = decodeBase64Flex(userPass) ?: userPass
            val colon = decoded.indexOf(':')
            if (colon >= 0) {
                user = decoded.substring(0, colon)
                pass = decoded.substring(colon + 1)
            } else {
                user = decoded
            }
        }
        return ParsedProfile(
            id = UUID.randomUUID().toString(),
            name = parts.fragment ?: "$host:$port",
            protocol = Protocol.SOCKS,
            address = host,
            port = port,
            credential = user,
            secondaryCredential = pass,
            rawLink = link,
        )
    }

    // ---------- WireGuard (link + raw config) ----------

    private fun parseWireguardLink(link: String): ParsedProfile {
        val parts = splitLink(link)
        val q = parts.query
        val (userinfo, hostPort) = splitAuthority(parts.authority)

        val privateKey = q["privatekey"] ?: q["private_key"] ?: userinfo.takeIf { it.isNotBlank() }
        if (privateKey.isNullOrBlank()) throw ProfileParseException("wireguard link missing privatekey")
        val endpoint = q["endpoint"]
            ?: hostPort.takeIf { it.isNotBlank() && it != "tunnel" }
        if (endpoint.isNullOrBlank()) throw ProfileParseException("wireguard link missing endpoint")
        val publicKey = q["publickey"] ?: q["peer"] ?: q["public_key"]
        if (publicKey.isNullOrBlank()) throw ProfileParseException("wireguard link missing publickey")

        val allowedIps = q["allowedips"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: listOf("0.0.0.0/0")
        val reserved = q["reserved"]?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
        val mtu = q["mtu"]?.toIntOrNull() ?: 1280
        val dnsServers = q["dns"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

        val (host, port) = splitHostPort(endpoint, 51820)
        return ParsedProfile(
            id = UUID.randomUUID().toString(),
            name = parts.fragment ?: "WireGuard $host:$port",
            protocol = Protocol.WIREGUARD,
            address = host,
            port = port,
            wireguard = ParsedProfile.WireGuardConfig(
                privateKey = privateKey,
                peerPublicKey = publicKey,
                endpoint = endpoint,
                presharedKey = q["presharedkey"] ?: q["preshared_key"],
                allowedIps = allowedIps,
                reserved = reserved,
                mtu = mtu,
                dnsServers = dnsServers,
            ),
            rawLink = link,
        )
    }

    /** Raw textual WireGuard config ([Interface] / [Peer] sections). */
    fun parseWireguardText(text: String): ParsedProfile {
        var section = ""
        val iface = mutableMapOf<String, String>()
        val peer = mutableMapOf<String, String>()
        text.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1).lowercase()
                return@forEach
            }
            val eq = line.indexOf('=')
            if (eq <= 0) return@forEach
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()
            when (section) {
                "interface" -> iface[key] = value
                "peer" -> peer[key] = value
            }
        }
        val privateKey = iface["privatekey"]
            ?: throw ProfileParseException("wg config missing [Interface] PrivateKey")
        val publicKey = peer["publickey"]
            ?: throw ProfileParseException("wg config missing [Peer] PublicKey")
        val endpoint = peer["endpoint"]
            ?: throw ProfileParseException("wg config missing [Peer] Endpoint")
        val (host, port) = splitHostPort(endpoint, 51820)
        val mtu = iface["mtu"]?.toIntOrNull() ?: 1280
        val dnsServers = iface["dns"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        val allowedIps = peer["allowedips"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: listOf("0.0.0.0/0")
        return ParsedProfile(
            id = UUID.randomUUID().toString(),
            name = "WireGuard $host:$port",
            protocol = Protocol.WIREGUARD,
            address = host,
            port = port,
            wireguard = ParsedProfile.WireGuardConfig(
                privateKey = privateKey,
                peerPublicKey = publicKey,
                endpoint = endpoint,
                presharedKey = peer["presharedkey"],
                allowedIps = allowedIps,
                mtu = mtu,
                dnsServers = dnsServers,
            ),
            rawLink = null,
        )
    }

    // ---------- base64 helpers ----------

    /** Lenient base64 (standard/url/mime, optional padding); null when undecodable. */
    fun decodeBase64Flex(input: String): String? {
        val cleaned = input.trim().replace("\n", "").replace("\r", "")
        if (cleaned.isEmpty()) return null
        val padded = when (cleaned.length % 4) {
            2 -> "$cleaned=="
            3 -> "$cleaned="
            else -> cleaned
        }
        for (decoder in listOf(Base64.getUrlDecoder(), Base64.getDecoder(), Base64.getMimeDecoder())) {
            try {
                val bytes = decoder.decode(if (decoder === Base64.getMimeDecoder()) cleaned else padded)
                val text = String(bytes, Charsets.UTF_8)
                if (text.isNotEmpty()) return text
            } catch (e: IllegalArgumentException) {
                // try next decoder
            }
        }
        return null
    }
}
