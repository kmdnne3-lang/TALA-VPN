// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.profile.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ProfileDao {

    @Query("SELECT * FROM profiles ORDER BY isDefault DESC, addedAt DESC")
    fun observeAll(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles WHERE isFavorite = 1 ORDER BY addedAt DESC")
    fun observeFavorites(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles WHERE id = :id")
    suspend fun getById(id: String): ProfileEntity?

    @Query("SELECT * FROM profiles WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefault(): ProfileEntity?

    @Query("SELECT * FROM profiles WHERE subscriptionId = :subscriptionId")
    suspend fun getBySubscription(subscriptionId: String): List<ProfileEntity>

    @Upsert
    suspend fun upsert(profile: ProfileEntity)

    @Upsert
    suspend fun upsertAll(profiles: List<ProfileEntity>)

    @Query("DELETE FROM profiles WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM profiles WHERE subscriptionId = :subscriptionId")
    suspend fun deleteBySubscription(subscriptionId: String)

    @Query("UPDATE profiles SET isDefault = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun setDefault(id: String)

    @Query("UPDATE profiles SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE profiles SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String)

    @Query("UPDATE profiles SET category = :category WHERE id = :id")
    suspend fun categorize(id: String, category: String)

    @Query("UPDATE profiles SET lastTestedAt = :testedAt, lastLatencyMs = :latencyMs, lastTestOk = :ok WHERE id = :id")
    suspend fun markTested(id: String, testedAt: Long, latencyMs: Int?, ok: Boolean)

    @Query("SELECT COUNT(*) FROM profiles")
    suspend fun count(): Int
}
