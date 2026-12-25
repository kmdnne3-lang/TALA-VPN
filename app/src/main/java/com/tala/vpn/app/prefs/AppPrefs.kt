// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appPrefsStore: DataStore<Preferences> by preferencesDataStore(
    name = "tala_app_prefs",
)

/**
 * App-module-only flags that do not belong to the shared :settings module.
 * Currently: the onboarding-shown-once marker.
 */
class AppPrefs(private val context: Context) {

    private object Keys {
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    }

    val onboardingCompleted: Flow<Boolean> =
        context.appPrefsStore.data.map { it[Keys.ONBOARDING_COMPLETED] ?: false }

    suspend fun markOnboardingCompleted() {
        context.appPrefsStore.edit { it[Keys.ONBOARDING_COMPLETED] = true }
    }
}
