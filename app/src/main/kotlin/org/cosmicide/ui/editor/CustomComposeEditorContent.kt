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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import org.cosmicide.common.Prefs
import kotlinx.coroutines.launch
import org.cosmicide.core.editor.dsl.codeEditorOptions
import org.cosmicide.core.editor.lsp.LspCodeEditor
import org.cosmicide.core.editor.lsp.LspEditorCallbacks
import org.cosmicide.core.editor.lsp.LspSemanticTokensAdapter
import org.cosmicide.core.editor.lsp.LspSemanticTokensGenerator
import org.cosmicide.core.editor.lsp.attachLsp
import org.cosmicide.core.editor.lsp.attachLspAsync
import org.cosmicide.core.editor.treesitter.attachTreeSitter
import org.cosmicide.core.editor.treesitter.attachTreeSitterForFile
import org.cosmicide.core.editor.span.SpanStyle
import org.cosmicide.core.editor.ui.CodeEditor
import org.cosmicide.editor.lsp.LspNavigationService
import org.cosmicide.editor.lsp.LspSessionManager
import org.cosmicide.editor.lsp.WorkspaceEditManager
import org.cosmicide.editor.navigation.EditorNavigationCoordinator
import org.cosmicide.editor.navigation.NavigationTarget
import org.cosmicide.editor.theme.EditorThemeResolver
import org.cosmicide.model.EditorViewModel
import org.cosmicide.project.Project
import org.cosmicide.util.PreferenceKeys
import java.io.File
import java.net.URI

/**
 * Native Jetpack Compose editor screen content.
 * All editing, completion popups, diagnostic squiggles, tooltips, folding,
 * selection, and syntax highlighting are rendered natively via [CodeEditor]
 * and [LspCodeEditor] in core:editor and core:editor-lsp, with reactive theme and font settings.
 */
@Composable
fun CustomComposeEditorContent(
    file: File,
    onPositionChange: (line: Int, column: Int) -> Unit,
    modifier: Modifier = Modifier,
    project: Project? = null,
    onContentChange: ((String) -> Unit)? = null,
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
    var bracketPairAutocompletePref by remember { mutableStateOf(Prefs.bracketPairAutocomplete) }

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
                PreferenceKeys.BRACKET_PAIR_AUTOCOMPLETE -> bracketPairAutocompletePref =
                    Prefs.bracketPairAutocomplete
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
        if (project != null) {
            val subscribers = org.cosmicide.plugin.CosmicPluginHost.enabledExtensions(
                org.cosmicide.editor.EditorExtensionPoints.EVENT_SUBSCRIBER
            )
            for (subscriber in subscribers) {
                var subCleanup: (() -> Unit)? = null
                val subDisposable = org.cosmicide.plugin.api.Disposable { subCleanup?.invoke() }
                runCatching {
                    subscriber.onEditorCreated(state, project, file, subDisposable)
                    subscriberDisposables.add(subDisposable)
                }
            }
        }
        onDispose {
            bridgeDisposable.dispose()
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

    // Notify document content changes for autosave
    LaunchedEffect(state.contentVersion) {
        val current = state.buffer.getText()
        onContentChange?.invoke(current)
    }

    // Configure semantic token color palette based on theme (Darcula / Quiet Light / Material You)
    LaunchedEffect(editorThemePref, isDark) {
        if (editorThemePref == PreferenceKeys.EDITOR_THEME_AUTO || editorThemePref.isEmpty()) {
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
                    else -> null
                }
            }
        } else {
            LspSemanticTokensAdapter.customStyleProvider = null
        }
    }

    val isReadOnly = remember(file.absolutePath) { !file.canWrite() }
    val options = remember(
        lineNumbersPref,
        wordWrapPref,
        tabSizePref,
        bracketPairAutocompletePref,
        isReadOnly
    ) {
        codeEditorOptions {
            lineNumbers = lineNumbersPref
            wordWrap = wordWrapPref
            tabSize = tabSizePref
            codeFolding = true
            indentGuides = true
            bracketMatching = true
            autoCloseBrackets = bracketPairAutocompletePref
            showSelectionMenu = true
            readOnly = isReadOnly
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

    DisposableEffect(coordinator) {
        if (coordinator != null && project != null) {
            LspSessionManager.notifyDocumentOpened(project, file)
        }
        onDispose {
            coordinator?.dispose()
            if (project != null) {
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
                        val incomingUri = runCatching { URI(params.uri) }.getOrNull()
                        val targetUri = file.toURI()
                        val isMatch = if (incomingUri != null) {
                            val p1 = incomingUri.path ?: incomingUri.schemeSpecificPart
                            val p2 = targetUri.path ?: targetUri.schemeSpecificPart
                            p1?.trimEnd('/') == p2?.trimEnd('/') ||
                                    params.uri.endsWith("/${file.name}") ||
                                    params.uri.endsWith(file.name)
                        } else {
                            params.uri.endsWith(file.name)
                        }
                        if (isMatch) {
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

    // Real-time Tree-sitter AST syntax highlighting
    DisposableEffect(state, file, theme) {
        val highlighter = state.attachTreeSitterForFile(file.name, theme)
            ?: state.attachTreeSitter(languageIdFromExtension(file.extension), theme)
        onDispose {
            highlighter?.dispose()
        }
    }

    // Fallback baseline semantic token highlighting if LSP server is not connected or no LSP is provided
    LaunchedEffect(state.contentVersion, coordinator?.connectionStatus, editorThemePref, isDark) {
        if (coordinator == null || !coordinator.isConnected) {
            val tokens = LspSemanticTokensGenerator.generateSemanticTokens(
                buffer = state.buffer,
                languageId = languageIdFromExtension(file.extension)
            )
            LspSemanticTokensAdapter.applySemanticTokens(tokens, null, state.spanManager)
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
        onCursorChange = { (line, column) ->
            onPositionChange(line, column)
        }
    )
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
