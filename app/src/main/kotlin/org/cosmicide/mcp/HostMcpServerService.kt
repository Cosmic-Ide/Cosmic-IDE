/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.ExtensionRegistry
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Host implementation of [McpServerService] hosting Cosmic IDE's built-in loopback
 * Streamable HTTP MCP server plus dynamic and plugin-contributed tools/resources/prompts.
 */
class HostMcpServerService(
    private val builtins: IdeMcpBuiltins,
    private val extensionRegistry: ExtensionRegistry? = null,
    private val isExtensionEnabled: (ConfigurableExtension) -> Boolean = { true }
) : McpServerService {

    private val extraTools = CopyOnWriteArrayList<McpRegisteredTool>()
    private val extraResources = CopyOnWriteArrayList<McpRegisteredResource>()
    private val extraPrompts = CopyOnWriteArrayList<McpRegisteredPrompt>()

    private val httpServer = LocalMcpHttpServer(
        toolsProvider = ::allTools,
        resourcesProvider = ::allResources,
        resourceTemplatesProvider = { builtins.resourceTemplates() },
        templateReader = builtins::readTemplateResource,
        promptsProvider = ::allPrompts
    )

    private val _serverInfo = MutableStateFlow(McpIdeServerInfo(running = false))
    override val serverInfo: StateFlow<McpIdeServerInfo> = _serverInfo.asStateFlow()

    override suspend fun start(): Result<McpIdeServerInfo> = runCatching {
        val port = httpServer.start()
        refreshInfo(running = true, port = port)
    }

    override suspend fun stop() {
        httpServer.stop()
        refreshInfo(running = false, port = 0)
    }

    override fun registerTool(tool: McpRegisteredTool): Disposable {
        extraTools += tool
        refreshInfoIfRunning()
        return Disposable {
            extraTools.remove(tool)
            refreshInfoIfRunning()
        }
    }

    override fun registerResource(resource: McpRegisteredResource): Disposable {
        extraResources += resource
        refreshInfoIfRunning()
        return Disposable {
            extraResources.remove(resource)
            refreshInfoIfRunning()
        }
    }

    override fun registerPrompt(prompt: McpRegisteredPrompt): Disposable {
        extraPrompts += prompt
        refreshInfoIfRunning()
        return Disposable {
            extraPrompts.remove(prompt)
            refreshInfoIfRunning()
        }
    }

    private fun pluginProviders(): List<McpToolProvider> =
        extensionRegistry?.extensions(McpExtensionPoints.MCP_TOOL_PROVIDER)
            ?.filter(isExtensionEnabled)
            .orEmpty()

    private fun allTools(): List<McpRegisteredTool> =
        builtins.tools() + extraTools + pluginProviders().flatMap { it.tools() }

    private fun allResources(): List<McpRegisteredResource> =
        builtins.resources() + extraResources + pluginProviders().flatMap { it.resources() }

    private fun allPrompts(): List<McpRegisteredPrompt> =
        builtins.prompts() + extraPrompts + pluginProviders().flatMap { it.prompts() }

    private fun refreshInfoIfRunning() {
        if (httpServer.isRunning) {
            refreshInfo(running = true, port = httpServer.port)
        }
    }

    private fun refreshInfo(running: Boolean, port: Int): McpIdeServerInfo {
        val info = McpIdeServerInfo(
            running = running,
            host = "127.0.0.1",
            port = port,
            endpointUrl = if (running) "http://127.0.0.1:$port/mcp" else "",
            authToken = if (running) httpServer.authToken else "",
            toolCount = allTools().size,
            resourceCount = allResources().size,
            promptCount = allPrompts().size
        )
        _serverInfo.value = info
        return info
    }
}
