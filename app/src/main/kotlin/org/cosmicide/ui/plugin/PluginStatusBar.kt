/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collectLatest
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.project.Project
import org.cosmicide.ui.StatusBarAlignment
import org.cosmicide.ui.StatusBarContext
import org.cosmicide.ui.StatusBarItem
import org.cosmicide.ui.StatusBarTone
import org.cosmicide.ui.UiExtensionPoints
import org.cosmicide.ui.theme.CodeTypography
import java.io.File

/**
 * Renders reactive plugin status bar items ([UiExtensionPoints.STATUS_BAR_ITEM])
 * aligned to START and END.
 */
@Composable
fun PluginStatusBar(
    project: Project,
    activeFile: File?,
    onNavigateToPluginScreen: (String, Map<String, String>) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    val statusProviders by remember {
        CosmicPluginHost.observeEnabledExtensions(UiExtensionPoints.STATUS_BAR_ITEM)
    }.collectAsState(initial = CosmicPluginHost.enabledExtensions(UiExtensionPoints.STATUS_BAR_ITEM))

    val statusContext = remember(project.root.absolutePath, activeFile?.absolutePath) {
        StatusBarContext(
            project = project,
            activeFile = activeFile,
            navigateToPluginScreen = { screenId, args ->
                onNavigateToPluginScreen(screenId, args)
            }
        )
    }

    val activeItemsMap = remember(project.root.absolutePath) {
        mutableStateMapOf<String, StatusBarItem>()
    }

    val activeProviderIds = remember(statusProviders) { statusProviders.mapTo(mutableSetOf()) { it.id } }
    LaunchedEffect(activeProviderIds) {
        activeItemsMap.keys.toList().forEach { id ->
            if (id !in activeProviderIds) {
                activeItemsMap.remove(id)
            }
        }
    }

    statusProviders.forEach { provider ->
        LaunchedEffect(provider.id, statusContext) {
            runCatching {
                provider.observeItem(statusContext)
            }.getOrNull()?.collectLatest { item ->
                if (item != null) {
                    activeItemsMap[provider.id] = item
                } else {
                    activeItemsMap.remove(provider.id)
                }
            } ?: activeItemsMap.remove(provider.id)
        }
    }

    val allItems = activeItemsMap.values.toList()
    if (allItems.isEmpty() && trailingContent == null) return

    val orderedItems = remember(allItems) {
        val start = allItems.filter { it.alignment == StatusBarAlignment.START }.sortedByDescending { it.priority }
        val end = allItems.filter { it.alignment == StatusBarAlignment.END }.sortedByDescending { it.priority }
        start + end
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                orderedItems.forEach { item ->
                    StatusBarItemPill(item = item)
                }
            }
            if (trailingContent != null) {
                Spacer(modifier = Modifier.width(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    content = trailingContent
                )
            }
        }
    }
}

@Composable
private fun StatusBarItemPill(item: StatusBarItem) {
    val (toneText, toneBg) = when (item.tone) {
        StatusBarTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceContainerHigh
        StatusBarTone.ACCENT -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        StatusBarTone.SUCCESS -> Color(0xFF4CAF50) to Color(0x224CAF50)
        StatusBarTone.WARNING -> Color(0xFFFF9800) to Color(0x22FF9800)
        StatusBarTone.ERROR -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
    }

    val iconVector = when (item.icon?.lowercase()) {
        "bug" -> Icons.Rounded.BugReport
        "build" -> Icons.Rounded.Build
        "terminal" -> Icons.Rounded.Terminal
        "code" -> Icons.Rounded.Code
        "warning" -> Icons.Rounded.WarningAmber
        else -> Icons.Rounded.Info
    }

    val onClick = item.onClick
    val pillModifier = Modifier
        .clip(RoundedCornerShape(4.dp))
        .background(toneBg)
        .then(
            if (onClick != null) {
                Modifier.clickable {
                    org.cosmicide.plugin.runPluginSafely(
                        pluginId = "statusBar:${item.id}",
                        operation = "onClick",
                        fallback = Unit
                    ) { onClick() }
                }
            } else Modifier
        )
        .padding(horizontal = 6.dp, vertical = 2.dp)

    Row(
        modifier = pillModifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = iconVector,
            contentDescription = item.tooltip.ifBlank { item.text },
            tint = toneText,
            modifier = Modifier.size(12.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = item.text,
            style = CodeTypography.codeMedium,
            fontSize = 11.sp,
            color = toneText
        )
    }
}
