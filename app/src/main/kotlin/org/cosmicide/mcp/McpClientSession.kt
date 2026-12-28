/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.cosmicide.ui.UserInteractionService
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Dual-era MCP client session supporting both `2026-07-28` (stateless per-request `_meta` +
 * `server/discover`) and `2025-11-25` / `2025-03-26` (`initialize` + `notifications/initialized`).
 */
class McpClientSession(
    private val serverId: String,
    private val transport: McpTransport,
    private val timeoutMs: Long = 30_000L,
    private val activeProjectRootProvider: () -> File? = { null },
    private val userInteraction: UserInteractionService? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nextId = AtomicLong(1L)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<McpJsonRpc.IncomingMessage>>()

    private val _toolsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val toolsChanged: Flow<Unit> = _toolsChanged.asSharedFlow()

    private val _resourceUpdates = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val resourceUpdates: Flow<String> = _resourceUpdates.asSharedFlow()

    @Volatile
    var negotiatedVersion: String = McpProtocolVersions.LATEST
        private set

    @Volatile
    var isLegacyEra: Boolean = false
        private set

    @Volatile
    var serverName: String? = null
        private set

    @Volatile
    var serverVersion: String? = null
        private set

    init {
        scope.launch {
            transport.incoming.collect { msg ->
                when {
                    msg.isResponse -> {
                        val id = msg.id?.jsonPrimitive?.longOrNull
                        if (id != null) {
                            pending.remove(id)?.complete(msg)
                        }
                    }
                    msg.isRequest -> handleIncomingServerRequest(msg)
                    msg.isNotification -> handleIncomingNotification(msg)
                }
            }
        }
    }

    suspend fun connect() {
        val discoverResp = runCatching {
            sendRawRpc(
                method = "server/discover",
                params = JsonObject(emptyMap()),
                protocolVersion = McpProtocolVersions.LATEST
            )
        }

        val resp = discoverResp.getOrNull()
        if (resp != null && resp.error == null && resp.result is JsonObject) {
            val res = resp.result
            isLegacyEra = false
            val supported = (res["supportedProtocolVersions"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                .orEmpty()
            negotiatedVersion = McpProtocolVersions.SUPPORTED.firstOrNull { it in supported }
                ?: McpProtocolVersions.LATEST
            val info = res["serverInfo"] as? JsonObject
            serverName = info?.get("name")?.jsonPrimitive?.contentOrNull
            serverVersion = info?.get("version")?.jsonPrimitive?.contentOrNull
            return
        }

        if (resp?.error?.code == McpJsonRpc.ERR_UNSUPPORTED_PROTOCOL_VERSION) {
            val serverSupported = McpJsonRpc.extractSupportedVersionsFromError(resp.error)
            val match = McpProtocolVersions.SUPPORTED.firstOrNull { it in serverSupported }
                ?: error("No mutually supported MCP protocol version: $serverSupported")
            if (match >= McpProtocolVersions.LATEST) {
                isLegacyEra = false
                negotiatedVersion = match
                val retry = sendRawRpc("server/discover", JsonObject(emptyMap()), match)
                val info = (retry.result as? JsonObject)?.get("serverInfo") as? JsonObject
                serverName = info?.get("name")?.jsonPrimitive?.contentOrNull
                serverVersion = info?.get("version")?.jsonPrimitive?.contentOrNull
                return
            }
        }

        // Rethrow 401 Unauthorized immediately so OAuth flow can trigger
        val ex = discoverResp.exceptionOrNull()
        if (ex is McpUnauthorizedException) throw ex

        // Fall back to legacy initialize handshake
        isLegacyEra = true
        negotiatedVersion = McpProtocolVersions.LEGACY_2025_11_25
        val initParams = buildJsonObject {
            put("protocolVersion", McpProtocolVersions.LEGACY_2025_11_25)
            put("capabilities", buildJsonObject {
                put("roots", buildJsonObject { put("listChanged", true) })
            })
            put("clientInfo", buildJsonObject {
                put("name", "Cosmic IDE")
                put("version", "3.0.1")
            })
        }
        val initResp = sendRawRpc("initialize", initParams, protocolVersion = null)
        if (initResp.error != null) {
            error("MCP initialize failed (${initResp.error.code}): ${initResp.error.message}")
        }
        val initResult = (initResp.result as? JsonObject) ?: JsonObject(emptyMap())
        negotiatedVersion = initResult["protocolVersion"]?.jsonPrimitive?.contentOrNull
            ?: McpProtocolVersions.LEGACY_2025_11_25
        val info = initResult["serverInfo"] as? JsonObject
        serverName = info?.get("name")?.jsonPrimitive?.contentOrNull
        serverVersion = info?.get("version")?.jsonPrimitive?.contentOrNull

        val initializedNotif = McpJsonRpc.buildNotification("notifications/initialized")
        transport.sendNotification(initializedNotif, negotiatedVersion)
    }

    suspend fun listTools(): List<McpTool> = collectPaginated("tools/list", "tools") { obj ->
        McpJsonRpc.parseTool(obj)
    }

    suspend fun callTool(name: String, arguments: JsonObject): McpToolResult {
        var params = buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        }
        while (true) {
            val result = rpcObject("tools/call", params, toolOrResourceName = name)
            if (result["resultType"]?.jsonPrimitive?.contentOrNull == "input_required") {
                val responses = resolveInputRequests(result)
                    ?: return McpToolResult(
                        content = listOf(McpContent.Text("User cancelled requested input")),
                        isError = true
                    )
                params = buildJsonObject {
                    put("name", name)
                    put("arguments", arguments)
                    put("inputResponses", responses)
                    result["requestState"]?.let { put("requestState", it) }
                }
                continue
            }
            return McpJsonRpc.parseToolResult(result)
        }
    }

    suspend fun listResources(): List<McpResource> =
        collectPaginated("resources/list", "resources") { McpJsonRpc.parseResource(it) }

    suspend fun listResourceTemplates(): List<McpResourceTemplate> =
        collectPaginated("resources/templates/list", "resourceTemplates") {
            McpJsonRpc.parseResourceTemplate(it)
        }

    suspend fun readResource(uri: String): List<McpResourceContent> {
        val res = rpcObject(
            method = "resources/read",
            params = buildJsonObject { put("uri", uri) },
            toolOrResourceName = uri
        )
        return (res["contents"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.map(McpJsonRpc::parseResourceContent)
            ?: emptyList()
    }

    suspend fun subscribeResource(uri: String) {
        rpcObject(
            method = "resources/subscribe",
            params = buildJsonObject { put("uri", uri) },
            toolOrResourceName = uri
        )
    }

    suspend fun unsubscribeResource(uri: String) {
        rpcObject(
            method = "resources/unsubscribe",
            params = buildJsonObject { put("uri", uri) },
            toolOrResourceName = uri
        )
    }

    suspend fun listPrompts(): List<McpPrompt> =
        collectPaginated("prompts/list", "prompts") { McpJsonRpc.parsePrompt(it) }

    suspend fun getPrompt(name: String, arguments: Map<String, String>): McpPromptResult {
        val res = rpcObject(
            method = "prompts/get",
            params = buildJsonObject {
                put("name", name)
                if (arguments.isNotEmpty()) {
                    put("arguments", buildJsonObject {
                        arguments.forEach { (k, v) -> put(k, v) }
                    })
                }
            },
            toolOrResourceName = name
        )
        return McpJsonRpc.parsePromptResult(res)
    }

    suspend fun complete(
        refType: String,
        refName: String,
        argumentName: String,
        argumentValue: String
    ): McpCompletionResult {
        val res = rpcObject(
            method = "completion/complete",
            params = buildJsonObject {
                put("ref", buildJsonObject {
                    put("type", refType)
                    if (refType == "ref/resource") put("uri", refName) else put("name", refName)
                })
                put("argument", buildJsonObject {
                    put("name", argumentName)
                    put("value", argumentValue)
                })
            }
        )
        return McpJsonRpc.parseCompletionResult(res)
    }

    private suspend fun <T> collectPaginated(
        method: String,
        arrayKey: String,
        mapper: (JsonObject) -> T
    ): List<T> {
        val items = mutableListOf<T>()
        var cursor: String? = null
        var pages = 0
        do {
            val params = if (cursor != null) {
                buildJsonObject { put("cursor", cursor) }
            } else {
                JsonObject(emptyMap())
            }
            val res = rpcObject(method, params)
            (res[arrayKey] as? JsonArray)
                ?.mapNotNull { it as? JsonObject }
                ?.mapTo(items, mapper)
            cursor = res["nextCursor"]?.jsonPrimitive?.contentOrNull
            pages++
        } while (!cursor.isNullOrBlank() && pages < 50)
        return items
    }

    private suspend fun rpcObject(
        method: String,
        params: JsonObject,
        toolOrResourceName: String? = null
    ): JsonObject {
        val version = if (isLegacyEra) null else negotiatedVersion
        val msg = sendRawRpc(method, params, version, toolOrResourceName)
        if (msg.error != null) {
            error("MCP '$method' failed (${msg.error.code}): ${msg.error.message}")
        }
        return (msg.result as? JsonObject) ?: JsonObject(emptyMap())
    }

    private suspend fun sendRawRpc(
        method: String,
        params: JsonObject,
        protocolVersion: String?,
        toolOrResourceName: String? = null
    ): McpJsonRpc.IncomingMessage {
        val id = nextId.getAndIncrement()
        val payload = McpJsonRpc.buildRequest(
            id = id,
            method = method,
            params = params,
            protocolVersion = protocolVersion,
            clientInfo = "Cosmic IDE" to "3.0.1"
        )
        val deferred = CompletableDeferred<McpJsonRpc.IncomingMessage>()
        pending[id] = deferred
        try {
            val direct = transport.request(
                payload = payload,
                protocolVersion = protocolVersion ?: negotiatedVersion,
                methodName = method,
                toolOrResourceName = toolOrResourceName
            )
            if (direct != null) {
                pending.remove(id)
                return direct
            }
            return withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pending.remove(id)
        }
    }

    private suspend fun resolveInputRequests(result: JsonObject): JsonArray? {
        val ui = userInteraction ?: return null
        val requests = result["inputRequests"] as? JsonArray ?: return null
        val responses = mutableListOf<JsonElement>()
        for (reqEl in requests) {
            val req = reqEl as? JsonObject ?: continue
            val reqId = req["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val message = req["message"]?.jsonPrimitive?.contentOrNull ?: "MCP server requests input"
            val value = ui.promptInput(
                title = "MCP Input ($serverId)",
                message = message,
                confirmLabel = "Submit"
            ) ?: return null
            responses += buildJsonObject {
                put("id", reqId)
                put("action", "accept")
                put("content", buildJsonObject { put("value", value) })
            }
        }
        return buildJsonArray { responses.forEach(::add) }
    }

    private suspend fun handleIncomingServerRequest(msg: McpJsonRpc.IncomingMessage) {
        val id = msg.id ?: return
        val response = when (msg.method) {
            "ping" -> McpJsonRpc.buildResultResponse(id, JsonObject(emptyMap()), includeModernResultType = false)
            "roots/list" -> {
                val root = activeProjectRootProvider()
                val rootsArray = buildJsonArray {
                    if (root != null) {
                        add(buildJsonObject {
                            put("uri", root.toURI().toString())
                            put("name", root.name)
                        })
                    }
                }
                McpJsonRpc.buildResultResponse(
                    id,
                    buildJsonObject { put("roots", rootsArray) },
                    includeModernResultType = false
                )
            }
            else -> McpJsonRpc.buildErrorResponse(
                id,
                McpJsonRpc.ERR_METHOD_NOT_FOUND,
                "Method not supported by client: ${msg.method}"
            )
        }
        runCatching { transport.sendResponse(response) }
    }

    private fun handleIncomingNotification(msg: McpJsonRpc.IncomingMessage) {
        when (msg.method) {
            "notifications/tools/list_changed" -> _toolsChanged.tryEmit(Unit)
            "notifications/resources/updated" -> {
                val uri = msg.params?.get("uri")?.jsonPrimitive?.contentOrNull
                if (!uri.isNullOrBlank()) _resourceUpdates.tryEmit(uri)
            }
        }
    }

    fun close() {
        pending.values.forEach { it.cancel() }
        pending.clear()
        runCatching { transport.close() }
        scope.cancel()
    }
}
