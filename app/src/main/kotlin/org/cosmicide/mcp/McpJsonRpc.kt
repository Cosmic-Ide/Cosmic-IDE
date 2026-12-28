/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * MCP JSON-RPC 2.0 wire helpers supporting both modern (`2026-07-28`) stateless per-request
 * `_meta` framing and legacy (`2025-11-25` / `2025-03-26`) handshake-based framing.
 */
object McpJsonRpc {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    const val META_PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion"
    const val META_CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities"
    const val META_CLIENT_INFO = "io.modelcontextprotocol/clientInfo"
    const val META_SERVER_INFO = "io.modelcontextprotocol/serverInfo"
    const val META_LOG_LEVEL = "io.modelcontextprotocol/logLevel"
    const val META_SUBSCRIPTION_ID = "io.modelcontextprotocol/subscriptionId"
    const val META_PROGRESS_TOKEN = "progressToken"

    const val ERR_PARSE = -32700
    const val ERR_INVALID_REQUEST = -32600
    const val ERR_METHOD_NOT_FOUND = -32601
    const val ERR_INVALID_PARAMS = -32602
    const val ERR_INTERNAL = -32603
    const val ERR_HEADER_MISMATCH = -32020
    const val ERR_MISSING_CAPABILITY = -32021
    const val ERR_UNSUPPORTED_PROTOCOL_VERSION = -32022

    data class IncomingMessage(
        val id: JsonElement? = null,
        val method: String? = null,
        val params: JsonObject? = null,
        val result: JsonElement? = null,
        val error: RpcError? = null
    ) {
        val isRequest: Boolean get() = method != null && id != null && id !is JsonNull
        val isNotification: Boolean get() = method != null && (id == null || id is JsonNull)
        val isResponse: Boolean get() = method == null && id != null
    }

    data class RpcError(
        val code: Int,
        val message: String,
        val data: JsonElement? = null
    )

    fun parseMessage(raw: String): IncomingMessage {
        val obj = json.parseToJsonElement(raw).jsonObject
        val id = obj["id"]
        val method = obj["method"]?.jsonPrimitive?.contentOrNull
        val params = (obj["params"] as? JsonObject)
        val result = obj["result"]
        val errorObj = obj["error"] as? JsonObject
        val error = errorObj?.let {
            RpcError(
                code = it["code"]?.jsonPrimitive?.intOrNull ?: ERR_INTERNAL,
                message = it["message"]?.jsonPrimitive?.contentOrNull ?: "Unknown RPC error",
                data = it["data"]
            )
        }
        return IncomingMessage(
            id = id,
            method = method,
            params = params,
            result = result,
            error = error
        )
    }

