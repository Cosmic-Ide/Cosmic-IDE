/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * Streamable HTTP transport supporting both MCP `2026-07-28` (stateless per-request headers
 * `MCP-Protocol-Version`, `Mcp-Method`, `Mcp-Name`, `subscriptions/listen` stream) and
 * legacy `2025-11-25` / `2025-03-26` (`Mcp-Session-Id` + `DELETE` teardown).
 */
class StreamableHttpMcpTransport(
    private val serverId: String,
    private val config: McpTransportConfig.StreamableHttp,
    private val timeoutMs: Long = 30_000L,
    private val tokenProvider: suspend (String) -> String? = { null },
    private val httpClient: HttpClient = defaultClient(timeoutMs)
) : McpTransport {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _incoming = MutableSharedFlow<McpJsonRpc.IncomingMessage>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val incoming: Flow<McpJsonRpc.IncomingMessage> = _incoming.asSharedFlow()

    @Volatile
    private var sessionId: String? = null

    private var subscriptionJob: Job? = null

    override fun setSessionId(sessionId: String?) {
        this.sessionId = sessionId
    }

    override suspend fun request(
        payload: JsonObject,
        protocolVersion: String?,
        methodName: String?,
        toolOrResourceName: String?
    ): McpJsonRpc.IncomingMessage? {
        val response = httpClient.post(config.url) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Accept, "application/json, text/event-stream")
            applyAuthAndCustomHeaders(protocolVersion, methodName, toolOrResourceName)
            setBody(payload.toString())
        }

        if (response.status == HttpStatusCode.Unauthorized) {
            throw McpUnauthorizedException(
                "Unauthorized (401) from ${config.url}",
                wwwAuthenticate = response.headers[HttpHeaders.WWWAuthenticate]
            )
        }

        response.headers["Mcp-Session-Id"]?.takeIf { it.isNotBlank() }?.let {
            sessionId = it
        }

        val respContentType = response.headers[HttpHeaders.ContentType].orEmpty()
        if (respContentType.contains("text/event-stream", ignoreCase = true)) {
            var directResult: McpJsonRpc.IncomingMessage? = null
            val channel = response.bodyAsChannel()
            val dataBuffer = StringBuilder()
            while (!channel.isClosedForRead) {
                val line = channel.readUTF8Line() ?: break
                if (line.isEmpty()) {
                    val eventPayload = dataBuffer.toString().trim()
                    dataBuffer.clear()
                    if (eventPayload.isNotEmpty() && eventPayload.startsWith("{")) {
                        val msg = McpJsonRpc.parseMessage(eventPayload)
                        if (msg.isResponse) {
                            directResult = msg
                        } else {
                            _incoming.tryEmit(msg)
                        }
                    }
                } else if (line.startsWith("data:")) {
                    dataBuffer.appendLine(line.removePrefix("data:").trimStart())
                }
            }
            val trailing = dataBuffer.toString().trim()
            if (trailing.isNotEmpty() && trailing.startsWith("{")) {
                val msg = McpJsonRpc.parseMessage(trailing)
                if (msg.isResponse) directResult = msg else _incoming.tryEmit(msg)
            }
            return directResult
        }

        val body = response.bodyAsText().trim()
        if (response.status.value >= 400) {
            if (body.startsWith("{")) {
                return runCatching { McpJsonRpc.parseMessage(body) }.getOrNull()
                    ?: throw IllegalStateException("HTTP ${response.status.value}: $body")
            }
            throw IllegalStateException("HTTP ${response.status.value}: $body")
        }
        if (body.isEmpty()) return null
        return McpJsonRpc.parseMessage(body)
    }

    override suspend fun sendNotification(payload: JsonObject, protocolVersion: String?) {
        val response = httpClient.post(config.url) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Accept, "application/json, text/event-stream")
            applyAuthAndCustomHeaders(protocolVersion, null, null)
            setBody(payload.toString())
        }
        if (response.status == HttpStatusCode.Unauthorized) {
            throw McpUnauthorizedException(
                "Unauthorized (401) from ${config.url}",
                wwwAuthenticate = response.headers[HttpHeaders.WWWAuthenticate]
            )
        }
    }

    override suspend fun sendResponse(payload: JsonObject) {
        sendNotification(payload, null)
    }

    /**
     * Opens a long-lived `subscriptions/listen` POST stream (MCP `2026-07-28`) for opted-in
     * server-to-client change notifications.
     */
    fun startSubscriptionStream(payload: JsonObject, protocolVersion: String) {
        subscriptionJob?.cancel()
        subscriptionJob = scope.launch {
            runCatching {
                val response = httpClient.post(config.url) {
                    contentType(ContentType.Application.Json)
                    header(HttpHeaders.Accept, "text/event-stream, application/json")
                    applyAuthAndCustomHeaders(protocolVersion, "subscriptions/listen", null)
                    setBody(payload.toString())
                }
                val channel = response.bodyAsChannel()
                val dataBuffer = StringBuilder()
                while (!channel.isClosedForRead) {
                    val line = channel.readUTF8Line() ?: break
                    if (line.isEmpty()) {
                        val eventPayload = dataBuffer.toString().trim()
                        dataBuffer.clear()
                        if (eventPayload.isNotEmpty() && eventPayload.startsWith("{")) {
                            runCatching { McpJsonRpc.parseMessage(eventPayload) }
                                .onSuccess { _incoming.tryEmit(it) }
                        }
                    } else if (line.startsWith("data:")) {
                        dataBuffer.appendLine(line.removePrefix("data:").trimStart())
                    }
                }
            }
        }
    }

    private suspend fun io.ktor.client.request.HttpRequestBuilder.applyAuthAndCustomHeaders(
        protocolVersion: String?,
        methodName: String?,
        toolOrResourceName: String?
    ) {
        protocolVersion?.let { header("MCP-Protocol-Version", it) }
        methodName?.let { header("Mcp-Method", it) }
        toolOrResourceName?.let { header("Mcp-Name", it) }
        sessionId?.let { header("Mcp-Session-Id", it) }
        config.headers.forEach { (k, v) -> header(k, v) }
        when (val auth = config.auth) {
            is McpAuthConfig.None -> Unit
            is McpAuthConfig.BearerToken -> if (auth.token.isNotBlank()) {
                header(HttpHeaders.Authorization, "Bearer ${auth.token}")
            }
            is McpAuthConfig.StaticHeaders -> auth.headers.forEach { (k, v) -> header(k, v) }
            is McpAuthConfig.OAuth2 -> {
                val token = tokenProvider(serverId)
                if (!token.isNullOrBlank()) {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
            }
        }
    }

    override fun close() {
        subscriptionJob?.cancel()
        val activeSession = sessionId
        if (activeSession != null) {
            scope.launch {
                runCatching {
                    httpClient.delete(config.url) {
                        header("Mcp-Session-Id", activeSession)
                    }
                }
            }.invokeOnCompletion {
                scope.cancel()
            }
        } else {
            scope.cancel()
        }
    }

    companion object {
        fun defaultClient(timeoutMs: Long): HttpClient = HttpClient(CIO) {
            install(HttpTimeout) {
                requestTimeoutMillis = timeoutMs
                connectTimeoutMillis = 15_000L
                socketTimeoutMillis = timeoutMs
            }
        }
    }
}
