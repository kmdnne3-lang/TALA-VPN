// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.security

import java.util.Base64

/**
 * Tamper detection for persisted blobs (e.g. preference files, exported
 * state). Usage: write `blob` alongside `sign(blob)`; on read, recompute and
 * call [verify]. A mismatch proves the file was edited outside the app.
 *
 * The HMAC key never leaves AndroidKeyStore, so an attacker with filesystem
 * access can delete records but cannot forge a valid checksum.
 */
class IntegrityGuard(private val vault: KeystoreVault) {

    /** Base64 HMAC-SHA256 over the blob. */
    fun sign(blob: ByteArray): String =
        Base64.getEncoder().encodeToString(vault.signHmac(blob))

    fun signText(text: String): String = sign(text.toByteArray(Charsets.UTF_8))

    /** Constant-time verification; false on any mismatch or malformed input. */
    fun verify(blob: ByteArray, macBase64: String): Boolean = try {
        val expected = Base64.getDecoder().decode(macBase64)
        val actual = vault.signHmac(blob)
        java.security.MessageDigest.isEqual(expected, actual)
    } catch (e: IllegalArgumentException) {
        false
    }

    fun verifyText(text: String, macBase64: String): Boolean =
        verify(text.toByteArray(Charsets.UTF_8), macBase64)
}
