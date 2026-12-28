/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.app.LocalAppContainer
import org.cosmicide.command.IdeCommand
import org.cosmicide.common.Prefs
import org.cosmicide.core.editor.lsp.LspConnectionStatus
import org.cosmicide.core.editor.lsp.LspEditorCoordinator
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.editor.EditorAction
import org.cosmicide.editor.EditorActionContext
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.EditorPreviewPresentation
import org.cosmicide.editor.formatter.EditorFormatters
import org.cosmicide.editor.lsp.LspNavigationService
import org.cosmicide.editor.lsp.LspSessionManager
import org.cosmicide.editor.navigation.EditorNavigationCoordinator
import org.cosmicide.editor.navigation.NavigationTarget
import org.cosmicide.editor.preview.EditorPreviews
import org.cosmicide.model.EditorViewModel
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.plugin.WorkspaceEditorBridge
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectCommand
import org.cosmicide.project.ProjectTask
import org.cosmicide.project.RunConfiguration
import org.cosmicide.ui.StatusBarContext
import org.cosmicide.ui.StatusBarItem
import org.cosmicide.ui.StatusBarTone
import org.cosmicide.ui.UiExtensionPoints
import org.cosmicide.ui.components.AppDialog
import org.cosmicide.workspace.EditorDiagnosticSnapshot
import org.cosmicide.workspace.EditorSelectionSnapshot
import org.cosmicide.ui.components.ConnectedToggleGroup
import org.cosmicide.ui.components.WavyProgressBar
import org.cosmicide.ui.components.ToggleOption
import org.cosmicide.ui.plugin.PluginStatusBar
import org.cosmicide.ui.plugin.PluginUserInteractionHost
import java.io.File

