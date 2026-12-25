// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.wayout

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The default [RxProver]: a REAL data-plane measurement through the
 * entry's SOCKS5 listener. It performs a genuine SOCKS5 CONNECT to the
 * well-known connectivity host `cp.cloudflare.com:80` (the host used
 * for connectivity checks throughout the upstream projects) and sends
 * a real HTTP HEAD request; one response byte proves the tunnel
 * carries RX. No value is fabricated — the probe either really read
 * bytes or it did not.
 *
 * The probe runs on this app's own sockets (outside the TUN), so it
 * exercises exactly the entry pipeline the tunnel will use.
 */
class Socks5HttpRxProver(
    private val probeHost: String = DEFAULT_PROBE_HOST,
    private val probePort: Int = DEFAULT_PROBE_PORT,
) : RxProver {

    override suspend fun proven(entrySocksPort: Int, budgetMs: Long): Boolean {
        if (budgetMs <= 0) return false
        val deadline = System.currentTimeMillis() + budgetMs
        return try {
            Socket().use { socket ->
                val connectTimeout = budgetMs.coerceAtMost(SOCKET_CONNECT_TIMEOUT_MS).toInt()
                socket.connect(
                    InetSocketAddress("127.0.0.1", entrySocksPort),
                    connectTimeout,
                )
                socket.soTimeout = connectTimeout
                val out = socket.getOutputStream()
                val input = socket.getInputStream()

                // SOCKS5 greeting: no auth.
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                if (input.read() != 0x05 || input.read() != 0x00) return false

                // SOCKS5 CONNECT to the probe target (domain, resolved at the exit).
                val hostBytes = probeHost.toByteArray(Charsets.US_ASCII)
                val request = ByteArray(7 + hostBytes.size)
                request[0] = 0x05
                request[1] = 0x01 // CONNECT
                request[2] = 0x00 // reserved
                request[3] = 0x03 // ATYP: domain
                request[4] = hostBytes.size.toByte()
                System.arraycopy(hostBytes, 0, request, 5, hostBytes.size)
                request[request.size - 2] = ((probePort shr 8) and 0xFF).toByte()
                request[request.size - 1] = (probePort and 0xFF).toByte()
                out.write(request)
                out.flush()

                // Reply: VER REP RSV ATYP ... — accept the full bounded reply.
                val ver = input.read()
                val rep = input.read()
                if (ver != 0x05 || rep != 0x00) return false
                drainReply(input)

                // Real HTTP request; the reply header is the RX proof.
                val httpRequest = "HEAD /generate_204 HTTP/1.1\r\n" +
                    "Host: $probeHost\r\n" +
                    "Connection: close\r\n" +
                    "\r\n"
                out.write(httpRequest.toByteArray(Charsets.US_ASCII))
                out.flush()
                input.read() >= 0 // at least one real response byte
            }
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /** Reads the variable-length SOCKS5 reply per ATYP, bounded by the socket timeout. */
    private fun drainReply(input: java.io.InputStream) {
        val atyp = input.read()
        when (atyp) {
            0x01 -> { input.read(); input.read(); input.read(); input.read(); input.read(); input.read() }
            0x03 -> {
                val len = input.read()
                repeat(len) { input.read() }
                input.read(); input.read()
            }
            0x04 -> repeat(18) { input.read() }
            else -> return
        }
    }

    companion object {
        const val DEFAULT_PROBE_HOST = "cp.cloudflare.com"
        const val DEFAULT_PROBE_PORT = 80
        const val SOCKET_CONNECT_TIMEOUT_MS = 8_000L
    }
}
