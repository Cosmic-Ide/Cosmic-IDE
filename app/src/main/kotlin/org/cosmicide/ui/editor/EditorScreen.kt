package org.cosmicide.ui.editor

import android.content.Context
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.app.LocalAppContainer
import org.cosmicide.editor.EditorAction
import org.cosmicide.editor.EditorActionContext
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.EditorPreviewPresentation
import org.cosmicide.editor.lsp.disposeLspLanguage
import org.cosmicide.editor.lsp.foldingRangeCoordinator
import org.cosmicide.editor.preview.EditorPreviews
import org.cosmicide.model.EditorViewModel
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectCommand
import org.cosmicide.project.ProjectTask
import java.io.File

private class EditorTabSession(
    val editor: CodeEditor
) {
    var initialized = false
    var isApplyingInitialContent = false
    var unsubscribeContentChanges: (() -> Unit)? = null

    fun release() {
        unsubscribeContentChanges?.invoke()
        editor.disposeLspLanguage()
        editor.release()
    }
}

private fun createEditorTabSession(
    context: Context,
    file: File,
    viewModel: EditorViewModel
): EditorTabSession {
    val editor = setCodeEditorFactory(context, CodeEditorState())
    val session = EditorTabSession(editor)
    val receipt = editor.subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
        if (!session.isApplyingInitialContent) {
            val coordinator = editor.foldingRangeCoordinator
            if (coordinator?.isFoldingInternalUpdate != true) {
                val cleanContent = coordinator?.getCleanText() ?: editor.text.toString()
                viewModel.onDocumentContentChanged(file, cleanContent)
            }
        }
    }
    session.unsubscribeContentChanges = receipt::unsubscribe
    return session
}

