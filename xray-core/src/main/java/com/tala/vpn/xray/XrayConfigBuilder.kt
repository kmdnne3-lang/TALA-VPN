// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.xray

import com.tala.vpn.core.model.ParsedProfile
import com.tala.vpn.core.model.Protocol
import com.tala.vpn.core.model.Security
import com.tala.vpn.core.model.Transport
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Builds the complete official-Xray JSON config for one TALA hop.
 *
 * Shape (official XTLS Xray-core, running as libxray.so via
 * `run -c config`):
 *
 * ```
 *   inbound   "socks-in"     SOCKS5 127.0.0.1:<servingPort>, udp on, sniffing OFF
 *   outbound  "proxy"        the parsed profile's outbound
 *   outbound  "chain-up"     SOCKS 127.0.0.1:<entrySocksPort>  (chain only:
 *                            proxy carries streamSettings.sockopt.dialerProxy
 *                            -> "chain-up", the proven WayOut chain shape)
 *   outbound  "fragment"     TLS fragmentation hop (profile.fragment only;
 *                            proxy dials it through sockopt.dialerProxy)
 *   outbound  "direct"       freedom, used by Xray's internal DNS only
 * ```
 *
 * Verified conventions (mirrored from the upstream analysis):
 *  * sniffing stays OFF — routing here is by tag, never by sniffed domain;
 *  * MUX is explicitly OFF ({"enabled": false, "concurrency": -1});
 *  * policy: level 8, handshake 30 s, connIdle 1800 s — chain-shaped budgets;
 *  * DNS is TCP when the config is chained (tcp://1.1.1.1:53, tcp://8.8.8.8:53)
 *    so lookups ride the entry hop; direct configs also ask the system
 *    resolver ("localhost") last.
 *
 * Pure and side-effect free: everything is derived from [ParsedProfile]
 * and the arguments. Credentials end up in the config JSON only — the
 * caller must never log the built config (XrayProcess deletes the file
 * on stop and redacts its log lines).
 */
object XrayConfigBuilder {

    const val PROXY_TAG = "proxy"
    const val CHAIN_TAG = "chain-up"
    const val FRAGMENT_TAG = "fragment"
    const val INBOUND_TAG = "socks-in"
    const val DNS_TAG = "dns-internal"
    const val DIRECT_TAG = "direct"

    /** Chain-shaped policy budgets (seconds). */
    const val HANDSHAKE_SECONDS = 30
    const val CONN_IDLE_SECONDS = 1800

    /** Fingerprint default when the profile carries none. */
    const val DEFAULT_TLS_FINGERPRINT = "chrome"

    /**
     * Xray's WireGuard outbound requires a local interface address the
     * parsed share-link format does not carry; this is the documented
     * default used for WARP-style peers (a link-local tunnel address,
     * not a fabricated server value).
     */
    const val WIREGUARD_LOCAL_ADDRESS = "172.16.0.1"

    fun buildConfigJson(
        servingPort: Int,
        profile: ParsedProfile,
        entrySocksPort: Int? = null,
        logLevel: String = "warning",
    ): String = buildConfig(servingPort, profile, entrySocksPort, logLevel).toString()

    fun buildConfig(
        servingPort: Int,
        profile: ParsedProfile,
        entrySocksPort: Int? = null,
        logLevel: String = "warning",
    ): JsonObject {
        val chained = entrySocksPort != null
        val proxy = buildOutbound(profile, chainUpTag = if (chained) CHAIN_TAG else null)
        return buildJsonObject {
            put("log", buildJsonObject {
                put("loglevel", logLevel)
                put("access", "none")
            })
            put("dns", buildJsonObject {
                put("tag", DNS_TAG)
                put("queryStrategy", "UseIP")
                put("servers", buildJsonArray {
                    if (chained) {
                        // TCP DNS rides the chain hop; plain UDP would not.
                        add(JsonPrimitive("tcp://1.1.1.1:53"))
                        add(JsonPrimitive("tcp://8.8.8.8:53"))
                    } else {
                        add(JsonPrimitive("1.1.1.1"))
                        add(JsonPrimitive("8.8.8.8"))
                        add(JsonPrimitive("localhost"))
                    }
                })
            })
            put("inbounds", buildJsonArray {
                add(buildJsonObject {
                    put("tag", INBOUND_TAG)
                    put("listen", "127.0.0.1")
                    put("port", servingPort)
                    put("protocol", "socks")
                    put("settings", buildJsonObject {
                        put("auth", "noauth")
                        put("udp", true)
                        put("ip", "127.0.0.1")
                        put("userLevel", 8)
                    })
                    // Sniffing OFF: nothing routes by sniffed domain, and
                    // swapping addresses on chained handshakes breaks links.
                    put("sniffing", buildJsonObject {
                        put("enabled", false)
                    })
                })
            })
            put("outbounds", buildJsonArray {
                add(proxy)
                if (chained) {
                    add(buildJsonObject {
                        put("tag", CHAIN_TAG)
                        put("protocol", "socks")
                        put("settings", buildJsonObject {
                            put("servers", buildJsonArray {
                                add(buildJsonObject {
                                    put("address", "127.0.0.1")
                                    put("port", entrySocksPort!!)
                                })
                            })
                        })
                    })
                }
                if (profile.fragment) {
                    add(buildJsonObject {
                        put("tag", FRAGMENT_TAG)
                        put("protocol", "fragment")
                        put("settings", buildJsonObject {
                            put("fragment", buildJsonObject {
                                put("packets", "tlshello")
                                put("length", "100-200")
                                put("interval", "10-20")
                            })
                        })
                    })
                }
                add(buildJsonObject {
                    put("tag", DIRECT_TAG)
                    put("protocol", "freedom")
                    put("settings", buildJsonObject {
                        put("domainStrategy", "UseIP")
                    })
                })
            })
            put("policy", buildJsonObject {
                put("levels", buildJsonObject {
                    put("8", buildJsonObject {
                        put("handshake", HANDSHAKE_SECONDS)
                        put("connIdle", CONN_IDLE_SECONDS)
                    })
                })
            })
            put("routing", buildJsonObject {
                put("domainStrategy", "AsIs")
                put("rules", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "field")
                        put("inboundTag", buildJsonArray { add(JsonPrimitive(DNS_TAG)) })
                        put("outboundTag", if (chained) CHAIN_TAG else DIRECT_TAG)
                    })
                    add(buildJsonObject {
                        put("type", "field")
                        put("inboundTag", buildJsonArray { add(JsonPrimitive(INBOUND_TAG)) })
                        put("outboundTag", PROXY_TAG)
                    })
                })
            })
        }
    }

    /**
     * The profile's outbound, tagged [PROXY_TAG]. When [chainUpTag] is
     * given, the outbound dials its server through that local tag via
     * `streamSettings.sockopt.dialerProxy` (the proven chain shape).
     * Fragment dials through the "fragment" hop the same way.
     */
    fun buildOutbound(
        profile: ParsedProfile,
        chainUpTag: String? = null,
        withFragment: Boolean = profile.fragment,
    ): JsonObject {
        val base = when (profile.protocol) {
            Protocol.VLESS -> vlessOutbound(profile)
            Protocol.VMESS -> vmessOutbound(profile)
            Protocol.TROJAN -> trojanOutbound(profile)
            Protocol.SHADOWSOCKS -> shadowsocksOutbound(profile)
            Protocol.SOCKS -> socksOutbound(profile)
            Protocol.WIREGUARD -> wireguardOutbound(profile)
            Protocol.HTTP -> httpOutbound(profile)
            Protocol.UNKNOWN -> throw IllegalArgumentException(
                "profile ${profile.id} has no known protocol; refusing to build a config",
            )
        }
        return withStreamSettings(base, profile, chainUpTag, withFragment)
    }

    // ------------------------------------------------------------- outbounds

    private fun vlessOutbound(p: ParsedProfile): JsonObject = buildJsonObject {
        put("tag", PROXY_TAG)
        put("protocol", "vless")
        put("settings", buildJsonObject {
            put("vnext", buildJsonArray {
                add(buildJsonObject {
                    put("address", p.address)
                    put("port", p.port)
                    put("users", buildJsonArray {
                        add(buildJsonObject {
                            put("id", p.credential ?: throw IllegalArgumentException(
                                "VLESS profile ${p.id} has no credential (UUID)",
                            ))
                            put("encryption", "none")
                            p.flow?.takeIf { it.isNotBlank() }?.let { put("flow", it) }
                            put("level", 8)
                        })
                    })
                })
            })
        })
    }

    private fun vmessOutbound(p: ParsedProfile): JsonObject = buildJsonObject {
        put("tag", PROXY_TAG)
        put("protocol", "vmess")
        put("settings", buildJsonObject {
            put("vnext", buildJsonArray {
                add(buildJsonObject {
                    put("address", p.address)
                    put("port", p.port)
                    put("users", buildJsonArray {
                        add(buildJsonObject {
                            put("id", p.credential ?: throw IllegalArgumentException(
                                "VMess profile ${p.id} has no credential (UUID)",
                            ))
                            put("alterId", p.secondaryCredential?.toIntOrNull() ?: 0)
                            put("security", "auto")
                            put("level", 8)
                        })
                    })
                })
            })
        })
    }

    private fun trojanOutbound(p: ParsedProfile): JsonObject = buildJsonObject {
        put("tag", PROXY_TAG)
        put("protocol", "trojan")
        put("settings", buildJsonObject {
            put("servers", buildJsonArray {
                add(buildJsonObject {
                    put("address", p.address)
                    put("port", p.port)
                    put("password", p.credential ?: throw IllegalArgumentException(
                        "Trojan profile ${p.id} has no password",
                    ))
                    put("level", 8)
                })
            })
        })
    }

    private fun shadowsocksOutbound(p: ParsedProfile): JsonObject = buildJsonObject {
        put("tag", PROXY_TAG)
        put("protocol", "shadowsocks")
        put("settings", buildJsonObject {
            put("servers", buildJsonArray {
                add(buildJsonObject {
                    put("address", p.address)
                    put("port", p.port)
                    put("method", p.method ?: "aes-256-gcm")
                    put("password", p.credential ?: throw IllegalArgumentException(
                        "Shadowsocks profile ${p.id} has no password",
                    ))
                    put("ota", false)
                    put("level", 8)
                })
            })
        })
    }

    private fun socksOutbound(p: ParsedProfile): JsonObject = buildJsonObject {
        put("tag", PROXY_TAG)
        put("protocol", "socks")
        put("settings", buildJsonObject {
            put("servers", buildJsonArray {
                add(buildJsonObject {
                    put("address", p.address)
                    put("port", p.port)
                    if (p.credential != null) {
                        put("users", buildJsonArray {
                            add(buildJsonObject {
                                put("user", p.credential)
                                p.secondaryCredential?.let { put("pass", it) }
                            })
                        })
                    }
                })
            })
        })
    }

    private fun httpOutbound(p: ParsedProfile): JsonObject = buildJsonObject {
        put("tag", PROXY_TAG)
        put("protocol", "http")
        put("settings", buildJsonObject {
            put("servers", buildJsonArray {
                add(buildJsonObject {
                    put("address", p.address)
                    put("port", p.port)
                    if (p.credential != null) {
                        put("users", buildJsonArray {
                            add(buildJsonObject {
                                put("user", p.credential)
                                p.secondaryCredential?.let { put("pass", it) }
                            })
                        })
                    }
                })
            })
        })
    }

    private fun wireguardOutbound(p: ParsedProfile): JsonObject {
        val wg = p.wireguard ?: throw IllegalArgumentException(
            "WireGuard profile ${p.id} carries no WireGuardConfig",
        )
        val endpointHost = wg.endpoint.substringBeforeLast(':')
            .takeIf { it.isNotBlank() && it != wg.endpoint } ?: p.address
        val endpointPort = wg.endpoint.substringAfterLast(':').toIntOrNull() ?: p.port
        return buildJsonObject {
            put("tag", PROXY_TAG)
            put("protocol", "wireguard")
            put("settings", buildJsonObject {
                put("secretKey", wg.privateKey)
                put("address", buildJsonArray { add(JsonPrimitive(WIREGUARD_LOCAL_ADDRESS)) })
                put("peers", buildJsonArray {
                    add(buildJsonObject {
                        put("publicKey", wg.peerPublicKey)
                        put("endpoint", "$endpointHost:$endpointPort")
                        if (wg.allowedIps != listOf("0.0.0.0/0") && wg.allowedIps.isNotEmpty()) {
                            put("allowedIps", buildJsonArray { wg.allowedIps.forEach { add(JsonPrimitive(it)) } })
                        }
                        wg.presharedKey?.let { put("psk", it) }
                        if (wg.reserved.isNotEmpty()) {
                            put("reserved", buildJsonArray { wg.reserved.forEach { add(JsonPrimitive(it)) } })
                        }
                    })
                })
                put("mtu", wg.mtu)
                if (wg.reserved.isNotEmpty()) {
                    put("reserved", buildJsonArray { wg.reserved.forEach { add(JsonPrimitive(it)) } })
                }
                put("domainStrategy", "ForceIP")
            })
        }
    }

    // -------------------------------------------------------- streamSettings

    private fun withStreamSettings(
        base: JsonObject,
        p: ParsedProfile,
        chainUpTag: String?,
        withFragment: Boolean,
    ): JsonObject {
        val muxOff = buildJsonObject {
            put("enabled", false)
            put("concurrency", -1)
        }
        val sockopt = buildJsonObject {
            val dialTarget = if (withFragment) FRAGMENT_TAG else chainUpTag
            dialTarget?.let { put("dialerProxy", it) }
            if (dialTarget == null && p.protocol != Protocol.WIREGUARD) {
                // Direct dial: resolve at dial time, IPv4 first, IPv6 when needed.
                put("domainStrategy", "UseIPv4v6")
            }
        }
        val hasSockoptContent = sockopt.isNotEmpty()

        if (p.protocol == Protocol.WIREGUARD) {
            // WireGuard has no transport/TLS layer of its own in Xray;
            // only the dial sockopt applies (kept, when present).
            if (!hasSockoptContent) return JsonObject(base + mapOf("mux" to muxOff))
            val stream = buildJsonObject { put("sockopt", sockopt) }
            return JsonObject(base + mapOf("streamSettings" to stream, "mux" to muxOff))
        }

        val stream = buildJsonObject {
            put("network", p.transport.wire)
            put("security", p.security.wire)
            when (p.transport) {
                Transport.WEBSOCKET -> put("wsSettings", buildJsonObject {
                    put("path", p.path ?: "/")
                    p.hostHeader?.let { put("headers", buildJsonObject { put("Host", it) }) }
                })
                Transport.GRPC -> put("grpcSettings", buildJsonObject {
                    put("serviceName", p.serviceName ?: "")
                    put("multiMode", false)
                })
                Transport.HTTPUP -> put("httpupgradeSettings", buildJsonObject {
                    put("path", p.path ?: "/")
                    put("host", p.hostHeader ?: p.address)
                })
                Transport.XHTTP -> put("xhttpSettings", buildJsonObject {
                    put("path", p.path ?: "/")
                    p.hostHeader?.let { put("host", it) }
                    put("mode", "auto")
                })
                else -> Unit // tcp/quic need no extra settings block here
            }
            when (p.security) {
                Security.TLS -> put("tlsSettings", buildJsonObject {
                    put("serverName", p.sni ?: p.address)
                    put("fingerprint", p.fingerprint ?: DEFAULT_TLS_FINGERPRINT)
                    put("allowInsecure", p.allowInsecure)
                })
                Security.REALITY -> put("realitySettings", buildJsonObject {
                    put("serverName", p.sni ?: p.address)
                    put("fingerprint", p.fingerprint ?: DEFAULT_TLS_FINGERPRINT)
                    put("publicKey", p.publicKey ?: throw IllegalArgumentException(
                        "REALITY profile ${p.id} has no publicKey (pbk)",
                    ))
                    put("shortId", p.shortId ?: "")
                    put("spiderX", "/")
                })
                else -> Unit
            }
            if (hasSockoptContent) put("sockopt", sockopt)
        }
        return JsonObject(base + mapOf("streamSettings" to stream, "mux" to muxOff))
    }
}
