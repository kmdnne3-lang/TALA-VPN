// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.tala.vpn.app.R
import com.tala.vpn.app.ui.nav.Routes

/** "More" tab: links to the secondary screens (all real routes). */
@Composable
fun MoreScreen(navController: NavController) {
    val entries = listOf(
        Triple(Routes.SUBSCRIPTIONS, R.string.subscriptions_title, R.string.subscriptions_title),
        Triple(Routes.CHAIN, R.string.chain_title, R.string.chain_title),
        Triple(Routes.STATISTICS, R.string.statistics_title, R.string.statistics_title),
        Triple(Routes.DIAGNOSTICS, R.string.diagnostics_title, R.string.diagnostics_title),
        Triple(Routes.SETTINGS, R.string.settings_title, R.string.settings_title),
        Triple(Routes.NETWORK_SETTINGS, R.string.network_section, R.string.network_settings_link),
        Triple(Routes.UPDATE, R.string.updates_section, R.string.check_updates),
        Triple(Routes.ABOUT, R.string.about_link, R.string.about_title),
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(text = stringResource(R.string.tab_more), style = MaterialTheme.typography.titleLarge)
        }
        items(entries.size, key = { entries[it].first }) { index ->
            val (route, titleRes, subtitleRes) = entries[index]
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { navController.navigate(route) },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(text = stringResource(titleRes), style = MaterialTheme.typography.titleMedium)
                        if (titleRes != subtitleRes) {
                            Text(
                                text = stringResource(subtitleRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
