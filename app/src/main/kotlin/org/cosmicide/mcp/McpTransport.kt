/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

/**
 * Exception thrown when a Streamable HTTP MCP server responds with 401 Unauthorized,
 * optionally carrying an RFC 9728 `WWW-Authenticate` `resource_metadata` URL.
 */
class McpUnauthorizedException(
    message: String,
    val wwwAuthenticate: String? = null
) : Exception(message)

/**
 * Bidirectional JSON-RPC 2.0 transport for MCP client sessions.
 */
interface McpTransport {
    val incoming: Flow<McpJsonRpc.IncomingMessage>

    suspend fun request(
        payload: JsonObject,
        protocolVersion: String? = null,
        methodName: String? = null,
        toolOrResourceName: String? = null
    ): McpJsonRpc.IncomingMessage?

    suspend fun sendNotification(payload: JsonObject, protocolVersion: String? = null)
    suspend fun sendResponse(payload: JsonObject)

    fun setSessionId(sessionId: String?) {}
    fun close()
}
