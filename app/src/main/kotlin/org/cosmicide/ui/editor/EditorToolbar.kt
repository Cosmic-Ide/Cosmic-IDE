package org.cosmicide.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.launch
import me.saket.cascade.CascadeColumnScope
import me.saket.cascade.CascadeDropdownMenu
import org.cosmicide.editor.EditorAction
import org.cosmicide.editor.lsp.foldingRangeCoordinator
import org.cosmicide.editor.lsp.selectionRangeCoordinator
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

@Composable
internal fun EditorToolbar(
    project: Project,
    file: File?,
    editor: CodeEditor,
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

    fun editorCanUndo(): Boolean {
        return editor.text.undoManager.canUndo()
    }

    fun editorCanRedo(): Boolean {
        return editor.text.undoManager.canRedo()
    }

    var canUndo by remember { mutableStateOf(editorCanUndo()) }
    var canRedo by remember { mutableStateOf(editorCanRedo()) }

    fun refreshHistoryState() {
        canUndo = editorCanUndo()
        canRedo = editorCanRedo()
    }

    LaunchedEffect(file) {
        refreshHistoryState()
    }

    DisposableEffect(editor) {
        val receipt = editor.subscribeAlways<ContentChangeEvent> {
            refreshHistoryState()
        }

        onDispose {
            receipt.unsubscribe()
        }
    }

    val contributedRunCommand = projectCommands.executableCommands().firstOrNull {
        it.kind == ProjectCommandKind.RUN
    }
    val contributedSyncCommand = projectCommands.executableCommands().firstOrNull {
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
            IconButton(
                onClick = {
                    editor.undo()
                    refreshHistoryState()
                },
                enabled = file != null,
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
                    editor.redo()
                    refreshHistoryState()
                },
                enabled = file != null,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Redo,
                    contentDescription = "Redo",
                    tint = if (canRedo) MaterialTheme.colorScheme.onSurface else Color.Gray
                )
            }

            IconButton(
                onClick = onFindInFile,
                enabled = file != null,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(
                    Icons.Filled.Search,
                    contentDescription = "Find & Replace",
                    tint = if (file != null) MaterialTheme.colorScheme.onSurface else Color.Gray
                )
            }

            Box {
                IconButton(
                    onClick = { showMenu = !showMenu },
                    shapes = IconButtonDefaults.shapes()
                ) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Editor Options")
                }

                CascadeDropdownMenu(
                    expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Terminal") },
                        leadingIcon = { Icon(Icons.Filled.Terminal, contentDescription = null) },
                        onClick = {
                            onOpenTerminal()
                            showMenu = false
                        })
                    if (contributedSyncCommand != null) {
                        DropdownMenuItem(
                            text = { Text(contributedSyncCommand.label) },
                            leadingIcon = { Icon(Icons.Rounded.Sync, contentDescription = null) },
                            onClick = {
                                onRunProjectCommand(contributedSyncCommand)
                                showMenu = false
                            })
                    }
                    if (projectCommands.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Run/Build") },
                            leadingIcon = {
                                Icon(
                                    Icons.Filled.PlayArrow,
                                    contentDescription = null
                                )
                            },
                            children = {
                                ProjectCommandMenuItems(
                                    commands = projectCommands,
                                    onRunProjectCommand = onRunProjectCommand,
                                    onDismissMenu = { showMenu = false }
                                )
                            })
                    }
                    if (taskProviders.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Tasks") },
                            leadingIcon = { Icon(Icons.Filled.Code, contentDescription = null) },
                            children = {
                                taskProviders.forEach { provider ->
                                    DropdownMenuItem(
                                        text = { Text(provider.displayName) },
                                        onClick = {
                                            selectedTaskProvider = provider
                                            showMenu = false
                                        }
                                    )
                                }
                            })
                    }
                    if (contributedActions.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Extensions") },
                            leadingIcon = { Icon(Icons.Filled.Code, contentDescription = null) },
                            children = {
                                contributedActions.forEach { action ->
                                    DropdownMenuItem(
                                        text = { Text(action.label) },
                                        onClick = {
                                            onRunEditorAction(action)
                                            showMenu = false
                                        }
                                    )
                                }
                            })
                    }
                    DropdownMenuItem(
                        text = { Text("Find & Replace") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        onClick = {
                            onFindInFile()
                            showMenu = false
                        })
                    DropdownMenuItem(
                        text = { Text(if (editor.cursor.isSelected) "Format Selection" else "Format") },
                        leadingIcon = {
                            Icon(
                                Icons.AutoMirrored.Filled.FormatAlignLeft,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            if (editor.cursor.isSelected) {
                                editor.formatCodeAsync(editor.cursor.left(), editor.cursor.right())
                            } else {
                                editor.formatCodeAsync()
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
                            coroutineScope.launch {
                                editor.selectionRangeCoordinator?.expandSelection()
                            }
                            showMenu = false
                        })
                    if (editor.selectionRangeCoordinator?.canShrink() == true) {
                        DropdownMenuItem(
                            text = { Text("Shrink Selection") },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.SelectAll,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                editor.selectionRangeCoordinator?.shrinkSelection()
                                showMenu = false
                            })
                    }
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
                                    editor.foldingRangeCoordinator?.foldAll()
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
                                    editor.foldingRangeCoordinator?.unfoldAll()
                                    showMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Fold Imports") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Code,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    editor.foldingRangeCoordinator?.foldImports()
                                    showMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Fold Comments") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Code,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    editor.foldingRangeCoordinator?.foldComments()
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

    if (showGoToLineDialog) {
        GoToLineDialog(
            lineCount = editor.lineCount,
            onDismiss = { showGoToLineDialog = false },
            onConfirm = { lineNumber ->
                editor.jumpToLine(lineNumber - 1)
                showGoToLineDialog = false
            })
    }

    if (showStatsDialog) {
        Statistics(
            content = editor.text,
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
