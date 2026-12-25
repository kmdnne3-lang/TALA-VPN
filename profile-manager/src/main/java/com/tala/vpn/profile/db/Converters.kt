// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.profile.db

import androidx.room.TypeConverter

/**
 * Room type converters. Kept minimal and used by [ProfileDatabase]; the
 * sensitive credential columns are encrypted strings (not lists), so only
 * string-list conversion is needed for potential multi-value fields.
 */
class Converters {

    @TypeConverter
    fun listToString(value: List<String>?): String? =
        value?.joinToString("\u001f")

    @TypeConverter
    fun stringToList(value: String?): List<String> =
        if (value.isNullOrBlank()) emptyList() else value.split("\u001f")
}
