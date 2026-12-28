/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Input
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Difference
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.plugin.HostUserInteractionService
import org.cosmicide.plugin.PendingPluginPrompt
import org.cosmicide.ui.QuickPickItem
import org.cosmicide.ui.components.AppDialog

/**
 * Hosts plugin notifications (delivered via [SnackbarHostState]) and interactive prompts
 * ([PendingPluginPrompt.Confirm], [PendingPluginPrompt.Input], [PendingPluginPrompt.QuickPick]).
 */
@Composable
fun PluginUserInteractionHost(
    userInteraction: HostUserInteractionService = CosmicPluginHost.userInteraction,
    snackbarHostState: SnackbarHostState? = null
) {
    // 1. Collect and display plugin notifications in SnackbarHost
    if (snackbarHostState != null) {
        LaunchedEffect(userInteraction, snackbarHostState) {
            userInteraction.notifications.collect { event ->
                val duration = if (event.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
                val result = snackbarHostState.showSnackbar(
                    message = event.message,
                    actionLabel = event.actionLabel,
                    withDismissAction = true,
                    duration = duration
                )
                if (result == SnackbarResult.ActionPerformed) {
                    org.cosmicide.plugin.runPluginSafely(
                        pluginId = "userInteraction",
                        operation = "notificationAction",
                        fallback = Unit
                    ) { event.onAction?.invoke() }
                }
            }
        }
    }

    // 2. Render active interactive plugin prompts (Confirm, Input, QuickPick)
    val prompt by userInteraction.activePrompt.collectAsStateWithLifecycle()

    when (val currentPrompt = prompt) {
        is PendingPluginPrompt.Confirm -> {
            PluginConfirmDialog(prompt = currentPrompt)
        }
        is PendingPluginPrompt.Input -> {
            PluginInputDialog(prompt = currentPrompt)
        }
        is PendingPluginPrompt.QuickPick -> {
            PluginQuickPickDialog(prompt = currentPrompt)
        }
        is PendingPluginPrompt.DiffApproval -> {
            PluginDiffApprovalDialog(prompt = currentPrompt)
        }
        null -> { /* No prompt active */ }
    }
}

@Composable
private fun PluginConfirmDialog(prompt: PendingPluginPrompt.Confirm) {
    AppDialog(
        title = prompt.title,
        onDismissRequest = { prompt.response.complete(false) },
        confirmLabel = prompt.confirmLabel,
        onConfirm = { prompt.response.complete(true) },
        destructive = prompt.destructive,
        dismissLabel = prompt.cancelLabel,
        onDismissClick = { prompt.response.complete(false) },
    ) {
        Text(text = prompt.message, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PluginInputDialog(prompt: PendingPluginPrompt.Input) {
    var textValue by remember(prompt) { mutableStateOf(prompt.initialValue) }
    var errorText by remember(prompt) { mutableStateOf<String?>(null) }

    fun validate(input: String) {
        textValue = input
        errorText = org.cosmicide.plugin.runPluginSafely(
            pluginId = "userInteraction",
            operation = "inputValidator",
            fallback = "Validation failed"
        ) { prompt.validator?.invoke(input) }
    }

    AppDialog(
        title = prompt.title,
        icon = Icons.AutoMirrored.Rounded.Input,
        onDismissRequest = { prompt.response.complete(null) },
        confirmLabel = prompt.confirmLabel,
        confirmEnabled = errorText == null && (prompt.validator == null || textValue.isNotBlank()),
        onConfirm = { prompt.response.complete(textValue) },
        dismissLabel = "Cancel",
        onDismissClick = { prompt.response.complete(null) }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (prompt.message.isNotBlank()) {
                Text(
                    text = prompt.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedTextField(
                value = textValue,
                onValueChange = { validate(it) },
                placeholder = { if (prompt.placeholder.isNotBlank()) Text(prompt.placeholder) },
                isError = errorText != null,
                supportingText = errorText?.let { err -> { Text(err, color = MaterialTheme.colorScheme.error) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginQuickPickDialog(prompt: PendingPluginPrompt.QuickPick) {
    var filterQuery by remember(prompt) { mutableStateOf("") }
    val filteredItems = remember(prompt.items, filterQuery) {
        if (filterQuery.isBlank()) {
            prompt.items
        } else {
            prompt.items.filter { item ->
                item.label.contains(filterQuery, ignoreCase = true) ||
                    item.description.contains(filterQuery, ignoreCase = true) ||
                    item.detail.contains(filterQuery, ignoreCase = true) ||
                    item.id.contains(filterQuery, ignoreCase = true)
            }
        }
    }

    AppDialog(
        title = prompt.title,
        icon = Icons.AutoMirrored.Rounded.List,
        onDismissRequest = { prompt.response.complete(null) },
        dismissLabel = "Cancel",
        onDismissClick = { prompt.response.complete(null) }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                placeholder = { Text(prompt.placeholder.ifBlank { "Filter items…" }) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = "Search") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (filteredItems.isEmpty()) {
                Text(
                    text = "No matching items",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    itemsIndexed(filteredItems, key = { index, item -> "$index:${item.id}" }) { _, item ->
                        ListItem(
                            onClick = { prompt.response.complete(item) },
                            supportingContent = if (item.description.isNotBlank() || item.detail.isNotBlank()) {
                                {
                                    Column {
                                        if (item.description.isNotBlank()) {
                                            Text(item.description, style = MaterialTheme.typography.bodySmall)
                                        }
                                        if (item.detail.isNotBlank()) {
                                            Text(item.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            } else null,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(item.label)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginDiffApprovalDialog(prompt: PendingPluginPrompt.DiffApproval) {
    AppDialog(
        title = prompt.title,
        icon = Icons.Rounded.Difference,
        onDismissRequest = { prompt.response.complete(false) },
        confirmLabel = "Apply",
        onConfirm = { prompt.response.complete(true) },
        dismissLabel = "Reject",
        onDismissClick = { prompt.response.complete(false) }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = prompt.filePath,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            if (prompt.description.isNotBlank()) {
                Text(
                    text = prompt.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val lines = remember(prompt.unifiedDiff) { prompt.unifiedDiff.lines() }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(8.dp)
            ) {
                lines.forEach { line ->
                    val bg = when {
                        line.startsWith("+") && !line.startsWith("+++") ->
                            Color(0x282E7D32)
                        line.startsWith("-") && !line.startsWith("---") ->
                            Color(0x28C62828)
                        else -> Color.Transparent
                    }
                    val fg = when {
                        line.startsWith("+") && !line.startsWith("+++") ->
                            Color(0xFF4CAF50)
                        line.startsWith("-") && !line.startsWith("---") ->
                            Color(0xFFEF5350)
                        line.startsWith("@@") -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Text(
                        text = line.ifEmpty { " " },
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = fg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bg)
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}
