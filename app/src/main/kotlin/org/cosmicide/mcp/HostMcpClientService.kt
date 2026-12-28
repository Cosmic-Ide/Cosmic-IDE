/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.cosmicide.project.ToolProcessService
import org.cosmicide.ui.UserInteractionService
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Host implementation of [McpClientService] managing external MCP server configs,
 * stdio/Streamable-HTTP sessions, OAuth 2.1 tokens, and tool/resource/prompt queries.
 */
class HostMcpClientService(
    private val context: Context?,
    private val storageFile: File,
    private val toolProcessServiceProvider: () -> ToolProcessService,
    private val activeProjectRootProvider: () -> File?,
    private val userInteractionProvider: () -> UserInteractionService? = { null }
) : McpClientService {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
    private val secretPrefs = context?.getSharedPreferences("cosmic_mcp_secrets", Context.MODE_PRIVATE)
    val oauthManager = McpOAuthManager(context)

    private val connectMutex = Mutex()
    private val configs = linkedMapOf<String, McpServerConfig>()
    private val sessions = ConcurrentHashMap<String, McpClientSession>()
    private val cachedTools = ConcurrentHashMap<String, List<McpTool>>()
    private val statuses = ConcurrentHashMap<String, McpServerStatus>()

    private val _servers = MutableStateFlow<List<McpServerStatus>>(emptyList())
    override val servers: StateFlow<List<McpServerStatus>> = _servers.asStateFlow()

    private val _toolsChanged = MutableSharedFlow<String>(
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val toolsChanged: Flow<String> = _toolsChanged.asSharedFlow()

    private val _resourceUpdates = MutableSharedFlow<Pair<String, String>>(
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val resourceUpdates: Flow<Pair<String, String>> = _resourceUpdates.asSharedFlow()

    init {
        loadConfigsFromDisk()
    }

    suspend fun handleOAuthCallback(uri: Uri): Boolean = oauthManager.handleCallback(uri)

    override fun listConfigs(): List<McpServerConfig> = synchronized(configs) {
        configs.values.toList()
    }

    override fun saveConfig(config: McpServerConfig) {
        synchronized(configs) {
            configs[config.id] = config
            saveSecrets(config)
            persistConfigsLocked()
            val prev = statuses[config.id]
            statuses[config.id] = prev?.copy(config = config) ?: McpServerStatus(
                config = config,
                state = McpConnectionState.DISCONNECTED
            )
            emitStatusesLocked()
        }
    }

    override fun removeConfig(serverId: String) {
        sessions.remove(serverId)?.close()
        cachedTools.remove(serverId)
        oauthManager.clearTokens(serverId)
        secretPrefs?.edit {
            remove("bearer_$serverId")
            remove("headers_$serverId")
        }
        synchronized(configs) {
            configs.remove(serverId)
            statuses.remove(serverId)
            persistConfigsLocked()
            emitStatusesLocked()
        }
    }

    override suspend fun connect(serverId: String): Result<McpServerStatus> = connectMutex.withLock {
        val config = synchronized(configs) { configs[serverId] }
            ?: return Result.failure(IllegalArgumentException("Unknown MCP server: $serverId"))

        sessions.remove(serverId)?.close()
        cachedTools.remove(serverId)
        updateStatus(config, McpConnectionState.CONNECTING)

        return runCatching {
            val transport = createTransport(config)
            val session = McpClientSession(
                serverId = serverId,
                transport = transport,
                timeoutMs = config.timeoutMs,
                activeProjectRootProvider = activeProjectRootProvider,
                userInteraction = userInteractionProvider()
            )
            session.connect()
            sessions[serverId] = session

            scope.launch {
                session.toolsChanged.collect {
                    runCatching { cachedTools[serverId] = session.listTools() }
                    _toolsChanged.tryEmit(serverId)
                }
            }
            scope.launch {
                session.resourceUpdates.collect { uri ->
                    _resourceUpdates.tryEmit(serverId to uri)
                }
            }

            val tools = runCatching { session.listTools() }.getOrDefault(emptyList())
            val resourcesCount = runCatching { session.listResources().size }.getOrDefault(0)
            val promptsCount = runCatching { session.listPrompts().size }.getOrDefault(0)
            cachedTools[serverId] = tools
            _toolsChanged.tryEmit(serverId)

            McpServerStatus(
                config = config,
                state = McpConnectionState.CONNECTED,
                protocolVersion = session.negotiatedVersion,
                serverName = session.serverName,
                serverVersion = session.serverVersion,
                toolsCount = tools.size,
                resourcesCount = resourcesCount,
                promptsCount = promptsCount
            ).also { status ->
                synchronized(configs) {
                    statuses[serverId] = status
                    emitStatusesLocked()
                }
            }
        }.onFailure { err ->
            val state = if (err is McpUnauthorizedException) {
                McpConnectionState.AUTH_REQUIRED
            } else {
                McpConnectionState.ERROR
            }
            updateStatus(config, state, err.message)
        }
    }

    override suspend fun disconnect(serverId: String) {
        sessions.remove(serverId)?.close()
        cachedTools.remove(serverId)
        val config = synchronized(configs) { configs[serverId] } ?: return
        updateStatus(config, McpConnectionState.DISCONNECTED)
        _toolsChanged.tryEmit(serverId)
    }

    override suspend fun reconnectAll() {
        val autoServers = listConfigs().filter { it.enabled && it.autoConnect }
        for (cfg in autoServers) {
            connect(cfg.id)
        }
    }

    override suspend fun startOAuthFlow(serverId: String): Result<Unit> {
        val config = synchronized(configs) { configs[serverId] }
            ?: return Result.failure(IllegalArgumentException("Unknown MCP server: $serverId"))
        val http = config.transport as? McpTransportConfig.StreamableHttp
            ?: return Result.failure(IllegalStateException("OAuth is only supported for HTTP MCP servers"))
        val oauth = http.auth as? McpAuthConfig.OAuth2
            ?: return Result.failure(IllegalStateException("Server is not configured for OAuth 2.1"))
        return oauthManager.startAuthorization(serverId, http.url, oauth).map { }
    }

    override fun clearOAuthTokens(serverId: String) {
        oauthManager.clearTokens(serverId)
    }

    override suspend fun listTools(serverId: String?): List<NamespacedMcpTool> {
        val targetIds = if (serverId != null) listOf(serverId) else sessions.keys.toList()
        val result = mutableListOf<NamespacedMcpTool>()
        for (id in targetIds) {
            val session = sessions[id] ?: continue
            val config = synchronized(configs) { configs[id] } ?: continue
            val tools = cachedTools[id] ?: runCatching { session.listTools() }.getOrDefault(emptyList())
                .also { cachedTools[id] = it }
            tools.forEach { tool ->
                result += NamespacedMcpTool(serverId = id, serverName = config.name, tool = tool)
            }
        }
        return result
    }

    override suspend fun callTool(
        serverId: String,
        toolName: String,
        arguments: JsonObject
    ): Result<McpToolResult> = runCatching {
        val session = sessions[serverId] ?: error("MCP server '$serverId' is not connected")
        session.callTool(toolName, arguments)
    }

    override suspend fun listResources(serverId: String): Result<List<McpResource>> = runCatching {
        val session = sessions[serverId] ?: error("MCP server '$serverId' is not connected")
        session.listResources()
    }

    override suspend fun listResourceTemplates(serverId: String): Result<List<McpResourceTemplate>> =
        runCatching {
            val session = sessions[serverId] ?: error("MCP server '$serverId' is not connected")
            session.listResourceTemplates()
        }

    override suspend fun readResource(serverId: String, uri: String): Result<List<McpResourceContent>> =
        runCatching {
            val session = sessions[serverId] ?: error("MCP server '$serverId' is not connected")
            session.readResource(uri)
        }

    override suspend fun subscribeResource(serverId: String, uri: String): Result<Unit> = runCatching {
        val session = sessions[serverId] ?: error("MCP server '$serverId' is not connected")
        session.subscribeResource(uri)
    }

    override suspend fun unsubscribeResource(serverId: String, uri: String): Result<Unit> = runCatching {
        val session = sessions[serverId] ?: error("MCP server '$serverId' is not connected")
        session.unsubscribeResource(uri)
    }

    override suspend fun listPrompts(serverId: String): Result<List<McpPrompt>> = runCatching {
        val session = sessions[serverId] ?: error("MCP server '$serverId' is not connected")
        session.listPrompts()
    }

    override suspend fun getPrompt(
        serverId: String,
        name: String,
        arguments: Map<String, String>
    ): Result<McpPromptResult> = runCatching {
        val session = sessions[serverId] ?: error("MCP server '$serverId' is not connected")
        session.getPrompt(name, arguments)
    }

    override suspend fun complete(
        serverId: String,
        refType: String,
        refName: String,
        argumentName: String,
        argumentValue: String
    ): Result<McpCompletionResult> = runCatching {
        val session = sessions[serverId] ?: error("MCP server '$serverId' is not connected")
        session.complete(refType, refName, argumentName, argumentValue)
    }

    private fun createTransport(config: McpServerConfig): McpTransport {
        return when (val t = config.transport) {
            is McpTransportConfig.Stdio -> {
                val root = activeProjectRootProvider()
                    ?: context?.filesDir
                    ?: File(".")
                StdioMcpTransport(
                    config = t,
                    workingDirectory = root,
                    toolProcessService = toolProcessServiceProvider()
                ).also { it.start() }
            }
            is McpTransportConfig.StreamableHttp -> {
                StreamableHttpMcpTransport(
                    serverId = config.id,
                    config = t,
                    timeoutMs = config.timeoutMs,
                    tokenProvider = { id ->
                        val oauth = t.auth as? McpAuthConfig.OAuth2 ?: return@StreamableHttpMcpTransport null
                        oauthManager.getValidAccessToken(id, t.url, oauth)
                    }
                )
            }
        }
    }

    private fun updateStatus(
        config: McpServerConfig,
        state: McpConnectionState,
        error: String? = null
    ) {
        synchronized(configs) {
            statuses[config.id] = McpServerStatus(
                config = config,
                state = state,
                lastError = error
            )
            emitStatusesLocked()
        }
    }

    private fun emitStatusesLocked() {
        _servers.value = configs.keys.mapNotNull { statuses[it] }
    }

    private fun saveSecrets(config: McpServerConfig) {
        val prefs = secretPrefs ?: return
        val http = config.transport as? McpTransportConfig.StreamableHttp ?: return
        prefs.edit {
            when (val auth = http.auth) {
                is McpAuthConfig.BearerToken -> putString("bearer_${config.id}", auth.token)
                is McpAuthConfig.StaticHeaders -> putString(
                    "headers_${config.id}",
                    json.encodeToString(MapSerializer(String.serializer(), String.serializer()), auth.headers)
                )
                else -> Unit
            }
        }
    }

    private fun restoreSecrets(config: McpServerConfig): McpServerConfig {
        val prefs = secretPrefs ?: return config
        val http = config.transport as? McpTransportConfig.StreamableHttp ?: return config
        val restoredAuth = when (val auth = http.auth) {
            is McpAuthConfig.BearerToken -> {
                val token = auth.token.ifBlank { prefs.getString("bearer_${config.id}", "").orEmpty() }
                auth.copy(token = token)
            }
            is McpAuthConfig.StaticHeaders -> {
                val raw = prefs.getString("headers_${config.id}", null)
                val headers = if (auth.headers.isNotEmpty() || raw.isNullOrBlank()) {
                    auth.headers
                } else {
                    runCatching {
                        json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), raw)
                    }.getOrDefault(emptyMap())
                }
                auth.copy(headers = headers)
            }
            else -> auth
        }
        return config.copy(transport = http.copy(auth = restoredAuth))
    }

    private fun stripSecretsForDisk(config: McpServerConfig): McpServerConfig {
        if (secretPrefs == null) return config
        val http = config.transport as? McpTransportConfig.StreamableHttp ?: return config
        val strippedAuth = when (val auth = http.auth) {
            is McpAuthConfig.BearerToken -> auth.copy(token = "")
            is McpAuthConfig.StaticHeaders -> auth.copy(headers = emptyMap())
            else -> auth
        }
        return config.copy(transport = http.copy(auth = strippedAuth))
    }

    private fun loadConfigsFromDisk() {
        if (!storageFile.isFile) return
        runCatching {
            val list = json.decodeFromString(
                ListSerializer(McpServerConfig.serializer()),
                storageFile.readText(Charsets.UTF_8)
            )
            synchronized(configs) {
                list.forEach { raw ->
                    val restored = restoreSecrets(raw)
                    configs[restored.id] = restored
                    statuses[restored.id] = McpServerStatus(
                        config = restored,
                        state = McpConnectionState.DISCONNECTED
                    )
                }
                emitStatusesLocked()
            }
        }.onFailure {
            Log.w(TAG, "Failed to load MCP server configs", it)
        }
    }

    private fun persistConfigsLocked() {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val sanitized = configs.values.map(::stripSecretsForDisk)
            storageFile.writeText(
                json.encodeToString(ListSerializer(McpServerConfig.serializer()), sanitized),
                Charsets.UTF_8
            )
        }.onFailure {
            Log.w(TAG, "Failed to persist MCP server configs", it)
        }
    }

    private companion object {
        const val TAG = "HostMcpClientService"
    }
}
