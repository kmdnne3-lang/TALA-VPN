// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.profile.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * Single Room database of TALA VPN (version 1, tables: profiles +
 * subscriptions). Destructive migration is intentionally NOT enabled —
 * schema evolution must go through real migrations.
 */
@Database(
    entities = [ProfileEntity::class, SubEntity::class],
    version = 1,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class ProfileDatabase : RoomDatabase() {

    abstract fun profileDao(): ProfileDao

    abstract fun subscriptionDao(): SubscriptionDao

    companion object {
        @Volatile
        private var instance: ProfileDatabase? = null

        fun get(context: Context): ProfileDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context.applicationContext).also { instance = it }
            }

        private fun build(context: Context): ProfileDatabase =
            Room.databaseBuilder(context, ProfileDatabase::class.java, "tala_profiles.db")
                .build()
    }
}
