// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.engine.manager

import com.tala.vpn.engine.manager.net.PortLease
import java.net.ServerSocket
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortLeaseTest {

    @Test
    fun `occupied port is reported as not free`() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { socket ->
            val port = socket.localPort
            assertFalse(PortLease.isFree(port))
        }
    }

    @Test
    fun `findFreePort returns a port that binds cleanly`() {
        val port = PortLease.findFreePort(preferred = 30999)
        assertTrue(port in 1024..65535)
        // The returned port must actually be bindable.
        ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use { }
    }

    @Test
    fun `findFreePort skips an occupied preferred port`() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { occupied ->
            val free = PortLease.findFreePort(preferred = occupied.localPort, maxAttempts = 8)
            assertFalse(free == occupied.localPort)
        }
    }
}
