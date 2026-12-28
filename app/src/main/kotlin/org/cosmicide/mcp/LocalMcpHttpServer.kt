/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

/**
 * Lightweight loopback-only (`127.0.0.1`) Streamable HTTP MCP server supporting both
 * MCP `2026-07-28` (`server/discover`, stateless `_meta`) and legacy `2025-11-25` (`initialize`).
 *
 * Security:
 * - Binds strictly to `127.0.0.1`
 * - Enforces per-run 256-bit `Authorization: Bearer <token>`
 * - Rejects non-localhost `Origin` headers to prevent browser DNS-rebinding/CSRF attacks
 */
class LocalMcpHttpServer(
    private val toolsProvider: () -> List<McpRegisteredTool>,
    private val resourcesProvider: () -> List<McpRegisteredResource>,
    private val resourceTemplatesProvider: () -> List<McpResourceTemplate>,
    private val templateReader: suspend (String) -> List<McpResourceContent>?,
    private val promptsProvider: () -> List<McpRegisteredPrompt>
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile
    var port: Int = 0
        private set

    @Volatile
    var authToken: String = ""
        private set

    val isRunning: Boolean
        get() = serverSocket != null && serverSocket?.isClosed == false

    fun start(): Int {
        if (isRunning) return port
        authToken = generateToken()
        val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        port = socket.localPort
        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                launch { handleClient(client) }
            }
        }
        return port
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        port = 0
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 30_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val requestLine = readLineCrLf(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore('?')

            val headers = linkedMapOf<String, String>()
            while (true) {
                val line = readLineCrLf(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    headers[name] = value
                }
            }

            // Reject non-localhost Origins
            val origin = headers["origin"]
            if (!origin.isNullOrBlank() && !isLocalhostOrigin(origin)) {
                writeHttpResponse(output, 403, "application/json", """{"error":"Forbidden origin"}""")
                return
            }

            // Enforce Bearer token
            val authHeader = headers["authorization"]
            if (authHeader != "Bearer $authToken") {
                writeHttpResponse(output, 401, "application/json", """{"error":"Unauthorized"}""")
                return
            }

            if (path != "/mcp" && path != "/") {
                writeHttpResponse(output, 404, "application/json", """{"error":"Not found"}""")
                return
            }

            if (method == "DELETE") {
                writeHttpResponse(output, 200, "application/json", """{"ok":true}""")
                return
            }

            if (method != "POST") {
                writeHttpResponse(output, 405, "application/json", """{"error":"Method not allowed"}""")
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBytes = ByteArray(contentLength.coerceAtLeast(0))
            var read = 0
            while (read < bodyBytes.size) {
                val n = input.read(bodyBytes, read, bodyBytes.size - read)
                if (n < 0) break
                read += n
            }
            val bodyText = bodyBytes.toString(Charsets.UTF_8).trim()
            if (bodyText.isEmpty()) {
                writeHttpResponse(output, 400, "application/json", """{"error":"Empty body"}""")
                return
            }

            val rpcMsg = runCatching { McpJsonRpc.parseMessage(bodyText) }.getOrElse {
                val err = McpJsonRpc.buildErrorResponse(null, McpJsonRpc.ERR_PARSE, "Parse error")
                writeHttpResponse(output, 400, "application/json", err.toString())
                return
            }

            if (rpcMsg.isNotification) {
                writeHttpResponse(output, 202, "application/json", "")
                return
            }

            val id = rpcMsg.id ?: JsonPrimitive(0)
            val rpcMethod = rpcMsg.method.orEmpty()
            val params = rpcMsg.params ?: JsonObject(emptyMap())
            val requestedVersion = McpJsonRpc.requestedVersion(params)
                ?: headers["mcp-protocol-version"]

            if (requestedVersion != null && requestedVersion !in McpProtocolVersions.SUPPORTED) {
                val err = McpJsonRpc.unsupportedVersionResponse(id, requestedVersion)
                writeHttpResponse(output, 200, "application/json", err.toString())
                return
            }

            val responseJson = dispatchRpc(id, rpcMethod, params)
            writeHttpResponse(output, 200, "application/json", responseJson.toString())
        }
    }

    private suspend fun dispatchRpc(
        id: JsonElement,
        method: String,
        params: JsonObject
    ): JsonObject {
        val isModern = McpJsonRpc.isModernRequest(params) || method == "server/discover"
        val serverInfo = "Cosmic IDE" to "3.0.1"
        val capabilities = buildJsonObject {
            put("tools", buildJsonObject { put("listChanged", true) })
            put("resources", buildJsonObject { put("listChanged", true) })
            put("prompts", buildJsonObject { put("listChanged", true) })
        }

        return when (method) {
            "server/discover" -> {
                val result = buildJsonObject {
                    put("supportedProtocolVersions", buildJsonArray {
                        McpProtocolVersions.SUPPORTED.forEach { add(JsonPrimitive(it)) }
                    })
                    put("serverInfo", buildJsonObject {
                        put("name", serverInfo.first)
                        put("version", serverInfo.second)
                    })
                    put("capabilities", capabilities)
                    put("ttlMs", 60_000)
                    put("cacheScope", "private")
                }
                McpJsonRpc.buildResultResponse(id, result, includeModernResultType = true, serverInfo = serverInfo)
            }
            "initialize" -> {
                val requested = params["protocolVersion"]?.jsonPrimitive?.contentOrNull
                val negotiated = if (requested in McpProtocolVersions.SUPPORTED) {
                    requested!!
                } else {
                    McpProtocolVersions.LEGACY_2025_11_25
                }
                val result = buildJsonObject {
                    put("protocolVersion", negotiated)
                    put("capabilities", capabilities)
                    put("serverInfo", buildJsonObject {
                        put("name", serverInfo.first)
                        put("version", serverInfo.second)
                    })
                }
                McpJsonRpc.buildResultResponse(id, result, includeModernResultType = false)
            }
            "ping" -> McpJsonRpc.buildResultResponse(id, JsonObject(emptyMap()), includeModernResultType = isModern)
            "tools/list" -> {
                val tools = toolsProvider().sortedBy { it.tool.name }
                val result = buildJsonObject {
                    put("tools", buildJsonArray { tools.forEach { add(McpJsonRpc.encodeTool(it.tool)) } })
                    if (isModern) {
                        put("ttlMs", 5_000)
                        put("cacheScope", "private")
                    }
                }
                McpJsonRpc.buildResultResponse(id, result, includeModernResultType = isModern, serverInfo = serverInfo)
            }
            "tools/call" -> {
                val name = params["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val args = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
                val reg = toolsProvider().firstOrNull { it.tool.name == name }
                    ?: return McpJsonRpc.buildErrorResponse(id, McpJsonRpc.ERR_INVALID_PARAMS, "Unknown tool: $name")
                val toolResult = runCatching { reg.handler(args) }.getOrElse {
                    McpToolResult(content = listOf(McpContent.Text("Tool error: ${it.message}")), isError = true)
                }
                val result = buildJsonObject {
                    put("content", buildJsonArray { toolResult.content.forEach { add(McpJsonRpc.encodeContent(it)) } })
                    put("isError", toolResult.isError)
                    toolResult.structuredContent?.let { put("structuredContent", it) }
                }
                McpJsonRpc.buildResultResponse(id, result, includeModernResultType = isModern, serverInfo = serverInfo)
            }
            "resources/list" -> {
                val resources = resourcesProvider().sortedBy { it.resource.uri }
                val result = buildJsonObject {
                    put("resources", buildJsonArray {
                        resources.forEach { add(McpJsonRpc.encodeResource(it.resource)) }
                    })
                    if (isModern) {
                        put("ttlMs", 5_000)
                        put("cacheScope", "private")
                    }
                }
                McpJsonRpc.buildResultResponse(id, result, includeModernResultType = isModern, serverInfo = serverInfo)
            }
            "resources/templates/list" -> {
                val templates = resourceTemplatesProvider()
                val result = buildJsonObject {
                    put("resourceTemplates", buildJsonArray {
                        templates.forEach { add(McpJsonRpc.encodeResourceTemplate(it)) }
                    })
                    if (isModern) {
                        put("ttlMs", 30_000)
                        put("cacheScope", "private")
                    }
                }
                McpJsonRpc.buildResultResponse(id, result, includeModernResultType = isModern, serverInfo = serverInfo)
            }
            "resources/read" -> {
                val uri = params["uri"]?.jsonPrimitive?.contentOrNull
                    ?: return McpJsonRpc.buildErrorResponse(id, McpJsonRpc.ERR_INVALID_PARAMS, "Missing uri")
                val direct = resourcesProvider().firstOrNull { it.resource.uri == uri }
                val contents = runCatching {
                    direct?.reader?.invoke() ?: templateReader(uri)
                }.getOrElse {
                    return McpJsonRpc.buildErrorResponse(id, McpJsonRpc.ERR_INVALID_PARAMS, it.message ?: "Read failed")
                } ?: return McpJsonRpc.buildErrorResponse(id, McpJsonRpc.ERR_INVALID_PARAMS, "Resource not found: $uri")
                val result = buildJsonObject {
                    put("contents", buildJsonArray {
                        contents.forEach { add(McpJsonRpc.encodeResourceContent(it)) }
                    })
                    if (isModern) {
                        put("ttlMs", 1_000)
                        put("cacheScope", "private")
                    }
                }
                McpJsonRpc.buildResultResponse(id, result, includeModernResultType = isModern, serverInfo = serverInfo)
            }
            "prompts/list" -> {
                val prompts = promptsProvider().sortedBy { it.prompt.name }
                val result = buildJsonObject {
                    put("prompts", buildJsonArray {
                        prompts.forEach { add(McpJsonRpc.encodePrompt(it.prompt)) }
                    })
                    if (isModern) {
                        put("ttlMs", 30_000)
                        put("cacheScope", "private")
                    }
                }
                McpJsonRpc.buildResultResponse(id, result, includeModernResultType = isModern, serverInfo = serverInfo)
            }
            "prompts/get" -> {
                val name = params["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val argsObj = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
                val argsMap = argsObj.mapValues { (_, v) -> v.jsonPrimitive.contentOrNull.orEmpty() }
                val reg = promptsProvider().firstOrNull { it.prompt.name == name }
                    ?: return McpJsonRpc.buildErrorResponse(id, McpJsonRpc.ERR_INVALID_PARAMS, "Unknown prompt: $name")
                val promptResult = reg.renderer(argsMap)
                val result = buildJsonObject {
                    promptResult.description?.let { put("description", it) }
                    put("messages", buildJsonArray {
                        promptResult.messages.forEach { msg ->
                            add(buildJsonObject {
                                put("role", msg.role)
                                put("content", McpJsonRpc.encodeContent(msg.content))
                            })
                        }
                    })
                }
                McpJsonRpc.buildResultResponse(id, result, includeModernResultType = isModern, serverInfo = serverInfo)
            }
            else -> McpJsonRpc.buildErrorResponse(id, McpJsonRpc.ERR_METHOD_NOT_FOUND, "Unknown method: $method")
        }
    }

    private fun isLocalhostOrigin(origin: String): Boolean {
        val lower = origin.lowercase()
        return lower.startsWith("http://127.0.0.1") ||
            lower.startsWith("http://localhost") ||
            lower.startsWith("https://127.0.0.1") ||
            lower.startsWith("https://localhost")
    }

    private fun readLineCrLf(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            baos.write(b)
            prev = b
        }
    }

    private fun writeHttpResponse(
        output: OutputStream,
        status: Int,
        contentType: String,
        body: String
    ) {
        val reason = when (status) {
            200 -> "OK"
            202 -> "Accepted"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            else -> "Error"
        }
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $contentType; charset=utf-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)
        output.write(header)
        if (bodyBytes.isNotEmpty()) output.write(bodyBytes)
        output.flush()
    }

    private fun generateToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun close() {
        stop()
        scope.cancel()
    }
}
