package org.cosmicide.core.editor.lsp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.key.EditorKeyAction
import org.cosmicide.core.editor.key.KeyShortcut
import org.cosmicide.core.editor.lsp.feature.LspCodeLensHandler
import org.cosmicide.core.editor.lsp.feature.LspDocumentColorHandler
import org.cosmicide.core.editor.lsp.feature.LspDocumentLinkHandler
import org.cosmicide.core.editor.lsp.feature.LspFormattingHandler
import org.cosmicide.core.editor.lsp.feature.LspHierarchyHandler
import org.cosmicide.core.editor.lsp.feature.LspNavigationHandler
import org.cosmicide.core.editor.lsp.feature.LspSelectionRangeHandler
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.span.SpanStyle
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.ui.SelectionAction
import org.eclipse.lsp4j.CallHierarchyIncomingCall
import org.eclipse.lsp4j.CallHierarchyItem
import org.eclipse.lsp4j.CallHierarchyOutgoingCall
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionContext
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.CodeActionTriggerKind
import org.eclipse.lsp4j.CodeLens
import org.eclipse.lsp4j.ColorInformation
import org.eclipse.lsp4j.ColorPresentation
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.DidChangeTextDocumentParams
import org.eclipse.lsp4j.DidCloseTextDocumentParams
import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.DidSaveTextDocumentParams
import org.eclipse.lsp4j.DocumentHighlightParams
import org.eclipse.lsp4j.DocumentLink
import org.eclipse.lsp4j.ExecuteCommandParams
import org.eclipse.lsp4j.FoldingRangeRequestParams
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.InlayHintParams
import org.eclipse.lsp4j.InlineValue
import org.eclipse.lsp4j.InlineValueContext
import org.eclipse.lsp4j.InlineValueParams
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.Moniker
import org.eclipse.lsp4j.MonikerParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.PrepareRenameParams
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.RenameParams
import org.eclipse.lsp4j.SemanticTokensLegend
import org.eclipse.lsp4j.SemanticTokensParams
import org.eclipse.lsp4j.SignatureHelpParams
import org.eclipse.lsp4j.TextDocumentContentChangeEvent
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.TypeHierarchyItem
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.services.LanguageServer
import java.net.URI

/**
 * Coordinates all LSP operations (document sync, semantic tokens, diagnostics,
 * folding, document highlights, hover, definitions, references, formatting, quick fixes,
 * document links, document colors, code lenses, call/type hierarchies, selection range, and on-type formatting)
 * directly with a Compose Native [EditorState].
 */
