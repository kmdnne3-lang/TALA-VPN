// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.security

/**
 * Minimal secret-at-rest storage contract. Implementations MUST encrypt
 * before persisting and MUST NOT log plaintext values.
 */
interface SecureStorage {
    suspend fun putString(key: String, plain: String)

    suspend fun getString(key: String): String?

    suspend fun remove(key: String)

    suspend fun putBytes(key: String, plain: ByteArray)

    suspend fun getBytes(key: String): ByteArray?
}
