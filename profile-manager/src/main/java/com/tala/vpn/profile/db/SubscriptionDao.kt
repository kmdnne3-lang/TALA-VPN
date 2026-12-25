// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.profile.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SubscriptionDao {

    @Query("SELECT * FROM subscriptions ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<SubEntity>>

    @Query("SELECT * FROM subscriptions WHERE id = :id")
    suspend fun getById(id: String): SubEntity?

    @Upsert
    suspend fun upsert(sub: SubEntity)

    @Query("DELETE FROM subscriptions WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE subscriptions SET autoUpdateHours = :hours WHERE id = :id")
    suspend fun setAutoUpdateHours(id: String, hours: Int)

    @Query("SELECT COUNT(*) FROM subscriptions")
    suspend fun count(): Int
}
