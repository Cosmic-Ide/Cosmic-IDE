/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.cosmicide.plugin.api.ExtensionRegistry
import org.cosmicide.project.CommandExecutionService
import org.cosmicide.project.CommandRequest
import org.cosmicide.project.ProjectExtensionPoints
import org.cosmicide.project.TerminalHostService
import org.cosmicide.ui.UserInteractionService
import org.cosmicide.workspace.WorkspaceService
import java.io.File

/**
 * Built-in IDE-specific MCP tools, resources, resource templates, and prompts exposed by
 * Cosmic IDE's local MCP server.
 */
class IdeMcpBuiltins(
    private val workspace: WorkspaceService,
    private val commandExecution: CommandExecutionService,
    private val terminalHost: TerminalHostService,
    private val userInteraction: UserInteractionService?,
    private val extensionRegistry: ExtensionRegistry? = null
) {

    fun tools(): List<McpRegisteredTool> = listOf(
        toolGetProjectInfo(),
        toolListFiles(),
        toolReadFile(),
        toolSearchText(),
        toolGetActiveEditor(),
        toolGetDiagnostics(),
        toolOpenFile(),
        toolEditFile(),
        toolCreateFile(),
        toolDeleteFile(),
        toolRunCommand(),
        toolListTasks(),
        toolRunTask(),
        toolOpenTerminal()
    )

    fun resources(): List<McpRegisteredResource> = listOf(
        McpRegisteredResource(
            McpResource(
                uri = "cosmic://project/info",
                name = "Active Project Info",
                description = "Metadata about the currently open project in Cosmic IDE",
                mimeType = "application/json"
            )
        ) {
            val project = workspace.activeProject.value
            val jsonText = if (project == null) {
                """{"open":false}"""
            } else {
                buildJsonObject {
                    put("open", true)
                    put("name", project.name)
                    put("root", project.root.absolutePath)
                    put("language", project.language.name)
                    put("openFilesCount", workspace.openFiles.value.size)
                }.toString()
            }
            listOf(McpResourceContent("cosmic://project/info", "application/json", text = jsonText))
        },
        McpRegisteredResource(
            McpResource(
                uri = "cosmic://editor/active",
                name = "Active Editor Buffer",
                description = "Full content of the currently active editor tab",
                mimeType = "text/plain"
            )
        ) {
            val file = workspace.activeFile.value
            val text = if (file != null) workspace.readFile(file).getOrDefault("") else ""
            listOf(McpResourceContent("cosmic://editor/active", "text/plain", text = text))
        },
        McpRegisteredResource(
            McpResource(
                uri = "cosmic://editor/selection",
                name = "Active Editor Selection",
                description = "Current selection range and selected text in the active editor",
                mimeType = "application/json"
            )
        ) {
            val sel = workspace.getActiveSelection()
            val text = if (sel == null) {
                """{"hasSelection":false}"""
            } else {
                buildJsonObject {
                    put("hasSelection", sel.selectedText.isNotEmpty())
                    put("file", sel.file.absolutePath)
                    put("startLine", sel.startLine)
                    put("startColumn", sel.startColumn)
                    put("endLine", sel.endLine)
                    put("endColumn", sel.endColumn)
                    put("selectedText", sel.selectedText)
                }.toString()
            }
            listOf(McpResourceContent("cosmic://editor/selection", "application/json", text = text))
        },
        McpRegisteredResource(
            McpResource(
                uri = "cosmic://editor/diagnostics",
                name = "Open Editor Diagnostics",
                description = "Current LSP and compiler diagnostics across open tabs",
                mimeType = "application/json"
            )
        ) {
            val diags = workspace.getDiagnostics(null)
            val arr = buildJsonArray {
                diags.forEach { d ->
                    add(buildJsonObject {
                        put("file", d.file.absolutePath)
                        put("line", d.startLine + 1)
                        put("column", d.startColumn + 1)
                        put("severity", d.severity)
                        put("message", d.message)
                        d.source?.let { put("source", it) }
                    })
                }
            }
            listOf(McpResourceContent("cosmic://editor/diagnostics", "application/json", text = arr.toString()))
        }
    )

    fun resourceTemplates(): List<McpResourceTemplate> = listOf(
        McpResourceTemplate(
            uriTemplate = "cosmic://project/file/{path}",
            name = "Project File",
            description = "Read any file inside the active project by relative path",
            mimeType = "text/plain"
        )
    )

    suspend fun readTemplateResource(uri: String): List<McpResourceContent>? {
        val prefix = "cosmic://project/file/"
        if (!uri.startsWith(prefix)) return null
        val relPath = uri.removePrefix(prefix)
        val project = workspace.activeProject.value ?: error("No active project")
        val target = workspace.resolveProjectFile(project, relPath)
            ?: error("Path escapes project root: $relPath")
        val content = workspace.readFile(target).getOrThrow()
        return listOf(McpResourceContent(uri = uri, mimeType = "text/plain", text = content))
    }

    fun prompts(): List<McpRegisteredPrompt> = listOf(
        McpRegisteredPrompt(
            McpPrompt(
                name = "explain_selection",
                title = "Explain Active Selection",
                description = "Explain the currently selected code or active file in Cosmic IDE"
            )
        ) {
            val sel = workspace.getActiveSelection()
            val text = if (sel != null && sel.selectedText.isNotBlank()) {
                "Explain the following code from ${sel.file.name} (lines ${sel.startLine + 1}-${sel.endLine + 1}):\n\n```\n${sel.selectedText}\n```"
            } else {
                val active = workspace.activeFile.value
                val content = active?.let { workspace.readFile(it).getOrNull() }.orEmpty()
                "Explain the active file ${active?.name ?: "(none)"}:\n\n```\n$content\n```"
            }
            McpPromptResult(
                description = "Explain active code selection",
                messages = listOf(McpPromptMessage("user", McpContent.Text(text)))
            )
        },
        McpRegisteredPrompt(
            McpPrompt(
                name = "fix_diagnostics",
                title = "Fix Diagnostics",
                description = "Fix all current errors and warnings in the open editors"
            )
        ) {
            val diags = workspace.getDiagnostics(null)
            val summary = if (diags.isEmpty()) {
                "There are currently no diagnostics in open files."
            } else {
                diags.joinToString("\n") { d ->
                    "- ${d.file.name}:${d.startLine + 1}:${d.startColumn + 1} [${d.severity}] ${d.message}"
                }
            }
            McpPromptResult(
                description = "Fix open editor diagnostics",
                messages = listOf(
                    McpPromptMessage(
                        "user",
                        McpContent.Text("Please inspect and fix the following IDE diagnostics:\n\n$summary")
                    )
                )
            )
        },
        McpRegisteredPrompt(
            McpPrompt(
                name = "review_changes",
                title = "Review Active File",
                description = "Review the active file for bugs, edge cases, and improvements",
                arguments = listOf(
                    McpPromptArgument(
                        name = "focus",
                        description = "Optional review focus (e.g., security, performance)",
                        required = false
                    )
                )
            )
        ) { args ->
            val file = workspace.activeFile.value
            val content = file?.let { workspace.readFile(it).getOrNull() }.orEmpty()
            val focus = args["focus"]?.takeIf { it.isNotBlank() }?.let { " Focus on: $it." }.orEmpty()
            McpPromptResult(
                description = "Review active file",
                messages = listOf(
                    McpPromptMessage(
                        "user",
                        McpContent.Text("Review ${file?.name ?: "the active file"} for bugs and improvements.$focus\n\n```\n$content\n```")
                    )
                )
            )
        }
    )

    private fun toolGetProjectInfo() = McpRegisteredTool(
        McpTool(
            name = "ide_get_project_info",
            description = "Get metadata about the currently active Cosmic IDE project and open tabs.",
            inputSchema = schemaObj(),
            annotations = McpToolAnnotations(readOnlyHint = true)
        )
    ) {
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No project is currently open in Cosmic IDE.")
        val openRel = workspace.openFiles.value.map { relPath(project.root, it) }
        val activeRel = workspace.activeFile.value?.let { relPath(project.root, it) }
        val payload = buildJsonObject {
            put("name", project.name)
            put("root", project.root.absolutePath)
            put("language", project.language.name)
            activeRel?.let { put("activeFile", it) }
            put("openFiles", buildJsonArray { openRel.forEach { add(JsonPrimitive(it)) } })
        }
        textResult(payload.toString())
    }

    private fun toolListFiles() = McpRegisteredTool(
        McpTool(
            name = "ide_list_files",
            description = "List files inside the active project filtered by optional path substring or extensions.",
            inputSchema = schemaObj(
                "query" to prop("string", "Optional relative path substring filter"),
                "extensions" to prop("string", "Comma-separated file extensions without dots (e.g., kt,java)"),
                "maxResults" to prop("integer", "Maximum number of files to return (default 200)")
            ),
            annotations = McpToolAnnotations(readOnlyHint = true)
        )
    ) { args ->
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No project is currently open.")
        val query = args["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val extRaw = args["extensions"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val extensions = extRaw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val maxResults = (args["maxResults"]?.jsonPrimitive?.intOrNull ?: 200).coerceIn(1, 500)
        val files = workspace.findFiles(project, query, extensions, maxResults)
        val listing = files.joinToString("\n") { relPath(project.root, it) }
        textResult(listing.ifEmpty { "(no matching files)" })
    }

    private fun toolReadFile() = McpRegisteredTool(
        McpTool(
            name = "ide_read_file",
            description = "Read a file in the active project (prefers live unsaved editor buffer). Supports optional line range.",
            inputSchema = schemaObj(
                "path" to prop("string", "Project-relative file path"),
                "startLine" to prop("integer", "Optional 1-based start line"),
                "endLine" to prop("integer", "Optional 1-based end line")
            ).withRequired("path"),
            annotations = McpToolAnnotations(readOnlyHint = true)
        )
    ) { args ->
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No project is currently open.")
        val path = args["path"]?.jsonPrimitive?.contentOrNull
            ?: return@McpRegisteredTool errorResult("Missing required 'path' argument.")
        val file = workspace.resolveProjectFile(project, path)
            ?: return@McpRegisteredTool errorResult("Invalid or out-of-bounds path: $path")
        val content = workspace.readFile(file).getOrElse {
            return@McpRegisteredTool errorResult("Failed to read $path: ${it.message}")
        }
        val startLine = args["startLine"]?.jsonPrimitive?.intOrNull
        val endLine = args["endLine"]?.jsonPrimitive?.intOrNull
        if (startLine == null && endLine == null) {
            return@McpRegisteredTool textResult(content)
        }
        val lines = content.lines()
        val from = ((startLine ?: 1) - 1).coerceIn(0, lines.size)
        val to = (endLine ?: lines.size).coerceIn(from, lines.size)
        val slice = lines.subList(from, to).mapIndexed { idx, line -> "${from + idx + 1}: $line" }
        textResult(slice.joinToString("\n"))
    }

    private fun toolSearchText() = McpRegisteredTool(
        McpTool(
            name = "ide_search_text",
            description = "Search for a text or regex pattern across files in the active project.",
            inputSchema = schemaObj(
                "query" to prop("string", "Text or regex pattern to search"),
                "extensions" to prop("string", "Optional comma-separated extensions"),
                "maxMatches" to prop("integer", "Maximum matches (default 50)")
            ).withRequired("query"),
            annotations = McpToolAnnotations(readOnlyHint = true)
        )
    ) { args ->
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No project is currently open.")
        val query = args["query"]?.jsonPrimitive?.contentOrNull
            ?: return@McpRegisteredTool errorResult("Missing 'query'")
        val maxMatches = (args["maxMatches"]?.jsonPrimitive?.intOrNull ?: 50).coerceIn(1, 200)
        val extensions = args["extensions"]?.jsonPrimitive?.contentOrNull.orEmpty()
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val files = workspace.findFiles(project, extensions = extensions, maxResults = 400)
        val matches = mutableListOf<String>()
        for (file in files) {
            if (matches.size >= maxMatches) break
            val content = workspace.readFile(file).getOrNull() ?: continue
            val rel = relPath(project.root, file)
            content.lines().forEachIndexed { idx, line ->
                if (matches.size < maxMatches && line.contains(query, ignoreCase = true)) {
                    matches += "$rel:${idx + 1}: ${line.trim()}"
                }
            }
        }
        textResult(matches.joinToString("\n").ifEmpty { "No matches found for '$query'." })
    }

    private fun toolGetActiveEditor() = McpRegisteredTool(
        McpTool(
            name = "ide_get_active_editor",
            description = "Get the active file path, cursor/selection range, and selected text.",
            inputSchema = schemaObj(),
            annotations = McpToolAnnotations(readOnlyHint = true)
        )
    ) {
        val project = workspace.activeProject.value
        val activeFile = workspace.activeFile.value
            ?: return@McpRegisteredTool textResult("No active editor file.")
        val sel = workspace.getActiveSelection()
        val obj = buildJsonObject {
            put("file", project?.let { relPath(it.root, activeFile) } ?: activeFile.name)
            if (sel != null) {
                put("startLine", sel.startLine + 1)
                put("startColumn", sel.startColumn + 1)
                put("endLine", sel.endLine + 1)
                put("endColumn", sel.endColumn + 1)
                put("selectedText", sel.selectedText)
            }
        }
        textResult(obj.toString())
    }

    private fun toolGetDiagnostics() = McpRegisteredTool(
        McpTool(
            name = "ide_get_diagnostics",
            description = "Get LSP/compiler diagnostics for a specific file or all open files.",
            inputSchema = schemaObj(
                "path" to prop("string", "Optional project-relative file path")
            ),
            annotations = McpToolAnnotations(readOnlyHint = true)
        )
    ) { args ->
        val project = workspace.activeProject.value
        val path = args["path"]?.jsonPrimitive?.contentOrNull
        val targetFile = if (project != null && !path.isNullOrBlank()) {
            workspace.resolveProjectFile(project, path)
                ?: return@McpRegisteredTool errorResult("Invalid path: $path")
        } else null
        val diags = workspace.getDiagnostics(targetFile)
        if (diags.isEmpty()) return@McpRegisteredTool textResult("No diagnostics.")
        val lines = diags.map { d ->
            val rel = project?.let { relPath(it.root, d.file) } ?: d.file.name
            "$rel:${d.startLine + 1}:${d.startColumn + 1} [${d.severity}] ${d.message}"
        }
        textResult(lines.joinToString("\n"))
    }

    private fun toolOpenFile() = McpRegisteredTool(
        McpTool(
            name = "ide_open_file",
            description = "Open a project file in the Cosmic IDE editor at an optional line and column.",
            inputSchema = schemaObj(
                "path" to prop("string", "Project-relative file path"),
                "line" to prop("integer", "Optional 1-based line number"),
                "column" to prop("integer", "Optional 1-based column number")
            ).withRequired("path")
        )
    ) { args ->
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No active project.")
        val path = args["path"]?.jsonPrimitive?.contentOrNull
            ?: return@McpRegisteredTool errorResult("Missing 'path'")
        val file = workspace.resolveProjectFile(project, path)
            ?: return@McpRegisteredTool errorResult("Invalid path: $path")
        val line = ((args["line"]?.jsonPrimitive?.intOrNull ?: 1) - 1).coerceAtLeast(0)
        val col = ((args["column"]?.jsonPrimitive?.intOrNull ?: 1) - 1).coerceAtLeast(0)
        val ok = workspace.openFile(file, line, col)
        textResult(if (ok) "Opened $path" else "Failed to open $path")
    }

    private fun toolEditFile() = McpRegisteredTool(
        McpTool(
            name = "ide_edit_file",
            description = "Propose an edit to a project file with a diff preview and user approval.",
            inputSchema = schemaObj(
                "path" to prop("string", "Project-relative file path"),
                "content" to prop("string", "Complete updated file content"),
                "description" to prop("string", "Short explanation of the change")
            ).withRequired("path", "content"),
            annotations = McpToolAnnotations(destructiveHint = false, idempotentHint = true)
        )
    ) { args ->
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No active project.")
        val path = args["path"]?.jsonPrimitive?.contentOrNull
            ?: return@McpRegisteredTool errorResult("Missing 'path'")
        val content = args["content"]?.jsonPrimitive?.contentOrNull
            ?: return@McpRegisteredTool errorResult("Missing 'content'")
        val desc = args["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val file = workspace.resolveProjectFile(project, path)
            ?: return@McpRegisteredTool errorResult("Invalid path: $path")
        val approved = workspace.proposeEditWithDiff(
            file = file,
            newContent = content,
            title = "Approve Edit: $path",
            description = desc
        ).getOrElse {
            return@McpRegisteredTool errorResult("Edit failed: ${it.message}")
        }
        if (approved) textResult("Applied edit to $path") else errorResult("User rejected edit to $path")
    }

    private fun toolCreateFile() = McpRegisteredTool(
        McpTool(
            name = "ide_create_file",
            description = "Create a new file in the active project with diff approval.",
            inputSchema = schemaObj(
                "path" to prop("string", "Project-relative file path"),
                "content" to prop("string", "Initial file content")
            ).withRequired("path", "content")
        )
    ) { args ->
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No active project.")
        val path = args["path"]?.jsonPrimitive?.contentOrNull
            ?: return@McpRegisteredTool errorResult("Missing 'path'")
        val content = args["content"]?.jsonPrimitive?.contentOrNull ?: ""
        val file = workspace.resolveProjectFile(project, path)
            ?: return@McpRegisteredTool errorResult("Invalid path: $path")
        if (file.exists()) {
            return@McpRegisteredTool errorResult("File already exists: $path. Use ide_edit_file instead.")
        }
        val approved = workspace.proposeEditWithDiff(
            file = file,
            newContent = content,
            title = "Create File: $path",
            description = "Create new file"
        ).getOrElse {
            return@McpRegisteredTool errorResult("Create failed: ${it.message}")
        }
        if (approved) textResult("Created $path") else errorResult("User rejected creating $path")
    }

    private fun toolDeleteFile() = McpRegisteredTool(
        McpTool(
            name = "ide_delete_file",
            description = "Delete a file in the active project after explicit user confirmation.",
            inputSchema = schemaObj("path" to prop("string", "Project-relative file path"))
                .withRequired("path"),
            annotations = McpToolAnnotations(destructiveHint = true)
        )
    ) { args ->
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No active project.")
        val path = args["path"]?.jsonPrimitive?.contentOrNull
            ?: return@McpRegisteredTool errorResult("Missing 'path'")
        val file = workspace.resolveProjectFile(project, path)
            ?: return@McpRegisteredTool errorResult("Invalid path: $path")
        if (!file.exists()) return@McpRegisteredTool errorResult("File does not exist: $path")
        val confirmed = userInteraction?.confirm(
            title = "Delete File?",
            message = "Allow MCP tool to delete '$path'?",
            confirmLabel = "Delete",
            destructive = true
        ) ?: false
        if (!confirmed) return@McpRegisteredTool errorResult("User declined file deletion.")
        if (file.delete()) textResult("Deleted $path") else errorResult("Failed to delete $path")
    }

    private fun toolRunCommand() = McpRegisteredTool(
        McpTool(
            name = "ide_run_command",
            description = "Run a shell command in the active project's Cosmic toolchain environment (requires user confirmation).",
            inputSchema = schemaObj(
                "command" to prop("string", "Shell command to run via sh -c")
            ).withRequired("command"),
            annotations = McpToolAnnotations(destructiveHint = true, openWorldHint = true)
        )
    ) { args ->
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No active project.")
        val command = args["command"]?.jsonPrimitive?.contentOrNull
            ?: return@McpRegisteredTool errorResult("Missing 'command'")
        val confirmed = userInteraction?.confirm(
            title = "Run Shell Command?",
            message = "Allow MCP tool to execute in ${project.name}:\n\n$command",
            confirmLabel = "Run",
            destructive = true
        ) ?: false
        if (!confirmed) return@McpRegisteredTool errorResult("User declined command execution.")
        val result = commandExecution.execute(
            CommandRequest(
                command = "sh",
                arguments = listOf("-c", command),
                workingDirectory = project.root
            )
        )
        McpToolResult(
            content = listOf(
                McpContent.Text("Exit code: ${result.exitCode}\n${result.output}")
            ),
            isError = !result.successful
        )
    }

    private fun toolListTasks() = McpRegisteredTool(
        McpTool(
            name = "ide_list_tasks",
            description = "List available project tasks contributed by build-system plugins.",
            inputSchema = schemaObj(),
            annotations = McpToolAnnotations(readOnlyHint = true)
        )
    ) {
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No active project.")
        val providers = extensionRegistry?.extensions(ProjectExtensionPoints.TASK_PROVIDER).orEmpty()
        val tasks = providers.filter { it.supports(project) }.flatMap { it.tasks(project) }
        if (tasks.isEmpty()) return@McpRegisteredTool textResult("No project tasks discovered.")
        val text = tasks.joinToString("\n") { "${it.label}: ${it.command} (${it.description})" }
        textResult(text)
    }

    private fun toolRunTask() = McpRegisteredTool(
        McpTool(
            name = "ide_run_task",
            description = "Run a named project task from ide_list_tasks (requires user confirmation).",
            inputSchema = schemaObj("taskName" to prop("string", "Exact task label or id"))
                .withRequired("taskName"),
            annotations = McpToolAnnotations(destructiveHint = true)
        )
    ) { args ->
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No active project.")
        val taskName = args["taskName"]?.jsonPrimitive?.contentOrNull
            ?: return@McpRegisteredTool errorResult("Missing 'taskName'")
        val providers = extensionRegistry?.extensions(ProjectExtensionPoints.TASK_PROVIDER).orEmpty()
        val task = providers.filter { it.supports(project) }.flatMap { it.tasks(project) }
            .firstOrNull { it.label == taskName || it.id == taskName }
            ?: return@McpRegisteredTool errorResult("Unknown task: $taskName")
        val confirmed = userInteraction?.confirm(
            title = "Run Project Task?",
            message = "Run task '${task.label}'?\n\n${task.command}",
            confirmLabel = "Run"
        ) ?: false
        if (!confirmed) return@McpRegisteredTool errorResult("User declined task execution.")
        val result = commandExecution.execute(
            CommandRequest(
                command = "sh",
                arguments = listOf("-c", task.command),
                workingDirectory = project.root
            )
        )
        McpToolResult(
            content = listOf(McpContent.Text("Exit code: ${result.exitCode}\n${result.output}")),
            isError = !result.successful
        )
    }

    private fun toolOpenTerminal() = McpRegisteredTool(
        McpTool(
            name = "ide_open_terminal",
            description = "Open an interactive terminal tab in Cosmic IDE.",
            inputSchema = schemaObj(
                "title" to prop("string", "Terminal tab title"),
                "command" to prop("string", "Optional command to launch")
            )
        )
    ) { args ->
        val project = workspace.activeProject.value
            ?: return@McpRegisteredTool errorResult("No active project.")
        val title = args["title"]?.jsonPrimitive?.contentOrNull ?: "MCP Terminal"
        val command = args["command"]?.jsonPrimitive?.contentOrNull
        if (!command.isNullOrBlank()) {
            val confirmed = userInteraction?.confirm(
                title = "Open Terminal Command?",
                message = "Open terminal '$title' running:\n$command",
                confirmLabel = "Open"
            ) ?: false
            if (!confirmed) return@McpRegisteredTool errorResult("User declined opening terminal.")
        }
        val opened = terminalHost.openTerminal(
            title = title,
            workingDirectory = project.root,
            command = command
        )
        textResult(if (opened) "Opened terminal '$title'" else "Terminal host is not attached.")
    }

    private fun relPath(root: File, file: File): String =
        runCatching { file.canonicalFile.relativeTo(root.canonicalFile).path }.getOrDefault(file.name)

    private fun textResult(text: String) = McpToolResult(content = listOf(McpContent.Text(text)))
    private fun errorResult(msg: String) = McpToolResult(content = listOf(McpContent.Text(msg)), isError = true)

    private fun prop(type: String, description: String): JsonObject = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    private fun schemaObj(vararg props: Pair<String, JsonObject>): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            props.forEach { (k, v) -> put(k, v) }
        })
    }

    private fun JsonObject.withRequired(vararg keys: String): JsonObject = buildJsonObject {
        this@withRequired.forEach { (k, v) -> put(k, v) }
        put("required", buildJsonArray { keys.forEach { add(JsonPrimitive(it)) } })
    }
}