class LspEditorCoordinator(
    val state: EditorState,
    val uri: URI,
    client: LspServerClient = NoOpLspServerClient,
    val scope: CoroutineScope,
    var callbacks: LspEditorCallbacks = LspEditorCallbacks(),
    var legend: SemanticTokensLegend? = null,
    var languageId: String = "kotlin",
    var ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    var mainDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Main
) {
    var client: LspServerClient = client
        private set

    var connectionStatus by mutableStateOf<LspConnectionStatus>(
        if (client is NoOpLspServerClient) LspConnectionStatus.Connecting()
        else LspConnectionStatus.Connected
    )
        private set

    val isConnected: Boolean get() = connectionStatus is LspConnectionStatus.Connected
    val isConnecting: Boolean get() = connectionStatus is LspConnectionStatus.Connecting

    constructor(
        state: EditorState,
        uri: URI,
        server: LanguageServer,
        scope: CoroutineScope,
        callbacks: LspEditorCallbacks = LspEditorCallbacks(),
        legend: SemanticTokensLegend? = null,
        languageId: String = "kotlin",
        ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
        mainDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Main
    ) : this(
        state = state,
        uri = uri,
        client = StandardLanguageServerClient(server),
        scope = scope,
        callbacks = callbacks,
        legend = legend,
        languageId = languageId,
        ioDispatcher = ioDispatcher,
        mainDispatcher = mainDispatcher
    )

    // Feature handlers
    val navigationHandler = LspNavigationHandler(state, uri, client, { callbacks }, ioDispatcher, mainDispatcher)
    val formattingHandler = LspFormattingHandler(state, uri, client, { callbacks }, ioDispatcher, mainDispatcher)
    val hierarchyHandler = LspHierarchyHandler(state, uri, client, ioDispatcher)
    val documentLinkHandler = LspDocumentLinkHandler(uri, client, { callbacks }, ioDispatcher, mainDispatcher)
    val documentColorHandler = LspDocumentColorHandler(uri, client, ioDispatcher)
    val codeLensHandler = LspCodeLensHandler(uri, client, { callbacks }, { scheduleSync() }, ioDispatcher, mainDispatcher)
    val selectionRangeHandler = LspSelectionRangeHandler(state, uri, client, ioDispatcher, mainDispatcher)

    private var version = 1
    private var syncJob: Job? = null
    private var highlightJob: Job? = null
    private var completionJob: Job? = null
    private var signatureHelpJob: Job? = null
    private var hoverJob: Job? = null
    private var bufferListener: ((Any) -> Unit)? = null
    private val textBufferListener = org.cosmicide.core.editor.model.TextBufferListener {
        bufferListener?.invoke(Unit)
    }

    // Compose-observable states
    var currentDiagnostics by mutableStateOf<List<Diagnostic>>(emptyList())
        private set

    var activeDiagnostic by mutableStateOf<Diagnostic?>(null)
        private set

    var activeQuickFixes by mutableStateOf<List<Either<Command, CodeAction>>>(emptyList())
        private set

    var isCodeActionPopupVisible by mutableStateOf(false)

    var codeActionSymbolName by mutableStateOf<String?>(null)

    var availableCodeActions by mutableStateOf<List<Either<Command, CodeAction>>>(emptyList())
        private set

    var isLoadingCodeActions by mutableStateOf(false)
        private set

    var isRenameDialogVisible by mutableStateOf(false)

    var renameInitialName by mutableStateOf("")
        private set

    var renamePosition by mutableStateOf<TextPosition?>(null)
        private set

    var activeHover by mutableStateOf<HoverInfo?>(null)
        private set

    var activeSignatureHelp by mutableStateOf<SignatureHelpInfo?>(null)
        private set

    var documentLinks by mutableStateOf<List<DocumentLink>>(emptyList())
        private set

    var documentColors by mutableStateOf<List<ColorInformation>>(emptyList())
        private set

    var codeLenses by mutableStateOf<List<CodeLens>>(emptyList())
        private set

    var isSyncing by mutableStateOf(false)
        private set

    var occurrenceHighlightColor = Color(0x3389B4FA)
    var tabSize: Int = 4
    var insertSpaces: Boolean = true

    init {
        // Register default LSP keyboard actions
        registerKeyBindings()

        // Listen to buffer modifications
        bufferListener = {
            dismissHover()
            scheduleSync()
            scheduleAutoCompletion()
        }
        state.buffer.addListener(textBufferListener)

        if (client !is NoOpLspServerClient) {
            // Send didOpen on start
            runCatching {
                val textDocItem = TextDocumentItem(uri.toString(), languageId, version, state.buffer.getText())
                client.didOpen(DidOpenTextDocumentParams(textDocItem))
            }

            // Initial token and inlay hint refresh immediately
            scope.launch(ioDispatcher) {
                refreshSemanticTokens()
                refreshInlayHints()
                refreshDocumentLinks()
                refreshCodeLenses()
                refreshDocumentColors()
                refreshFoldingRanges()
            }
        } else {
            // When initializing in background, compute baseline syntax tokens immediately
            scope.launch(ioDispatcher) {
                refreshSemanticTokens()
            }
        }
    }

    /**
     * Connects or updates the active [LspServerClient] asynchronously.
     * Synchronizes the latest editor buffer state (including any edits typed while connecting),
     * updates all feature handlers, and triggers semantic analysis.
     */
    fun connect(newClient: LspServerClient, newLegend: SemanticTokensLegend? = null) {
        if (this.client === newClient && connectionStatus == LspConnectionStatus.Connected) return
        this.client = newClient
        if (newLegend != null) {
            this.legend = newLegend
        } else if (this.legend == null) {
            this.legend = newClient.serverCapabilities?.semanticTokensProvider?.legend
        }

        // Update feature handlers
        navigationHandler.client = newClient
        formattingHandler.client = newClient
        hierarchyHandler.client = newClient
        documentLinkHandler.client = newClient
        documentColorHandler.client = newClient
        codeLensHandler.client = newClient
        selectionRangeHandler.client = newClient

        // Send didOpen with current buffer text (incorporating any edits made during initialization)
        runCatching {
            val textDocItem = TextDocumentItem(uri.toString(), languageId, version, state.buffer.getText())
            newClient.didOpen(DidOpenTextDocumentParams(textDocItem))
        }

        connectionStatus = LspConnectionStatus.Connected

        // Kick off initial LSP analysis
        scope.launch(ioDispatcher) {
            refreshSemanticTokens()
            refreshInlayHints()
            refreshDocumentLinks()
            refreshCodeLenses()
            refreshDocumentColors()
            refreshFoldingRanges()
        }
    }

    /**
     * Sets the coordinator to an error state when connection or initialization fails.
     */
    fun setConnectionError(error: Throwable) {
        connectionStatus = LspConnectionStatus.Error(error)
    }

    /**
     * Disconnects the current client, sending didClose if connected.
     */
    fun disconnect() {
        if (connectionStatus == LspConnectionStatus.Connected) {
            runCatching {
                client.didClose(DidCloseTextDocumentParams(TextDocumentIdentifier(uri.toString())))
            }
        }
        client = NoOpLspServerClient
        connectionStatus = LspConnectionStatus.Disconnected
    }

    private fun registerKeyBindings() {
        state.keyBindingManager.registerAction(
            EditorKeyAction(
                id = "lsp.format",
                name = "Format Document / Selection",
                defaultShortcut = KeyShortcut.altShift(Key.F),
                execute = {
                    scope.launch {
                        if (state.hasSelection) {
                            formatRange(state.selection.normalized)
                        } else {
                            formatDocument()
                        }
                    }
                    true
                }
            )
        )
        state.keyBindingManager.registerAction(
            EditorKeyAction(
                id = "lsp.definition",
                name = "Go to Definition",
                defaultShortcut = KeyShortcut.plain(Key.F12),
                execute = {
                    scope.launch { goToDefinition() }
                    true
                }
            )
        )
        state.keyBindingManager.registerAction(
            EditorKeyAction(
                id = "lsp.references",
                name = "Find References",
                defaultShortcut = KeyShortcut.shift(Key.F12),
                execute = {
                    scope.launch { findReferences() }
                    true
                }
            )
        )
        state.keyBindingManager.registerAction(
            EditorKeyAction(
                id = "lsp.rename",
                name = "Rename Symbol",
                defaultShortcut = KeyShortcut.plain(Key.F2),
                execute = {
                    promptRename()
                    true
                }
            )
        )
        state.keyBindingManager.registerAction(
            EditorKeyAction(
                id = "lsp.quick_fix",
                name = "Show Quick Fixes",
                defaultShortcut = KeyShortcut.ctrl(Key.Period),
                execute = {
                    showCodeActions()
                    true
                }
            )
        )
        state.keyBindingManager.registerAction(
            EditorKeyAction(
                id = "lsp.expand_selection",
                name = "Expand Selection",
                defaultShortcut = KeyShortcut.altShift(Key.DirectionRight),
                execute = {
                    scope.launch { expandSelection() }
                    true
                }
            )
        )
        state.keyBindingManager.registerAction(
            EditorKeyAction(
                id = "lsp.shrink_selection",
                name = "Shrink Selection",
                defaultShortcut = KeyShortcut.altShift(Key.DirectionLeft),
                execute = {
                    shrinkSelection()
                }
            )
        )
    }

    /**
     * Called whenever cursor position in the editor changes.
     * Updates active diagnostic, prefetches quick fixes, and highlights occurrences.
     */
    fun onCursorPositionChanged(position: TextPosition) {
        val hit = LspDiagnosticAdapter.findDiagnosticAt(currentDiagnostics, position.line, position.column)
        val hasErrorOrWarning = hit != null && (hit.severity == null || hit.severity == DiagnosticSeverity.Error || hit.severity == DiagnosticSeverity.Warning)

        if (hit != activeDiagnostic) {
            activeDiagnostic = hit
            callbacks.onActiveDiagnosticChanged(hit)
            if (hit != null) {
                scope.launch {
                    val fixes = queryCodeActions(hit.range)
                    activeQuickFixes = fixes
                }
            } else {
                activeQuickFixes = emptyList()
            }
        }

        // Auto-dismiss hover if cursor moves outside its range
        val curHover = activeHover
        if (curHover != null) {
            val r = curHover.range
            if (r != null) {
                if (position.line !in r.start.line..r.end.line) {
                    dismissHover()
                }
            } else if (position.line != curHover.position.line) {
                dismissHover()
            }
        }

        // Automatic debounced docs query when cursor rests on a symbol:
        // Do NOT show docs by default if cursor is currently on an error or warning!
        hoverJob?.cancel()
        if (hasErrorOrWarning) {
            dismissHover()
        } else if (!state.hasSelection && !state.completionManager.isVisible && isCursorOnSymbol(position)) {
            hoverJob = scope.launch(ioDispatcher) {
                delay(350L)
                queryHover(position)
            }
        } else if (!isCursorOnSymbol(position)) {
            dismissHover()
        }

        // Update or trigger active signature help as cursor moves across parameter arguments.
        // Dismiss immediately if cursor moves to an empty/blank line or outside parameter list.
        val curLine = position.line
        val curCol = position.column
        val lineText = if (curLine in 0 until state.buffer.lineCount) state.buffer.getLine(curLine) else ""

        if (state.hasSelection || lineText.isBlank()) {
            dismissSignatureHelp()
            if (state.hasSelection) dismissHover()
        } else {
            var openParenCount = 0
            val prefix = lineText.substring(0, curCol.coerceIn(0, lineText.length))
            for (ch in prefix) {
                if (ch == '(') openParenCount++
                else if (ch == ')') openParenCount = (openParenCount - 1).coerceAtLeast(0)
            }
            val hasUnclosedParen = openParenCount > 0
            val isTriggerChar = curCol in 1..lineText.length && (lineText[curCol - 1] == '(' || lineText[curCol - 1] == ',')

            if (!hasUnclosedParen && !isTriggerChar) {
                dismissSignatureHelp()
            } else if (activeSignatureHelp != null || isTriggerChar) {
                signatureHelpJob?.cancel()
                signatureHelpJob = scope.launch(ioDispatcher) {
                    querySignatureHelp(position)
                }
            }
        }

        // Debounced occurrence highlighting
        highlightJob?.cancel()
        highlightJob = scope.launch(ioDispatcher) {
            delay(280L)
            updateDocumentHighlights(position)
        }
    }

    fun isCursorOnSymbol(pos: TextPosition): Boolean {
        if (pos.line !in 0 until state.buffer.lineCount) return false
        val line = state.buffer.getLine(pos.line)
        val col = pos.column
        val atCol = line.getOrNull(col)?.let { it.isLetterOrDigit() || it == '_' } ?: false
        val beforeCol = line.getOrNull(col - 1)?.let { it.isLetterOrDigit() || it == '_' } ?: false
        return atCol || beforeCol
    }

    fun scheduleSync() {
        syncJob?.cancel()
        syncJob = scope.launch(ioDispatcher) {
            delay(400L)
            isSyncing = true
            try {
                syncDocument()
                refreshSemanticTokens()
                refreshFoldingRanges()
                refreshInlayHints()
                refreshDocumentLinks()
                refreshCodeLenses()
                refreshDocumentColors()
            } finally {
                isSyncing = false
            }
        }
    }

    suspend fun syncDocument() = withContext(ioDispatcher) {
        runCatching {
            version++
            val fullText = state.buffer.getText()
            val textDoc = VersionedTextDocumentIdentifier(uri.toString(), version)
            val change = TextDocumentContentChangeEvent(fullText)
            val params = DidChangeTextDocumentParams(textDoc, listOf(change))
            client.didChange(params)
        }
    }

    suspend fun refreshSemanticTokens() = withContext(ioDispatcher) {
        val serverTokens = runCatching {
            val caps = client.serverCapabilities?.semanticTokensProvider
            if (caps != null) {
                val params = SemanticTokensParams(TextDocumentIdentifier(uri.toString()))
                client.semanticTokensFull(params)
            } else null
        }.getOrNull()

        if (serverTokens != null) {
            withContext(mainDispatcher) {
                LspSemanticTokensAdapter.applySemanticTokens(
                    tokens = serverTokens,
                    legend = legend,
                    spanManager = state.spanManager,
                    priority = LspSemanticTokensAdapter.SEMANTIC_TOKENS_PRIORITY
                )
            }
            return@withContext
        }

        val tokens = LspSemanticTokensGenerator.generateSemanticTokens(
            buffer = state.buffer,
            languageId = languageId,
            legend = legend
        )
        if (tokens.data.isEmpty()) {
            return@withContext
        }

        withContext(mainDispatcher) {
            LspSemanticTokensAdapter.applySemanticTokens(
                tokens = tokens,
                legend = legend,
                spanManager = state.spanManager,
                priority = LspSemanticTokensAdapter.BASELINE_LEXICAL_PRIORITY
            )
        }
    }

    suspend fun refreshFoldingRanges() = withContext(ioDispatcher) {
        runCatching {
            val params = FoldingRangeRequestParams(TextDocumentIdentifier(uri.toString()))
            val ranges = client.foldingRange(params).orEmpty()
            if (ranges.isNotEmpty()) {
                withContext(mainDispatcher) {
                    LspFoldingAdapter.applyFoldingRanges(ranges, state.foldingModel)
                }
            }
        }
    }

    suspend fun refreshInlayHints(): Unit = withContext(ioDispatcher) {
        runCatching {
            val lineCount = state.buffer.lineCount
            if (lineCount <= 0) return@withContext
            val lastLine = lineCount - 1
            val lastCol = state.buffer.getLineLength(lastLine)
            val params = InlayHintParams(
                TextDocumentIdentifier(uri.toString()),
                Range(Position(0, 0), Position(lastLine, lastCol))
            )
            val lspHints = client.inlayHint(params).orEmpty()
            val items = lspHints.map { LspInlayHintAdapter.toInlayHintItem(it) }
            withContext(mainDispatcher) {
                state.inlayHintManager.updateHints(items)
            }
        }
    }

    suspend fun refreshDocumentLinks() = withContext(ioDispatcher) {
        val links = documentLinkHandler.queryDocumentLinks()
        withContext(mainDispatcher) {
            documentLinks = links
        }
    }

    suspend fun resolveDocumentLink(link: DocumentLink): DocumentLink? =
        documentLinkHandler.resolveDocumentLink(link)

    fun findDocumentLinkAt(position: TextPosition): DocumentLink? =
        documentLinkHandler.findDocumentLinkAt(documentLinks, position)

    suspend fun openDocumentLinkAt(position: TextPosition): Boolean {
        val link = findDocumentLinkAt(position) ?: return false
        return documentLinkHandler.openDocumentLink(link)
    }

    suspend fun refreshDocumentColors() = withContext(ioDispatcher) {
        val colors = documentColorHandler.queryDocumentColors()
        withContext(mainDispatcher) {
            documentColors = colors
        }
    }

    suspend fun queryColorPresentations(colorInfo: ColorInformation): List<ColorPresentation> =
        documentColorHandler.queryColorPresentations(colorInfo)

    suspend fun refreshCodeLenses() = withContext(ioDispatcher) {
        val lenses = codeLensHandler.queryCodeLenses()
        withContext(mainDispatcher) {
            codeLenses = lenses
        }
    }

    suspend fun resolveCodeLens(codeLens: CodeLens): CodeLens? =
        codeLensHandler.resolveCodeLens(codeLens)

    suspend fun executeCodeLens(codeLens: CodeLens): Boolean =
        codeLensHandler.executeCodeLens(codeLens)

    fun dismissHover() {
        hoverJob?.cancel()
        activeHover = null
    }

    suspend fun queryHover(position: TextPosition = state.cursorPosition): HoverInfo? = withContext(ioDispatcher) {
        val hit = LspDiagnosticAdapter.findDiagnosticAt(currentDiagnostics, position.line, position.column)
        if (hit != null && (hit.severity == null || hit.severity == DiagnosticSeverity.Error || hit.severity == DiagnosticSeverity.Warning)) {
            withContext(mainDispatcher) {
                activeHover = null
            }
            return@withContext null
        }
        runCatching {
            val params = HoverParams(
                TextDocumentIdentifier(uri.toString()),
                Position(position.line, position.column)
            )
            val hover = client.hover(params)
            val info = hover?.let { LspHoverAdapter.toHoverInfo(it, position) }
            withContext(mainDispatcher) {
                activeHover = info
            }
            info
        }.getOrNull()
    }

    fun dismissSignatureHelp() {
        signatureHelpJob?.cancel()
        activeSignatureHelp = null
    }

    suspend fun querySignatureHelp(position: TextPosition = state.cursorPosition): SignatureHelpInfo? = withContext(ioDispatcher) {
        runCatching {
            val curLine = position.line
            if (curLine !in 0 until state.buffer.lineCount || state.buffer.getLine(curLine).isBlank()) {
                withContext(mainDispatcher) {
                    activeSignatureHelp = null
                }
                return@runCatching null
            }
            val params = SignatureHelpParams(
                TextDocumentIdentifier(uri.toString()),
                Position(position.line, position.column)
            )
            val help = client.signatureHelp(params)
            val info = help?.let { LspSignatureHelpAdapter.toSignatureHelpInfo(it) }
            withContext(mainDispatcher) {
                activeSignatureHelp = if (info != null && info.signatures.isNotEmpty()) info else null
            }
            info
        }.getOrElse {
            withContext(mainDispatcher) {
                activeSignatureHelp = null
            }
            null
        }
    }

    /**
     * Updates published diagnostics from the language server.
     * Converts them into wave/dotted squiggles on the editor's SpanManager.
     */
    fun setDiagnostics(diagnostics: List<Diagnostic>) {
        currentDiagnostics = diagnostics
        callbacks.onDiagnosticsUpdated(diagnostics)

        val items = diagnostics.map { diag ->
            val actions = mutableListOf<org.cosmicide.core.editor.diagnostic.DiagnosticAction>()
            actions.add(
                org.cosmicide.core.editor.diagnostic.DiagnosticAction("Fix with LSP") {
                    showCodeActions(diag.range)
                }
            )
            val dRange = diag.range
            val associatedText = if (dRange != null && dRange.start.line in 0 until state.buffer.lineCount && dRange.end.line in 0 until state.buffer.lineCount) {
                val tRange = TextRange(
                    TextPosition(dRange.start.line, dRange.start.character),
                    TextPosition(dRange.end.line, dRange.end.character)
                )
                state.buffer.getText(tRange)
            } else ""
            LspDiagnosticAdapter.toDiagnosticItem(diag, actions, associatedText)
        }
        state.diagnosticManager.updateDiagnostics(items)

        val cursorPos = state.cursorPosition
        val hit = LspDiagnosticAdapter.findDiagnosticAt(diagnostics, cursorPos.line, cursorPos.column)
        activeDiagnostic = hit
        callbacks.onActiveDiagnosticChanged(hit)
        if (hit != null) {
            scope.launch {
                activeQuickFixes = queryCodeActions(hit.range)
            }
        } else {
            activeQuickFixes = emptyList()
        }
    }

    /**
     * Requests code completions from the language server and populates the editor's CompletionManager.
     */
    suspend fun requestCompletions(
        position: TextPosition = state.cursorPosition
    ): Boolean = withContext(ioDispatcher) {
        runCatching {
            val params = org.eclipse.lsp4j.CompletionParams(
                TextDocumentIdentifier(uri.toString()),
                Position(position.line, position.column)
            )
            val either = client.completion(params) ?: return@runCatching false
            val lspItems: List<org.eclipse.lsp4j.CompletionItem>
            val itemDefaults: org.eclipse.lsp4j.CompletionItemDefaults?
            when {
                either.isLeft -> {
                    lspItems = either.left.orEmpty()
                    itemDefaults = null
                }
                either.isRight -> {
                    val list = either.right
                    lspItems = list?.items.orEmpty()
                    itemDefaults = list?.itemDefaults
                }
                else -> {
                    lspItems = emptyList()
                    itemDefaults = null
                }
            }
            if (lspItems.isEmpty()) return@runCatching false

            val coreItems = lspItems.map {
                LspCompletionAdapter.toCompletionItem(
                    lspItem = it,
                    itemDefaults = itemDefaults,
                    onExecuteCommand = { cmd -> executeLspCommand(cmd) }
                )
            }
            withContext(mainDispatcher) {
                val lineText = state.buffer.getLine(position.line)
                var startCol = position.column
                while (startCol > 0 && (lineText[startCol - 1].isLetterOrDigit() || lineText[startCol - 1] == '_')) {
                    startCol--
                }
                state.completionManager.show(coreItems, TextPosition(position.line, startCol))
            }
            true
        }.getOrDefault(false)
    }

    private val resolvedLspItems = java.util.Collections.newSetFromMap(java.util.WeakHashMap<org.eclipse.lsp4j.CompletionItem, Boolean>())

    suspend fun resolveCompletionItem(item: org.cosmicide.core.editor.completion.CompletionItem) = withContext(ioDispatcher) {
        val raw = item.rawLspItem as? org.eclipse.lsp4j.CompletionItem ?: return@withContext
        if (!resolvedLspItems.add(raw)) return@withContext
        val resolved = client.resolveCompletionItem(raw) ?: return@withContext
        val updated = LspCompletionAdapter.toCompletionItem(
            lspItem = resolved,
            onExecuteCommand = { cmd -> executeLspCommand(cmd) }
        )
        withContext(mainDispatcher) {
            state.completionManager.updateResolvedItem(updated)
        }
    }

    fun executeLspCommand(command: org.eclipse.lsp4j.Command) {
        when (command.command) {
            "editor.action.triggerParameterHints", "editor.action.triggerSuggest" -> {
                scope.launch(ioDispatcher) {
                    querySignatureHelp(state.cursorPosition)
                }
            }
            else -> {
                scope.launch(ioDispatcher) {
                    runCatching {
                        client.executeCommand(
                            org.eclipse.lsp4j.ExecuteCommandParams(
                                command.command,
                                command.arguments.orEmpty()
                            )
                        )
                    }
                }
            }
        }
    }

    fun scheduleAutoCompletion() {
        completionJob?.cancel()
        completionJob = scope.launch(ioDispatcher) {
            delay(100L)
            val pos = withContext(mainDispatcher) { state.cursorPosition }
            if (pos.line !in 0 until state.buffer.lineCount) return@launch
            val lineText = state.buffer.getLine(pos.line)
            val col = pos.column
            if (col <= 0 || col > lineText.length) return@launch

            val prevChar = lineText[col - 1]

            // Trigger on-type formatting if supported and matches trigger char
            checkOnTypeFormatting(prevChar, pos)

            if (prevChar == '(' || prevChar == ',') {
                syncDocument()
                querySignatureHelp(pos)
                return@launch
            }
            if (prevChar == ')') {
                withContext(mainDispatcher) {
                    dismissSignatureHelp()
                }
            }

            val isTriggerChar = prevChar in listOf('.', ':', '@', '>', '$')
            val isIdentifierChar = prevChar.isLetterOrDigit() || prevChar == '_'

            if (!isTriggerChar && !isIdentifierChar) return@launch

            syncDocument()
            requestCompletions(pos)
        }
    }

    fun triggerCompletion() {
        scope.launch {
            requestCompletions()
        }
    }

    suspend fun checkOnTypeFormatting(ch: Char, position: TextPosition) =
        formattingHandler.checkOnTypeFormatting(ch, position, tabSize, insertSpaces)

    private suspend fun updateDocumentHighlights(position: TextPosition) = withContext(ioDispatcher) {
        runCatching {
            val params = DocumentHighlightParams(
                TextDocumentIdentifier(uri.toString()),
                Position(position.line, position.column)
            )
            val highlights = client.documentHighlight(params).orEmpty()
            withContext(mainDispatcher) {
                state.spanManager.clearSpansWithPriority(75)
                for (hl in highlights) {
                    val range = hl.range ?: continue
                    val textRange = TextRange(
                        TextPosition(range.start.line, range.start.character),
                        TextPosition(range.end.line, range.end.character)
                    )
                    state.spanManager.addRangeSpan(
                        textRange,
                        SpanStyle(backgroundColor = occurrenceHighlightColor),
                        priority = 75
                    )
                }
            }
        }
    }

    suspend fun formatDocument(tabSize: Int = this.tabSize, insertSpaces: Boolean = this.insertSpaces): Boolean =
        formattingHandler.formatDocument(tabSize, insertSpaces)

    suspend fun formatRange(range: TextRange, tabSize: Int = this.tabSize, insertSpaces: Boolean = this.insertSpaces): Boolean =
        formattingHandler.formatRange(range, tabSize, insertSpaces)

    suspend fun goToDefinition(line: Int = state.cursorPosition.line, column: Int = state.cursorPosition.column): Boolean =
        navigationHandler.goToDefinition(line, column)

    suspend fun goToTypeDefinition(line: Int = state.cursorPosition.line, column: Int = state.cursorPosition.column): Boolean =
        navigationHandler.goToTypeDefinition(line, column)

    suspend fun goToImplementation(line: Int = state.cursorPosition.line, column: Int = state.cursorPosition.column): Boolean =
        navigationHandler.goToImplementation(line, column)

    suspend fun goToDeclaration(line: Int = state.cursorPosition.line, column: Int = state.cursorPosition.column): Boolean =
        navigationHandler.goToDeclaration(line, column)

    suspend fun findReferences(line: Int = state.cursorPosition.line, column: Int = state.cursorPosition.column): List<Location> =
        navigationHandler.findReferences(line, column)

    suspend fun prepareCallHierarchy(position: TextPosition = state.cursorPosition): List<CallHierarchyItem> =
        hierarchyHandler.prepareCallHierarchy(position)

    suspend fun getIncomingCalls(item: CallHierarchyItem): List<CallHierarchyIncomingCall> =
        hierarchyHandler.getIncomingCalls(item)

    suspend fun getOutgoingCalls(item: CallHierarchyItem): List<CallHierarchyOutgoingCall> =
        hierarchyHandler.getOutgoingCalls(item)

    suspend fun prepareTypeHierarchy(position: TextPosition = state.cursorPosition): List<TypeHierarchyItem> =
        hierarchyHandler.prepareTypeHierarchy(position)

    suspend fun getSupertypes(item: TypeHierarchyItem): List<TypeHierarchyItem> =
        hierarchyHandler.getSupertypes(item)

    suspend fun getSubtypes(item: TypeHierarchyItem): List<TypeHierarchyItem> =
        hierarchyHandler.getSubtypes(item)

    suspend fun expandSelection(): Boolean =
        selectionRangeHandler.expandSelection()

    fun shrinkSelection(): Boolean =
        selectionRangeHandler.shrinkSelection()

    suspend fun queryInlineValues(range: TextRange): List<InlineValue> = withContext(ioDispatcher) {
        runCatching {
            val params = InlineValueParams(
                TextDocumentIdentifier(uri.toString()),
                Range(Position(range.start.line, range.start.column), Position(range.end.line, range.end.column)),
                InlineValueContext(1, Range(Position(range.start.line, range.start.column), Position(range.end.line, range.end.column)))
            )
            client.inlineValue(params).orEmpty()
        }.getOrDefault(emptyList())
    }

    suspend fun queryMonikers(position: TextPosition = state.cursorPosition): List<Moniker> = withContext(ioDispatcher) {
        runCatching {
            val params = MonikerParams(
                TextDocumentIdentifier(uri.toString()),
                Position(position.line, position.column)
            )
            client.moniker(params).orEmpty()
        }.getOrDefault(emptyList())
    }

    fun onLongPress(position: TextPosition = state.cursorPosition) {
        val diag = LspDiagnosticAdapter.findDiagnosticAt(currentDiagnostics, position.line, position.column)
        if (diag?.range != null) {
            codeActionSymbolName = getSymbolWordAt(position).ifBlank { null }
            showCodeActions(diag.range)
            return
        }

        val sel = state.selection.normalized
        val sym = if (state.hasSelection) {
            state.selectedText.trim()
        } else {
            getSymbolWordAt(position)
        }
        if (sym.isNotBlank()) {
            codeActionSymbolName = sym
            val range = if (state.hasSelection) {
                Range(
                    Position(sel.start.line, sel.start.column),
                    Position(sel.end.line, sel.end.column)
                )
            } else {
                val wordRange = getSymbolWordRange(position)
                if (wordRange != null) {
                    Range(
                        Position(wordRange.start.line, wordRange.start.column),
                        Position(wordRange.end.line, wordRange.end.column)
                    )
                } else {
                    Range(
                        Position(position.line, position.column),
                        Position(position.line, position.column)
                    )
                }
            }
            showCodeActions(range)
        }
    }

    fun resolveCodeActionRange(range: Range? = null): Range {
        // If an explicit range is provided, check if it falls inside an error or warning diagnostic,
        // and expand to the entire error/warning area
        if (range != null) {
            val coveringDiag = currentDiagnostics.firstOrNull { diag ->
                val dr = diag.range ?: return@firstOrNull false
                val startBefore = dr.start.line < range.start.line ||
                        (dr.start.line == range.start.line && dr.start.character <= range.start.character)
                val endAfter = dr.end.line > range.end.line ||
                        (dr.end.line == range.end.line && dr.end.character >= range.end.character)
                startBefore && endAfter
            }
            if (coveringDiag?.range != null) {
                return coveringDiag.range
            }
            return range
        }

        // If cursor is on a diagnostic error/warning, resolve to its entire range
        val diag = LspDiagnosticAdapter.findDiagnosticAt(
            currentDiagnostics,
            state.cursorPosition.line,
            state.cursorPosition.column
        )
        if (diag?.range != null) {
            return diag.range
        }

        if (state.hasSelection) {
            val sel = state.selection.normalized
            return Range(
                Position(sel.start.line, sel.start.column),
                Position(sel.end.line, sel.end.column)
            )
        }

        val wordRange = getSymbolWordRange(state.cursorPosition)
        if (wordRange != null) {
            return Range(
                Position(wordRange.start.line, wordRange.start.column),
                Position(wordRange.end.line, wordRange.end.column)
            )
        }

        return Range(
            Position(state.cursorPosition.line, state.cursorPosition.column),
            Position(state.cursorPosition.line, state.cursorPosition.column)
        )
    }

    fun showCodeActions(range: Range? = null) {
        val targetRange = resolveCodeActionRange(range)
        if (codeActionSymbolName == null) {
            val diagAtCursor = LspDiagnosticAdapter.findDiagnosticAt(
                currentDiagnostics,
                state.cursorPosition.line,
                state.cursorPosition.column
            )
            codeActionSymbolName = if (diagAtCursor != null) {
                val dCode = diagAtCursor.code?.let { if (it.isLeft) it.left else it.right?.toString() }
                dCode ?: getSymbolWordAt(state.cursorPosition).ifBlank { null }
            } else if (state.hasSelection) {
                state.selectedText.trim().ifBlank { null }
            } else {
                getSymbolWordAt(state.cursorPosition).ifBlank { null }
            }
        }
        scope.launch {
            isLoadingCodeActions = true
            isCodeActionPopupVisible = true
            try {
                val actions = queryCodeActions(targetRange, CodeActionTriggerKind.Invoked)
                availableCodeActions = actions
            } finally {
                isLoadingCodeActions = false
            }
        }
    }

    fun dismissCodeActions() {
        isCodeActionPopupVisible = false
        codeActionSymbolName = null
    }

    fun dismissRenameDialog() {
        isRenameDialogVisible = false
    }

    suspend fun queryCodeActions(
        range: Range? = null,
        triggerKind: CodeActionTriggerKind = CodeActionTriggerKind.Invoked
    ): List<Either<Command, CodeAction>> = withContext(ioDispatcher) {
        runCatching {
            val targetRange = resolveCodeActionRange(range)
            val matchedDiagnostics = currentDiagnostics.filter { diag ->
                val r = diag.range ?: return@filter false
                val startsBeforeEnd = r.start.line < targetRange.end.line ||
                        (r.start.line == targetRange.end.line && r.start.character <= targetRange.end.character)
                val endsAfterStart = r.end.line > targetRange.start.line ||
                        (r.end.line == targetRange.start.line && r.end.character >= targetRange.start.character)
                startsBeforeEnd && endsAfterStart
            }
            val ctx = CodeActionContext(matchedDiagnostics).apply {
                this.triggerKind = triggerKind
            }
            val params = CodeActionParams(
                TextDocumentIdentifier(uri.toString()),
                targetRange,
                ctx
            )
            client.codeAction(params).orEmpty()
        }.getOrDefault(emptyList())
    }

    suspend fun applyCodeAction(actionOrCommand: Either<Command, CodeAction>): Boolean = withContext(ioDispatcher) {
        runCatching {
            if (actionOrCommand.isRight) {
                var action = actionOrCommand.right
                if (action.edit == null) {
                    val resolved = client.resolveCodeAction(action)
                    if (resolved != null) {
                        action = resolved
                    }
                }
                val edit = action.edit
                if (edit != null) {
                    applyWorkspaceEdit(edit)
                }
                if (action.command != null) {
                    val cmd = action.command
                    client.executeCommand(ExecuteCommandParams(cmd.command, cmd.arguments))
                }
                withContext(mainDispatcher) {
                    callbacks.onShowMessage("Applied: ${action.title}", false)
                }
                scheduleSync()
                true
            } else if (actionOrCommand.isLeft) {
                val cmd = actionOrCommand.left
                client.executeCommand(ExecuteCommandParams(cmd.command, cmd.arguments))
                withContext(mainDispatcher) {
                    callbacks.onShowMessage("Executed: ${cmd.title}", false)
                }
                scheduleSync()
                true
            } else false
        }.getOrDefault(false)
    }

    suspend fun applyFirstQuickFix(): Boolean {
        val fix = activeQuickFixes.firstOrNull() ?: return false
        return applyCodeAction(fix)
    }

    suspend fun applyWorkspaceEdit(edit: WorkspaceEdit): Boolean {
        val hostApplier = callbacks.onApplyWorkspaceEdit
        if (hostApplier != null) {
            return withContext(mainDispatcher) {
                hostApplier.invoke(edit)
            }
        }

        val currentDocEdits = mutableListOf<TextEdit>()

        edit.changes?.forEach { (docUriStr, edits) ->
            val docUri = runCatching { URI(docUriStr) }.getOrNull()
            if (docUri != null && isSameDocument(docUri, uri)) {
                currentDocEdits.addAll(edits)
            }
        }

        edit.documentChanges?.forEach { either ->
            if (either.isLeft) {
                val textDocEdit = either.left
                val docUri = runCatching { URI(textDocEdit.textDocument.uri) }.getOrNull()
                if (docUri != null && isSameDocument(docUri, uri)) {
                    val edits = textDocEdit.edits?.mapNotNull { item ->
                        if (item.isLeft) item.left
                        else item.right?.let { s -> TextEdit(s.range, s.snippet.value) }
                    }.orEmpty()
                    currentDocEdits.addAll(edits)
                }
            }
        }

        if (currentDocEdits.isNotEmpty()) {
            withContext(mainDispatcher) {
                applyTextEdits(currentDocEdits)
            }
        }

        return true
    }

    suspend fun prepareRename(position: TextPosition = state.cursorPosition): String? = withContext(ioDispatcher) {
        runCatching {
            val params = PrepareRenameParams(
                TextDocumentIdentifier(uri.toString()),
                Position(position.line, position.column)
            )
            val result = client.prepareRename(params) ?: return@runCatching null
            when {
                result.isFirst -> {
                    val r = result.first
                    val tr = TextRange(TextPosition(r.start.line, r.start.character), TextPosition(r.end.line, r.end.character))
                    state.buffer.getText(tr)
                }
                result.isSecond -> {
                    val prep = result.second
                    prep.placeholder ?: run {
                        val r = prep.range
                        val tr = TextRange(TextPosition(r.start.line, r.start.character), TextPosition(r.end.line, r.end.character))
                        state.buffer.getText(tr)
                    }
                }
                result.isThird -> {
                    getSymbolWordAt(position)
                }
                else -> null
            }
        }.getOrNull()
    }

    fun promptRename(position: TextPosition = state.cursorPosition) {
        scope.launch {
            val placeholder = prepareRename(position) ?: run {
                getSymbolWordAt(position).ifBlank { null }
            }
            if (placeholder == null) {
                withContext(mainDispatcher) {
                    callbacks.onShowMessage("Cannot rename this symbol", true)
                }
                return@launch
            }
            withContext(mainDispatcher) {
                renamePosition = position
                renameInitialName = placeholder
                isRenameDialogVisible = true
            }
        }
    }

    suspend fun executeRename(newName: String): Boolean = withContext(ioDispatcher) {
        val pos = renamePosition ?: state.cursorPosition
        runCatching {
            val params = RenameParams(
                TextDocumentIdentifier(uri.toString()),
                Position(pos.line, pos.column),
                newName
            )
            val edit = client.rename(params) ?: return@runCatching false
            applyWorkspaceEdit(edit)
            withContext(mainDispatcher) {
                isRenameDialogVisible = false
                callbacks.onShowMessage("Renamed symbol to '$newName'", false)
            }
            scheduleSync()
            true
        }.getOrElse {
            withContext(mainDispatcher) {
                callbacks.onShowMessage("Rename failed: ${it.message}", true)
            }
            false
        }
    }

    fun createSelectionActions(): List<SelectionAction> {
        return buildList {
            add(
                SelectionAction(
                    id = "lsp_actions",
                    label = if (activeQuickFixes.isNotEmpty()) "Fix" else "Actions",
                    onClick = { showCodeActions() }
                )
            )
            add(
                SelectionAction(
                    id = "lsp_rename",
                    label = "Rename",
                    onClick = { promptRename() }
                )
            )
            add(
                SelectionAction(
                    id = "lsp_definition",
                    label = "Definition",
                    onClick = { scope.launch { goToDefinition() } }
                )
            )
            add(
                SelectionAction(
                    id = "lsp_expand",
                    label = "Expand",
                    onClick = { scope.launch { expandSelection() } }
                )
            )
            add(
                SelectionAction(
                    id = "lsp_format",
                    label = "Format",
                    onClick = {
                        scope.launch {
                            if (state.hasSelection) {
                                formatRange(state.selection.normalized)
                            } else {
                                formatDocument()
                            }
                        }
                    }
                )
            )
        }
    }

    fun applyTextEdits(edits: List<TextEdit>) {
        formattingHandler.applyTextEdits(edits)
    }

    private fun getSymbolWordRange(pos: TextPosition): TextRange? {
        if (state.buffer.lineCount == 0) return null
        val line = pos.line.coerceIn(0, state.buffer.lineCount - 1)
        val text = state.buffer.getLine(line)
        if (text.isEmpty()) return null
        val col = pos.column.coerceIn(0, text.length)
        var start = col
        var end = col

        fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

        if (start < text.length && isWordChar(text[start])) {
            while (start > 0 && isWordChar(text[start - 1])) start--
            while (end < text.length && isWordChar(text[end])) end++
        } else if (start > 0 && isWordChar(text[start - 1])) {
            start--
            while (start > 0 && isWordChar(text[start - 1])) start--
            while (end < text.length && isWordChar(text[end])) end++
        }
        if (start < end) {
            return TextRange(TextPosition(line, start), TextPosition(line, end))
        }
        return null
    }

    private fun getSymbolWordAt(pos: TextPosition): String {
        if (state.buffer.lineCount == 0) return ""
        val line = pos.line.coerceIn(0, state.buffer.lineCount - 1)
        val text = state.buffer.getLine(line)
        if (text.isEmpty()) return ""
        val col = pos.column.coerceIn(0, text.length)
        var start = col
        var end = col

        fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

        if (start < text.length && isWordChar(text[start])) {
            while (start > 0 && isWordChar(text[start - 1])) start--
            while (end < text.length && isWordChar(text[end])) end++
        } else if (start > 0 && isWordChar(text[start - 1])) {
            start--
            while (start > 0 && isWordChar(text[start - 1])) start--
            while (end < text.length && isWordChar(text[end])) end++
        }
        return text.substring(start, end)
    }

    fun notifySave() {
        runCatching {
            val text = state.buffer.getText()
            val params = DidSaveTextDocumentParams(TextDocumentIdentifier(uri.toString()), text)
            client.didSave(params)
        }
    }

    fun dispose(sendDidClose: Boolean = true) {
        syncJob?.cancel()
        highlightJob?.cancel()
        completionJob?.cancel()
        signatureHelpJob?.cancel()
        hoverJob?.cancel()
        dismissHover()
        dismissSignatureHelp()
        state.completionManager.dismiss()
        state.inlayHintManager.clear()
        state.spanManager.clearSpansWithPriority(75)
        state.spanManager.clearSpansWithPriority(100)
        selectionRangeHandler.clearHistory()
        state.buffer.removeListener(textBufferListener)
        if (sendDidClose && connectionStatus == LspConnectionStatus.Connected) {
            runCatching {
                client.didClose(DidCloseTextDocumentParams(TextDocumentIdentifier(uri.toString())))
            }
        }
        connectionStatus = LspConnectionStatus.Disconnected
    }

    private fun isSameDocument(uri1: URI, uri2: URI): Boolean {
        if (uri1 == uri2) return true
        val path1 = uri1.path ?: uri1.schemeSpecificPart
        val path2 = uri2.path ?: uri2.schemeSpecificPart
        return path1.trimEnd('/') == path2.trimEnd('/')
    }
}

