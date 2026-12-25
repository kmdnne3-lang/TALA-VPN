// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.core.model

import kotlinx.serialization.Serializable

/**
 * Engine-agnostic parsed profile shared by the profile parser, the
 * subscription importer and the Xray outbound builder.
 * Mirrors the format set permitted in the development brief:
 * VLESS, VMess, Trojan, Shadowsocks, SOCKS, WireGuard.
 */
@Serializable
enum class Protocol { VLESS, VMESS, TROJAN, SHADOWSOCKS, SOCKS, WIREGUARD, HTTP, UNKNOWN }

@Serializable
enum class Transport(val wire: String) {
    TCP("tcp"), WEBSOCKET("ws"), GRPC("grpc"), HTTPUP("httpupgrade"), XHTTP("xhttp"), QUIC("quic");
}

@Serializable
enum class Security(val wire: String) {
    NONE("none"), TLS("tls"), REALITY("reality");
}

@Serializable
data class ParsedProfile(
    val id: String,
    val name: String,
    val protocol: Protocol,
    val address: String,
    val port: Int,
    /** UUID (VLESS/VMess), password (Trojan), or user (SOCKS). */
    val credential: String? = null,
    /** VMess alterId (legacy) or SOCKS password. */
    val secondaryCredential: String? = null,
    /** Shadowsocks cipher, e.g. aes-256-gcm / chacha20-poly1305. */
    val method: String? = null,
    val transport: Transport = Transport.TCP,
    val security: Security = Security.NONE,
    val sni: String? = null,
    val fingerprint: String? = null,
    val publicKey: String? = null,   // REALITY / WireGuard public key
    val shortId: String? = null,     // REALITY
    val path: String? = null,        // ws/grpc path
    val serviceName: String? = null, // grpc
    val hostHeader: String? = null,
    val flow: String? = null,        // e.g. xtls-rprx-vision
    val allowInsecure: Boolean = false,
    val fragment: Boolean = false,
    /** Raw share link, kept for re-import only. Never written to logs. */
    val rawLink: String? = null,
    /** WireGuard only */
    val wireguard: WireGuardConfig? = null,
) {
    @Serializable
    data class WireGuardConfig(
        val privateKey: String,
        val peerPublicKey: String,
        val endpoint: String,
        val presharedKey: String? = null,
        val allowedIps: List<String> = listOf("0.0.0.0/0"),
        val reserved: List<Int> = emptyList(), // WARP-style 3-byte reserved
        val mtu: Int = 1280,
        val dnsServers: List<String> = emptyList(),
    )

    /** Redacted one-line summary safe for diagnostics (no credentials). */
    fun summaryForLog(): String =
        "$protocol $address:$port tls=${security.wire} transport=${transport.wire}"
}
