// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.nav

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import com.tala.vpn.app.LocalAppGraph as SharedAppGraph
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.tala.vpn.app.R
import com.tala.vpn.app.TalaApplication
import com.tala.vpn.app.graph.AppGraph
import com.tala.vpn.app.ui.screens.AboutScreen
import com.tala.vpn.app.ui.screens.ChainScreen
import com.tala.vpn.app.ui.screens.DiagnosticsScreen
import com.tala.vpn.app.ui.screens.EngineCenterScreen
import com.tala.vpn.app.ui.screens.EngineDetailScreen
import com.tala.vpn.app.ui.screens.HomeScreen
import com.tala.vpn.app.ui.screens.MoreScreen
import com.tala.vpn.app.ui.screens.NetworkSettingsScreen
import com.tala.vpn.app.ui.screens.NetworkToolsScreen
import com.tala.vpn.app.ui.screens.OnboardingScreen
import com.tala.vpn.app.ui.screens.PerAppPickerScreen
import com.tala.vpn.app.ui.screens.ProfileEditorScreen
import com.tala.vpn.app.ui.screens.ProfilesScreen
import com.tala.vpn.app.ui.screens.SettingsScreen
import com.tala.vpn.app.ui.screens.SplashScreen
import com.tala.vpn.app.ui.screens.StatisticsScreen
import com.tala.vpn.app.ui.screens.SubscriptionsScreen
import com.tala.vpn.app.ui.screens.UpdateScreen
import com.tala.vpn.core.engine.EngineId

object Routes {
    const val SPLASH = "splash"
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val ENGINES = "engines"
    const val ENGINE_DETAIL = "engineDetail/{engineId}"
    const val PROFILES = "profiles"
    const val PROFILE_EDITOR = "profileEditor"
    const val SUBSCRIPTIONS = "subscriptions"
    const val CHAIN = "chain"
    const val TOOLS = "tools"
    const val STATISTICS = "statistics"
    const val DIAGNOSTICS = "diagnostics"
    const val MORE = "more"
    const val SETTINGS = "settings"
    const val NETWORK_SETTINGS = "networkSettings"
    const val PER_APP_PICKER = "perAppPicker"
    const val UPDATE = "update"
    const val ABOUT = "about"

    fun engineDetail(id: EngineId): String = "engineDetail/${id.name}"
}

@Composable
fun TalaNavHost() {
    val graph = (LocalContext.current.applicationContext as TalaApplication).graph
    CompositionLocalProvider(SharedAppGraph provides graph) {
        val navController: NavHostController = androidx.navigation.compose.rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route
        val tabRoutes = setOf(Routes.HOME, Routes.ENGINES, Routes.PROFILES, Routes.TOOLS, Routes.MORE)

        Scaffold(
            bottomBar = {
                if (currentRoute in tabRoutes) {
                    TalaBottomBar(navController, currentRoute)
                }
            },
        ) { padding ->
            NavHost(
                navController = navController,
                startDestination = Routes.SPLASH,
                modifier = Modifier.padding(padding),
            ) {
                composable(Routes.SPLASH) {
                    SplashScreen(
                        onFinished = { onboarded ->
                            val target = if (onboarded) Routes.HOME else Routes.ONBOARDING
                            navController.navigate(target) {
                                popUpTo(Routes.SPLASH) { inclusive = true }
                            }
                        },
                    )
                }
                composable(Routes.ONBOARDING) {
                    OnboardingScreen(
                        onDone = {
                            navController.navigate(Routes.HOME) {
                                popUpTo(Routes.ONBOARDING) { inclusive = true }
                            }
                        },
                    )
                }
                composable(Routes.HOME) { HomeScreen(navController) }
                composable(Routes.ENGINES) { EngineCenterScreen(navController) }
                composable(
                    Routes.ENGINE_DETAIL,
                    arguments = listOf(
                        navArgument("engineId") { type = NavType.StringType },
                    ),
                ) { entry ->
                    val engineId = entry.arguments?.getString("engineId")
                        ?.let { name -> EngineId.entries.firstOrNull { it.name == name } }
                        ?: EngineId.AETHER
                    EngineDetailScreen(navController, engineId)
                }
                composable(Routes.PROFILES) { ProfilesScreen(navController) }
                composable(Routes.PROFILE_EDITOR) { ProfileEditorScreen(navController) }
                composable(Routes.SUBSCRIPTIONS) { SubscriptionsScreen(navController) }
                composable(Routes.CHAIN) { ChainScreen(navController) }
                composable(Routes.TOOLS) { NetworkToolsScreen(navController) }
                composable(Routes.STATISTICS) { StatisticsScreen(navController) }
                composable(Routes.DIAGNOSTICS) { DiagnosticsScreen(navController) }
                composable(Routes.MORE) { MoreScreen(navController) }
                composable(Routes.SETTINGS) { SettingsScreen(navController) }
                composable(Routes.NETWORK_SETTINGS) { NetworkSettingsScreen(navController) }
                composable(Routes.PER_APP_PICKER) { PerAppPickerScreen(navController) }
                composable(Routes.UPDATE) { UpdateScreen(navController) }
                composable(Routes.ABOUT) { AboutScreen(navController) }
            }
        }
    }
}

@Composable
private fun TalaBottomBar(navController: NavHostController, currentRoute: String?) {
    NavigationBar {
        val items = listOf(
            Triple(Routes.HOME, R.string.tab_home, Icons.Outlined.Home),
            Triple(Routes.ENGINES, R.string.tab_engines, Icons.Outlined.Memory),
            Triple(Routes.PROFILES, R.string.tab_profiles, Icons.Outlined.Router),
            Triple(Routes.TOOLS, R.string.tab_tools, Icons.Outlined.Speed),
            Triple(Routes.MORE, R.string.tab_more, Icons.Outlined.MoreHoriz),
        )
        items.forEach { (route, labelRes, icon) ->
            val selected = currentRoute == route
            NavigationBarItem(
                selected = selected,
                onClick = {
                    navController.navigate(route) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = { Icon(icon, contentDescription = null) },
                label = { Text(stringResource(labelRes)) },
            )
        }
    }
}
