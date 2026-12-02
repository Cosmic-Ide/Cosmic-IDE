/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.settings.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.cosmicide.ui.settings.components.PreferenceSectionHeader
import org.cosmicide.ui.settings.components.SwitchPreference

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ExtensionProvidersSection(
    repository: ExtensionsSettingsRepository,
    refreshVersion: Int,
    onChanged: () -> Unit,
) {
    val extensions = remember(refreshVersion) { repository.extensionItems() }
    val grouped = remember(extensions) { extensions.groupBy { it.category } }

    val enabledStates = remember(extensions, refreshVersion) {
        mutableStateMapOf<String, Boolean>().apply {
            extensions.forEach { item ->
                put(item.extension.id, repository.isExtensionEnabled(item))
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(key = "providers_intro") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Feature Providers",
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Enable or disable built-in and plugin-provided extension features for theme handling, code formatting, and language services.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        grouped.forEach { (category, items) ->
            item(key = "category:$category") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PreferenceSectionHeader(title = category)
                    items.forEachIndexed { index, item ->
                        val isChecked =
                            enabledStates[item.extension.id] ?: repository.isExtensionEnabled(item)
                        SwitchPreference(
                            title = item.extension.displayName,
                            summary = item.extension.description.ifBlank { item.extension.id },
                            checked = isChecked,
                            onCheckedChange = { enabled ->
                                enabledStates[item.extension.id] = enabled
                                repository.setExtensionEnabled(item, enabled)
                                onChanged()
                            },
                            index = index,
                            count = items.size,
                        )
                    }
                }
            }
        }
    }
}
