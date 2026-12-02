/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowRight
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.command.CommandExtensionPoints
import org.cosmicide.command.IdeCommand
import org.cosmicide.command.IdeCommandContext
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.editor.lsp.LspDocumentSymbolItem
import org.cosmicide.editor.lsp.LspNavigationService
import org.cosmicide.editor.lsp.LspSessionManager
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.project.Project
import org.cosmicide.ui.components.CommandModalItem
import org.cosmicide.ui.components.CommandModalDialog
import java.io.File

/**
 * Unified Command Palette (`>`), Quick Open file switcher (default), Document Symbols (`@`),
 * and Go To Line:Col (`:`) built on [CommandModalDialog] and [CommandPaletteEngine].
 */
@Composable
internal fun CommandPaletteDialog(
    project: Project,
    activeFile: File?,
    activeEditorState: EditorState?,
    recentFiles: List<File>,
    builtinCommands: List<IdeCommand>,
    initialQuery: String = ">",
    onOpenFile: (file: File, line: Int, column: Int) -> Unit,
    onJumpToLine: (line0Based: Int, column0Based: Int) -> Unit,
    onNavigateToPluginScreen: (pluginId: String, screenId: String, args: Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var rawQuery by remember(initialQuery) { mutableStateOf(initialQuery) }
    var projectFiles by remember(project.root.absolutePath) { mutableStateOf<List<File>>(emptyList()) }
    var isLoadingFiles by remember(project.root.absolutePath) { mutableStateOf(true) }
    var documentSymbols by remember(activeFile?.absolutePath) {
        mutableStateOf<List<LspDocumentSymbolItem>>(emptyList())
    }
    var isLoadingSymbols by remember(activeFile?.absolutePath) { mutableStateOf(false) }

    val parsed = remember(rawQuery) { CommandPaletteEngine.parseInput(rawQuery) }

    // Index project files off main thread
    LaunchedEffect(project.root.absolutePath) {
        isLoadingFiles = true
        projectFiles = withContext(Dispatchers.IO) {
            runCatching { CommandPaletteEngine.collectProjectFiles(project.root) }.getOrDefault(emptyList())
        }
        isLoadingFiles = false
    }

    // Load document symbols on demand when entering '@' mode
    LaunchedEffect(parsed.mode, activeFile?.absolutePath) {
        if (parsed.mode == PaletteMode.DOCUMENT_SYMBOLS && activeFile != null && documentSymbols.isEmpty()) {
            isLoadingSymbols = true
            documentSymbols = withContext(Dispatchers.IO) {
                val session = LspSessionManager.getSessionAsync(project, activeFile)
                if (session != null) {
                    LspNavigationService.queryDocumentSymbols(session, activeFile)
                } else {
                    emptyList()
                }
            }
            isLoadingSymbols = false
        }
    }

    val commandContextFactory: (String) -> IdeCommandContext = { ownerPluginId ->
        object : IdeCommandContext {
            override val project: Project = project
            override val activeFile: File? = activeFile
            override val activeEditor: EditorState? = activeEditorState
            override fun navigateToPluginScreen(screenId: String, args: Map<String, String>) {
                onNavigateToPluginScreen(ownerPluginId, screenId, args)
            }
            override fun openFile(file: File, line: Int, column: Int) {
                onOpenFile(file, line, column)
            }
        }
    }

    // Collect built-in + plugin-contributed commands safely
    val allCommands: List<Pair<IdeCommand, String>> = remember(
        project.root.absolutePath,
        activeFile?.absolutePath,
        builtinCommands
    ) {
        val list = ArrayList<Pair<IdeCommand, String>>()
        builtinCommands.forEach { list.add(it to "core") }
        runCatching {
            CosmicPluginHost.extensionRegistry
                .registrations(CommandExtensionPoints.COMMAND_PROVIDER)
                .filter { CosmicPluginHost.extensionSettings.isEnabled(it.extension) }
                .forEach { reg ->
                    val ctx = commandContextFactory(reg.ownerPluginId)
                    runCatching { reg.extension.commands(ctx) }
                        .getOrDefault(emptyList())
                        .forEach { cmd -> list.add(cmd to reg.ownerPluginId) }
                }
        }
        list.distinctBy { it.first.id }
    }

    val recentIndexMap = remember(recentFiles) {
        recentFiles.mapIndexed { idx, file -> file.absolutePath to (recentFiles.size - idx) * 20 }.toMap()
    }

    val modalItems: List<CommandModalItem> = remember(
        parsed,
        allCommands,
        projectFiles,
        documentSymbols,
        recentIndexMap,
        activeEditorState?.buffer?.lineCount
    ) {
        when (parsed.mode) {
            PaletteMode.COMMANDS -> {
                val candidates = allCommands.map { (cmd, ownerId) ->
                    val ctx = commandContextFactory(ownerId)
                    val enabled = runCatching { cmd.isEnabled(ctx) }.getOrDefault(true)
                    PaletteCandidate(
                        item = Triple(cmd, ownerId, enabled),
                        title = cmd.title,
                        subtitle = cmd.category,
                        boost = if (enabled) 10 else -50
                    )
                }
                CommandPaletteEngine.rankCandidates(parsed.query, candidates).map { ranked ->
                    val (cmd, _, enabled) = ranked.item
                    CommandModalItem(
                        id = "cmd:${cmd.id}",
                        title = cmd.title,
                        subtitle = cmd.description.ifBlank { null },
                        category = cmd.category,
                        shortcutBadge = cmd.shortcutHint,
                        icon = Icons.Rounded.Terminal,
                        enabled = enabled
                    )
                }
            }

            PaletteMode.FILES -> {
                val root = project.root
                val candidates = projectFiles.map { file ->
                    val rel = file.relativeToOrNull(root)?.path?.replace('\\', '/') ?: file.name
                    val parentRel = rel.substringBeforeLast('/', "")
                    PaletteCandidate(
                        item = file,
                        title = file.name,
                        subtitle = parentRel,
                        boost = recentIndexMap[file.absolutePath] ?: 0
                    )
                }
                CommandPaletteEngine.rankCandidates(parsed.query, candidates).map { ranked ->
                    CommandModalItem(
                        id = "file:${ranked.item.absolutePath}",
                        title = ranked.title,
                        subtitle = ranked.subtitle.ifBlank { null },
                        icon = Icons.Rounded.Description
                    )
                }
            }

            PaletteMode.DOCUMENT_SYMBOLS -> {
                val flat = documentSymbols.flatMap { it.flatten() }
                val candidates = flat.map { sym ->
                    PaletteCandidate(
                        item = sym,
                        title = sym.name,
                        subtitle = sym.detail.orEmpty()
                    )
                }
                CommandPaletteEngine.rankCandidates(parsed.query, candidates).map { ranked ->
                    val sym = ranked.item
                    CommandModalItem(
                        id = "sym:${sym.name}:${sym.selectionRange.start.line}:${sym.selectionRange.start.character}",
                        title = sym.name,
                        subtitle = sym.detail?.takeIf { it.isNotBlank() },
                        trailingText = "Ln ${sym.selectionRange.start.line + 1}",
                        icon = Icons.Rounded.Code
                    )
                }
            }

            PaletteMode.GO_TO_LINE -> {
                val lineCount = activeEditorState?.buffer?.lineCount ?: 0
                val parsedPos = CommandPaletteEngine.parseLineColumn(parsed.query, lineCount)
                if (parsedPos != null) {
                    listOf(
                        CommandModalItem(
                            id = "line:${parsedPos.first}:${parsedPos.second}",
                            title = "Go to Line ${parsedPos.first + 1}, Column ${parsedPos.second + 1}",
                            subtitle = activeFile?.name,
                            icon = Icons.Rounded.KeyboardDoubleArrowRight
                        )
                    )
                } else {
                    emptyList()
                }
            }

            PaletteMode.WORKSPACE_SYMBOLS -> emptyList()
        }
    }

    val placeholder = when (parsed.mode) {
        PaletteMode.COMMANDS -> "Run a command…"
        PaletteMode.FILES -> "Quick open file (prefix > for commands, @ symbols, : line)…"
        PaletteMode.DOCUMENT_SYMBOLS -> "Jump to symbol in ${activeFile?.name ?: "file"}…"
        PaletteMode.GO_TO_LINE -> "Type line or line:column (1–${activeEditorState?.buffer?.lineCount ?: 0})…"
        PaletteMode.WORKSPACE_SYMBOLS -> "Search workspace symbols…"
    }

    CommandModalDialog(
        query = rawQuery,
        onQueryChange = { rawQuery = it },
        placeholder = placeholder,
        items = modalItems,
        isLoading = (parsed.mode == PaletteMode.FILES && isLoadingFiles) ||
            (parsed.mode == PaletteMode.DOCUMENT_SYMBOLS && isLoadingSymbols),
        emptyTitle = when (parsed.mode) {
            PaletteMode.GO_TO_LINE -> "Enter a valid line number"
            PaletteMode.DOCUMENT_SYMBOLS -> "No symbols found"
            PaletteMode.COMMANDS -> "No matching commands"
            else -> "No matching files"
        },
        emptyMessage = when (parsed.mode) {
            PaletteMode.GO_TO_LINE -> "Use format :42 or :42:8."
            else -> "Try a different query or switch mode above."
        },
        filterBar = {
            FilterChip(
                selected = parsed.mode == PaletteMode.COMMANDS,
                onClick = { rawQuery = ">${parsed.query}" },
                label = { Text("> Commands") }
            )
            FilterChip(
                selected = parsed.mode == PaletteMode.FILES,
                onClick = { rawQuery = parsed.query },
                label = { Text("Files") }
            )
            if (activeFile != null) {
                FilterChip(
                    selected = parsed.mode == PaletteMode.DOCUMENT_SYMBOLS,
                    onClick = { rawQuery = "@${parsed.query}" },
                    label = { Text("@ Symbols") }
                )
                FilterChip(
                    selected = parsed.mode == PaletteMode.GO_TO_LINE,
                    onClick = { rawQuery = ":" },
                    label = { Text(": Line") }
                )
            }
        },
        onSelect = { selected ->
            when {
                selected.id.startsWith("cmd:") -> {
                    val cmdId = selected.id.removePrefix("cmd:")
                    val match = allCommands.firstOrNull { it.first.id == cmdId }
                    onDismiss()
                    if (match != null) {
                        val (cmd, ownerId) = match
                        val ctx = commandContextFactory(ownerId)
                        scope.launch {
                            runCatching { cmd.execute(ctx) }
                        }
                    }
                }
                selected.id.startsWith("file:") -> {
                    val path = selected.id.removePrefix("file:")
                    val target = projectFiles.firstOrNull { it.absolutePath == path }
                    onDismiss()
                    if (target != null) {
                        onOpenFile(target, 0, 0)
                    }
                }
                selected.id.startsWith("sym:") -> {
                    val parts = selected.id.split(":")
                    val line = parts.getOrNull(parts.size - 2)?.toIntOrNull() ?: 0
                    val col = parts.getOrNull(parts.size - 1)?.toIntOrNull() ?: 0
                    onDismiss()
                    onJumpToLine(line, col)
                }
                selected.id.startsWith("line:") -> {
                    val parts = selected.id.split(":")
                    val line = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    val col = parts.getOrNull(2)?.toIntOrNull() ?: 0
                    onDismiss()
                    onJumpToLine(line, col)
                }
            }
        },
        onDismissRequest = onDismiss
    )
}
