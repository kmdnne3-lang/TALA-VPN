// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.profile.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Persisted profile row. Credential material lives ONLY in the encrypted
 * columns ([encryptedCredential], [encryptedSecondary], [encryptedExtraJson])
 * — AES-256-GCM sealed by the keystore vault before insert.
 */
@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val category: String,
    val protocol: String,
    val address: String,
    val port: Int,
    val transport: String,
    val security: String,
    val sni: String?,
    val method: String?,
    val encryptedCredential: String?,
    val encryptedSecondary: String?,
    val encryptedExtraJson: String?,
    val isDefault: Boolean = false,
    val isFavorite: Boolean = false,
    val addedAt: Long,
    val lastTestedAt: Long? = null,
    val lastLatencyMs: Int? = null,
    val lastTestOk: Boolean? = null,
    val subscriptionId: String? = null,
)
