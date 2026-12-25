// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.profile.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Subscription row, stored in the same Room database as profiles
 * (table `subscriptions`) so profile↔subscription linkage is a plain
 * foreign column ([ProfileEntity.subscriptionId]).
 */
@Entity(tableName = "subscriptions")
data class SubEntity(
    @PrimaryKey val id: String,
    val name: String,
    val url: String,
    val autoUpdateHours: Int = 24,
    val lastUpdated: Long? = null,
    val lastError: String? = null,
    val profileCount: Int = 0,
    val addedAt: Long = 0L,
)