@Composable
fun EditorScreen(
    project: Project,
    viewModel: EditorViewModel = viewModel(),
    onNavigateToPluginScreen: (String, String, Map<String, String>) -> Unit,
    onCloseProject: () -> Unit = {}
) {
    val context = LocalContext.current
    val projectSessionServices = LocalAppContainer.current.projectSessionServices
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    PluginUserInteractionHost(snackbarHostState = snackbarHostState)
    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val isExpandedLayout = windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)

    var drawerTab by rememberSaveable { mutableStateOf(DrawerTab.FILES) }
    var showInFileSearch by rememberSaveable { mutableStateOf(false) }
    var commandPaletteInitialQuery by remember { mutableStateOf<String?>(null) }
    var showGoToLineDialog by remember { mutableStateOf(false) }
    var problemsFilter by remember { mutableStateOf(ProblemSeverityFilter.ALL) }
    var activeCoordinator by remember { mutableStateOf<LspEditorCoordinator?>(null) }
    var showCloseProjectDialog by remember { mutableStateOf(false) }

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
    var runConfigurations by remember(project.root.absolutePath) {
        mutableStateOf<List<RunConfiguration>>(emptyList())
    }
    LaunchedEffect(project.root.absolutePath) {
        runConfigurations = withContext(Dispatchers.IO) {
            projectSessionServices.runConfigurations(project)
        }
    }
    val projectSyncStrategy = remember(projectCommands) {
        resolveProjectSyncStrategy(projectCommands)
    }
    val projectSyncCommand =
        (projectSyncStrategy as? ProjectSyncStrategy.PluginCommand)?.command
    val isProjectSyncing =
        (projectSyncCommand != null && toolWindowSessionState.isProjectSyncInProgress)

    // Restore & persist project tab session
    val sessionPrefsKey = remember(project.root.absolutePath) {
        "editor_session_${project.root.absolutePath.hashCode()}"
    }
    LaunchedEffect(project.root.absolutePath) {
        if (viewModel.openFiles.isEmpty()) {
            val prefs = context.getSharedPreferences("cosmic_editor_sessions", Context.MODE_PRIVATE)
            val savedOpen = prefs.getString("${sessionPrefsKey}_open", null)
                ?.split("\n")
                ?.filter { it.isNotBlank() }
                .orEmpty()
            val savedActive = prefs.getString("${sessionPrefsKey}_active", null)
            if (savedOpen.isNotEmpty()) {
                viewModel.restoreSession(project.root, savedOpen, savedActive)
            }
        }
    }

    DisposableEffect(project.root.absolutePath) {
        viewModel.onDocumentSaved = { file, content ->
            LspSessionManager.notifyDocumentSaved(project, file, content)
        }
        viewModel.onDocumentClosed = { file ->
            LspSessionManager.notifyDocumentClosed(project, file)
        }
        viewModel.onSessionChanged = { _, _ ->
            val (openRel, activeRel) = viewModel.exportSession(project.root)
            val prefs = context.getSharedPreferences("cosmic_editor_sessions", Context.MODE_PRIVATE)
            prefs.edit {
                putString("${sessionPrefsKey}_open", openRel.joinToString("\n"))
                putString("${sessionPrefsKey}_active", activeRel)
            }
        }
        onDispose {
            viewModel.onDocumentSaved = null
            viewModel.onDocumentClosed = null
            viewModel.onSessionChanged = null
            if (Prefs.autoSaveEnabled) {
                viewModel.saveAll()
            }
            if (CosmicPluginHost.workspace.activeProject.value?.root == project.root) {
                CosmicPluginHost.workspace.updateSession(null, null, emptyList())
            }
            LspSessionManager.closeSessionsForProject(project)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && Prefs.autoSaveEnabled) {
                viewModel.saveAll()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val openFiles = viewModel.openFiles
    val activeFile = viewModel.activeFile
    var cursorLineCol by remember(activeFile?.absolutePath) { mutableStateOf(0 to 0) }

    LaunchedEffect(project.root.absolutePath, activeFile?.absolutePath, openFiles.size) {
        CosmicPluginHost.workspace.updateSession(project, activeFile, openFiles)
    }

    DisposableEffect(project.root.absolutePath, viewModel) {
        val bridge = object : WorkspaceEditorBridge {
            override fun openFile(file: File, line: Int, column: Int): Boolean {
                viewModel.openFile(file)
                if (line > 0 || column > 0) {
                    val state = viewModel.getOrCreateState(file)
                    val target = state.buffer.clampPosition(
                        TextPosition(line.coerceAtLeast(0), column.coerceAtLeast(0))
                    )
                    state.setCursor(target)
                }
                return true
            }

            override fun saveFile(file: File): Boolean = viewModel.saveFile(file)

            override fun saveAll(): Boolean = viewModel.saveAll() >= 0

            override fun readLiveBuffer(file: File): String? =
                viewModel.stateFor(file)?.buffer?.getText() ?: viewModel.cachedContent(file)

            override fun writeLiveBuffer(file: File, content: String): Boolean {
                val state = viewModel.stateFor(file) ?: return false
                val cursor = state.cursorPosition
                state.buffer.setText(content)
                state.setCursor(state.buffer.clampPosition(cursor))
                return true
            }

            override fun getActiveSelection(): EditorSelectionSnapshot? {
                val currentFile = viewModel.activeFile ?: return null
                val state = viewModel.stateFor(currentFile) ?: return null
                val norm = state.selection.normalized
                return EditorSelectionSnapshot(
                    file = currentFile,
                    startLine = norm.start.line,
                    startColumn = norm.start.column,
                    endLine = norm.end.line,
                    endColumn = norm.end.column,
                    selectedText = if (state.hasSelection) state.selectedText else ""
                )
            }

            override fun getDiagnostics(file: File?): List<EditorDiagnosticSnapshot> {
                val targetFiles = if (file != null) listOf(file) else viewModel.openFiles
                return targetFiles.flatMap { openFile ->
                    val state = viewModel.stateFor(openFile) ?: return@flatMap emptyList()
                    state.diagnosticManager.diagnostics.map { diag ->
                        EditorDiagnosticSnapshot(
                            file = openFile,
                            startLine = diag.range.start.line,
                            startColumn = diag.range.start.column,
                            endLine = diag.range.end.line,
                            endColumn = diag.range.end.column,
                            severity = diag.severity.name,
                            message = diag.message,
                            source = diag.source
                        )
                    }
                }
            }
        }
        val disposable = CosmicPluginHost.workspace.attachEditorBridge(bridge)
        onDispose { disposable.dispose() }
    }

    BackHandler(
        enabled = !drawerState.isOpen &&
            !showInFileSearch &&
            commandPaletteInitialQuery == null &&
            !showGoToLineDialog
    ) {
        showCloseProjectDialog = true
    }
    val activePreviewProvider = activeFile?.let { EditorPreviews.providerFor(project, it) }
    val activeCustomTabRegistration = remember(project.root.absolutePath, activeFile?.absolutePath) {
        activeFile?.let { file ->
            runCatching {
                CosmicPluginHost.enabledRegistrations(EditorExtensionPoints.CUSTOM_EDITOR_TAB_PROVIDER)
                    .sortedByDescending { it.extension.priority }
                    .firstOrNull { runCatching { it.extension.supports(project, file) }.getOrDefault(false) }
            }.getOrNull()
        }
    }
    val activeCustomTabProvider = activeCustomTabRegistration?.extension
    val isPreviewOnly =
        activeCustomTabProvider?.presentation == EditorPreviewPresentation.PREVIEW_ONLY ||
            activePreviewProvider?.presentation == EditorPreviewPresentation.PREVIEW_ONLY

    val activeEditorState = activeFile?.let { viewModel.getOrCreateState(it) }

    // Aggregate project diagnostics reactively for Problems tab
    val rawDiagnostics by LspSessionManager.allDiagnostics.collectAsStateWithLifecycle()
    val problemsSummary = remember(rawDiagnostics, project.root.absolutePath, problemsFilter) {
        ProblemsAggregator.aggregate(
            diagnosticsByKey = rawDiagnostics,
            projectRoot = project.root,
            filter = problemsFilter
        )
    }

    val pluginToolWindowTabs = remember(project.root.absolutePath) {
        runCatching {
            CosmicPluginHost.enabledExtensions(EditorExtensionPoints.TOOL_WINDOW_PROVIDER)
                .filter { runCatching { it.supports(project) }.getOrDefault(false) }
        }.getOrDefault(emptyList())
    }

    val pluginOverlays = remember(project.root.absolutePath, activeFile) {
        runCatching {
            CosmicPluginHost.enabledExtensions(EditorExtensionPoints.OVERLAY_PROVIDER)
                .filter { runCatching { it.supports(project, activeFile) }.getOrDefault(false) }
        }.getOrDefault(emptyList())
    }

    val contributedActions = remember(project.root.absolutePath, activeFile) {
        runCatching {
            CosmicPluginHost.extensionRegistry.registrations(EditorExtensionPoints.EDITOR_ACTION_PROVIDER)
                .filter { CosmicPluginHost.extensionSettings.isEnabled(it.extension) }
                .flatMap { registration ->
                    val provider = registration.extension
                    val pluginId = registration.ownerPluginId
                    runCatching { provider.actions(project, activeFile) }
                        .getOrDefault(emptyList())
                        .map { action -> action to pluginId }
                }
        }.getOrDefault(emptyList())
    }

    val onRunEditorAction: (EditorAction) -> Unit = { action ->
        val pluginId = contributedActions.firstOrNull { it.first.id == action.id }?.second
        if (pluginId != null) {
            val actionContext = object : EditorActionContext {
                override val project: Project = project
                override val file: File? = activeFile
                override fun navigateToPluginScreen(screenId: String, args: Map<String, String>) {
                    onNavigateToPluginScreen(pluginId, screenId, args)
                }
            }
            runCatching { action.onClick(actionContext) }
                .onFailure { err ->
                    scope.launch {
                        snackbarHostState.showSnackbar("Action failed: ${err.message.orEmpty()}")
                    }
                }
        }
    }

    val currentEditorContent = {
        if (isPreviewOnly) null else activeEditorState?.buffer?.getText()
    }

    val openTerminalSession: (
        title: String,
        executable: String,
        initialArgs: List<String>?,
        workingDirectory: File?,
        environment: Map<String, String>
    ) -> Unit = { title, executable, initialArgs, workingDirectory, environment ->
        toolWindowSessionState = toolWindowSessionState.openTerminal(
            title = title,
            command = executable,
            arguments = initialArgs,
            workingDirectory = workingDirectory,
            environment = environment
        )
        if (toolWindowHeightDp < DefaultEditorToolWindowHeightDp) {
            toolWindowHeightDp = DefaultEditorToolWindowHeightDp
        }
    }

    val openToolWindowTab: (String) -> Unit = { tabId ->
        toolWindowSessionState = toolWindowSessionState.selectTab(tabId)
        if (toolWindowHeightDp < DefaultEditorToolWindowHeightDp) {
            toolWindowHeightDp = DefaultEditorToolWindowHeightDp
        }
    }

    DisposableEffect(project.root.absolutePath) {
        CosmicPluginHost.onOpenTerminal = { title, workingDirectory, command, arguments ->
            val executable = if (command.isNullOrBlank()) "bash" else command
            val args = if (command.isNullOrBlank()) {
                listOf("-l", "+m")
            } else {
                arguments.takeIf { it.isNotEmpty() }
            }
            openTerminalSession(title, executable, args, workingDirectory, emptyMap())
            true
        }
        onDispose {
            CosmicPluginHost.onOpenTerminal = null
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
                projectCommandShellArguments(command.command),
                project.root,
                emptyMap()
            )
        }
    }

    val runProjectTask: (ProjectTask) -> Unit = { task ->
        openTerminalSession(
            task.label,
            "bash",
            projectCommandShellArguments(task.command),
            project.root,
            emptyMap()
        )
    }

    val runConfiguration: (RunConfiguration) -> Unit = { config ->
        openTerminalSession(
            config.name,
            "bash",
            projectCommandShellArguments(config.command),
            config.workingDirectory ?: project.root,
            config.environment
        )
    }

    val openFile = { newFile: File ->
        viewModel.openFile(newFile, currentEditorContent())
    }

    var pendingNavigationTarget by remember { mutableStateOf<NavigationTarget?>(null) }

    val navigateToLocation: (File, Int, Int, Int, Int) -> Unit = { file, sLine, sCol, eLine, eCol ->
        val target = NavigationTarget(file, sLine, sCol, eLine, eCol)
        if (file.absolutePath == activeFile?.absolutePath) {
            val state = viewModel.getOrCreateState(file)
            val line = sLine.coerceIn(0, (state.buffer.lineCount - 1).coerceAtLeast(0))
            val col = sCol.coerceIn(0, state.buffer.getLineLength(line))
            val endLine = eLine.coerceIn(0, (state.buffer.lineCount - 1).coerceAtLeast(0))
            val endCol = eCol.coerceIn(0, state.buffer.getLineLength(endLine))
            if (endLine > line || endCol > col) {
                state.selection = TextRange(TextPosition(line, col), TextPosition(endLine, endCol))
                state.cursorPosition = TextPosition(endLine, endCol)
            } else {
                state.setCursor(TextPosition(line, col))
            }
            state.scrollToPosition(TextPosition(line, col), center = true)
        } else {
            pendingNavigationTarget = target
            openFile(file)
        }
    }

    DisposableEffect(activeFile, project.root.absolutePath) {
        org.cosmicide.editor.EditorDebuggerBridge.activeProject = project
        org.cosmicide.editor.EditorDebuggerBridge.activeFile = activeFile
        org.cosmicide.editor.EditorDebuggerBridge.onOpenToolWindowTab = openToolWindowTab
        org.cosmicide.editor.EditorDebuggerBridge.onNavigateToLocation = { file, line, col ->
            EditorNavigationCoordinator.navigate(NavigationTarget(file, line, col, line, col))
        }
        EditorNavigationCoordinator.navigateTo = { target ->
            navigateToLocation(target.file, target.startLine, target.startColumn, target.endLine, target.endColumn)
        }
        onDispose {
            EditorNavigationCoordinator.navigateTo = null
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
                        state.selection = TextRange(TextPosition(line, col), TextPosition(endLine, endCol))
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

    // Built-in Command Palette commands
    val builtinCommands = remember(
        project.root.absolutePath,
        activeFile?.absolutePath,
        activeCoordinator,
        projectCommands,
        runConfigurations
    ) {
        buildList {
            add(
                IdeCommand(
                    id = "ide.save",
                    title = "Save Active File",
                    category = "File",
                    shortcutHint = "Ctrl+S",
                    isEnabled = { activeFile != null },
                    execute = {
                        activeFile?.let { file ->
                            viewModel.saveFileAsync(file)
                            snackbarHostState.showSnackbar("Saved ${file.name}")
                        }
                    }
                )
            )
            add(
                IdeCommand(
                    id = "ide.saveAll",
                    title = "Save All Modified Files",
                    category = "File",
                    isEnabled = { viewModel.hasDirtyFiles },
                    execute = {
                        val count = viewModel.saveAllAsync()
                        snackbarHostState.showSnackbar("Saved $count file(s)")
                    }
                )
            )
            add(
                IdeCommand(
                    id = "ide.reopenClosed",
                    title = "Reopen Closed Tab",
                    category = "File",
                    shortcutHint = "Ctrl+Shift+T",
                    isEnabled = { viewModel.recentlyClosedFiles.isNotEmpty() },
                    execute = { viewModel.reopenLastClosedTab() }
                )
            )
            add(
                IdeCommand(
                    id = "ide.findInFile",
                    title = "Find in File",
                    category = "Edit",
                    shortcutHint = "Ctrl+F",
                    isEnabled = { activeFile != null && !isPreviewOnly },
                    execute = { showInFileSearch = true }
                )
            )
            add(
                IdeCommand(
                    id = "ide.findInFiles",
                    title = "Find & Replace in Project",
                    category = "Search",
                    shortcutHint = "Ctrl+Shift+F",
                    execute = {
                        drawerTab = DrawerTab.SEARCH_ALL
                        if (!isExpandedLayout) scope.launch { drawerState.open() }
                    }
                )
            )
            add(
                IdeCommand(
                    id = "ide.formatDocument",
                    title = "Format Document",
                    category = "Edit",
                    shortcutHint = "Alt+Shift+F",
                    isEnabled = { activeFile != null && activeEditorState != null },
                    execute = {
                        if (activeFile != null && activeEditorState != null) {
                            val ok = EditorFormatters.formatAsync(project, activeFile, activeEditorState)
                            if (!ok) snackbarHostState.showSnackbar("No formatter available")
                        }
                    }
                )
            )
            add(
                IdeCommand(
                    id = "ide.toggleComment",
                    title = "Toggle Line Comment",
                    category = "Edit",
                    shortcutHint = "Ctrl+/",
                    isEnabled = { activeEditorState != null },
                    execute = { activeEditorState?.toggleLineComment() }
                )
            )
            add(
                IdeCommand(
                    id = "ide.goToLine",
                    title = "Go to Line / Column",
                    category = "Navigation",
                    shortcutHint = "Ctrl+G",
                    isEnabled = { activeEditorState != null },
                    execute = { showGoToLineDialog = true }
                )
            )
            add(
                IdeCommand(
                    id = "ide.openProblems",
                    title = "Show Problems Panel",
                    category = "View",
                    execute = { openToolWindowTab(ProblemsToolWindowTabId) }
                )
            )
            add(
                IdeCommand(
                    id = "ide.openLspLogs",
                    title = "Show LSP Logs",
                    category = "View",
                    execute = { openToolWindowTab(LspLogsToolWindowTabId) }
                )
            )
            add(
                IdeCommand(
                    id = "ide.openTerminal",
                    title = "Open New Terminal",
                    category = "Terminal",
                    execute = {
                        openTerminalSession("Terminal", "bash", listOf("-l", "+m"), project.root, emptyMap())
                    }
                )
            )
            if (activeCoordinator != null) {
                add(
                    IdeCommand(
                        id = "lsp.definition",
                        title = "Go to Definition",
                        category = "LSP",
                        shortcutHint = "F12",
                        execute = { activeCoordinator?.goToDefinition() }
                    )
                )
                add(
                    IdeCommand(
                        id = "lsp.references",
                        title = "Find All References",
                        category = "LSP",
                        shortcutHint = "Shift+F12",
                        execute = { activeCoordinator?.findReferences() }
                    )
                )
                add(
                    IdeCommand(
                        id = "lsp.rename",
                        title = "Rename Symbol",
                        category = "LSP",
                        shortcutHint = "F2",
                        execute = { activeCoordinator?.promptRename() }
                    )
                )
                add(
                    IdeCommand(
                        id = "lsp.codeActions",
                        title = "Show Quick Fixes & Code Actions",
                        category = "LSP",
                        shortcutHint = "Ctrl+.",
                        execute = { activeCoordinator?.showCodeActions() }
                    )
                )
            }
            projectCommands.executableCommands().forEach { cmd ->
                add(
                    IdeCommand(
                        id = "project.cmd.${cmd.id}",
                        title = cmd.label,
                        category = "Project",
                        execute = { runProjectCommand(cmd) }
                    )
                )
            }
            runConfigurations.forEach { config ->
                add(
                    IdeCommand(
                        id = "run.config.${config.id}",
                        title = "Run: ${config.name}",
                        category = "Run",
                        execute = { runConfiguration(config) }
                    )
                )
            }
            if (activeFile != null && activeEditorState != null && org.cosmicide.editor.EditorDebuggerBridge.onStartDebugging != null) {
                add(
                    IdeCommand(
                        id = "debug.toggleBreakpoint",
                        title = "Toggle Breakpoint",
                        category = "Debug",
                        execute = {
                            val line = activeEditorState.cursorPosition.line
                            val added = org.cosmicide.editor.EditorDebuggerBridge.toggleBreakpoint(activeFile, line)
                            val label = if (added) "Added" else "Removed"
                            snackbarHostState.showSnackbar("$label breakpoint at line ${line + 1}")
                        }
                    )
                )
            }
        }
    }

    val drawerContentBody: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxSize()) {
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
                    ProjectTreeView(
                        rootDir = project.root,
                        activeFile = activeFile,
                        onFileClick = { file ->
                            openFile(file)
                            if (!isExpandedLayout) scope.launch { drawerState.close() }
                        },
                        onExecuteFile = {
                            if (!isExpandedLayout) scope.launch { drawerState.close() }
                        },
                        onFileCreated = { created ->
                            if (created.isFile) {
                                openFile(created)
                                if (!isExpandedLayout) scope.launch { drawerState.close() }
                            }
                        },
                        onFileRenamed = { oldFile, newFile ->
                            viewModel.onFileRenamed(oldFile, newFile)
                            LspSessionManager.notifyFileRenamed(project, oldFile, newFile)
                        },
                        onFileDeleted = { deletedFile ->
                            viewModel.onFileDeleted(deletedFile)
                            LspSessionManager.notifyFileDeleted(project, deletedFile)
                        }
                    )
                }
                DrawerTab.SEARCH_ALL -> {
                    WorkspaceTextSearchView(
                        project = project,
                        openBuffersProvider = { viewModel.openBufferContents() },
                        onReplaceOpenBuffer = { file, updatedText ->
                            val state = viewModel.stateFor(file)
                            if (state != null) {
                                state.buffer.setText(updatedText)
                            } else {
                                file.writeText(updatedText)
                            }
                        },
                        onReplaceCompleted = { summary ->
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    "Replaced ${summary.replacementsCount} match(es) in ${summary.filesModified} file(s)"
                                )
                            }
                        },
                        onNavigate = { file, line, col, length ->
                            navigateToLocation(file, line, col, line, col + length)
                            if (!isExpandedLayout) scope.launch { drawerState.close() }
                        }
                    )
                }
                DrawerTab.SYMBOLS -> {
                    WorkspaceSymbolSearchView(
                        project = project,
                        activeFile = activeFile,
                        onNavigate = { target ->
                            val file = target.file ?: LspNavigationService.uriToFile(target.uri)
                            if (file != null) {
                                navigateToLocation(
                                    file,
                                    target.range.start.line,
                                    target.range.start.character,
                                    target.range.end.line,
                                    target.range.end.character
                                )
                                if (!isExpandedLayout) scope.launch { drawerState.close() }
                            }
                        }
                    )
                }
            }
        }
    }

    val mainEditorScaffold: @Composable () -> Unit = {
        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                Column {
                    EditorToolbar(
                        project = project,
                        file = activeFile,
                        editorState = activeEditorState,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        showNavigationIcon = !isExpandedLayout,
                        projectCommands = projectCommands,
                        onRunProjectCommand = runProjectCommand,
                        taskProviders = projectTaskProviders,
                        onRunProjectTask = runProjectTask,
                        contributedActions = contributedActions.map { it.first },
                        onRunEditorAction = onRunEditorAction,
                        onOpenTerminal = {
                            openTerminalSession("Terminal", "bash", listOf("-l", "+m"), project.root, emptyMap())
                        },
                        onFindInFile = {
                            showInFileSearch = !showInFileSearch
                        },
                        isDirty = activeFile != null && viewModel.isFileDirty(activeFile),
                        onSave = activeFile?.let { file ->
                            {
                                scope.launch {
                                    viewModel.saveFileAsync(file)
                                    snackbarHostState.showSnackbar("Saved ${file.name}")
                                }
                            }
                        },
                        onOpenCommandPalette = { commandPaletteInitialQuery = ">" },
                        activeCoordinator = activeCoordinator,
                        onShowMessage = { msg ->
                            scope.launch { snackbarHostState.showSnackbar(msg) }
                        },
                        runConfigurations = runConfigurations,
                        onRunConfiguration = runConfiguration
                    )

                    if (isProjectSyncing) {
                        WavyProgressBar(modifier = Modifier.fillMaxWidth())
                    }

                    if (openFiles.isNotEmpty()) {
                        PrimaryScrollableTabRow(
                            selectedTabIndex = openFiles.indexOf(activeFile).coerceAtLeast(0),
                            edgePadding = 4.dp,
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            divider = { HorizontalDivider() }
                        ) {
                            openFiles.forEach { file ->
                                EditorFileTab(
                                    file = file,
                                    isSelected = file == activeFile,
                                    isDirty = viewModel.isFileDirty(file),
                                    canReopenClosed = viewModel.recentlyClosedFiles.isNotEmpty(),
                                    onSelect = { openFile(file) },
                                    onClose = { viewModel.closeTab(file, currentEditorContent()) },
                                    onSave = {
                                        scope.launch {
                                            viewModel.saveFileAsync(file)
                                            snackbarHostState.showSnackbar("Saved ${file.name}")
                                        }
                                    },
                                    onCloseOthers = { viewModel.closeOtherTabs(file) },
                                    onCloseRight = { viewModel.closeTabsToRight(file) },
                                    onCloseAll = { viewModel.closeAllTabs() },
                                    onReopenClosed = { viewModel.reopenLastClosedTab() },
                                    onCopyRelativePath = {
                                        val rel = file.relativeToOrNull(project.root)?.path ?: file.name
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("Path", rel))
                                        scope.launch { snackbarHostState.showSnackbar("Copied $rel") }
                                    }
                                )
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp)
                    }

                    PluginStatusBar(
                        project = project,
                        activeFile = activeFile,
                        onNavigateToPluginScreen = { screenId, args ->
                            val pluginId = contributedActions.firstOrNull()?.second ?: ""
                            onNavigateToPluginScreen(pluginId, screenId, args)
                        },
                        trailingContent = if (activeFile != null && !isPreviewOnly) {
                            {
                                Text(
                                    text = "Ln ${cursorLineCol.first + 1}, Col ${cursorLineCol.second + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .clickable { showGoToLineDialog = true }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                                DocumentOutlineActionButton(
                                    project = project,
                                    file = activeFile,
                                    editorState = activeEditorState
                                )
                            }
                        } else null
                    )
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
                    problemsBadgeCount = problemsSummary.errorCount + problemsSummary.warningCount,
                    problemsContent = {
                        ProblemsToolWindowTab(
                            summary = problemsSummary,
                            selectedFilter = problemsFilter,
                            onFilterChange = { problemsFilter = it },
                            onNavigateToProblem = { entry ->
                                val targetFile = entry.file ?: LspNavigationService.uriToFile(entry.uri)
                                if (targetFile != null && targetFile.exists()) {
                                    navigateToLocation(
                                        targetFile,
                                        entry.line,
                                        entry.column,
                                        entry.endLine,
                                        entry.endColumn
                                    )
                                }
                            }
                        )
                    },
                    onStateChange = { toolWindowSessionState = it },
                    onHeightChange = { toolWindowHeightDp = it },
                    editorContent = { additionalBottomPadding ->
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (activeFile != null) {
                                if (isPreviewOnly) {
                                    if (activeCustomTabProvider != null) {
                                        val tabOwnerId = activeCustomTabRegistration.ownerPluginId
                                        val tabScope = remember(tabOwnerId, project.root.absolutePath) {
                                            object : org.cosmicide.ui.PluginScreenScope {
                                                override fun navigateBack() {
                                                    viewModel.closeTab(activeFile, null)
                                                }
                                                override fun navigateToPluginScreen(
                                                    screenId: String,
                                                    args: Map<String, String>
                                                ) {
                                                    onNavigateToPluginScreen(tabOwnerId, screenId, args)
                                                }
                                                override fun openFile(file: File, line: Int, column: Int) {
                                                    viewModel.openFile(file)
                                                }
                                            }
                                        }
                                        androidx.compose.runtime.CompositionLocalProvider(
                                            org.cosmicide.ui.LocalPluginScreenScope provides tabScope
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(bottom = additionalBottomPadding.dp)
                                            ) {
                                                activeCustomTabProvider.Content(
                                                    project = project,
                                                    file = activeFile,
                                                    textContent = null
                                                )
                                            }
                                        }
                                    } else if (activePreviewProvider != null) {
                                        PreviewProviderContent(
                                            provider = activePreviewProvider,
                                            project = project,
                                            file = activeFile,
                                            content = null,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(bottom = additionalBottomPadding.dp)
                                        )
                                    }
                                } else {
                                    TextEditorContent(
                                        project = project,
                                        file = activeFile,
                                        previewProvider = activePreviewProvider,
                                        customTabProvider = activeCustomTabProvider,
                                        initialContent = viewModel.cachedContent(activeFile),
                                        additionalBottomPadding = additionalBottomPadding,
                                        onPositionChange = { line, col ->
                                            cursorLineCol = line to col
                                        },
                                        onContentChange = { newText ->
                                            viewModel.onDocumentContentChanged(activeFile, newText)
                                        },
                                        onCoordinatorChanged = { coord ->
                                            activeCoordinator = coord
                                        }
                                    )
                                }
                            } else {
                                EmptyWorkspaceState(
                                    onOpenDrawer = {
                                        if (!isExpandedLayout) scope.launch { drawerState.open() }
                                    },
                                    onOpenCommandPalette = { commandPaletteInitialQuery = "" }
                                )
                            }

                            pluginOverlays.forEach { overlay ->
                                overlay.Content(project = project, file = activeFile)
                            }
                        }
                    }
                )

                if (activeFile != null && !isPreviewOnly) {
                    InFileSearchBar(
                        editorState = activeEditorState,
                        visible = showInFileSearch,
                        onDismiss = {
                            showInFileSearch = false
                            activeEditorState?.clearSearchHighlights()
                        },
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            }
        }
    }

    if (isExpandedLayout) {
        Row(modifier = Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier
                    .width(300.dp)
                    .fillMaxHeight(),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                drawerContentBody()
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                mainEditorScaffold()
            }
        }
    } else {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                ModalDrawerSheet {
                    drawerContentBody()
                }
            },
            gesturesEnabled = drawerState.isOpen
        ) {
            mainEditorScaffold()
        }
    }

    commandPaletteInitialQuery?.let { initialQuery ->
        CommandPaletteDialog(
            project = project,
            activeFile = activeFile,
            activeEditorState = activeEditorState,
            recentFiles = viewModel.recentFiles,
            builtinCommands = builtinCommands,
            initialQuery = initialQuery,
            onOpenFile = { file, line, col ->
                navigateToLocation(file, line, col, line, col)
            },
            onJumpToLine = { line, col ->
                activeEditorState?.jumpToLine(line, col)
            },
            onNavigateToPluginScreen = onNavigateToPluginScreen,
            onDismiss = { commandPaletteInitialQuery = null }
        )
    }

    if (showGoToLineDialog && activeEditorState != null) {
        GoToLineDialog(
            lineCount = activeEditorState.buffer.lineCount,
            onDismiss = { showGoToLineDialog = false },
            onConfirm = { lineNumber ->
                activeEditorState.jumpToLine(lineNumber - 1)
                showGoToLineDialog = false
            },
            onConfirmPosition = { lineNumber, colNumber ->
                activeEditorState.jumpToLine(lineNumber - 1, colNumber - 1)
                showGoToLineDialog = false
            }
        )
    }

    if (showCloseProjectDialog) {
        AppDialog(
            title = "Close project?",
            onDismissRequest = { showCloseProjectDialog = false },
            confirmLabel = "Close",
            onConfirm = {
                showCloseProjectDialog = false
                if (Prefs.autoSaveEnabled) {
                    viewModel.saveAll()
                }
                CosmicPluginHost.workspace.updateSession(null, null, emptyList())
                LspSessionManager.closeSessionsForProject(project)
                viewModel.closeAllTabs()
                onCloseProject()
            },
            dismissLabel = "Cancel",
            onDismissClick = { showCloseProjectDialog = false },
        ) {
            Text(
                text = "Close ${project.name}? Open files will be saved.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private enum class DrawerTab {
    FILES, SEARCH_ALL, SYMBOLS
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorFileTab(
    file: File,
    isSelected: Boolean,
    isDirty: Boolean,
    canReopenClosed: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onSave: () -> Unit,
    onCloseOthers: () -> Unit,
    onCloseRight: () -> Unit,
    onCloseAll: () -> Unit,
    onReopenClosed: () -> Unit,
    onCopyRelativePath: () -> Unit,
) {
    var showTabMenu by remember { mutableStateOf(false) }

    Box {
        Tab(
            selected = isSelected,
            onClick = onSelect,
            modifier = Modifier
                .height(36.dp)
                .combinedClickable(
                    onClick = onSelect,
                    onLongClick = { showTabMenu = true }
                ),
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (isDirty) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(18.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close ${file.name}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        )

        DropdownMenu(
            expanded = showTabMenu,
            onDismissRequest = { showTabMenu = false }
        ) {
            if (isDirty) {
                DropdownMenuItem(
                    text = { Text("Save") },
                    onClick = {
                        showTabMenu = false
                        onSave()
                    }
                )
            }
            DropdownMenuItem(
                text = { Text("Close") },
                onClick = {
                    showTabMenu = false
                    onClose()
                }
            )
            DropdownMenuItem(
                text = { Text("Close Others") },
                onClick = {
                    showTabMenu = false
                    onCloseOthers()
                }
            )
            DropdownMenuItem(
                text = { Text("Close to Right") },
                onClick = {
                    showTabMenu = false
                    onCloseRight()
                }
            )
            DropdownMenuItem(
                text = { Text("Close All") },
                onClick = {
                    showTabMenu = false
                    onCloseAll()
                }
            )
            if (canReopenClosed) {
                DropdownMenuItem(
                    text = { Text("Reopen Closed Tab") },
                    onClick = {
                        showTabMenu = false
                        onReopenClosed()
                    }
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Copy Relative Path") },
                onClick = {
                    showTabMenu = false
                    onCopyRelativePath()
                }
            )
        }
    }
}
