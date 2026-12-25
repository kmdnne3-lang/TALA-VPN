// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.profile

import com.tala.vpn.core.model.Protocol
import com.tala.vpn.core.model.Security
import com.tala.vpn.core.model.Transport
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileParserTest {

    // ---------- VLESS ----------

    @Test
    fun `vless with reality and ws parses all query params`() {
        val link = "vless://11111111-2222-3333-4444-555555555555@example.com:443" +
            "?type=ws&security=reality&sni=example.com&fp=chrome&pbk=SbVKOEMjK0sIlbwg4akyBg5mY3r8FEUwpB8WFOHj-iU" +
            "&sid=6ba85179&path=%2Fwspath&host=example.com&flow=xtls-rprx-vision&allowInsecure=1#My%20Node"
        val p = ProfileParser.parse(link)

        assertEquals(Protocol.VLESS, p.protocol)
        assertEquals("example.com", p.address)
        assertEquals(443, p.port)
        assertEquals("11111111-2222-3333-4444-555555555555", p.credential)
        assertEquals(Transport.WEBSOCKET, p.transport)
        assertEquals(Security.REALITY, p.security)
        assertEquals("example.com", p.sni)
        assertEquals("chrome", p.fingerprint)
        assertEquals("SbVKOEMjK0sIlbwg4akyBg5mY3r8FEUwpB8WFOHj-iU", p.publicKey)
        assertEquals("6ba85179", p.shortId)
        assertEquals("/wspath", p.path)
        assertEquals("example.com", p.hostHeader)
        assertEquals("xtls-rprx-vision", p.flow)
        assertTrue(p.allowInsecure)
        assertEquals("My Node", p.name)
    }

    @Test
    fun `vless grpc with serviceName and no security defaults to none`() {
        val p = ProfileParser.parse("vless://uuid@example.com:8443?type=grpc&serviceName=grpc-svc#n")
        assertEquals(Transport.GRPC, p.transport)
        assertEquals("grpc-svc", p.serviceName)
        assertEquals(Security.NONE, p.security)
        assertEquals(8443, p.port)
    }

    @Test
    fun `vless missing uuid fails with clear message`() {
        val e = assertThrows(ProfileParseException::class.java) {
            ProfileParser.parse("vless://@example.com:443")
        }
        assertTrue(e.message!!.contains("UUID"))
    }

    // ---------- VMess ----------

    @Test
    fun `vmess base64 json parses`() {
        val payload = """
            {"v":"2","ps":"Test VMess","add":"vm.example.com","port":"2053","id":"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
             "aid":"0","net":"ws","type":"none","host":"cdn.example.com","path":"/vpath","tls":"tls","sni":"sni.example.com","fp":"firefox"}
        """.trimIndent().replace("\n", "")
        val link = "vmess://" + Base64.getEncoder().encodeToString(payload.toByteArray())
        val p = ProfileParser.parse(link)

        assertEquals(Protocol.VMESS, p.protocol)
        assertEquals("vm.example.com", p.address)
        assertEquals(2053, p.port)
        assertEquals("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee", p.credential)
        assertEquals("0", p.secondaryCredential)
        assertEquals(Transport.WEBSOCKET, p.transport)
        assertEquals(Security.TLS, p.security)
        assertEquals("sni.example.com", p.sni)
        assertEquals("firefox", p.fingerprint)
        assertEquals("/vpath", p.path)
        assertEquals("cdn.example.com", p.hostHeader)
        assertEquals("Test VMess", p.name)
    }

    @Test
    fun `vmess invalid base64 throws`() {
        assertThrows(ProfileParseException::class.java) {
            ProfileParser.parse("vmess://!!!not base64!!!")
        }
    }

    // ---------- Trojan ----------

    @Test
    fun `trojan defaults to tls and parses params`() {
        val p = ProfileParser.parse("trojan://s3cret@t.example.com:443?sni=t.example.com&type=tcp#T1")
        assertEquals(Protocol.TROJAN, p.protocol)
        assertEquals("s3cret", p.credential)
        assertEquals(Security.TLS, p.security)
        assertEquals("t.example.com", p.sni)
        assertEquals("T1", p.name)
    }

    @Test
    fun `trojan missing password throws`() {
        assertThrows(ProfileParseException::class.java) {
            ProfileParser.parse("trojan://@t.example.com:443")
        }
    }

    // ---------- Shadowsocks ----------

    @Test
    fun `ss SIP002 with base64url userinfo parses`() {
        val userInfo = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("aes-256-gcm:thepassword".toByteArray())
        val p = ProfileParser.parse("ss://$userInfo@ss.example.com:8388#SS%20Node")
        assertEquals(Protocol.SHADOWSOCKS, p.protocol)
        assertEquals("aes-256-gcm", p.method)
        assertEquals("thepassword", p.credential)
        assertEquals("ss.example.com", p.address)
        assertEquals(8388, p.port)
        assertEquals("SS Node", p.name)
    }

    @Test
    fun `ss legacy base64 method-pass-host-port parses`() {
        val payload = "chacha20-ietf-poly1305:legacyPass@10.0.0.5:443"
        val link = "ss://" + Base64.getEncoder().encodeToString(payload.toByteArray())
        val p = ProfileParser.parse(link)
        assertEquals(Protocol.SHADOWSOCKS, p.protocol)
        assertEquals("chacha20-ietf-poly1305", p.method)
        assertEquals("legacyPass", p.credential)
        assertEquals("10.0.0.5", p.address)
        assertEquals(443, p.port)
    }

    @Test
    fun `ss with unsupported plugin fails with precise reason`() {
        val userInfo = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("aes-256-gcm:pw".toByteArray())
        val e = assertThrows(ProfileParseException::class.java) {
            ProfileParser.parse("ss://$userInfo@ss.example.com:8388?plugin=obfs-local%3Bobfs%3Dhttp%3Bobfs-host%3Dcdn.example.com#x")
        }
        assertTrue(e.message!!.contains("obfs-local"))
    }

    // ---------- SOCKS ----------

    @Test
    fun `socks with base64 user-pass parses`() {
        val userPass = Base64.getEncoder().encodeToString("alice:pw123".toByteArray())
        val p = ProfileParser.parse("socks://$userPass@proxy.example.com:1080#proxy")
        assertEquals(Protocol.SOCKS, p.protocol)
        assertEquals("alice", p.credential)
        assertEquals("pw123", p.secondaryCredential)
        assertEquals(1080, p.port)
    }

    @Test
    fun `socks without credentials defaults port 1080`() {
        val p = ProfileParser.parse("socks://127.0.0.1:1080#local")
        assertEquals(Protocol.SOCKS, p.protocol)
        assertNull(p.credential)
        assertEquals("127.0.0.1", p.address)
        assertEquals(1080, p.port)
    }

    // ---------- WireGuard ----------

    @Test
    fun `wireguard link parses all params`() {
        val link = "wireguard://cHJpdmF0ZWtleXZhbHVlMTIzNDU2Nzg5MDphYmNkZWZnaGlqa2xtbm9wcXJzdHV2d3h5eg==" +
            "@vpn.example.com:51820?publickey=cHViMWJhc2U2NDMlM0QlM0Q&presharedkey=cHNrMTIz&allowedips=0.0.0.0%2F0" +
            "&reserved=1%2C2%2C3&mtu=1420&dns=1.1.1.1%2C8.8.8.8#wg-node"
        val p = ProfileParser.parse(link)
        assertEquals(Protocol.WIREGUARD, p.protocol)
        assertEquals("vpn.example.com", p.address)
        assertEquals(51820, p.port)
        val wg = p.wireguard!!
        // With no privatekey= query param, the authority userinfo is used as the key.
        assertTrue(wg.privateKey.startsWith("cHJpdmF0ZWtle"))
        assertEquals("cHViMWJhc2U2NDMlM0QlM0Q", wg.peerPublicKey)
        assertEquals("cHNrMTIz", wg.presharedKey)
        assertEquals(listOf("0.0.0.0/0"), wg.allowedIps)
        assertEquals(listOf(1, 2, 3), wg.reserved)
        assertEquals(1420, wg.mtu)
        assertEquals(listOf("1.1.1.1", "8.8.8.8"), wg.dnsServers)
    }

    @Test
    fun `raw wireguard config parses Interface and Peer sections`() {
        val cfg = """
            [Interface]
            PrivateKey = WGPRIVATEKEYBASE64CONTENT123=
            Address = 10.66.66.2/32
            DNS = 1.1.1.1, 8.8.8.8
            MTU = 1280

            [Peer]
            PublicKey = WGPEERPUBLICKEYCONTENT456=
            PresharedKey = WGPSK789=
            Endpoint = peer.example.com:51820
            AllowedIPs = 0.0.0.0/0, ::/0
        """.trimIndent()
        val p = ProfileParser.parse(cfg)
        assertEquals(Protocol.WIREGUARD, p.protocol)
        assertEquals("peer.example.com", p.address)
        assertEquals(51820, p.port)
        val wg = p.wireguard!!
        assertEquals("WGPRIVATEKEYBASE64CONTENT123=", wg.privateKey)
        assertEquals("WGPEERPUBLICKEYCONTENT456=", wg.peerPublicKey)
        assertEquals("WGPSK789=", wg.presharedKey)
        assertEquals(listOf("0.0.0.0/0", "::/0"), wg.allowedIps)
        assertEquals(1280, wg.mtu)
        assertEquals(listOf("1.1.1.1", "8.8.8.8"), wg.dnsServers)
    }

    @Test
    fun `wireguard text without private key throws`() {
        val e = assertThrows(ProfileParseException::class.java) {
            ProfileParser.parse("[Interface]\nAddress = 10.0.0.2/32\n")
        }
        assertTrue(e.message!!.contains("PrivateKey"))
    }

    // ---------- invalid input ----------

    @Test
    fun `unknown scheme throws with the offending scheme`() {
        assertThrows(ProfileParseException::class.java) {
            ProfileParser.parse("https://example.com/x")
        }
    }

    @Test
    fun `parseMany skips invalid lines and keeps valid ones`() {
        val body = """
            garbage line
            trojan://pw@a.example.com:443#one
            vless://u@b.example.com:80?security=tls#two
            another garbage
        """.trimIndent()
        val parsed = ProfileParser.parseMany(body)
        assertEquals(2, parsed.size)
        assertEquals(Protocol.TROJAN, parsed[0].protocol)
        assertEquals(Protocol.VLESS, parsed[1].protocol)
    }

    @Test
    fun `bracketed ipv6 hosts parse`() {
        val p = ProfileParser.parse("vless://u@[2001:db8::1]:443?security=tls#v6")
        assertEquals("2001:db8::1", p.address)
        assertEquals(443, p.port)
    }
}
