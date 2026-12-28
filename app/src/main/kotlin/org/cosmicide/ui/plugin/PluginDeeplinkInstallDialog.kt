/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.cosmicide.plugin.PluginInstallResult
import org.cosmicide.plugin.PluginMarketplace
import org.cosmicide.ui.components.AppDialog
import org.cosmicide.ui.components.AppLoadingIndicator
import org.cosmicide.ui.theme.LocalCosmicSemanticColors

data class DeeplinkInstallRequest(
    val licenseKey: String,
    val token: String,
    val marketplaceUrl: String,
)

sealed interface DeeplinkInstallState {
    data class Confirm(
        val pluginId: String,
        val pluginName: String,
        val version: String,
        val author: String,
        val description: String,
    ) : DeeplinkInstallState

    data object LoadingDetails : DeeplinkInstallState

    data object Installing : DeeplinkInstallState

    data class Success(
        val result: PluginInstallResult,
        val pluginName: String,
    ) : DeeplinkInstallState

    data class Error(val message: String) : DeeplinkInstallState
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PluginDeeplinkInstallDialog(
    request: DeeplinkInstallRequest,
    marketplace: PluginMarketplace,
    onDismiss: () -> Unit,
    onRunSetupInTerminal: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val semanticColors = LocalCosmicSemanticColors.current

    var state by remember(request.licenseKey, request.marketplaceUrl, request.token) {
        mutableStateOf<DeeplinkInstallState>(DeeplinkInstallState.LoadingDetails)
    }

    LaunchedEffect(request.licenseKey, request.marketplaceUrl, request.token) {
        val meta = marketplace.fetchPluginMetadata(request.licenseKey, request.marketplaceUrl)
        state = if (meta != null) {
            DeeplinkInstallState.Confirm(
                pluginId = meta.id,
                pluginName = meta.name,
                version = meta.version,
                author = meta.author,
                description = meta.description,
            )
        } else {
            DeeplinkInstallState.Error("Could not retrieve extension details from the marketplace.")
        }
    }

    fun startInstallation() {
        val confirm = state as? DeeplinkInstallState.Confirm
        state = DeeplinkInstallState.Installing
        scope.launch {
            try {
                val result = marketplace.installFromDeeplink(
                    licenseKey = request.licenseKey,
                    token = request.token,
                    marketplaceUrl = request.marketplaceUrl,
                    expectedPluginId = confirm?.pluginId?.takeIf { it.isNotBlank() },
                    expectedVersion = confirm?.version?.takeIf { it.isNotBlank() },
                )
                state = DeeplinkInstallState.Success(
                    result = result,
                    pluginName = result.plugin.descriptor.name,
                )
            } catch (e: Throwable) {
                e.printStackTrace()
                state = DeeplinkInstallState.Error(e.message ?: "Failed to install plugin.")
            }
        }
    }

    val current = state
    val dialogTitle = when (current) {
        is DeeplinkInstallState.Confirm, is DeeplinkInstallState.LoadingDetails -> "Install Extension?"
        is DeeplinkInstallState.Installing -> "Installing Extension"
        is DeeplinkInstallState.Success -> "Extension Installed"
        is DeeplinkInstallState.Error -> "Installation Failed"
    }

    val confirmLabel: String? = when (current) {
        is DeeplinkInstallState.Confirm -> "Install"
        is DeeplinkInstallState.Success -> {
            if (current.result.setupActions.singleOrNull() != null) "Run Setup" else "Done"
        }
        is DeeplinkInstallState.Error -> "Close"
        else -> null
    }

    val onConfirm: (() -> Unit)? = when (current) {
        is DeeplinkInstallState.Confirm -> { { startInstallation() } }
        is DeeplinkInstallState.Success -> {
            val singleAction = current.result.setupActions.singleOrNull()
            if (singleAction != null) {
                {
                    onDismiss()
                    onRunSetupInTerminal(singleAction.command)
                }
            } else {
                onDismiss
            }
        }
        is DeeplinkInstallState.Error -> onDismiss
        else -> null
    }

    val dismissLabel: String? = when (current) {
        is DeeplinkInstallState.Confirm -> "Cancel"
        is DeeplinkInstallState.Success -> if (current.result.setupActions.isNotEmpty()) "Later" else null
        else -> null
    }

    AppDialog(
        title = dialogTitle,
        icon = when (current) {
            is DeeplinkInstallState.Error -> Icons.Rounded.ErrorOutline
            is DeeplinkInstallState.Success -> Icons.Rounded.CheckCircle
            else -> Icons.Rounded.Extension
        },
        iconTint = when (current) {
            is DeeplinkInstallState.Error -> MaterialTheme.colorScheme.error
            is DeeplinkInstallState.Success -> semanticColors.success
            else -> MaterialTheme.colorScheme.primary
        },
        onDismissRequest = onDismiss,
        dismissible = current !is DeeplinkInstallState.Installing,
        confirmLabel = confirmLabel,
        onConfirm = onConfirm,
        dismissLabel = dismissLabel,
        onDismissClick = if (dismissLabel != null) onDismiss else null,
    ) {
        when (current) {
            is DeeplinkInstallState.LoadingDetails -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppLoadingIndicator(
                        contained = true,
                        size = 48.dp,
                        contentDescription = "Loading extension details",
                    )
                    Text(
                        "Loading extension details…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            is DeeplinkInstallState.Confirm -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = current.pluginName,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )
                    if (current.author.isNotBlank() || current.version.isNotBlank()) {
                        Text(
                            text = buildString {
                                if (current.version.isNotBlank()) append("v${current.version}")
                                if (current.version.isNotBlank() && current.author.isNotBlank()) append(" • ")
                                if (current.author.isNotBlank()) append("by ${current.author}")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (current.description.isNotBlank()) {
                        Text(
                            text = current.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ) {
                        Text(
                            text = "Do you want to download and activate this extension in Cosmic IDE?",
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            is DeeplinkInstallState.Installing -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppLoadingIndicator(
                        contained = true,
                        size = 48.dp,
                        contentDescription = "Installing extension",
                    )
                    Text(
                        "Connecting to Marketplace and installing…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            is DeeplinkInstallState.Success -> {
                val actions = current.result.setupActions
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "${current.pluginName} installed!",
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )
                    if (actions.isNotEmpty()) {
                        Text(
                            text = "Setup is required to configure tools for this extension. Running setup opens an interactive terminal session.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        actions.forEach { action ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.Terminal,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = action.label,
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                    }
                                    if (action.description.isNotBlank()) {
                                        Text(
                                            text = action.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (actions.size > 1) {
                                        Button(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 48.dp),
                                            shapes = ButtonDefaults.shapes(),
                                            onClick = {
                                                onDismiss()
                                                onRunSetupInTerminal(action.command)
                                            },
                                        ) {
                                            Text(action.label)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "The extension is now active and ready to use.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            is DeeplinkInstallState.Error -> {
                Text(
                    text = current.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
