/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 */

package org.cosmicide.ui.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import org.cosmicide.plugin.PluginInstallResult
import org.cosmicide.plugin.PluginMarketplace

data class DeeplinkInstallRequest(
    val licenseKey: String,
    val token: String,
    val marketplaceUrl: String
)

sealed interface DeeplinkInstallState {
    data class Confirm(
        val pluginId: String,
        val pluginName: String,
        val version: String,
        val author: String,
        val description: String
    ) : DeeplinkInstallState

    data object LoadingDetails : DeeplinkInstallState

    data object Installing : DeeplinkInstallState

    data class Success(
        val result: PluginInstallResult,
        val pluginName: String
    ) : DeeplinkInstallState

    data class Error(val message: String) : DeeplinkInstallState
}

@Composable
fun PluginDeeplinkInstallDialog(
    request: DeeplinkInstallRequest,
    marketplace: PluginMarketplace,
    onDismiss: () -> Unit,
    onRunSetupInTerminal: (String) -> Unit
) {
    val scope = rememberCoroutineScope()

    var state by remember(request.licenseKey) {
        mutableStateOf<DeeplinkInstallState>(DeeplinkInstallState.LoadingDetails)
    }

    LaunchedEffect(request.licenseKey) {
        val meta = marketplace.fetchPluginMetadata(request.licenseKey, request.marketplaceUrl)
        if (meta != null) {
            state = DeeplinkInstallState.Confirm(
                pluginId = meta.id,
                pluginName = meta.name,
                version = meta.version,
                author = meta.author,
                description = meta.description
            )
        } else {
            state = DeeplinkInstallState.Error("Could not retrieve extension details from the marketplace.")
        }
    }

    fun startInstallation() {
        state = DeeplinkInstallState.Installing
        scope.launch {
            try {
                val result = marketplace.installFromDeeplink(
                    licenseKey = request.licenseKey,
                    token = request.token,
                    marketplaceUrl = request.marketplaceUrl
                )
                state = DeeplinkInstallState.Success(
                    result = result,
                    pluginName = result.plugin.descriptor.name
                )
            } catch (e: Throwable) {
                state = DeeplinkInstallState.Error(e.message ?: "Failed to install plugin.")
            }
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (state !is DeeplinkInstallState.Installing) {
                onDismiss()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.9f),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Rounded.Extension,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = when (state) {
                        is DeeplinkInstallState.Confirm, is DeeplinkInstallState.LoadingDetails -> "Install Extension?"
                        is DeeplinkInstallState.Installing -> "Installing Extension"
                        is DeeplinkInstallState.Success -> "Extension Installed"
                        is DeeplinkInstallState.Error -> "Installation Failed"
                    }
                )
            }
        },
        text = {
            when (val current = state) {
                is DeeplinkInstallState.LoadingDetails -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Loading extension details...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                is DeeplinkInstallState.Confirm -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = current.pluginName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (current.author.isNotBlank() || current.version.isNotBlank()) {
                            Text(
                                text = buildString {
                                    if (current.version.isNotBlank()) append("v${current.version}")
                                    if (current.version.isNotBlank() && current.author.isNotBlank()) append(" • ")
                                    if (current.author.isNotBlank()) append("by ${current.author}")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (current.description.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = current.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                        ) {
                            Text(
                                text = "Do you want to download and activate this extension in Cosmic IDE?",
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                is DeeplinkInstallState.Installing -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Connecting to Marketplace and installing...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                is DeeplinkInstallState.Success -> {
                    val actions = current.result.setupActions
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = "${current.pluginName} installed!",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (actions.isNotEmpty()) {
                            Text(
                                text = "Setup is required to configure tools for this extension. Running setup opens an interactive terminal session.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(2.dp))
                            actions.forEach { action ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                Icons.Rounded.Terminal,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = action.label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        if (action.description.isNotBlank()) {
                                            Text(
                                                text = action.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (actions.size > 1) {
                                            Spacer(Modifier.height(4.dp))
                                            Button(
                                                modifier = Modifier.fillMaxWidth(),
                                                onClick = {
                                                    onDismiss()
                                                    onRunSetupInTerminal(action.command)
                                                }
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
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is DeeplinkInstallState.Error -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            current.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (val current = state) {
                is DeeplinkInstallState.Confirm -> {
                    Button(onClick = { startInstallation() }) {
                        Text("Install")
                    }
                }

                is DeeplinkInstallState.Success -> {
                    val singleAction = current.result.setupActions.singleOrNull()
                    if (singleAction != null) {
                        Button(
                            onClick = {
                                onDismiss()
                                onRunSetupInTerminal(singleAction.command)
                            }
                        ) {
                            Text("Run Setup")
                        }
                    } else {
                        Button(onClick = onDismiss) {
                            Text("Done")
                        }
                    }
                }

                is DeeplinkInstallState.Error -> {
                    Button(onClick = onDismiss) {
                        Text("Close")
                    }
                }

                else -> {}
            }
        },
        dismissButton = {
            when (val current = state) {
                is DeeplinkInstallState.Confirm -> {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                }

                is DeeplinkInstallState.Success -> {
                    if (current.result.setupActions.isNotEmpty()) {
                        TextButton(onClick = onDismiss) {
                            Text("Later")
                        }
                    }
                }

                else -> {}
            }
        }
    )
}
