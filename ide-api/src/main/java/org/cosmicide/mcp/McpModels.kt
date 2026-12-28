/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Supported Model Context Protocol (MCP) revision identifiers.
 */
object McpProtocolVersions {
    const val LATEST = "2026-07-28"
    const val LEGACY_2025_11_25 = "2025-11-25"
    const val LEGACY_2025_03_26 = "2025-03-26"

    val SUPPORTED: List<String> = listOf(
        LATEST,
        LEGACY_2025_11_25,
        LEGACY_2025_03_26
    )
}

/**
 * Authentication strategy for Streamable HTTP MCP servers.
 */
@Serializable
sealed interface McpAuthConfig {
    @Serializable
    @SerialName("none")
    data object None : McpAuthConfig

    @Serializable
    @SerialName("bearer")
    data class BearerToken(
        val token: String = ""
    ) : McpAuthConfig

    @Serializable
    @SerialName("headers")
    data class StaticHeaders(
        val headers: Map<String, String> = emptyMap()
    ) : McpAuthConfig

    @Serializable
    @SerialName("oauth2")
    data class OAuth2(
        val clientId: String = "",
        val scopes: List<String> = emptyList(),
        val authorizationServerUrl: String = "",
        val redirectUri: String = "cosmic://mcp-oauth/callback"
    ) : McpAuthConfig
}

/**
 * Transport configuration for an external MCP server.
 */
@Serializable
sealed interface McpTransportConfig {
    @Serializable
    @SerialName("stdio")
    data class Stdio(
        val command: String,
        val args: List<String> = emptyList(),
        val env: Map<String, String> = emptyMap(),
        val workingDirectory: String? = null
    ) : McpTransportConfig

    @Serializable
    @SerialName("streamable_http")
    data class StreamableHttp(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val auth: McpAuthConfig = McpAuthConfig.None
    ) : McpTransportConfig
}

/**
 * Persisted configuration for an external MCP server connection.
 */
@Serializable
data class McpServerConfig(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val transport: McpTransportConfig,
    val autoConnect: Boolean = true,
    val timeoutMs: Long = 30_000L
) {
    init {
        require(id.isNotBlank()) { "MCP server id must not be blank" }
        require(name.isNotBlank()) { "MCP server name must not be blank" }
    }
}

enum class McpConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    AUTH_REQUIRED,
    ERROR
}

/**
 * Runtime status snapshot for a configured external MCP server.
 */
data class McpServerStatus(
    val config: McpServerConfig,
    val state: McpConnectionState,
    val protocolVersion: String? = null,
    val serverName: String? = null,
    val serverVersion: String? = null,
    val toolsCount: Int = 0,
    val resourcesCount: Int = 0,
    val promptsCount: Int = 0,
    val lastError: String? = null
)

@Serializable
data class McpToolAnnotations(
    val title: String? = null,
    val readOnlyHint: Boolean? = null,
    val destructiveHint: Boolean? = null,
    val idempotentHint: Boolean? = null,
    val openWorldHint: Boolean? = null
)

@Serializable
data class McpTool(
    val name: String,
    val description: String? = null,
    val inputSchema: JsonObject = JsonObject(emptyMap()),
    val outputSchema: JsonObject? = null,
    val annotations: McpToolAnnotations? = null
)

data class NamespacedMcpTool(
    val serverId: String,
    val serverName: String,
    val tool: McpTool
) {
    val qualifiedName: String
        get() = "mcp__${serverId}__${tool.name}"
}

@Serializable
sealed interface McpContent {
    @Serializable
    @SerialName("text")
    data class Text(
        val text: String
    ) : McpContent

    @Serializable
    @SerialName("image")
    data class Image(
        val data: String,
        val mimeType: String
    ) : McpContent

    @Serializable
    @SerialName("audio")
    data class Audio(
        val data: String,
        val mimeType: String
    ) : McpContent

    @Serializable
    @SerialName("resource_link")
    data class ResourceLink(
        val uri: String,
        val name: String? = null,
        val description: String? = null,
        val mimeType: String? = null
    ) : McpContent

    @Serializable
    @SerialName("resource")
    data class EmbeddedResource(
        val resource: McpResourceContent
    ) : McpContent
}

@Serializable
data class McpToolResult(
    val content: List<McpContent> = emptyList(),
    val isError: Boolean = false,
    val structuredContent: JsonElement? = null
) {
    fun plainText(): String = content.joinToString("\n") { item ->
        when (item) {
            is McpContent.Text -> item.text
            is McpContent.ResourceLink -> "[Resource: ${item.uri}]"
            is McpContent.EmbeddedResource -> item.resource.text ?: "[Binary resource: ${item.resource.uri}]"
            is McpContent.Image -> "[Image: ${item.mimeType}]"
            is McpContent.Audio -> "[Audio: ${item.mimeType}]"
        }
    }
}

@Serializable
data class McpResource(
    val uri: String,
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val mimeType: String? = null,
    val size: Long? = null
)

@Serializable
data class McpResourceTemplate(
    val uriTemplate: String,
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val mimeType: String? = null
)

@Serializable
data class McpResourceContent(
    val uri: String,
    val mimeType: String? = null,
    val text: String? = null,
    val blob: String? = null
)

@Serializable
data class McpPromptArgument(
    val name: String,
    val description: String? = null,
    val required: Boolean = false
)

@Serializable
data class McpPrompt(
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val arguments: List<McpPromptArgument> = emptyList()
)

@Serializable
data class McpPromptMessage(
    val role: String,
    val content: McpContent
)

@Serializable
data class McpPromptResult(
    val description: String? = null,
    val messages: List<McpPromptMessage> = emptyList()
)

@Serializable
data class McpCompletionResult(
    val values: List<String> = emptyList(),
    val total: Int? = null,
    val hasMore: Boolean = false
)

/**
 * Runtime metadata for Cosmic IDE's built-in loopback MCP server.
 */
data class McpIdeServerInfo(
    val running: Boolean,
    val host: String = "127.0.0.1",
    val port: Int = 0,
    val endpointUrl: String = "",
    val authToken: String = "",
    val toolCount: Int = 0,
    val resourceCount: Int = 0,
    val promptCount: Int = 0
)
