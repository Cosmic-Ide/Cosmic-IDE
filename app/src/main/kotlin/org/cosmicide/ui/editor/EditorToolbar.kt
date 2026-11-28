/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.saket.cascade.CascadeColumnScope
import me.saket.cascade.CascadeDropdownMenu
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.editor.EditorAction
import org.cosmicide.editor.formatter.EditorFormatters
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectCommand
import org.cosmicide.project.ProjectCommandKind
import org.cosmicide.project.ProjectTask
import org.cosmicide.project.ProjectTaskProvider
import java.io.File

@Composable
internal fun EmptyWorkspaceState(onOpenDrawer: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Code,
            contentDescription = null,
            modifier = Modifier.size(80.dp),
            tint = MaterialTheme.colorScheme.onPrimaryContainer
        )

        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "No file open",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Select a file from the project explorer to begin editing.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onOpenDrawer,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.height(48.dp)
        ) {
            Text("Open Project Explorer", fontFamily = FontFamily.SansSerif)
        }
    }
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
    onFindInFile: () -> Unit = {}
) {
    var showMenu by remember { mutableStateOf(false) }
    var showGoToLineDialog by remember { mutableStateOf(false) }
    var showStatsDialog by remember { mutableStateOf(false) }
    var selectedTaskProvider by remember(project.root.absolutePath) {
        mutableStateOf<ProjectTaskProvider?>(null)
    }
    val coroutineScope = rememberCoroutineScope()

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
            IconButton(
                onClick = onOpenDrawer,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(Icons.Default.Menu, contentDescription = "Open Drawer")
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
                    contentDescription = contributedRunCommand?.label,
                    tint = MaterialTheme.colorScheme.onSurface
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
                        imageVector = Icons.Default.Code,
                        contentDescription = "Debug Project (DAP)",
                        tint = when {
                            isPaused -> Color(0xFFF9E2AF)
                            isDebugging -> Color(0xFFA6E3A1)
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                }
            }
            IconButton(
                onClick = {
                    editorState?.undo()
                },
                enabled = file != null && canUndo,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Undo,
                    contentDescription = "Undo",
                    tint = if (canUndo) MaterialTheme.colorScheme.onSurface else Color.Gray
                )
            }
            IconButton(
                onClick = {
                    editorState?.redo()
                },
                enabled = file != null && canRedo,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Redo,
                    contentDescription = "Redo",
                    tint = if (canRedo) MaterialTheme.colorScheme.onSurface else Color.Gray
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
                    contentDescription = "More",
                    tint = MaterialTheme.colorScheme.onSurface
                )
                CascadeDropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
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

                    if (contributedActions.isNotEmpty()) {
                        contributedActions.forEach { action ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(action.label) },
                                onClick = {
                                    onRunEditorAction(action)
                                    showMenu = false
                                }
                            )
                        }
                    }

                    DropdownMenuItem(
                        text = { Text("Find in File") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.FindInPage,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            onFindInFile()
                            showMenu = false
                        })
                    DropdownMenuItem(
                        text = { Text(if (editorState?.hasSelection == true) "Format Selection" else "Format") },
                        leadingIcon = {
                            Icon(
                                Icons.AutoMirrored.Filled.FormatAlignLeft,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            if (editorState != null && file != null) {
                                if (editorState.hasSelection) {
                                    EditorFormatters.format(project, file, editorState, editorState.selection)
                                } else {
                                    EditorFormatters.format(project, file, editorState)
                                }
                            }
                            showMenu = false
                        })
                    DropdownMenuItem(
                        text = { Text("Expand Selection") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.ZoomOutMap,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            editorState?.let {
                                if (!it.hasSelection) {
                                    it.selectWordAt(it.cursorPosition)
                                } else {
                                    it.selectAll()
                                }
                            }
                            showMenu = false
                        })
                    DropdownMenuItem(
                        text = { Text("Code Folding") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null
                            )
                        },
                        children = {
                            DropdownMenuItem(
                                text = { Text("Fold All") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.KeyboardArrowUp,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    editorState?.foldAll()
                                    showMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Unfold All") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    editorState?.unfoldAll()
                                    showMenu = false
                                }
                            )
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Go To Line") },
                        leadingIcon = {
                            Icon(
                                Icons.Filled.KeyboardDoubleArrowRight,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            showGoToLineDialog = true
                            showMenu = false
                        })
                    DropdownMenuItem(
                        text = { Text("Statistics") },
                        leadingIcon = {
                            Icon(
                                Icons.AutoMirrored.Rounded.Notes,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            showStatsDialog = true
                            showMenu = false
                        })
                }
            }
        })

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
            })
    }

    if (showStatsDialog && editorState != null) {
        Statistics(
            content = editorState.buffer.getText(),
            onDismiss = { showStatsDialog = false }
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
