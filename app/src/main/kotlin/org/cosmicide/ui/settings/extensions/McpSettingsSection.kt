/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.settings.extensions

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.cosmicide.mcp.McpAuthConfig
import org.cosmicide.mcp.McpConnectionState
import org.cosmicide.mcp.McpPrompt
import org.cosmicide.mcp.McpResource
import org.cosmicide.mcp.McpServerConfig
import org.cosmicide.mcp.McpServerStatus
import org.cosmicide.mcp.McpTool
import org.cosmicide.mcp.McpTransportConfig
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.ui.components.AppDialog
import java.util.UUID

@Composable
fun McpSettingsSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mcpClient = CosmicPluginHost.mcpClient
    val mcpServer = CosmicPluginHost.mcpServer

    val serverInfo by mcpServer.serverInfo.collectAsStateWithLifecycle()
    val externalServers by mcpClient.servers.collectAsStateWithLifecycle()

    var editingConfig by remember { mutableStateOf<McpServerConfig?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Hub, contentDescription = null)
                            Column {
                                Text(
                                    text = "Cosmic IDE MCP Server",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (serverInfo.running) {
                                        "Listening on ${serverInfo.endpointUrl}"
                                    } else {
                                        "Stopped (loopback 127.0.0.1)"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = serverInfo.running,
                            onCheckedChange = { enable ->
                                scope.launch {
                                    if (enable) mcpServer.start() else mcpServer.stop()
                                }
                            }
                        )
                    }

                    if (serverInfo.running) {
                        Text(
                            text = "${serverInfo.toolCount} tools • ${serverInfo.resourceCount} resources • ${serverInfo.promptCount} prompts",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    copyToClipboard(context, "MCP Token", serverInfo.authToken)
                                }
                            ) {
                                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Token")
                            }
                            OutlinedButton(
                                onClick = {
                                    val snippet = """
                                        {
                                          "type": "http",
                                          "url": "${serverInfo.endpointUrl}",
                                          "headers": {
                                            "Authorization": "Bearer ${serverInfo.authToken}"
                                          }
                                        }
                                    """.trimIndent()
                                    copyToClipboard(context, "MCP Config", snippet)
                                }
                            ) {
                                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy JSON")
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "External MCP Servers (${externalServers.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Button(onClick = {
                    editingConfig = null
                    showAddDialog = true
                }) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Server")
                }
            }
        }

        if (externalServers.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No external MCP servers configured yet. Add a stdio command (e.g. npx/uvx) or a remote Streamable HTTP server.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(externalServers, key = { it.config.id }) { status ->
                McpServerCard(
                    status = status,
                    onConnectToggle = {
                        scope.launch {
                            if (status.state == McpConnectionState.CONNECTED) {
                                mcpClient.disconnect(status.config.id)
                            } else {
                                mcpClient.connect(status.config.id)
                            }
                        }
                    },
                    onOAuthSignIn = {
                        scope.launch {
                            val res = mcpClient.startOAuthFlow(status.config.id)
                            if (res.isSuccess) {
                                mcpClient.connect(status.config.id)
                            } else {
                                Toast.makeText(
                                    context,
                                    "OAuth failed: ${res.exceptionOrNull()?.message}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    },
                    onEdit = {
                        editingConfig = status.config
                        showAddDialog = true
                    },
                    onDelete = {
                        mcpClient.removeConfig(status.config.id)
                    }
                )
            }
        }
    }

    if (showAddDialog) {
        McpServerEditDialog(
            initial = editingConfig,
            onDismiss = { showAddDialog = false },
            onSave = { config ->
                mcpClient.saveConfig(config)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun McpServerCard(
    status: McpServerStatus,
    onConnectToggle: () -> Unit,
    onOAuthSignIn: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var tools by remember(status.config.id, status.state) { mutableStateOf<List<McpTool>>(emptyList()) }
    var resources by remember(status.config.id, status.state) { mutableStateOf<List<McpResource>>(emptyList()) }
    var prompts by remember(status.config.id, status.state) { mutableStateOf<List<McpPrompt>>(emptyList()) }

    LaunchedEffect(expanded, status.state) {
        if (expanded && status.state == McpConnectionState.CONNECTED) {
            tools = CosmicPluginHost.mcpClient.listTools(status.config.id).map { it.tool }
            resources = CosmicPluginHost.mcpClient.listResources(status.config.id).getOrDefault(emptyList())
            prompts = CosmicPluginHost.mcpClient.listPrompts(status.config.id).getOrDefault(emptyList())
        }
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = status.config.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                    val endpointSummary = when (val t = status.config.transport) {
                        is McpTransportConfig.Stdio -> "${t.command} ${t.args.joinToString(" ")}".trim()
                        is McpTransportConfig.StreamableHttp -> t.url
                    }
                    Text(
                        text = endpointSummary,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onConnectToggle) {
                        Icon(
                            imageVector = if (status.state == McpConnectionState.CONNECTED) {
                                Icons.Rounded.Stop
                            } else {
                                Icons.Rounded.PlayArrow
                            },
                            contentDescription = if (status.state == McpConnectionState.CONNECTED) "Disconnect" else "Connect"
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete")
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val badge = when (status.state) {
                    McpConnectionState.CONNECTED -> "Connected (${status.protocolVersion ?: ""})"
                    McpConnectionState.CONNECTING -> "Connecting…"
                    McpConnectionState.AUTH_REQUIRED -> "Sign-in Required"
                    McpConnectionState.ERROR -> "Error"
                    McpConnectionState.DISCONNECTED -> "Disconnected"
                }
                AssistChip(onClick = {}, label = { Text(badge) })

                val isOAuth = (status.config.transport as? McpTransportConfig.StreamableHttp)
                    ?.auth is McpAuthConfig.OAuth2
                if (isOAuth) {
                    OutlinedButton(onClick = onOAuthSignIn) {
                        Icon(Icons.Rounded.Key, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sign In")
                    }
                }
            }

            status.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (status.state == McpConnectionState.CONNECTED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${status.toolsCount} tools • ${status.resourcesCount} resources • ${status.promptsCount} prompts",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "Hide" else "Inspect")
                        Icon(
                            if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null
                        )
                    }
                }

                if (expanded) {
                    HorizontalDivider()
                    if (tools.isNotEmpty()) {
                        Text("Tools", style = MaterialTheme.typography.labelLarge)
                        tools.forEach { t ->
                            Text(
                                text = "• ${t.name}${t.description?.let { " — $it" }.orEmpty()}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (resources.isNotEmpty()) {
                        Text("Resources", style = MaterialTheme.typography.labelLarge)
                        resources.forEach { r ->
                            Text("• ${r.name} (${r.uri})", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (prompts.isNotEmpty()) {
                        Text("Prompts", style = MaterialTheme.typography.labelLarge)
                        prompts.forEach { p ->
                            Text("• ${p.name}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun McpServerEditDialog(
    initial: McpServerConfig?,
    onDismiss: () -> Unit,
    onSave: (McpServerConfig) -> Unit
) {
    val initialHttp = initial?.transport as? McpTransportConfig.StreamableHttp
    val initialStdio = initial?.transport as? McpTransportConfig.Stdio

    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var isHttp by remember { mutableStateOf(initialHttp != null || initial == null) }
    var url by remember { mutableStateOf(initialHttp?.url.orEmpty()) }
    var command by remember { mutableStateOf(initialStdio?.command.orEmpty()) }
    var argsText by remember { mutableStateOf(initialStdio?.args?.joinToString(" ").orEmpty()) }
    var authMode by remember {
        mutableStateOf(
            when (initialHttp?.auth) {
                is McpAuthConfig.BearerToken -> "bearer"
                is McpAuthConfig.OAuth2 -> "oauth"
                else -> "none"
            }
        )
    }
    var bearerToken by remember {
        mutableStateOf((initialHttp?.auth as? McpAuthConfig.BearerToken)?.token.orEmpty())
    }
    var oauthClientId by remember {
        mutableStateOf((initialHttp?.auth as? McpAuthConfig.OAuth2)?.clientId.orEmpty())
    }
    var oauthScopes by remember {
        mutableStateOf((initialHttp?.auth as? McpAuthConfig.OAuth2)?.scopes?.joinToString(" ").orEmpty())
    }

    AppDialog(
        title = if (initial == null) "Add MCP Server" else "Edit MCP Server",
        onDismissRequest = onDismiss,
        confirmLabel = "Save",
        onConfirm = {
            if (name.isBlank()) return@AppDialog
            val transport = if (isHttp) {
                val auth = when (authMode) {
                    "bearer" -> McpAuthConfig.BearerToken(bearerToken.trim())
                    "oauth" -> McpAuthConfig.OAuth2(
                        clientId = oauthClientId.trim(),
                        scopes = oauthScopes.split(' ').map { it.trim() }.filter { it.isNotEmpty() }
                    )
                    else -> McpAuthConfig.None
                }
                McpTransportConfig.StreamableHttp(url = url.trim(), auth = auth)
            } else {
                McpTransportConfig.Stdio(
                    command = command.trim(),
                    args = argsText.split(' ').map { it.trim() }.filter { it.isNotEmpty() }
                )
            }
            onSave(
                McpServerConfig(
                    id = initial?.id ?: UUID.randomUUID().toString().take(8),
                    name = name.trim(),
                    enabled = true,
                    transport = transport
                )
            )
        },
        dismissLabel = "Cancel",
        onDismissClick = onDismiss
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Server Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = isHttp,
                    onClick = { isHttp = true },
                    label = { Text("Streamable HTTP") }
                )
                FilterChip(
                    selected = !isHttp,
                    onClick = { isHttp = false },
                    label = { Text("Stdio Process") }
                )
            }

            if (isHttp) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Endpoint URL") },
                    placeholder = { Text("https://example.com/mcp") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = authMode == "none",
                        onClick = { authMode = "none" },
                        label = { Text("No Auth") }
                    )
                    FilterChip(
                        selected = authMode == "bearer",
                        onClick = { authMode = "bearer" },
                        label = { Text("Bearer") }
                    )
                    FilterChip(
                        selected = authMode == "oauth",
                        onClick = { authMode = "oauth" },
                        label = { Text("OAuth 2.1") }
                    )
                }
                if (authMode == "bearer") {
                    OutlinedTextField(
                        value = bearerToken,
                        onValueChange = { bearerToken = it },
                        label = { Text("Bearer Token") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (authMode == "oauth") {
                    OutlinedTextField(
                        value = oauthClientId,
                        onValueChange = { oauthClientId = it },
                        label = { Text("Client ID (optional if DCR supported)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = oauthScopes,
                        onValueChange = { oauthScopes = it },
                        label = { Text("Scopes (space-separated)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    label = { Text("Command") },
                    placeholder = { Text("npx") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = argsText,
                    onValueChange = { argsText = it },
                    label = { Text("Arguments") },
                    placeholder = { Text("-y @modelcontextprotocol/server-filesystem .") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}
