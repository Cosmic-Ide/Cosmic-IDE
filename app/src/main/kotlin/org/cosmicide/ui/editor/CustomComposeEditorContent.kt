/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.common.Prefs
import org.cosmicide.core.editor.dsl.codeEditorOptions
import org.cosmicide.core.editor.lsp.LspCodeEditor
import org.cosmicide.core.editor.lsp.LspEditorCallbacks
import org.cosmicide.core.editor.lsp.LspEditorCoordinator
import org.cosmicide.core.editor.lsp.LspFoldingAdapter
import org.cosmicide.core.editor.lsp.LspSemanticTokensAdapter
import org.cosmicide.core.editor.lsp.LspSemanticTokensGenerator
import org.cosmicide.core.editor.lsp.attachLspAsync
import org.cosmicide.core.editor.span.SpanStyle
import org.cosmicide.core.editor.syntax.textmate.styleForSemanticToken
import org.cosmicide.core.editor.treesitter.attachTreeSitter
import org.cosmicide.core.editor.treesitter.attachTreeSitterForFile
import org.cosmicide.core.editor.ui.SelectionAction
import org.cosmicide.editor.EditorContextMenuContext
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.EditorTextActionContext
import org.cosmicide.editor.lsp.LspNavigationService
import org.cosmicide.editor.lsp.LspSessionManager
import org.cosmicide.editor.lsp.SyntacticFoldingProvider
import org.cosmicide.editor.lsp.WorkspaceEditManager
import org.cosmicide.editor.navigation.EditorNavigationCoordinator
import org.cosmicide.editor.navigation.NavigationTarget
import org.cosmicide.editor.theme.EditorThemeResolver
import org.cosmicide.model.EditorViewModel
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.plugin.api.CompositeDisposable
import org.cosmicide.project.Project
import org.cosmicide.util.PreferenceKeys
import org.eclipse.lsp4j.Location
import java.io.File

/**
 * Native Jetpack Compose editor screen content.
 * All editing, completion popups, diagnostic squiggles, tooltips, folding,
 * selection, and syntax highlighting are rendered natively via [org.cosmicide.core.editor.ui.CodeEditor]
 * and [LspCodeEditor] in `:core:editor` and `:core:editor-lsp`, with reactive theme and editor settings.
 */