/**
 * Idiomatic DSL extension to attach an LSP LanguageServer to an [EditorState].
 */
fun EditorState.attachLsp(
    uri: URI,
    server: LanguageServer,
    scope: CoroutineScope,
    callbacks: LspEditorCallbacks = LspEditorCallbacks(),
    legend: SemanticTokensLegend? = null,
    languageId: String = "kotlin"
): LspEditorCoordinator {
    val coordinator = LspEditorCoordinator(
        state = this,
        uri = uri,
        server = server,
        scope = scope,
        callbacks = callbacks,
        legend = legend,
        languageId = languageId
    )
    coordinator.scheduleSync()
    return coordinator
}

/**
 * Idiomatic DSL extension to attach an [LspServerClient] to an [EditorState].
 */
fun EditorState.attachLsp(
    uri: URI,
    client: LspServerClient,
    scope: CoroutineScope,
    callbacks: LspEditorCallbacks = LspEditorCallbacks(),
    legend: SemanticTokensLegend? = null,
    languageId: String = "kotlin"
): LspEditorCoordinator {
    val activeLegend = legend ?: client.serverCapabilities?.semanticTokensProvider?.legend
    val coordinator = LspEditorCoordinator(
        state = this,
        uri = uri,
        client = client,
        scope = scope,
        callbacks = callbacks,
        legend = activeLegend,
        languageId = languageId
    )
    coordinator.scheduleSync()
    return coordinator
}