    fun buildRequest(
        id: Long,
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        protocolVersion: String? = null,
        clientInfo: Pair<String, String>? = null,
        clientCapabilities: JsonObject? = null
    ): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        val mergedParams = if (protocolVersion != null && protocolVersion >= McpProtocolVersions.LATEST) {
            buildJsonObject {
                params.forEach { (k, v) -> if (k != "_meta") put(k, v) }
                put("_meta", buildJsonObject {
                    (params["_meta"] as? JsonObject)?.forEach { (k, v) -> put(k, v) }
                    put(META_PROTOCOL_VERSION, protocolVersion)
                    if (clientInfo != null) {
                        put(META_CLIENT_INFO, buildJsonObject {
                            put("name", clientInfo.first)
                            put("version", clientInfo.second)
                        })
                    }
                    if (clientCapabilities != null) {
                        put(META_CLIENT_CAPABILITIES, clientCapabilities)
                    }
                })
            }
        } else {
            params
        }
        if (mergedParams.isNotEmpty()) {
            put("params", mergedParams)
        }
    }

    fun buildNotification(
        method: String,
        params: JsonObject? = null
    ): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", method)
        if (params != null && params.isNotEmpty()) {
            put("params", params)
        }
    }

    fun buildResultResponse(
        id: JsonElement,
        result: JsonObject,
        includeModernResultType: Boolean = true,
        serverInfo: Pair<String, String>? = null
    ): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", buildJsonObject {
            if (includeModernResultType && "resultType" !in result) {
                put("resultType", "complete")
            }
            result.forEach { (k, v) -> put(k, v) }
            if (serverInfo != null && "_meta" !in result) {
                put("_meta", buildJsonObject {
                    put(META_SERVER_INFO, buildJsonObject {
                        put("name", serverInfo.first)
                        put("version", serverInfo.second)
                    })
                })
            }
        })
    }

    fun buildErrorResponse(
        id: JsonElement?,
        code: Int,
        message: String,
        data: JsonElement? = null
    ): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonNull)
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
            if (data != null) put("data", data)
        })
    }

    fun unsupportedVersionResponse(
        id: JsonElement?,
        requested: String,
        supported: List<String> = McpProtocolVersions.SUPPORTED
    ): JsonObject = buildErrorResponse(
        id = id,
        code = ERR_UNSUPPORTED_PROTOCOL_VERSION,
        message = "Unsupported protocol version",
        data = buildJsonObject {
            put("requested", requested)
            put("supported", buildJsonArray { supported.forEach { add(JsonPrimitive(it)) } })
        }
    )

    fun extractSupportedVersionsFromError(error: RpcError?): List<String> {
        val dataObj = error?.data as? JsonObject ?: return emptyList()
        val arr = dataObj["supported"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { it.jsonPrimitive.contentOrNull }
    }

    fun isModernRequest(params: JsonObject?): Boolean {
        val meta = params?.get("_meta") as? JsonObject ?: return false
        return meta.containsKey(META_PROTOCOL_VERSION)
    }

    fun requestedVersion(params: JsonObject?): String? {
        val meta = params?.get("_meta") as? JsonObject ?: return null
        return meta[META_PROTOCOL_VERSION]?.jsonPrimitive?.contentOrNull
    }

    fun parseTool(obj: JsonObject): McpTool {
        val annObj = obj["annotations"] as? JsonObject
        val annotations = annObj?.let {
            McpToolAnnotations(
                title = it["title"]?.jsonPrimitive?.contentOrNull,
                readOnlyHint = it["readOnlyHint"]?.jsonPrimitive?.booleanOrNull,
                destructiveHint = it["destructiveHint"]?.jsonPrimitive?.booleanOrNull,
                idempotentHint = it["idempotentHint"]?.jsonPrimitive?.booleanOrNull,
                openWorldHint = it["openWorldHint"]?.jsonPrimitive?.booleanOrNull
            )
        }
        return McpTool(
            name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            description = obj["description"]?.jsonPrimitive?.contentOrNull,
            inputSchema = (obj["inputSchema"] as? JsonObject) ?: JsonObject(emptyMap()),
            outputSchema = obj["outputSchema"] as? JsonObject,
            annotations = annotations
        )
    }

    fun encodeTool(tool: McpTool): JsonObject = buildJsonObject {
        put("name", tool.name)
        tool.description?.let { put("description", it) }
        put(
            "inputSchema",
            if (tool.inputSchema.isNotEmpty()) tool.inputSchema else buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
            }
        )
        tool.outputSchema?.let { put("outputSchema", it) }
        tool.annotations?.let { ann ->
            put("annotations", buildJsonObject {
                ann.title?.let { put("title", it) }
                ann.readOnlyHint?.let { put("readOnlyHint", it) }
                ann.destructiveHint?.let { put("destructiveHint", it) }
                ann.idempotentHint?.let { put("idempotentHint", it) }
                ann.openWorldHint?.let { put("openWorldHint", it) }
            })
        }
    }

    fun parseContent(obj: JsonObject): McpContent {
        return when (obj["type"]?.jsonPrimitive?.contentOrNull) {
            "image" -> McpContent.Image(
                data = obj["data"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: "image/png"
            )
            "audio" -> McpContent.Audio(
                data = obj["data"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: "audio/wav"
            )
            "resource_link" -> McpContent.ResourceLink(
                uri = obj["uri"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                name = obj["name"]?.jsonPrimitive?.contentOrNull,
                description = obj["description"]?.jsonPrimitive?.contentOrNull,
                mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull
            )
            "resource" -> {
                val res = (obj["resource"] as? JsonObject) ?: JsonObject(emptyMap())
                McpContent.EmbeddedResource(parseResourceContent(res))
            }
            else -> McpContent.Text(
                text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }
    }

    fun encodeContent(content: McpContent): JsonObject = buildJsonObject {
        when (content) {
            is McpContent.Text -> {
                put("type", "text")
                put("text", content.text)
            }
            is McpContent.Image -> {
                put("type", "image")
                put("data", content.data)
                put("mimeType", content.mimeType)
            }
            is McpContent.Audio -> {
                put("type", "audio")
                put("data", content.data)
                put("mimeType", content.mimeType)
            }
            is McpContent.ResourceLink -> {
                put("type", "resource_link")
                put("uri", content.uri)
                content.name?.let { put("name", it) }
                content.description?.let { put("description", it) }
                content.mimeType?.let { put("mimeType", it) }
            }
            is McpContent.EmbeddedResource -> {
                put("type", "resource")
                put("resource", encodeResourceContent(content.resource))
            }
        }
    }

    fun parseToolResult(obj: JsonObject): McpToolResult {
        val content = (obj["content"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.map(::parseContent)
            ?: emptyList()
        return McpToolResult(
            content = content,
            isError = obj["isError"]?.jsonPrimitive?.booleanOrNull == true,
            structuredContent = obj["structuredContent"]
        )
    }

    fun parseResource(obj: JsonObject): McpResource = McpResource(
        uri = obj["uri"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        title = obj["title"]?.jsonPrimitive?.contentOrNull,
        description = obj["description"]?.jsonPrimitive?.contentOrNull,
        mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull,
        size = obj["size"]?.jsonPrimitive?.longOrNull
    )

    fun encodeResource(resource: McpResource): JsonObject = buildJsonObject {
        put("uri", resource.uri)
        put("name", resource.name)
        resource.title?.let { put("title", it) }
        resource.description?.let { put("description", it) }
        resource.mimeType?.let { put("mimeType", it) }
        resource.size?.let { put("size", it) }
    }

    fun parseResourceTemplate(obj: JsonObject): McpResourceTemplate = McpResourceTemplate(
        uriTemplate = obj["uriTemplate"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        title = obj["title"]?.jsonPrimitive?.contentOrNull,
        description = obj["description"]?.jsonPrimitive?.contentOrNull,
        mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull
    )

    fun encodeResourceTemplate(template: McpResourceTemplate): JsonObject = buildJsonObject {
        put("uriTemplate", template.uriTemplate)
        put("name", template.name)
        template.title?.let { put("title", it) }
        template.description?.let { put("description", it) }
        template.mimeType?.let { put("mimeType", it) }
    }

    fun parseResourceContent(obj: JsonObject): McpResourceContent = McpResourceContent(
        uri = obj["uri"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull,
        text = obj["text"]?.jsonPrimitive?.contentOrNull,
        blob = obj["blob"]?.jsonPrimitive?.contentOrNull
    )

    fun encodeResourceContent(content: McpResourceContent): JsonObject = buildJsonObject {
        put("uri", content.uri)
        content.mimeType?.let { put("mimeType", it) }
        content.text?.let { put("text", it) }
        content.blob?.let { put("blob", it) }
    }

    fun parsePrompt(obj: JsonObject): McpPrompt {
        val args = (obj["arguments"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.map { arg ->
                McpPromptArgument(
                    name = arg["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    description = arg["description"]?.jsonPrimitive?.contentOrNull,
                    required = arg["required"]?.jsonPrimitive?.booleanOrNull == true
                )
            }
            ?: emptyList()
        return McpPrompt(
            name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            title = obj["title"]?.jsonPrimitive?.contentOrNull,
            description = obj["description"]?.jsonPrimitive?.contentOrNull,
            arguments = args
        )
    }

    fun encodePrompt(prompt: McpPrompt): JsonObject = buildJsonObject {
        put("name", prompt.name)
        prompt.title?.let { put("title", it) }
        prompt.description?.let { put("description", it) }
        if (prompt.arguments.isNotEmpty()) {
            put("arguments", buildJsonArray {
                prompt.arguments.forEach { arg ->
                    add(buildJsonObject {
                        put("name", arg.name)
                        arg.description?.let { put("description", it) }
                        put("required", arg.required)
                    })
                }
            })
        }
    }

    fun parsePromptResult(obj: JsonObject): McpPromptResult {
        val messages = (obj["messages"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.map { msg ->
                McpPromptMessage(
                    role = msg["role"]?.jsonPrimitive?.contentOrNull ?: "user",
                    content = parseContent((msg["content"] as? JsonObject) ?: JsonObject(emptyMap()))
                )
            }
            ?: emptyList()
        return McpPromptResult(
            description = obj["description"]?.jsonPrimitive?.contentOrNull,
            messages = messages
        )
    }

    fun parseCompletionResult(obj: JsonObject): McpCompletionResult {
        val completion = (obj["completion"] as? JsonObject) ?: obj
        val values = (completion["values"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            ?: emptyList()
        return McpCompletionResult(
            values = values,
            total = completion["total"]?.jsonPrimitive?.intOrNull,
            hasMore = completion["hasMore"]?.jsonPrimitive?.booleanOrNull == true
        )
    }
}
