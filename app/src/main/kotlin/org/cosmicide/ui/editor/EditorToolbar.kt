/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch
import me.saket.cascade.CascadeColumnScope
import me.saket.cascade.CascadeDropdownMenu
import org.cosmicide.core.editor.lsp.LspEditorCoordinator
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.editor.EditorAction
import org.cosmicide.editor.formatter.EditorFormatters
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectCommand
import org.cosmicide.project.ProjectCommandKind
import org.cosmicide.project.ProjectTask
import org.cosmicide.project.ProjectTaskProvider
import org.cosmicide.project.RunConfiguration
import org.cosmicide.ui.components.EmptyStateView
import org.cosmicide.ui.theme.LocalCosmicSemanticColors
import java.io.File

@Composable
internal fun EmptyWorkspaceState(
    onOpenDrawer: () -> Unit,
    onOpenCommandPalette: (() -> Unit)? = null,
) {
    EmptyStateView(
        icon = Icons.Default.Code,
        title = "No file open",
        message = "Select a file from the project explorer or press Quick Open to start editing.",
        actionLabel = if (onOpenCommandPalette != null) "Quick Open File" else "Open Project Explorer",
        actionIcon = if (onOpenCommandPalette != null) Icons.Rounded.Search else Icons.Default.FolderOpen,
        onAction = onOpenCommandPalette ?: onOpenDrawer,
        usePrimaryButton = true
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorToolbar(
    project: Project,
    file: File?,
    editorState: EditorState?,
    onOpenDrawer: () -> Unit,
    projectCommands: List<ProjectCommand>,
    onRunProjectCommand: (ProjectCommand) -> Unit,
    taskProviders: List<ProjectTaskProvider>,
    onRunProjectTask: (ProjectTask) -> Unit,
    contributedActions: List<EditorAction>,
    onRunEditorAction: (EditorAction) -> Unit,
    onOpenTerminal: () -> Unit,
    onFindInFile: () -> Unit = {},
    showNavigationIcon: Boolean = true,
    isDirty: Boolean = false,
    onSave: (() -> Unit)? = null,
    onOpenCommandPalette: (() -> Unit)? = null,
    activeCoordinator: LspEditorCoordinator? = null,
    onShowMessage: ((String) -> Unit)? = null,
    runConfigurations: List<RunConfiguration> = emptyList(),
    onRunConfiguration: (RunConfiguration) -> Unit = {},
) {
    var showMenu by remember { mutableStateOf(false) }
    var showGoToLineDialog by remember { mutableStateOf(false) }
    var selectedTaskProvider by remember(project.root.absolutePath) {
        mutableStateOf<ProjectTaskProvider?>(null)
    }
    val coroutineScope = rememberCoroutineScope()
    val semanticColors = LocalCosmicSemanticColors.current

    val canUndo = editorState?.canUndo ?: false
    val canRedo = editorState?.canRedo ?: false

    val executableCommands = remember(projectCommands) { projectCommands.executableCommands().toList() }
    val contributedRunCommand = executableCommands.firstOrNull {
        it.kind == ProjectCommandKind.RUN
    }
    val contributedSyncCommand = executableCommands.firstOrNull {
        it.kind == ProjectCommandKind.SYNC
    }

    TopAppBar(
        title = {
            Text(
                text = file?.name ?: project.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        navigationIcon = {
            if (showNavigationIcon) {
                IconButton(
                    onClick = onOpenDrawer,
                    shapes = IconButtonDefaults.shapes()
                ) {
                    Icon(Icons.Default.Menu, contentDescription = "Open Explorer")
                }
            }
        },
        actions = {
            IconButton(
                enabled = contributedRunCommand != null,
                onClick = {
                    if (contributedRunCommand != null) onRunProjectCommand(contributedRunCommand)
                },
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = contributedRunCommand?.label ?: "Run",
                    tint = if (contributedRunCommand != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    }
                )
            }
            val startDebuggingHandler = org.cosmicide.editor.EditorDebuggerBridge.onStartDebugging
            if (startDebuggingHandler != null) {
                val isDebugging = org.cosmicide.editor.EditorDebuggerBridge.isDebugSessionActive
                val isPaused = org.cosmicide.editor.EditorDebuggerBridge.isDebugSessionPaused
                IconButton(
                    onClick = { startDebuggingHandler.invoke(project, file) },
                    shapes = IconButtonDefaults.shapes()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BugReport,
                        contentDescription = "Debug Project (DAP)",
                        tint = when {
                            isPaused -> semanticColors.debugPaused
                            isDebugging -> semanticColors.debugActive
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                }
            }
            IconButton(
                onClick = { editorState?.undo() },
                enabled = file != null && canUndo,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Undo,
                    contentDescription = "Undo",
                    tint = if (file != null && canUndo) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    }
                )
            }
            IconButton(
                onClick = { editorState?.redo() },
                enabled = file != null && canRedo,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Redo,
                    contentDescription = "Redo",
                    tint = if (file != null && canRedo) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    }
                )
            }
            if (contributedSyncCommand != null) {
                IconButton(
                    onClick = { onRunProjectCommand(contributedSyncCommand) },
                    shapes = IconButtonDefaults.shapes()
                ) {
                    Icon(
                        Icons.Filled.Sync,
                        contentDescription = contributedSyncCommand.label,
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            IconButton(
                onClick = onOpenTerminal,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(
                    Icons.Rounded.Terminal,
                    contentDescription = "Open Terminal",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            IconButton(
                onClick = { showMenu = true },
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = "More actions",
                    tint = MaterialTheme.colorScheme.onSurface
                )
                CascadeDropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    if (onOpenCommandPalette != null) {
                        DropdownMenuItem(
                            text = { Text("Command Palette") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Search, contentDescription = null)
                            },
                            onClick = {
                                showMenu = false
                                onOpenCommandPalette()
                            }
                        )
                    }
                    if (isDirty && onSave != null) {
                        DropdownMenuItem(
                            text = { Text("Save") },
                            leadingIcon = {
                                Icon(Icons.Filled.Save, contentDescription = null)
                            },
                            onClick = {
                                showMenu = false
                                onSave()
                            }
                        )
                    }
                    if (executableCommands.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Project Commands") },
                            children = {
                                ProjectCommandMenuItems(
                                    commands = executableCommands,
                                    onRunProjectCommand = onRunProjectCommand,
                                    onDismissMenu = { showMenu = false }
                                )
                            }
                        )
                    }

                    if (taskProviders.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Tasks") },
                            children = {
                                taskProviders.forEach { provider ->
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(provider.displayName) },
                                        onClick = {
                                            selectedTaskProvider = provider
                                            showMenu = false
                                        }
                                    )
                                }
                            }
                        )
                    }

                    if (runConfigurations.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Run Configurations") },
                            children = {
                                runConfigurations.forEach { config ->
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(config.name) },
                                        onClick = {
                                            onRunConfiguration(config)
                                            showMenu = false
                                        }
                                    )
                                }
                            }
                        )
                    }

                    if (contributedActions.isNotEmpty()) {
                        val groupedActions = contributedActions.groupBy { action ->
                            action.group?.takeIf { it.isNotBlank() }
                                ?: inferEditorActionGroup(action)
                        }
                        groupedActions.forEach { (groupName, groupActions) ->
                            DropdownMenuItem(
                                text = { Text(groupName) },
                                children = {
                                    groupActions.forEach { action ->
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text(action.label) },
                                            onClick = {
                                                onRunEditorAction(action)
                                                showMenu = false
                                            }
                                        )
                                    }
                                }
                            )
                        }
                    }

                    DropdownMenuItem(
                        text = { Text("Editor") },
                        leadingIcon = {
                            Icon(Icons.Rounded.FindInPage, contentDescription = null)
                        },
                        children = {
                            DropdownMenuItem(
                                text = { Text("Find in File") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.FindInPage, contentDescription = null)
                                },
                                onClick = {
                                    onFindInFile()
                                    showMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (editorState?.hasSelection == true) "Format Selection" else "Format Document") },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Filled.FormatAlignLeft, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    if (editorState != null && file != null) {
                                        coroutineScope.launch {
                                            val formatted = EditorFormatters.formatAsync(
                                                project = project,
                                                file = file,
                                                state = editorState,
                                                range = if (editorState.hasSelection) editorState.selection else null
                                            )
                                            if (!formatted) {
                                                onShowMessage?.invoke("No formatter available for ${file.name}")
                                            }
                                        }
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Expand Selection") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.ZoomOutMap, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    if (activeCoordinator != null && activeCoordinator.isConnected) {
                                        coroutineScope.launch {
                                            val expanded = activeCoordinator.expandSelection()
                                            if (!expanded) editorState?.expandSelection()
                                        }
                                    } else {
                                        editorState?.expandSelection()
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Fold All") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = null)
                                },
                                onClick = {
                                    editorState?.foldAll()
                                    showMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Unfold All") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null)
                                },
                                onClick = {
                                    editorState?.unfoldAll()
                                    showMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Go To Line") },
                                leadingIcon = {
                                    Icon(Icons.Filled.KeyboardDoubleArrowRight, contentDescription = null)
                                },
                                onClick = {
                                    showGoToLineDialog = true
                                    showMenu = false
                                }
                            )
                        }
                    )
                }
            }
        }
    )

    selectedTaskProvider?.let { provider ->
        ProjectTasksDialog(
            provider = provider,
            project = project,
            onDismiss = { selectedTaskProvider = null },
            onTaskSelected = onRunProjectTask
        )
    }

    if (showGoToLineDialog && editorState != null) {
        GoToLineDialog(
            lineCount = editorState.buffer.lineCount,
            onDismiss = { showGoToLineDialog = false },
            onConfirm = { lineNumber ->
                editorState.jumpToLine(lineNumber - 1)
                showGoToLineDialog = false
            },
            onConfirmPosition = { lineNumber, colNumber ->
                editorState.jumpToLine(lineNumber - 1, colNumber - 1)
                showGoToLineDialog = false
            }
        )
    }
}

@Composable
private fun CascadeColumnScope.ProjectCommandMenuItems(
    commands: List<ProjectCommand>,
    onRunProjectCommand: (ProjectCommand) -> Unit,
    onDismissMenu: () -> Unit
) {
    commands.forEach { command ->
        if (command.children.isNotEmpty()) {
                DropdownMenuItem(text = { Text(command.label) }, children = {
                ProjectCommandMenuItems(
                    commands = command.children,
                    onRunProjectCommand = onRunProjectCommand,
                    onDismissMenu = onDismissMenu
                )
            })
        } else {
            DropdownMenuItem(
                text = { Text(command.label) },
                onClick = {
                    onRunProjectCommand(command)
                    onDismissMenu()
                }
            )
        }
    }
}

private fun inferEditorActionGroup(action: EditorAction): String {
    val key = "${action.id} ${action.label}".lowercase()
    return when {
        "git" in key || "vcs" in key -> "VCS"
        "dap" in key || "debug" in key || "breakpoint" in key -> "Debug"
        "http" in key || "rest" in key -> "HTTP"
        else -> "Tools"
    }
}
