/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.cosmicide.app.LocalAppContainer
import org.cosmicide.ui.settings.extensions.CustomLspSettingsSection
import org.cosmicide.ui.settings.extensions.CustomProjectTypesSettingsSection
import org.cosmicide.ui.settings.extensions.ExtensionProvidersSection
import org.cosmicide.ui.settings.extensions.McpSettingsSection
import org.cosmicide.ui.settings.extensions.PluginMarketplaceSection

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExtensionsSettingsScreen(
    onBack: () -> Unit,
    onRunSetupInTerminal: (String) -> Unit,
    onNavigateToPluginScreen: ((String, String, Map<String, String>) -> Unit)? = null,
    initialTab: ExtensionsSettingsTab = ExtensionsSettingsTab.PLUGINS,
    showBackButton: Boolean = true,
) {
    val repository = LocalAppContainer.current.extensionsSettingsRepository
    var refreshVersion by remember { mutableIntStateOf(0) }
    var selectedTabName by rememberSaveable {
        mutableStateOf(initialTab.name)
    }
    val selectedTab = ExtensionsSettingsTab.entries
        .firstOrNull { it.name == selectedTabName }
        ?: ExtensionsSettingsTab.PLUGINS
    val notifyChanged: () -> Unit = { refreshVersion += 1 }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            "Extensions",
                            style = MaterialTheme.typography.titleLargeEmphasized,
                        )
                    },
                    navigationIcon = {
                        if (showBackButton) {
                            IconButton(
                                onClick = onBack,
                                shapes = IconButtonDefaults.shapes(),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                )
                PrimaryScrollableTabRow(
                    selectedTabIndex = selectedTab.ordinal,
                    edgePadding = 12.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    ExtensionsSettingsTab.entries.forEach { tab ->
                        Tab(
                            selected = selectedTab == tab,
                            onClick = { selectedTabName = tab.name },
                            text = {
                                Text(
                                    tab.label,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (selectedTab) {
                ExtensionsSettingsTab.PLUGINS -> {
                    PluginMarketplaceSection(
                        repository = repository,
                        refreshVersion = refreshVersion,
                        onChanged = notifyChanged,
                        onRunSetupInTerminal = onRunSetupInTerminal,
                    )
                }

                ExtensionsSettingsTab.PROVIDERS -> ExtensionProvidersSection(
                    repository = repository,
                    refreshVersion = refreshVersion,
                    onChanged = notifyChanged,
                )

                ExtensionsSettingsTab.LANGUAGES -> CustomLspSettingsSection(
                    repository = repository,
                    refreshVersion = refreshVersion,
                    onChanged = notifyChanged,
                )

                ExtensionsSettingsTab.PROJECTS -> CustomProjectTypesSettingsSection(
                    repository = repository,
                    refreshVersion = refreshVersion,
                    onChanged = notifyChanged,
                )

                ExtensionsSettingsTab.MCP -> McpSettingsSection()
            }
        }
    }
}

enum class ExtensionsSettingsTab(val label: String) {
    PLUGINS("Plugins"),
    PROVIDERS("Providers"),
    LANGUAGES("Languages"),
    PROJECTS("Projects"),
    MCP("MCP"),
}
