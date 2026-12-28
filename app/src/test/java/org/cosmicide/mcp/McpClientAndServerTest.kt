/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class McpClientAndServerTest {

    private lateinit var server: LocalMcpHttpServer
    private var port: Int = 0

    @Before
    fun setUp() {
        val echoTool = McpRegisteredTool(
            McpTool(
                name = "echo",
                description = "Echoes input",
                inputSchema = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("msg", buildJsonObject { put("type", "string") })
                    })
                }
            )
        ) { args ->
            val msg = args["msg"]?.jsonPrimitive?.contentOrNull.orEmpty()
            McpToolResult(content = listOf(McpContent.Text("echo:$msg")))
        }

        val infoResource = McpRegisteredResource(
            McpResource(uri = "cosmic://test/info", name = "Info", mimeType = "text/plain")
        ) {
            listOf(McpResourceContent(uri = "cosmic://test/info", mimeType = "text/plain", text = "hello-resource"))
        }

        val testPrompt = McpRegisteredPrompt(
            McpPrompt(name = "greet", description = "Greeting prompt")
        ) { args ->
            McpPromptResult(
                description = "Greeting",
                messages = listOf(McpPromptMessage("user", McpContent.Text("Hi ${args["who"] ?: "world"}")))
            )
        }

        server = LocalMcpHttpServer(
            toolsProvider = { listOf(echoTool) },
            resourcesProvider = { listOf(infoResource) },
            resourceTemplatesProvider = { emptyList() },
            templateReader = { null },
            promptsProvider = { listOf(testPrompt) }
        )
        port = server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `modern 2026-07-28 client connects, lists, calls tool, reads resource, gets prompt`() = runBlocking {
        val transport = StreamableHttpMcpTransport(
            serverId = "local",
            config = McpTransportConfig.StreamableHttp(
                url = "http://127.0.0.1:$port/mcp",
                auth = McpAuthConfig.BearerToken(server.authToken)
            )
        )
        val session = McpClientSession("local", transport)
        try {
            session.connect()
            assertEquals(McpProtocolVersions.LATEST, session.negotiatedVersion)
            assertEquals("Cosmic IDE", session.serverName)

            val tools = session.listTools()
            assertEquals(listOf("echo"), tools.map { it.name })

            val res = session.callTool("echo", buildJsonObject { put("msg", "42") })
            assertEquals("echo:42", res.plainText())

            val resources = session.listResources()
            assertEquals(listOf("cosmic://test/info"), resources.map { it.uri })
            assertEquals("hello-resource", session.readResource("cosmic://test/info").first().text)

            val prompts = session.listPrompts()
            assertEquals(listOf("greet"), prompts.map { it.name })
            val promptRes = session.getPrompt("greet", mapOf("who" to "Cosmic"))
            assertEquals("Hi Cosmic", (promptRes.messages.first().content as McpContent.Text).text)
        } finally {
            session.close()
        }
    }

    @Test
    fun `unauthorized request without bearer token is rejected with 401`() = runBlocking {
        val client = HttpClient(CIO)
        try {
            val resp = client.post("http://127.0.0.1:$port/mcp") {
                contentType(ContentType.Application.Json)
                setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
            }
            assertEquals(HttpStatusCode.Unauthorized, resp.status)
        } finally {
            client.close()
        }
    }

    @Test
    fun `legacy initialize handshake works on loopback server`() = runBlocking {
        val transport = StreamableHttpMcpTransport(
            serverId = "legacy",
            config = McpTransportConfig.StreamableHttp(
                url = "http://127.0.0.1:$port/mcp",
                auth = McpAuthConfig.BearerToken(server.authToken)
            )
        )
        try {
            val initReq = McpJsonRpc.buildRequest(
                id = 1,
                method = "initialize",
                params = buildJsonObject { put("protocolVersion", McpProtocolVersions.LEGACY_2025_11_25) }
            )
            val resp = transport.request(initReq)!!
            assertTrue(resp.error == null)
            val resultObj = resp.result as JsonObject
            assertEquals(
                McpProtocolVersions.LEGACY_2025_11_25,
                resultObj["protocolVersion"]?.jsonPrimitive?.contentOrNull
            )
        } finally {
            transport.close()
        }
    }
}
