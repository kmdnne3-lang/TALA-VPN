// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import com.tala.vpn.settings.ThemeMode

// ---------- Dark (default) ----------
private val DarkBackground = Color(0xFF0A0A0D)
private val DarkSurface = Color(0xFF141419)
private val DarkSurfaceVariant = Color(0xFF1C1C24)
private val GoldPrimary = Color(0xFFD4AF37)
private val GoldContainer = Color(0xFF2E2810)
private val GoldSecondary = Color(0xFFF5D97B)
private val OnDarkBackground = Color(0xFFF5F5F7)
private val OnDarkSurfaceVariant = Color(0xFF9A9AA6)
private val TalaError = Color(0xFFE5484D)

// ---------- AMOLED ----------
private val AmoledBackground = Color(0xFF000000)
private val AmoledSurface = Color(0xFF0B0B0D)
private val AmoledSurfaceVariant = Color(0xFF121217)

// ---------- Light ----------
private val LightBackground = Color(0xFFF7F5F0)
private val LightPrimary = Color(0xFFB08A1E)
private val LightSurface = Color(0xFFFFFFFF)
private val LightSurfaceVariant = Color(0xFFECE9E1)
private val LightOnBackground = Color(0xFF1B1B1F)
private val LightOnSurfaceVariant = Color(0xFF5A5A63)

val TalaGreen: Color = Color(0xFF3DDC84)
val TalaAmberColor: Color = Color(0xFFFFB224)
val TalaErrorColor: Color = TalaError

/** Composition-local carrying the current theme mode (for AMOLED-specific surfaces). */
val LocalThemeMode = staticCompositionLocalOf { ThemeMode.DARK }

private fun darkScheme(amoled: Boolean) = androidx.compose.material3.darkColorScheme(
    primary = GoldPrimary,
    onPrimary = Color(0xFF1A1405),
    primaryContainer = GoldContainer,
    onPrimaryContainer = GoldSecondary,
    secondary = GoldSecondary,
    onSecondary = Color(0xFF1A1405),
    secondaryContainer = if (amoled) Color(0xFF141008) else GoldContainer,
    onSecondaryContainer = GoldSecondary,
    background = if (amoled) AmoledBackground else DarkBackground,
    onBackground = OnDarkBackground,
    surface = if (amoled) AmoledSurface else DarkSurface,
    onSurface = OnDarkBackground,
    surfaceVariant = if (amoled) AmoledSurfaceVariant else DarkSurfaceVariant,
    onSurfaceVariant = OnDarkSurfaceVariant,
    surfaceContainer = if (amoled) AmoledSurface else DarkSurface,
    surfaceContainerHigh = if (amoled) AmoledSurfaceVariant else DarkSurfaceVariant,
    surfaceContainerHighest = if (amoled) AmoledSurfaceVariant else DarkSurfaceVariant,
    outline = Color(0xFF3A3A45),
    error = TalaError,
    onError = Color(0xFF1A0505),
)

private val lightScheme = androidx.compose.material3.lightColorScheme(
    primary = LightPrimary,
    onPrimary = Color(0xFFFFF8E1),
    primaryContainer = Color(0xFFF1E3B4),
    onPrimaryContainer = Color(0xFF231B04),
    secondary = LightPrimary,
    onSecondary = Color(0xFFFFF8E1),
    secondaryContainer = Color(0xFFF1E3B4),
    onSecondaryContainer = Color(0xFF231B04),
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnBackground,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceVariant,
    surfaceContainerHighest = LightSurfaceVariant,
    outline = Color(0xFFC4C1B8),
    error = TalaError,
    onError = Color(0xFFFFF2F2),
)

private val TalaTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 16.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 14.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 12.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
    ),
)

private val TalaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** Gold gradient colors for hero elements; the brush derives from this list. */
val goldGradientColors: List<Color> = listOf(
    Color(0xFFB8860B),
    GoldPrimary,
    GoldSecondary,
    GoldPrimary,
)

/** Gold gradient brush for hero elements (connect ring, TALA mark, banners). */
fun goldGradient(): Brush = Brush.linearGradient(goldGradientColors)

/** Status color for a connection state (distinct per state, real mapping). */
fun connectionColor(state: com.tala.vpn.core.contract.ConnectionState): Color = when (state) {
    is com.tala.vpn.core.contract.ConnectionState.Disconnected -> Color(0xFF6B6B76)
    is com.tala.vpn.core.contract.ConnectionState.Preparing -> GoldSecondary
    is com.tala.vpn.core.contract.ConnectionState.Connecting -> GoldPrimary
    is com.tala.vpn.core.contract.ConnectionState.Connected -> TalaGreen
    is com.tala.vpn.core.contract.ConnectionState.Reconnecting -> TalaAmberColor
    is com.tala.vpn.core.contract.ConnectionState.Disconnecting -> TalaAmberColor
    is com.tala.vpn.core.contract.ConnectionState.Error -> TalaErrorColor
}

@Composable
fun TalaTheme(
    mode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.DARK, ThemeMode.AMOLED -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val scheme = when {
        mode == ThemeMode.LIGHT -> lightScheme
        mode == ThemeMode.AMOLED -> darkScheme(amoled = true)
        dark -> darkScheme(amoled = false)
        else -> lightScheme
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalThemeMode provides mode) {
        MaterialTheme(
            colorScheme = scheme,
            typography = TalaTypography,
            shapes = TalaShapes,
            content = content,
        )
    }
}