@Composable
fun EditorScreen(
    project: Project,
    viewModel: EditorViewModel = viewModel(),
    onNavigateToPluginScreen: (String, String, Map<String, String>) -> Unit
) {
    val context = LocalContext.current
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
    val openFiles = viewModel.openFiles
    val activeFile = viewModel.activeFile
    val activePreviewProvider = activeFile?.let { EditorPreviews.providerFor(project, it) }
    val isPreviewOnly =
        activePreviewProvider?.presentation == EditorPreviewPresentation.PREVIEW_ONLY
    val editorSessions = remember(project.root.absolutePath) {
        mutableMapOf<File, EditorTabSession>()
    }
    val fallbackEditor = remember(project.root.absolutePath) {
        setCodeEditorFactory(context, CodeEditorState())
    }
    val activeEditorSession = activeFile
        ?.takeUnless { isPreviewOnly }
        ?.let { file ->
            editorSessions.getOrPut(file) {
                createEditorTabSession(context, file, viewModel)
            }
        }
    val editor = activeEditorSession?.editor ?: fallbackEditor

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
        if (isPreviewOnly) null else editor.text.toString()
    }

    val openTerminalSession: (String, String, List<String>?) -> Unit =
        { title, command, arguments ->
            viewModel.saveActiveDocument(currentEditorContent())
            toolWindowSessionState = toolWindowSessionState.openTerminal(
                title = title,
                command = command,
                arguments = arguments
            )
            if (toolWindowHeightDp <= CollapsedEditorToolWindowHeightDp) {
                toolWindowHeightDp = DefaultEditorToolWindowHeightDp
            }
        }

    val rerunProjectSync: () -> Unit = {
        toolWindowSessionState = toolWindowSessionState.rerunProjectSync()
        if (toolWindowHeightDp <= CollapsedEditorToolWindowHeightDp) {
            toolWindowHeightDp = DefaultEditorToolWindowHeightDp
        }
    }

    val runProjectCommand: (ProjectCommand) -> Unit = { command ->
        if (projectSyncCommand?.id == command.id) {
            rerunProjectSync()
        } else {
            openTerminalSession(
                command.label,
                "bash",
                projectCommandShellArguments(command.command)
            )
        }
    }
    val runProjectTask: (ProjectTask) -> Unit = { task ->
        openTerminalSession(task.label, "bash", projectCommandShellArguments(task.command))
    }

    val openFile = { newFile: File ->
        viewModel.openFile(newFile, currentEditorContent())
    }

    val colorScheme = MaterialTheme.colorScheme

    var pendingNavigationTarget by remember { mutableStateOf<org.cosmicide.editor.navigation.NavigationTarget?>(null) }

    DisposableEffect(activeFile, activeEditorSession) {
        org.cosmicide.editor.navigation.EditorNavigationCoordinator.navigateTo = { target ->
            if (target.file.absolutePath == activeFile?.absolutePath) {
                val session = activeEditorSession
                if (session != null) {
                    val line = target.startLine.coerceIn(0, (session.editor.lineCount - 1).coerceAtLeast(0))
                    val col = target.startColumn.coerceIn(0, session.editor.text.getColumnCount(line))
                    session.editor.post {
                        session.editor.setSelection(line, col, true)
                    }
                }
            } else {
                pendingNavigationTarget = target
                openFile(target.file)
            }
        }
        onDispose {
            org.cosmicide.editor.navigation.EditorNavigationCoordinator.navigateTo = null
        }
    }

    LaunchedEffect(activeFile, activeEditorSession, isPreviewOnly, pendingNavigationTarget) {
        activeFile?.let { file ->
            val session = activeEditorSession ?: return@let
            if (!session.initialized) {
                val content = viewModel.cachedContent(file)
                    ?: withContext(Dispatchers.IO) {
                        val redirectedFile = org.cosmicide.editor.lsp.redirectLspFilePath(file)
                        val candidate = if (redirectedFile.exists()) {
                            redirectedFile
                        } else if (file.exists()) {
                            file
                        } else {
                            // Try to resolve common path variations
                            val alt = if (file.absolutePath.startsWith("/data/org.cosmicide/")) {
                                java.io.File(
                                    "/data/data/org.cosmicide" + file.absolutePath.removePrefix(
                                        "/data/org.cosmicide"
                                    )
                                )
                            } else {
                                file
                            }
                            if (alt.exists()) alt else file
                        }
                        runCatching { candidate.readText() }.getOrElse {
                            runCatching { file.readText() }.getOrElse { "" }
                        }
                    }
                viewModel.ensureDocument(file, content)

                session.isApplyingInitialContent = true
                try {
                    session.editor.setText(content)
                } finally {
                    session.isApplyingInitialContent = false
                }
                session.editor.applyEditorSettings(project, file, colorScheme)
                session.initialized = true
            }

            pendingNavigationTarget?.let { target ->
                if (target.file.absolutePath == file.absolutePath) {
                    val line = target.startLine.coerceIn(0, (session.editor.lineCount - 1).coerceAtLeast(0))
                    val col = target.startColumn.coerceIn(0, session.editor.text.getColumnCount(line))
                    val endLine = target.endLine.coerceIn(0, (session.editor.lineCount - 1).coerceAtLeast(0))
                    val endCol = target.endColumn.coerceIn(0, session.editor.text.getColumnCount(endLine))
                    session.editor.post {
                        if (endLine > line || endCol > col) {
                            session.editor.setSelectionRegion(line, col, endLine, endCol, true)
                        } else {
                            session.editor.setSelection(line, col, true)
                        }
                    }
                    pendingNavigationTarget = null
                }
            }
        }
    }

    DisposableEffect(editorSessions, fallbackEditor) {
        onDispose {
            editorSessions.values.forEach(EditorTabSession::release)
            editorSessions.clear()
            fallbackEditor.release()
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
                            activeEditor = activeEditorSession?.editor,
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
                                }
                                scope.launch { drawerState.close() }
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
                        editor = editor,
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
                                        editorSessions.remove(file)?.release()
                                    }
                                )
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp)
                    }

                    if (activeFile != null && !isPreviewOnly) {
                        val session = activeEditorSession
                        if (session != null) {
                            DocumentBreadcrumbBar(
                                file = activeFile,
                                editor = session.editor
                            )
                            HorizontalDivider(thickness = 0.5.dp)
                        }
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
                    onStateChange = { toolWindowSessionState = it },
                    onHeightChange = { toolWindowHeightDp = it },
                    editorContent = { additionalBottomPadding ->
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
                                    editor = editor,
                                    project = project,
                                    file = activeFile,
                                    previewProvider = activePreviewProvider,
                                    additionalBottomPadding = additionalBottomPadding
                                )
                            }
                        } else {
                            EmptyWorkspaceState(
                                onOpenDrawer = { scope.launch { drawerState.open() } }
                            )
                        }
                    }
                )

                if (showInFileSearch && activeFile != null && !isPreviewOnly) {
                    InFileSearchBar(
                        editor = activeEditorSession?.editor,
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
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Tab(
        selected = isSelected,
        onClick = onSelect,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
        ) {
            Text(file.name, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(6.dp))
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(18.dp)
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Close Tab",
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