@Composable
fun CustomComposeEditorContent(
    file: File,
    onPositionChange: (line: Int, column: Int) -> Unit,
    modifier: Modifier = Modifier,
    project: Project? = null,
    onContentChange: ((String) -> Unit)? = null,
    onCoordinatorChanged: ((LspEditorCoordinator?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val editorViewModel: EditorViewModel = viewModel()

    var editorThemePref by remember { mutableStateOf(Prefs.editorTheme) }
    var editorFontPref by remember { mutableStateOf(Prefs.editorFont) }
    var editorFontSizePref by remember { mutableFloatStateOf(Prefs.editorFontSize) }
    var lineNumbersPref by remember { mutableStateOf(Prefs.lineNumbers) }
    var wordWrapPref by remember { mutableStateOf(Prefs.wordWrap) }
    var tabSizePref by remember { mutableIntStateOf(Prefs.tabSize) }
    var useSpacesPref by remember { mutableStateOf(Prefs.useSpaces) }
    var bracketPairAutocompletePref by remember { mutableStateOf(Prefs.bracketPairAutocomplete) }
    var scrollbarPref by remember { mutableStateOf(Prefs.scrollbarEnabled) }
    var nonPrintablePref by remember { mutableStateOf(Prefs.nonPrintableCharacters) }
    var useLigaturesPref by remember { mutableStateOf(Prefs.useLigatures) }
    var autoIndentPref by remember { mutableStateOf(Prefs.autoIndent) }
    var codeFoldingPref by remember { mutableStateOf(Prefs.codeFolding) }
    var indentGuidesPref by remember { mutableStateOf(Prefs.indentGuides) }
    var bracketMatchingPref by remember { mutableStateOf(Prefs.bracketMatching) }
    var highlightCurrentLinePref by remember { mutableStateOf(Prefs.highlightCurrentLine) }
    var relativeLineNumbersPref by remember { mutableStateOf(Prefs.relativeLineNumbers) }
    var lineSpacingPref by remember { mutableFloatStateOf(Prefs.lineSpacingMultiplier) }
    var printMarginColumnPref by remember { mutableIntStateOf(Prefs.printMarginColumn) }
    var pinchToZoomPref by remember { mutableStateOf(Prefs.pinchToZoom) }

    var pendingLocationsPicker by remember { mutableStateOf<Pair<String, List<Location>>?>(null) }

    DisposableEffect(editorViewModel) {
        WorkspaceEditManager.activeViewModel = java.lang.ref.WeakReference(editorViewModel)
        onDispose {
            if (WorkspaceEditManager.activeViewModel?.get() == editorViewModel) {
                WorkspaceEditManager.activeViewModel = null
            }
        }
    }

    DisposableEffect(context) {
        val prefs =
            context.getSharedPreferences(context.packageName + "_preferences", Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                PreferenceKeys.EDITOR_THEME -> editorThemePref = Prefs.editorTheme
                PreferenceKeys.EDITOR_FONT -> editorFontPref = Prefs.editorFont
                PreferenceKeys.EDITOR_FONT_SIZE -> editorFontSizePref = Prefs.editorFontSize
                PreferenceKeys.EDITOR_LINE_NUMBERS_SHOW -> lineNumbersPref = Prefs.lineNumbers
                PreferenceKeys.EDITOR_WORDWRAP_ENABLE -> wordWrapPref = Prefs.wordWrap
                PreferenceKeys.EDITOR_TAB_SIZE -> tabSizePref = Prefs.tabSize
                PreferenceKeys.EDITOR_USE_SPACES -> useSpacesPref = Prefs.useSpaces
                PreferenceKeys.BRACKET_PAIR_AUTOCOMPLETE -> bracketPairAutocompletePref =
                    Prefs.bracketPairAutocomplete
                PreferenceKeys.EDITOR_SCROLLBAR_SHOW -> scrollbarPref = Prefs.scrollbarEnabled
                PreferenceKeys.EDITOR_NON_PRINTABLE_SYMBOLS_SHOW -> nonPrintablePref =
                    Prefs.nonPrintableCharacters
                PreferenceKeys.EDITOR_LIGATURES_ENABLE -> useLigaturesPref = Prefs.useLigatures
                PreferenceKeys.EDITOR_AUTO_INDENT -> autoIndentPref = Prefs.autoIndent
                PreferenceKeys.EDITOR_CODE_FOLDING -> codeFoldingPref = Prefs.codeFolding
                PreferenceKeys.EDITOR_INDENT_GUIDES -> indentGuidesPref = Prefs.indentGuides
                PreferenceKeys.EDITOR_BRACKET_MATCHING -> bracketMatchingPref =
                    Prefs.bracketMatching
                PreferenceKeys.EDITOR_HIGHLIGHT_CURRENT_LINE -> highlightCurrentLinePref =
                    Prefs.highlightCurrentLine
                PreferenceKeys.EDITOR_RELATIVE_LINE_NUMBERS -> relativeLineNumbersPref =
                    Prefs.relativeLineNumbers
                PreferenceKeys.EDITOR_LINE_SPACING -> lineSpacingPref = Prefs.lineSpacingMultiplier
                PreferenceKeys.EDITOR_PRINT_MARGIN_COLUMN -> printMarginColumnPref =
                    Prefs.printMarginColumn
                PreferenceKeys.EDITOR_PINCH_TO_ZOOM -> pinchToZoomPref = Prefs.pinchToZoom
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    val state = remember(file.absolutePath) {
        editorViewModel.getOrCreateState(file).also { s ->
            s.fontFamily = EditorThemeResolver.resolveFontFamily(Prefs.editorFont)
            s.fontSize = Prefs.editorFontSize.sp
        }
    }

    DisposableEffect(file.absolutePath, state, project?.root?.absolutePath) {
        val bridgeDisposable =
            org.cosmicide.editor.EditorDebuggerBridge.attachEditor(file, state, project)
        val subscriberDisposables = mutableListOf<org.cosmicide.plugin.api.Disposable>()
        val sessionDisposables = CompositeDisposable()
        if (project != null) {
            val subscribers = CosmicPluginHost.enabledExtensions(EditorExtensionPoints.EVENT_SUBSCRIBER)
            for (subscriber in subscribers) {
                var subCleanup: (() -> Unit)? = null
                val subDisposable = org.cosmicide.plugin.api.Disposable { subCleanup?.invoke() }
                runCatching {
                    subscriber.onEditorCreated(state, project, file, subDisposable)
                    subscriberDisposables.add(subDisposable)
                }.onFailure { it.printStackTrace() }
            }
            val sessionSubscribers = CosmicPluginHost.enabledExtensions(EditorExtensionPoints.SESSION_SUBSCRIBER)
            for (subscriber in sessionSubscribers) {
                runCatching {
                    subscriber.onEditorSessionStarted(state, project, file, sessionDisposables)
                }.onFailure { it.printStackTrace() }
            }
        }
        onDispose {
            bridgeDisposable.dispose()
            runCatching { sessionDisposables.dispose() }.onFailure { it.printStackTrace() }
            subscriberDisposables.forEach { runCatching { it.dispose() } }
        }
    }

    val isDark = isSystemInDarkTheme()
    val colorScheme = MaterialTheme.colorScheme
    val theme = remember(editorThemePref, isDark, colorScheme) {
        EditorThemeResolver.resolveTheme(
            themeSetting = editorThemePref,
            isDark = isDark,
            context = context,
            colorScheme = colorScheme
        )
    }

    // Apply reactive font family and size from preferences
    LaunchedEffect(editorFontPref) {
        state.fontFamily = EditorThemeResolver.resolveFontFamily(editorFontPref)
    }
    LaunchedEffect(editorFontSizePref) {
        state.fontSize = editorFontSizePref.sp
    }

    // Notify preview/external listeners on buffer edits without triggering redundant disk writes
    LaunchedEffect(state.contentVersion) {
        if (state.contentVersion > 0) {
            onContentChange?.invoke(state.buffer.getText())
        }
    }

    // Configure semantic token colors from a custom TextMate theme or the bundled auto palette
    LaunchedEffect(theme, editorThemePref, isDark) {
        if (theme.syntaxStyles.isNotEmpty()) {
            LspSemanticTokensAdapter.customStyleProvider = { type -> theme.styleForSemanticToken(type) }
        } else if (editorThemePref == PreferenceKeys.EDITOR_THEME_AUTO || editorThemePref.isEmpty()) {
            val palette = resolveSyntaxColors(isDark)
            LspSemanticTokensAdapter.customStyleProvider = { type ->
                when (type) {
                    "keyword", "modifier" -> SpanStyle(
                        color = palette.keyword,
                        fontWeight = FontWeight.Bold
                    )

                    "function", "method", "decorator", "macro" -> SpanStyle(color = palette.function)
                    "type", "class", "interface", "struct", "enum", "typeParameter" -> SpanStyle(
                        color = palette.type
                    )

                    "namespace", "module" -> SpanStyle(color = palette.type)
                    "string", "regexp" -> SpanStyle(color = palette.string)
                    "number" -> SpanStyle(color = palette.number)
                    "comment" -> SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic)
                    "enumMember", "constant" -> SpanStyle(color = palette.number)
                    "variable" -> SpanStyle.Default
                    else -> null
                }
            }
        } else {
            LspSemanticTokensAdapter.customStyleProvider = null
        }
    }

    val pluginSelectionActions = remember(
        project?.root?.absolutePath,
        file.absolutePath,
        state.hasSelection,
        state.selection,
        state.cursorPosition
    ) {
        if (project == null || !state.hasSelection) {
            emptyList()
        } else {
            val selected = state.selectedText
            val cursor = state.cursorPosition
            val textCtx = object : EditorTextActionContext {
                override val editor = state
                override val selectedText: String = selected
                override val project: Project = project
                override val file: File = file
            }
            val menuCtx = object : EditorContextMenuContext {
                override val editor = state
                override val project: Project = project
                override val file: File = file
                override val selectedText: String = selected
                override val line: Int = cursor.line
                override val column: Int = cursor.column
            }
            buildList {
                CosmicPluginHost.enabledExtensions(EditorExtensionPoints.TEXT_ACTION_PROVIDER)
                    .forEach { provider ->
                        runCatching { provider.textActions(textCtx) }
                            .onFailure { it.printStackTrace() }
                            .getOrDefault(emptyList())
                            .forEach { item ->
                                add(
                                    SelectionAction(
                                        id = "plugin.text.${item.id}",
                                        label = item.label,
                                        onClick = { item.onClick(textCtx) }
                                    )
                                )
                            }
                    }
                CosmicPluginHost.enabledExtensions(EditorExtensionPoints.CONTEXT_MENU_PROVIDER)
                    .forEach { provider ->
                        runCatching { provider.menuItems(menuCtx) }
                            .onFailure { it.printStackTrace() }
                            .getOrDefault(emptyList())
                            .forEach { item ->
                                add(
                                    SelectionAction(
                                        id = "plugin.ctx.${item.id}",
                                        label = item.label,
                                        onClick = { item.onClick(menuCtx) }
                                    )
                                )
                            }
                    }
            }
        }
    }

    val isReadOnly = remember(file.absolutePath) { !file.canWrite() }
    val options = remember(
        lineNumbersPref,
        wordWrapPref,
        tabSizePref,
        useSpacesPref,
        bracketPairAutocompletePref,
        scrollbarPref,
        nonPrintablePref,
        useLigaturesPref,
        autoIndentPref,
        codeFoldingPref,
        indentGuidesPref,
        bracketMatchingPref,
        highlightCurrentLinePref,
        relativeLineNumbersPref,
        lineSpacingPref,
        printMarginColumnPref,
        pinchToZoomPref,
        isReadOnly,
        pluginSelectionActions
    ) {
        codeEditorOptions {
            lineNumbers = lineNumbersPref
            wordWrap = wordWrapPref
            tabSize = tabSizePref
            useSpaces = useSpacesPref
            codeFolding = codeFoldingPref
            indentGuides = indentGuidesPref
            bracketMatching = bracketMatchingPref
            autoCloseBrackets = bracketPairAutocompletePref
            showScrollbar = scrollbarPref
            showNonPrintableCharacters = nonPrintablePref
            useLigatures = useLigaturesPref
            lineSpacingMultiplier = lineSpacingPref
            highlightCurrentLine = highlightCurrentLinePref
            relativeLineNumbers = relativeLineNumbersPref
            printMarginColumn = printMarginColumnPref
            autoIndent = autoIndentPref
            pinchToZoom = pinchToZoomPref
            showSelectionMenu = true
            enableBreakpoints = org.cosmicide.editor.EditorDebuggerBridge.onStartDebugging != null
            readOnly = isReadOnly
            customSelectionActions = pluginSelectionActions
        }
    }

    // Only attach an LSP coordinator if an LSP provider is actually available for this file and project
    val hasLsp = remember(file.absolutePath, project?.root?.absolutePath) {
        project != null && LspSessionManager.hasServerFor(project, file)
    }

    // Connect to active LanguageServer asynchronously in the background.
    // The editor remains immediately active and interactive without freezing.
    val coordinator = remember(file.absolutePath, project?.root?.absolutePath, hasLsp) {
        if (!hasLsp || project == null) null
        else {
            state.attachLspAsync(
                uri = file.toURI(),
                scope = coroutineScope,
                languageId = languageIdFromExtension(file.extension),
                callbacks = LspEditorCallbacks(
                    onNavigate = { uri, line, column ->
                        val targetFile = LspNavigationService.uriToFile(uri.toString())
                            ?: runCatching { File(uri.path) }.getOrNull()
                        if (targetFile != null && targetFile.exists()) {
                            EditorNavigationCoordinator.navigate(
                                NavigationTarget(
                                    file = targetFile,
                                    startLine = line,
                                    startColumn = column,
                                    endLine = line,
                                    endColumn = column
                                )
                            )
                        } else {
                            Toast.makeText(
                                context,
                                "File not found: ${uri.path ?: uri}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onLocationsFound = { title, locations ->
                        pendingLocationsPicker = title to locations
                    },
                    onShowMessage = { msg, _ ->
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    },
                    onApplyWorkspaceEdit = { edit ->
                        WorkspaceEditManager.applyWorkspaceEdit(edit)
                    }
                ),
                clientProvider = {
                    LspSessionManager.getSessionAsync(project, file)?.serverClient
                }
            )
        }
    }

    LaunchedEffect(coordinator, tabSizePref, useSpacesPref) {
        coordinator?.tabSize = tabSizePref
        coordinator?.insertSpaces = useSpacesPref
    }

    DisposableEffect(coordinator) {
        onCoordinatorChanged?.invoke(coordinator)
        if (coordinator != null && project != null) {
            LspSessionManager.notifyDocumentOpened(project, file)
        }
        onDispose {
            onCoordinatorChanged?.invoke(null)
            // Keep LSP document open across tab switches; EditorViewModel.onDocumentClosed sends didClose when tab closes
            val stillOpen = file in editorViewModel.openFiles
            coordinator?.dispose(sendDidClose = !stillOpen)
            if (project != null && !stillOpen) {
                LspSessionManager.notifyDocumentClosed(project, file)
            }
        }
    }

    // Event-driven diagnostics & server-initiated refresh subscription direct from LSP server
    LaunchedEffect(file.absolutePath, project?.root?.absolutePath, coordinator) {
        if (coordinator != null && project != null) {
            val session = LspSessionManager.getSessionAsync(project, file)
            if (session != null) {
                val initial = session.client.getDiagnosticsFor(file.toURI().toString(), file.name)
                if (initial != null) {
                    coordinator.setDiagnostics(initial.diagnostics)
                }
                launch {
                    session.client.diagnostics.collect { params ->
                        if (LspSessionManager.matchesFileUri(params.uri, file)) {
                            coordinator.setDiagnostics(params.diagnostics)
                        }
                    }
                }
                launch {
                    session.client.refreshRequests.collect { type ->
                        when (type) {
                            "semanticTokens" -> coordinator.refreshSemanticTokens()
                            "foldingRanges" -> coordinator.refreshFoldingRanges()
                            "diagnostics" -> coordinator.scheduleSync()
                            "inlayHints" -> coordinator.refreshInlayHints()
                            "codeLenses" -> coordinator.refreshCodeLenses()
                        }
                    }
                }
            }
        }
    }

    val treeSitterProviders by remember {
        CosmicPluginHost.observeEnabledExtensions(EditorExtensionPoints.TREE_SITTER_PROVIDER)
    }.collectAsState(initial = emptyList())
    var hasTreeSitter by remember(file) { mutableStateOf(false) }

    // Real-time Tree-sitter AST syntax highlighting
    DisposableEffect(state, file, theme, treeSitterProviders) {
        CosmicPluginHost.syncPluginTreeSitterGrammars()
        val highlighter = state.attachTreeSitterForFile(file.name, theme)
            ?: state.attachTreeSitter(languageIdFromExtension(file.extension), theme)
        hasTreeSitter = highlighter != null
        onDispose {
            hasTreeSitter = false
            highlighter?.dispose()
        }
    }

    // Fallback baseline lexical highlighting only when no Tree-sitter grammar is attached
    LaunchedEffect(state.contentVersion, hasTreeSitter, editorThemePref, isDark) {
        if (hasTreeSitter) {
            state.spanManager.clearSpansWithPriority(LspSemanticTokensAdapter.BASELINE_LEXICAL_PRIORITY)
            return@LaunchedEffect
        }
        val tokens = withContext(Dispatchers.Default) {
            LspSemanticTokensGenerator.generateSemanticTokens(
                buffer = state.buffer,
                languageId = languageIdFromExtension(file.extension)
            )
        }
        if (tokens.data.isNotEmpty()) {
            LspSemanticTokensAdapter.applySemanticTokens(
                tokens = tokens,
                legend = null,
                spanManager = state.spanManager,
                priority = LspSemanticTokensAdapter.BASELINE_LEXICAL_PRIORITY
            )
        }
    }

    // Fallback syntactic code folding when LSP is absent or provides no folding ranges
    LaunchedEffect(state.contentVersion, coordinator?.connectionStatus) {
        if (coordinator == null || !coordinator.isConnected || state.foldingModel.regions.isEmpty()) {
            delay(200L)
            val text = state.buffer.getText()
            val ranges = withContext(Dispatchers.Default) {
                SyntacticFoldingProvider.computeFoldingRanges(text)
            }
            if (ranges.isNotEmpty() && (coordinator == null || !coordinator.isConnected || state.foldingModel.regions.isEmpty())) {
                LspFoldingAdapter.applyFoldingRanges(ranges, state.foldingModel)
            }
        }
    }

    // Re-apply semantic tokens when theme settings change
    LaunchedEffect(editorThemePref, isDark, coordinator) {
        coordinator?.refreshSemanticTokens()
    }

    LspCodeEditor(
        state = state,
        coordinator = coordinator,
        modifier = modifier.fillMaxSize(),
        theme = theme,
        options = options,
        autoDisposeCoordinator = false,
        onCursorChange = { (line, column) ->
            onPositionChange(line, column)
        }
    )

    pendingLocationsPicker?.let { (title, locations) ->
        ReferencesBottomSheet(
            title = title,
            locations = locations,
            project = project,
            currentFile = file,
            currentContent = state.buffer.getText(),
            onSelect = { target ->
                val targetFile = target.file
                if (targetFile != null && targetFile.exists()) {
                    EditorNavigationCoordinator.navigate(
                        NavigationTarget(
                            file = targetFile,
                            startLine = target.range.start.line,
                            startColumn = target.range.start.character,
                            endLine = target.range.end.line,
                            endColumn = target.range.end.character
                        )
                    )
                }
            },
            onDismiss = { pendingLocationsPicker = null }
        )
    }
}

private fun languageIdFromExtension(ext: String?): String {
    return when (ext?.lowercase()?.trimStart('.')) {
        "py", "pyw" -> "python"
        "lua" -> "lua"
        "kt", "kts" -> "kotlin"
        "java" -> "java"
        "c", "h" -> "c"
        "cpp", "cc", "cxx", "hpp", "hxx" -> "cpp"
        "js", "jsx", "mjs", "cjs" -> "javascript"
        "ts", "tsx" -> "typescript"
        "rs" -> "rust"
        "go" -> "go"
        "cs" -> "csharp"
        "html", "htm" -> "html"
        "css" -> "css"
        "json" -> "json"
        "xml" -> "xml"
        "sh", "bash", "zsh" -> "shellscript"
        "yaml", "yml" -> "yaml"
        "md", "markdown" -> "markdown"
        else -> ext?.lowercase() ?: "plaintext"
    }
}
