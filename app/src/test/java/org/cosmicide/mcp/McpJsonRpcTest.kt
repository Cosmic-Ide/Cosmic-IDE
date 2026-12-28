/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpJsonRpcTest {

    @Test
    fun `buildRequest attaches 2026-07-28 _meta fields`() {
        val req = McpJsonRpc.buildRequest(
            id = 42,
            method = "tools/list",
            protocolVersion = McpProtocolVersions.LATEST,
            clientInfo = "Cosmic IDE" to "3.0.1"
        )
        val params = req["params"]!!.jsonObject
        val meta = params["_meta"]!!.jsonObject
        assertEquals(McpProtocolVersions.LATEST, meta[McpJsonRpc.META_PROTOCOL_VERSION]?.jsonPrimitive?.contentOrNull)
        assertEquals("Cosmic IDE", meta[McpJsonRpc.META_CLIENT_INFO]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull)
        assertTrue(McpJsonRpc.isModernRequest(params))
    }

    @Test
    fun `buildRequest omits modern _meta for legacy protocol`() {
        val req = McpJsonRpc.buildRequest(
            id = 1,
            method = "initialize",
            params = buildJsonObject { put("protocolVersion", McpProtocolVersions.LEGACY_2025_11_25) },
            protocolVersion = null
        )
        val params = req["params"]!!.jsonObject
        assertFalse(McpJsonRpc.isModernRequest(params))
    }

    @Test
    fun `unsupportedVersionResponse encodes -32022 and supported list`() {
        val resp = McpJsonRpc.unsupportedVersionResponse(
            id = JsonPrimitive(7),
            requested = "1999-01-01",
            supported = listOf(McpProtocolVersions.LATEST, McpProtocolVersions.LEGACY_2025_11_25)
        )
        val parsed = McpJsonRpc.parseMessage(resp.toString())
        assertEquals(McpJsonRpc.ERR_UNSUPPORTED_PROTOCOL_VERSION, parsed.error?.code)
        assertEquals(
            listOf(McpProtocolVersions.LATEST, McpProtocolVersions.LEGACY_2025_11_25),
            McpJsonRpc.extractSupportedVersionsFromError(parsed.error)
        )
    }

    @Test
    fun `tool and result roundtrip`() {
        val tool = McpTool(
            name = "echo",
            description = "Echo text",
            inputSchema = buildJsonObject { put("type", "object") },
            annotations = McpToolAnnotations(readOnlyHint = true)
        )
        val encoded = McpJsonRpc.encodeTool(tool)
        val decoded = McpJsonRpc.parseTool(encoded)
        assertEquals("echo", decoded.name)
        assertEquals(true, decoded.annotations?.readOnlyHint)
    }
}
