/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.cosmicide.project.CommandRequest
import org.cosmicide.project.ToolProcessService
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Stdio MCP transport launching external processes through [ToolProcessService]
 * (Cosmic's glibc/pacman environment) and draining stderr separately from JSON-RPC stdout.
 */
class StdioMcpTransport(
    private val config: McpTransportConfig.Stdio,
    private val workingDirectory: File,
    private val toolProcessService: ToolProcessService
) : McpTransport {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val _incoming = MutableSharedFlow<McpJsonRpc.IncomingMessage>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val incoming: Flow<McpJsonRpc.IncomingMessage> = _incoming.asSharedFlow()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var writer: BufferedWriter? = null

    private val stderrLines = ArrayDeque<String>(64)

    fun start() {
        val dir = config.workingDirectory?.takeIf { it.isNotBlank() }?.let(::File) ?: workingDirectory
        val proc = toolProcessService.start(
            CommandRequest(
                command = config.command,
                arguments = config.args,
                workingDirectory = dir,
                environment = config.env
            ),
            redirectErrorStream = false
        )
        process = proc
        writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))

        scope.launch {
            BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || !trimmed.startsWith("{")) continue
                    runCatching { McpJsonRpc.parseMessage(trimmed) }
                        .onSuccess { _incoming.tryEmit(it) }
                        .onFailure { Log.w(TAG, "Ignoring malformed MCP stdio message", it) }
                }
            }
        }

        scope.launch {
            BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    synchronized(stderrLines) {
                        if (stderrLines.size >= 100) stderrLines.removeFirst()
                        stderrLines.addLast(line)
                    }
                    Log.d(TAG, "[${config.command} stderr] $line")
                }
            }
        }
    }

    fun recentStderr(): String = synchronized(stderrLines) {
        stderrLines.joinToString("\n")
    }

    override suspend fun request(
        payload: JsonObject,
        protocolVersion: String?,
        methodName: String?,
        toolOrResourceName: String?
    ): McpJsonRpc.IncomingMessage? {
        writeLine(payload.toString())
        return null // Responses arrive asynchronously on [incoming]
    }

    override suspend fun sendNotification(payload: JsonObject, protocolVersion: String?) {
        writeLine(payload.toString())
    }

    override suspend fun sendResponse(payload: JsonObject) {
        writeLine(payload.toString())
    }

    private suspend fun writeLine(line: String) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val out = checkNotNull(writer) { "MCP stdio transport is not started" }
            out.write(line)
            out.newLine()
            out.flush()
        }
    }

    override fun close() {
        runCatching { writer?.close() }
        runCatching { process?.destroy() }
        process = null
        writer = null
        scope.cancel()
    }

    private companion object {
        const val TAG = "StdioMcpTransport"
    }
}
