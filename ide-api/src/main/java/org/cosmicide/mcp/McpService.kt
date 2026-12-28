/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.ExtensionPoint

/**
 * Host MCP client service managing external MCP server connections and exposing their
 * tools, resources, prompts, and completions to plugins.
 */
interface McpClientService {
    val servers: StateFlow<List<McpServerStatus>>
    val toolsChanged: Flow<String>
    val resourceUpdates: Flow<Pair<String, String>>

    fun listConfigs(): List<McpServerConfig>
    fun saveConfig(config: McpServerConfig)
    fun removeConfig(serverId: String)

    suspend fun connect(serverId: String): Result<McpServerStatus>
    suspend fun disconnect(serverId: String)
    suspend fun reconnectAll()

    suspend fun startOAuthFlow(serverId: String): Result<Unit>
    fun clearOAuthTokens(serverId: String)

    suspend fun listTools(serverId: String? = null): List<NamespacedMcpTool>
    suspend fun callTool(
        serverId: String,
        toolName: String,
        arguments: JsonObject = JsonObject(emptyMap())
    ): Result<McpToolResult>

    suspend fun listResources(serverId: String): Result<List<McpResource>>
    suspend fun listResourceTemplates(serverId: String): Result<List<McpResourceTemplate>>
    suspend fun readResource(serverId: String, uri: String): Result<List<McpResourceContent>>
    suspend fun subscribeResource(serverId: String, uri: String): Result<Unit>
    suspend fun unsubscribeResource(serverId: String, uri: String): Result<Unit>

    suspend fun listPrompts(serverId: String): Result<List<McpPrompt>>
    suspend fun getPrompt(
        serverId: String,
        name: String,
        arguments: Map<String, String> = emptyMap()
    ): Result<McpPromptResult>

    suspend fun complete(
        serverId: String,
        refType: String,
        refName: String,
        argumentName: String,
        argumentValue: String
    ): Result<McpCompletionResult>
}

/**
 * Definition of a tool hosted by Cosmic IDE's built-in MCP server.
 */
data class McpRegisteredTool(
    val tool: McpTool,
    val handler: suspend (JsonObject) -> McpToolResult
)

/**
 * Definition of a resource hosted by Cosmic IDE's built-in MCP server.
 */
data class McpRegisteredResource(
    val resource: McpResource,
    val reader: suspend () -> List<McpResourceContent>
)

/**
 * Definition of a prompt hosted by Cosmic IDE's built-in MCP server.
 */
data class McpRegisteredPrompt(
    val prompt: McpPrompt,
    val renderer: suspend (Map<String, String>) -> McpPromptResult
)

/**
 * Host MCP server service exposing IDE capabilities and plugin-contributed tools/resources/prompts
 * over a local loopback Streamable HTTP endpoint.
 */
interface McpServerService {
    val serverInfo: StateFlow<McpIdeServerInfo>

    suspend fun start(): Result<McpIdeServerInfo>
    suspend fun stop()

    fun registerTool(tool: McpRegisteredTool): Disposable
    fun registerResource(resource: McpRegisteredResource): Disposable
    fun registerPrompt(prompt: McpRegisteredPrompt): Disposable
}

/**
 * Extension point allowing plugins to contribute tools, resources, and prompts to Cosmic IDE's
 * built-in MCP server.
 */
interface McpToolProvider : ConfigurableExtension {
    fun tools(): List<McpRegisteredTool> = emptyList()
    fun resources(): List<McpRegisteredResource> = emptyList()
    fun prompts(): List<McpRegisteredPrompt> = emptyList()
}

object McpExtensionPoints {
    @JvmField
    val MCP_TOOL_PROVIDER = ExtensionPoint(
        "org.cosmicide.mcp.toolProvider",
        McpToolProvider::class.java
    )
}
