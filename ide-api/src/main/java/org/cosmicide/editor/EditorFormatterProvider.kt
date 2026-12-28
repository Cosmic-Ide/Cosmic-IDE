/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor

import kotlinx.coroutines.runBlocking
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.PluginStorage
import org.cosmicide.plugin.api.register
import org.cosmicide.project.CommandExecutionService
import org.cosmicide.project.CommandRequest
import org.cosmicide.project.IdeServices
import org.cosmicide.project.Project
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class EditorFormatterRequest(
    val project: Project?,
    val file: File,
    val text: String,
    val range: TextRange? = null
)

data class EditorFormatterResult(
    val text: String,
    val replacementRange: TextRange? = null
)

interface EditorFormatterProvider : ConfigurableExtension {
    val priority: Int
        get() = 0

    fun supports(request: EditorFormatterRequest): Boolean

    fun format(request: EditorFormatterRequest): EditorFormatterResult

    /**
     * Suspendable formatting hook that allows LSP or external CLI formatters to run without blocking
     * the UI thread. Defaults to [format] for backward compatibility.
     */
    suspend fun formatAsync(request: EditorFormatterRequest): EditorFormatterResult = format(request)
}

/**
 * Registers a CLI-backed formatter with a 30s command-availability cache, temp file management
 * in plugin cache storage, and clean fallback to original text on error.
 */
fun PluginContext.registerCliFormatter(
    id: String,
    displayName: String,
    fileExtensions: Set<String>,
    command: String,
    argsBuilder: (tempFile: File, request: EditorFormatterRequest) -> List<String>,
    description: String = "",
    priority: Int = 300,
    readsModifiedTempFile: Boolean = true,
    timeoutMillis: Long = 15_000L,
    extraSupports: ((EditorFormatterRequest) -> Boolean)? = null
): Disposable {
    val normalizedExts = fileExtensions.map { it.lowercase().removePrefix(".") }.toSet()
    val availabilityCache = ConcurrentHashMap<String, Pair<Long, Boolean>>()
    val commands = services.get(IdeServices.COMMAND_EXECUTION)
    val storage = services.get(PluginStorage.KEY)

    fun isToolAvailable(workingDir: File?): Boolean {
        val exec = commands ?: return false
        val dir = workingDir ?: storage?.cacheDir ?: return false
        val key = "${command}:${dir.absolutePath}"
        val now = System.currentTimeMillis()
        val cached = availabilityCache[key]
        if (cached != null && now - cached.first < 30_000L) {
            return cached.second
        }
        val available = runCatching { exec.isCommandAvailable(command, dir) }.getOrDefault(false)
        availabilityCache[key] = now to available
        return available
    }

    val provider = object : EditorFormatterProvider {
        override val id: String = id
        override val displayName: String = displayName
        override val description: String = description
        override val priority: Int = priority

        override fun supports(request: EditorFormatterRequest): Boolean {
            if (request.file.extension.lowercase() !in normalizedExts) return false
            if (extraSupports != null && !extraSupports(request)) return false
            return isToolAvailable(request.project?.root ?: request.file.parentFile)
        }

        override fun format(request: EditorFormatterRequest): EditorFormatterResult =
            runBlocking { formatAsync(request) }

        override suspend fun formatAsync(request: EditorFormatterRequest): EditorFormatterResult {
            val exec: CommandExecutionService = commands ?: return EditorFormatterResult(request.text)
            val ext = request.file.extension.ifBlank { "tmp" }
            val tempDir = storage?.cacheDir ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp")
            tempDir.mkdirs()
            val tempFile = File(tempDir, "fmt-${System.nanoTime()}.$ext")
            return try {
                tempFile.writeText(request.text, Charsets.UTF_8)
                val result = exec.execute(
                    CommandRequest(
                        command = command,
                        arguments = argsBuilder(tempFile, request),
                        workingDirectory = request.project?.root ?: request.file.parentFile ?: tempDir
                    )
                )
                if (result.exitCode != 0) {
                    logger.warn("Formatter '$command' exited with ${result.exitCode}: ${result.output}")
                    EditorFormatterResult(request.text)
                } else {
                    val formatted = if (readsModifiedTempFile) {
                        tempFile.readText(Charsets.UTF_8)
                    } else {
                        result.output.ifEmpty { request.text }
                    }
                    EditorFormatterResult(formatted)
                }
            } catch (error: Throwable) {
                logger.warn("Formatter '$command' failed for ${request.file.name}", error)
                EditorFormatterResult(request.text)
            } finally {
                tempFile.delete()
            }
        }
    }

    return register(EditorExtensionPoints.FORMATTER_PROVIDER, provider, priority)
}
