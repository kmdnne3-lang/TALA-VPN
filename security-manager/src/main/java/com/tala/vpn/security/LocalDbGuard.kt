// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.security

import android.content.Context
import java.io.File

/**
 * Local-database hardening helpers.
 *
 * Guidance implemented here (TALA stores credentials field-encrypted rather
 * than shipping SQLCipher, so a stolen DB file yields no usable secrets):
 *
 *  1. Every sensitive file (Room DB, DataStore, encrypted logs) lives under
 *     `noBackupFilesDir` so it is excluded from Auto Backup / device transfer.
 *  2. Credential/profile fields are encrypted per-field with
 *     [ProfileCrypto] (AndroidKeyStore AES-256-GCM via [KeystoreVault])
 *     before they ever touch disk.
 *  3. Tamper detection for non-DB preference files is provided by
 *     [IntegrityGuard].
 */
class LocalDbGuard(private val context: Context) {

    /** Directory guaranteed to be excluded from cloud backups. */
    fun ensureNoBackupDir(): File =
        File(context.noBackupFilesDir, "tala_data").apply { mkdirs() }

    /** Canonical (no-backup) location for a named sensitive file. */
    fun sensitiveFile(name: String): File = File(ensureNoBackupDir(), name)

    /**
     * Verify a sensitive file is actually stored in the no-backup directory.
     * Returns false when a file was created in the wrong place (e.g. by an
     * older build) so callers can migrate it.
     */
    fun isInNoBackupLocation(file: File): Boolean =
        file.absolutePath.startsWith(context.noBackupFilesDir.absolutePath)

    /**
     * Field-level encryption for credential columns. Every value is sealed
     * with the keystore master key; nulls stay null (column empty).
     */
    class ProfileCrypto(private val vault: KeystoreVault) {

        fun encryptField(plain: String?): String? = plain?.let { vault.encryptToBase64(it) }

        fun decryptField(encoded: String?): String? = encoded?.let { vault.decryptFromBase64(it) }

        fun encryptJsonBytes(json: String): String = vault.encryptToBase64(json)

        fun decryptJsonBytes(encoded: String): String? = vault.decryptFromBase64(encoded)
    }
}