/**
 * Asynchronously attaches an LSP LanguageServer to this [EditorState].
 * The editor remains 100% active and editable immediately while the language server
 * launches, connects, or indexes in the background.
 */
fun EditorState.attachLspAsync(
    uri: URI,
    scope: CoroutineScope,
    callbacks: LspEditorCallbacks = LspEditorCallbacks(),
    legend: SemanticTokensLegend? = null,
    languageId: String = "kotlin",
    ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    mainDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Main,
    clientProvider: suspend () -> LspServerClient?
): LspEditorCoordinator {
    val coordinator = LspEditorCoordinator(
        state = this,
        uri = uri,
        client = NoOpLspServerClient,
        scope = scope,
        callbacks = callbacks,
        legend = legend,
        languageId = languageId,
        ioDispatcher = ioDispatcher,
        mainDispatcher = mainDispatcher
    )
    scope.launch(ioDispatcher) {
        try {
            val serverClient = clientProvider()
            if (serverClient != null) {
                withContext(mainDispatcher) {
                    coordinator.connect(serverClient)
                }
            } else {
                withContext(mainDispatcher) {
                    coordinator.disconnect()
                }
            }
        } catch (t: Throwable) {
            withContext(mainDispatcher) {
                coordinator.setConnectionError(t)
            }
        }
    }
    return coordinator
}
