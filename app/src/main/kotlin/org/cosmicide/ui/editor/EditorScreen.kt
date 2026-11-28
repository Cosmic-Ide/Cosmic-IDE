package org.cosmicide.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import org.cosmicide.app.LocalAppContainer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.editor.EditorAction
import org.cosmicide.editor.EditorActionContext
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.EditorPreviewPresentation
import org.cosmicide.editor.preview.EditorPreviews
import org.cosmicide.model.EditorViewModel
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectCommand
import org.cosmicide.project.ProjectTask
import java.io.File

@Composable
fun EditorScreen(
    project: Project,
    viewModel: EditorViewModel = viewModel(),
    onNavigateToPluginScreen: (String, String, Map<String, String>) -> Unit
) {
    val projectSessionServices = LocalAppContainer.current.projectSessionServices
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    var drawerTab by rememberSaveable { mutableStateOf(DrawerTab.FILES) }
    var showInFileSearch by rememberSaveable { mutableStateOf(false) }
    var toolWindowHeightDp by rememberSaveable(project.root.absolutePath) {
        mutableFloatStateOf(CollapsedEditorToolWindowHeightDp)
    }
    var toolWindowSessionState by remember(project.root.absolutePath) {
        mutableStateOf(EditorToolWindowSessionState())
    }
    val projectCommands = remember(project.root.absolutePath) {
        projectSessionServices.commands(project)
    }
    val projectTaskProviders = remember(project.root.absolutePath) {
        projectSessionServices.taskProviders(project)
    }
    val projectSyncStrategy = remember(projectCommands) {
        resolveProjectSyncStrategy(projectCommands)
    }
    val projectSyncCommand =
        (projectSyncStrategy as? ProjectSyncStrategy.PluginCommand)?.command
    val isProjectSyncing =
        (projectSyncCommand != null && toolWindowSessionState.isProjectSyncInProgress)

    DisposableEffect(project.root.absolutePath) {
        viewModel.onDocumentSaved = { file, content ->
            org.cosmicide.editor.lsp.LspSessionManager.notifyDocumentSaved(project, file, content)
        }
        viewModel.onDocumentClosed = { file ->
            org.cosmicide.editor.lsp.LspSessionManager.notifyDocumentClosed(project, file)
        }
        onDispose {
            viewModel.onDocumentSaved = null
            viewModel.onDocumentClosed = null
            viewModel.saveActiveDocument()
            org.cosmicide.editor.lsp.LspSessionManager.closeSessionsForProject(project)
        }
    }
    val openFiles = viewModel.openFiles
    val activeFile = viewModel.activeFile
    val activePreviewProvider = activeFile?.let { EditorPreviews.providerFor(project, it) }
    val isPreviewOnly =
        activePreviewProvider?.presentation == EditorPreviewPresentation.PREVIEW_ONLY

    val activeEditorState = activeFile?.let { viewModel.getOrCreateState(it) }

    val pluginToolWindowTabs = remember(project.root.absolutePath) {
        CosmicPluginHost.enabledExtensions(EditorExtensionPoints.TOOL_WINDOW_PROVIDER)
            .filter { runCatching { it.supports(project) }.getOrDefault(false) }
    }

    val pluginOverlays = remember(project.root.absolutePath, activeFile) {
        CosmicPluginHost.enabledExtensions(EditorExtensionPoints.OVERLAY_PROVIDER)
            .filter { runCatching { it.supports(project, activeFile) }.getOrDefault(false) }
    }

    val contributedActions = remember(project.root.absolutePath, activeFile) {
        CosmicPluginHost.extensionRegistry.registrations(EditorExtensionPoints.EDITOR_ACTION_PROVIDER)
            .filter { CosmicPluginHost.extensionSettings.isEnabled(it.extension) }
            .flatMap { registration ->
                val provider = registration.extension
                val pluginId = registration.ownerPluginId
                provider.actions(project, activeFile).map { action ->
                    action to pluginId
                }
            }
    }

    val onRunEditorAction: (EditorAction) -> Unit = { action ->
        val pluginId = contributedActions.first { it.first.id == action.id }.second
        val actionContext = object : EditorActionContext {
            override val project: Project = project
            override val file: File? = activeFile
            override fun navigateToPluginScreen(screenId: String, args: Map<String, String>) {
                onNavigateToPluginScreen(pluginId, screenId, args)
            }
        }
        action.onClick(actionContext)
    }

    val currentEditorContent = {
        if (isPreviewOnly) null else activeEditorState?.buffer?.getText()
    }

    val openTerminalSession: (String, String, List<String>?) -> Unit =
        { title, executable, initialArgs ->
            toolWindowSessionState =
                toolWindowSessionState.openTerminal(title, executable, initialArgs)
            if (toolWindowHeightDp < DefaultEditorToolWindowHeightDp) {
                toolWindowHeightDp = DefaultEditorToolWindowHeightDp
            }
        }

    val runProjectCommand: (ProjectCommand) -> Unit = { command ->
        if (command.id == projectSyncCommand?.id) {
            toolWindowSessionState = toolWindowSessionState.rerunProjectSync()
            if (toolWindowHeightDp < DefaultEditorToolWindowHeightDp) {
                toolWindowHeightDp = DefaultEditorToolWindowHeightDp
            }
        } else {
            openTerminalSession(
                command.label,
                "bash",
                projectCommandShellArguments(command.command)
            )
        }
    }

    val runProjectTask: (ProjectTask) -> Unit = { task ->
        openTerminalSession(
            task.label,
            "bash",
            projectCommandShellArguments(task.command)
        )
    }

    val openFile = { newFile: File ->
        viewModel.openFile(newFile, currentEditorContent())
    }

    var pendingNavigationTarget by remember { mutableStateOf<org.cosmicide.editor.navigation.NavigationTarget?>(null) }

    DisposableEffect(activeFile, project.root.absolutePath) {
        org.cosmicide.editor.EditorDebuggerBridge.activeProject = project
        org.cosmicide.editor.EditorDebuggerBridge.activeFile = activeFile
        org.cosmicide.editor.EditorDebuggerBridge.onOpenToolWindowTab = { tabId ->
            toolWindowSessionState = toolWindowSessionState.selectTab(tabId)
            if (toolWindowHeightDp < DefaultEditorToolWindowHeightDp) {
                toolWindowHeightDp = DefaultEditorToolWindowHeightDp
            }
        }
        org.cosmicide.editor.EditorDebuggerBridge.onNavigateToLocation = { file, line, col ->
            org.cosmicide.editor.navigation.EditorNavigationCoordinator.navigate(
                org.cosmicide.editor.navigation.NavigationTarget(
                    file = file,
                    startLine = line,
                    startColumn = col,
                    endLine = line,
                    endColumn = col
                )
            )
        }
        org.cosmicide.editor.navigation.EditorNavigationCoordinator.navigateTo = { target ->
            if (target.file.absolutePath == activeFile?.absolutePath) {
                val state = viewModel.getOrCreateState(target.file)
                val line = target.startLine.coerceIn(0, (state.buffer.lineCount - 1).coerceAtLeast(0))
                val col = target.startColumn.coerceIn(0, state.buffer.getLineLength(line))
                val endLine = target.endLine.coerceIn(0, (state.buffer.lineCount - 1).coerceAtLeast(0))
                val endCol = target.endColumn.coerceIn(0, state.buffer.getLineLength(endLine))
                if (endLine > line || endCol > col) {
                    state.selection = TextRange(
                        TextPosition(line, col),
                        TextPosition(endLine, endCol)
                    )
                    state.cursorPosition = TextPosition(endLine, endCol)
                } else {
                    state.setCursor(TextPosition(line, col))
                }
                state.scrollToPosition(TextPosition(line, col), center = true)
            } else {
                pendingNavigationTarget = target
                openFile(target.file)
            }
        }
        onDispose {
            org.cosmicide.editor.navigation.EditorNavigationCoordinator.navigateTo = null
            org.cosmicide.editor.EditorDebuggerBridge.onOpenToolWindowTab = null
            org.cosmicide.editor.EditorDebuggerBridge.onNavigateToLocation = null
        }
    }

    LaunchedEffect(activeFile, isPreviewOnly, pendingNavigationTarget) {
        activeFile?.let { file ->
            val state = viewModel.getOrCreateState(file)
            pendingNavigationTarget?.let { target ->
                if (target.file.absolutePath == file.absolutePath) {
                    val line = target.startLine.coerceIn(0, (state.buffer.lineCount - 1).coerceAtLeast(0))
                    val col = target.startColumn.coerceIn(0, state.buffer.getLineLength(line))
                    val endLine = target.endLine.coerceIn(0, (state.buffer.lineCount - 1).coerceAtLeast(0))
                    val endCol = target.endColumn.coerceIn(0, state.buffer.getLineLength(endLine))
                    if (endLine > line || endCol > col) {
                        state.selection = TextRange(
                            TextPosition(line, col),
                            TextPosition(endLine, endCol)
                        )
                        state.cursorPosition = TextPosition(endLine, endCol)
                    } else {
                        state.setCursor(TextPosition(line, col))
                    }
                    state.scrollToPosition(TextPosition(line, col), center = true)
                    pendingNavigationTarget = null
                }
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when (drawerTab) {
                            DrawerTab.FILES -> "Project Explorer"
                            DrawerTab.SEARCH_ALL -> "Find in Files"
                            DrawerTab.SYMBOLS -> "Workspace Symbols"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { drawerTab = DrawerTab.FILES }) {
                            Icon(
                                imageVector = Icons.Default.Folder,
                                contentDescription = "Files",
                                tint = if (drawerTab == DrawerTab.FILES) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { drawerTab = DrawerTab.SEARCH_ALL }) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = "Find in Files",
                                tint = if (drawerTab == DrawerTab.SEARCH_ALL) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { drawerTab = DrawerTab.SYMBOLS }) {
                            Icon(
                                imageVector = Icons.Default.Code,
                                contentDescription = "Workspace Symbols",
                                tint = if (drawerTab == DrawerTab.SYMBOLS) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                HorizontalDivider()
                when (drawerTab) {
                    DrawerTab.FILES -> {
                        ProjectTreeView(rootDir = project.root, onFileClick = { file ->
                            openFile(file)
                            scope.launch { drawerState.close() }
                        }, onExecuteFile = {
                            scope.launch { drawerState.close() }
                        })
                    }
                    DrawerTab.SEARCH_ALL -> {
                        WorkspaceTextSearchView(
                            project = project,
                            onNavigate = { file, line, col, length ->
                                pendingNavigationTarget = org.cosmicide.editor.navigation.NavigationTarget(
                                    file = file,
                                    startLine = line,
                                    startColumn = col,
                                    endLine = line,
                                    endColumn = col + length
                                )
                                openFile(file)
                                scope.launch { drawerState.close() }
                            }
                        )
                    }
                    DrawerTab.SYMBOLS -> {
                        WorkspaceSymbolSearchView(
                            project = project,
                            activeFile = activeFile,
                            onNavigate = { target ->
                                val file = target.file ?: org.cosmicide.editor.lsp.LspNavigationService.uriToFile(target.uri)
                                if (file != null) {
                                    pendingNavigationTarget = org.cosmicide.editor.navigation.NavigationTarget(
                                        file = file,
                                        startLine = target.range.start.line,
                                        startColumn = target.range.start.character,
                                        endLine = target.range.end.line,
                                        endColumn = target.range.end.character
                                    )
                                    openFile(file)
                                    scope.launch { drawerState.close() }
                                }
                            }
                        )
                    }
                }
            }
        },
        gesturesEnabled = drawerState.isOpen
    ) {
        Scaffold(
            topBar = {
                Column {
                    EditorToolbar(
                        project = project,
                        file = activeFile,
                        editorState = activeEditorState,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        projectCommands = projectCommands,
                        onRunProjectCommand = runProjectCommand,
                        taskProviders = projectTaskProviders,
                        onRunProjectTask = runProjectTask,
                        contributedActions = contributedActions.map { it.first },
                        onRunEditorAction = onRunEditorAction,
                        onOpenTerminal = {
                            openTerminalSession("Terminal", "bash", listOf("-i"))
                        },
                        onFindInFile = {
                            showInFileSearch = !showInFileSearch
                        }
                    )

                    if (isProjectSyncing) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    if (openFiles.isNotEmpty()) {
                        PrimaryScrollableTabRow(
                            selectedTabIndex = openFiles.indexOf(activeFile).coerceAtLeast(0),
                            edgePadding = 2.dp,
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            divider = { HorizontalDivider() }) {
                            openFiles.forEach { file ->
                                EditorFileTab(
                                    file = file,
                                    isSelected = file == activeFile,
                                    onSelect = { openFile(file) },
                                    onClose = {
                                        viewModel.closeTab(file, currentEditorContent())
                                    }
                                )
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp)
                    }

                    if (activeFile != null && !isPreviewOnly) {
                        DocumentBreadcrumbBar(
                            project = project,
                            file = activeFile,
                            editorState = activeEditorState
                        )
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize()
            ) {
                EditorToolWindowLayout(
                    project = project,
                    projectSyncCommand = projectSyncCommand,
                    state = toolWindowSessionState,
                    heightDp = toolWindowHeightDp,
                    activeFile = activeFile,
                    pluginTabs = pluginToolWindowTabs,
                    onStateChange = { toolWindowSessionState = it },
                    onHeightChange = { toolWindowHeightDp = it },
                    editorContent = { additionalBottomPadding ->
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (activeFile != null) {
                                if (isPreviewOnly) {
                                    PreviewProviderContent(
                                        provider = activePreviewProvider,
                                        project = project,
                                        file = activeFile,
                                        content = null,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(bottom = additionalBottomPadding.dp)
                                    )
                                } else {
                                    TextEditorContent(
                                        project = project,
                                        file = activeFile,
                                        previewProvider = activePreviewProvider,
                                        additionalBottomPadding = additionalBottomPadding,
                                        onContentChange = { newText ->
                                            viewModel.onDocumentContentChanged(activeFile, newText)
                                        }
                                    )
                                }
                            } else {
                                EmptyWorkspaceState(
                                    onOpenDrawer = { scope.launch { drawerState.open() } }
                                )
                            }

                            pluginOverlays.forEach { overlay ->
                                overlay.Content(project = project, file = activeFile)
                            }
                        }
                    }
                )

                if (showInFileSearch && activeFile != null && !isPreviewOnly) {
                    InFileSearchBar(
                        editorState = activeEditorState,
                        onDismiss = { showInFileSearch = false },
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            }
        }
    }
}

private enum class DrawerTab {
    FILES, SEARCH_ALL, SYMBOLS
}

@Composable
private fun EditorFileTab(
    file: File,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit
) {
    Tab(
        selected = isSelected,
        onClick = onSelect,
        text = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(6.dp))
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(18.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Tab",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    )
}
