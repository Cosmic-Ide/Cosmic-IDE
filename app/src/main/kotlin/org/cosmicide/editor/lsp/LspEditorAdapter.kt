package org.cosmicide.editor.lsp

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.net.toUri
import io.github.rosemoe.sora.event.LongPressEvent
import io.github.rosemoe.sora.event.SubscriptionReceipt
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.DefaultGrammarDefinition
import io.github.rosemoe.sora.lsp.client.connection.StreamConnectionProvider
import io.github.rosemoe.sora.lsp.client.languageserver.serverdefinition.CustomLanguageServerDefinition
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.lsp.editor.LspLanguage
import io.github.rosemoe.sora.lsp.editor.LspProject
import io.github.rosemoe.sora.lsp.editor.completion.CompletionItemProvider
import io.github.rosemoe.sora.lsp.editor.text.MarkdownCodeHighlighterRegistry
import io.github.rosemoe.sora.lsp.editor.text.withEditorHighlighter
import io.github.rosemoe.sora.lsp.requests.Timeout
import io.github.rosemoe.sora.lsp.requests.Timeouts
import io.github.rosemoe.sora.lsp.utils.FileUri
import io.github.rosemoe.sora.lsp.utils.toFileUri
import io.github.rosemoe.sora.lsp.utils.toURI
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.component.EditorDiagnosticTooltipWindow
import io.github.rosemoe.sora.widget.getComponent
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.common.AppDispatchers
import org.cosmicide.common.Prefs
import org.cosmicide.editor.LspServerConnection
import org.cosmicide.editor.LspServerDefinition
import org.cosmicide.editor.LspServerRequest
import org.cosmicide.editor.lsp.semantic.LspSemanticLanguage
import org.cosmicide.editor.lsp.semantic.LspSemanticTokensCoordinator
import org.cosmicide.editor.lsp.semantic.SemanticColorMapper
import org.eclipse.lsp4j.DidChangeConfigurationParams
import org.eclipse.lsp4j.FormattingOptions
import org.eclipse.lsp4j.ShowDocumentParams
import org.eclipse.lsp4j.ShowDocumentResult
import org.eclipse.tm4e.core.registry.IGrammarSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "LspEditorAdapter"

fun CodeEditor.configureLspLanguage(
    request: LspServerRequest,
    definition: LspServerDefinition,
    colorScheme: ColorScheme
): Boolean {
    LspLogStore.info(definition.displayName, "Connecting to language server")
    editable = false

    val lspProject = LspProjects.forRoot(request.project.root.absolutePath)
    ensureRequestTimeouts()

    CoroutineScope(AppDispatchers.IO).launch {
        ensureInitializationTimeout(definition.initializationTimeoutMillis)
        val fileExtensions = definition.fileExtensions.toList()
        val requestedFileExtension = fileExtensions.firstOrNull {
            it.equals(request.extension, ignoreCase = true)
        } ?: error(
            "${definition.displayName} does not declare support for .${request.extension}"
        )

        val serverDefinition = object : CustomLanguageServerDefinition(
            ext = fileExtensions.first(),
            serverConnectProvider = { _ ->
                definition.connectionFactory.create(request).asStreamConnectionProvider(
                    traceIncomingMessages = definition.traceIncomingMessages,
                    logSource = definition.displayName
                )
            },
            name = definition.id,
            expectedCapabilitiesOverride = definition.expectedCapabilities,
            extensionsOverride = fileExtensions
        ) {
            override fun getInitializationOptions(uri: URI?): Any? {
                return definition.initializationOptions
            }
        }

        synchronized(lspProject) {
            val alreadyRegistered = fileExtensions.any { ext ->
                lspProject.getServerDefinition(ext, serverDefinition.name) != null
            }
            if (!alreadyRegistered) {
                lspProject.addServerDefinition(serverDefinition)
            }
        }

        val previousEditors = lspProject.getEditors()
            .filter { it.editor === this@configureLspLanguage }
        val lspEditor = lspProject.createEditor(request.file.absolutePath)
        check(lspEditor.fileExt.equals(requestedFileExtension, ignoreCase = true))
        var grammarFailure: Throwable? = null
        val wrapperLanguage = runCatching {
            createTextMateLanguage(context, definition)
        }.onFailure {
            grammarFailure = it
            Log.w(TAG, "Failed to load TextMate grammar for ${definition.displayName}", it)
            LspLogStore.warning(
                definition.displayName,
                "Failed to load TextMate grammar",
                it
            )
        }.getOrElse {
            definition.grammarScopeName?.let { scopeName ->
                runCatching { createTextMateLanguage(scopeName) }.getOrNull()
            } ?: EmptyLanguage()
        }

        val semanticLanguage = LspSemanticLanguage(
            baseLanguage = wrapperLanguage,
            colorMapper = SemanticColorMapper(
                colorSchemeSupplier = { this@configureLspLanguage.colorScheme }
            )
        )
        lspEditor.wrapperLanguage = semanticLanguage
        lspEditor.isEnableInlayHint = definition.enableInlayHints
        lspEditor.isEnableSignatureHelp = definition.enableSignatureHelp

        withContext(Dispatchers.Main) {
            lspEditor.editor = this@configureLspLanguage
            (editorLanguage as? LspLanguage)?.completionItemProvider =
                CompletionItemProvider { completionItem, _, prefixLength ->
                    CommandAwareLspCompletionItem(
                        completionItem,
                        lspEditor,
                        prefixLength
                    )
                }
            grammarFailure?.let {
                Toast.makeText(
                    context,
                    "Could not load the TextMate grammar: ${it.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        try {
            lspEditor.connectWithTimeout()
            val semanticCoordinator = LspSemanticTokensCoordinator(
                lspEditor = lspEditor,
                analyzeManager = semanticLanguage.semanticAnalyzeManager
            ).apply { start() }

            withContext(Dispatchers.Main) {
                editable = true
                lspEditor.hoverWindow?.layout = HoverLayout()
                lspEditor.signatureHelpWindow?.layout =
                    ComposeSignatureHelpLayout()
                getComponent<EditorDiagnosticTooltipWindow>().layout =
                    LspDiagnosticTooltipLayout(lspEditor, colorScheme)

                val highlightCoordinator = LspDocumentHighlightCoordinator(
                    this@configureLspLanguage,
                    lspEditor
                ).apply { start() }

                val isDark = colorScheme.surface.luminance() < 0.5f
                val highlightBg = if (isDark) {
                    colorScheme.primary.copy(alpha = 0.22f).toArgb()
                } else {
                    colorScheme.primary.copy(alpha = 0.18f).toArgb()
                }
                val highlightBorder = if (isDark) {
                    colorScheme.primary.copy(alpha = 0.55f).toArgb()
                } else {
                    colorScheme.primary.copy(alpha = 0.45f).toArgb()
                }
                val highlightStrongBg = if (isDark) {
                    colorScheme.tertiary.copy(alpha = 0.30f).toArgb()
                } else {
                    colorScheme.tertiary.copy(alpha = 0.25f).toArgb()
                }
                val highlightStrongBorder = if (isDark) {
                    colorScheme.tertiary.copy(alpha = 0.70f).toArgb()
                } else {
                    colorScheme.tertiary.copy(alpha = 0.60f).toArgb()
                }

                this@configureLspLanguage.colorScheme.setColor(
                    EditorColorScheme.TEXT_HIGHLIGHT_BACKGROUND,
                    highlightBg
                )
                this@configureLspLanguage.colorScheme.setColor(
                    EditorColorScheme.TEXT_HIGHLIGHT_BORDER,
                    highlightBorder
                )
                this@configureLspLanguage.colorScheme.setColor(
                    EditorColorScheme.TEXT_HIGHLIGHT_STRONG_BACKGROUND,
                    highlightStrongBg
                )
                this@configureLspLanguage.colorScheme.setColor(
                    EditorColorScheme.TEXT_HIGHLIGHT_STRONG_BORDER,
                    highlightStrongBorder
                )

                symbolActionRegistrations.remove(this@configureLspLanguage)?.let {
                    it.subscription.unsubscribe()
                    it.window.dismiss()
                    it.window.unregister()
                    it.semanticCoordinator?.dispose()
                    it.highlightCoordinator?.dispose()
                    it.selectionCoordinator?.dispose()
                    it.linkCoordinator?.dispose()
                    it.colorCoordinator?.dispose()
                    it.foldingCoordinator?.dispose()
                    it.onTypeFormattingCoordinator?.dispose()
                    it.codeLensCoordinator?.dispose()
                }
                val symbolActionWindow = LspSymbolActionWindow(
                    this@configureLspLanguage,
                    lspEditor,
                    colorScheme
                )
                val longPressSubscription = subscribeAlways<LongPressEvent> { event ->
                    if (symbolActionWindow.onLongPress(event)) {
                        event.intercept()
                    }
                }
                val caps = lspEditor.requestManager.capabilities
                val selectionCoordinator = LspSelectionRangeCoordinator(
                    this@configureLspLanguage
                ) { lspEditor }
                val linkCoordinator = if (caps.supportsDocumentLink()) {
                    LspDocumentLinkCoordinator(
                        this@configureLspLanguage,
                        lspEditor
                    ).also { it.start() }
                } else null
                val colorCoordinator = if (caps.supportsDocumentColor()) {
                    LspDocumentColorCoordinator(
                        this@configureLspLanguage,
                        lspEditor
                    ).also { it.start() }
                } else null
                val foldingCoordinator = LspFoldingRangeCoordinator(
                    this@configureLspLanguage,
                    lspEditor
                ).also { it.start() }
                val onTypeFormattingCoordinator = if (caps.supportsOnTypeFormatting()) {
                    LspOnTypeFormattingCoordinator(
                        this@configureLspLanguage,
                        lspEditor
                    ).also { it.start() }
                } else null
                val codeLensCoordinator = if (caps.supportsCodeLens()) {
                    LspCodeLensCoordinator(this@configureLspLanguage, lspEditor).also { it.start() }
                } else null

                symbolActionRegistrations[this@configureLspLanguage] =
                    SymbolActionRegistration(
                        symbolActionWindow,
                        longPressSubscription,
                        semanticCoordinator,
                        highlightCoordinator,
                        selectionCoordinator,
                        linkCoordinator,
                        colorCoordinator,
                        foldingCoordinator,
                        onTypeFormattingCoordinator,
                        codeLensCoordinator
                    )
            }
            previousEditors.forEach(LspEditor::dispose)
            LspLogStore.info(definition.displayName, "Language server connected")

            definition.configuration?.let {
                lspEditor.requestManager.didChangeConfiguration(
                    DidChangeConfigurationParams(it)
                )
            }
            lspEditor.eventManager.getOption(FormattingOptions::class.java)?.apply {
                tabSize = Prefs.tabSize
                isInsertSpaces = Prefs.useSpaces
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                editable = true
            }
            lspEditor.dispose()
            Log.w(TAG, "Failed to connect to ${definition.displayName}", e)
            LspLogStore.error(definition.displayName, "Failed to connect", e)
        }
    }

    return true
}

private data class SymbolActionRegistration(
    val window: LspSymbolActionWindow,
    val subscription: SubscriptionReceipt<LongPressEvent>,
    val semanticCoordinator: LspSemanticTokensCoordinator? = null,
    val highlightCoordinator: LspDocumentHighlightCoordinator? = null,
    val selectionCoordinator: LspSelectionRangeCoordinator? = null,
    val linkCoordinator: LspDocumentLinkCoordinator? = null,
    val colorCoordinator: LspDocumentColorCoordinator? = null,
    val foldingCoordinator: LspFoldingRangeCoordinator? = null,
    val onTypeFormattingCoordinator: LspOnTypeFormattingCoordinator? = null,
    val codeLensCoordinator: LspCodeLensCoordinator? = null
)

private val symbolActionRegistrations = ConcurrentHashMap<CodeEditor, SymbolActionRegistration>()

val CodeEditor.selectionRangeCoordinator: LspSelectionRangeCoordinator?
    get() = symbolActionRegistrations[this]?.selectionCoordinator

val CodeEditor.documentLinkCoordinator: LspDocumentLinkCoordinator?
    get() = symbolActionRegistrations[this]?.linkCoordinator

val CodeEditor.documentColorCoordinator: LspDocumentColorCoordinator?
    get() = symbolActionRegistrations[this]?.colorCoordinator

val CodeEditor.foldingRangeCoordinator: LspFoldingRangeCoordinator?
    get() = symbolActionRegistrations[this]?.foldingCoordinator

val CodeEditor.onTypeFormattingCoordinator: LspOnTypeFormattingCoordinator?
    get() = symbolActionRegistrations[this]?.onTypeFormattingCoordinator

val CodeEditor.codeLensCoordinator: LspCodeLensCoordinator?
    get() = symbolActionRegistrations[this]?.codeLensCoordinator

fun CodeEditor.disposeLspLanguage() {
    symbolActionRegistrations.remove(this)?.let {
        it.subscription.unsubscribe()
        it.window.dismiss()
        it.window.unregister()
        it.semanticCoordinator?.dispose()
        it.highlightCoordinator?.dispose()
        it.selectionCoordinator?.dispose()
        it.linkCoordinator?.dispose()
        it.colorCoordinator?.dispose()
        it.foldingCoordinator?.dispose()
        it.onTypeFormattingCoordinator?.dispose()
        it.codeLensCoordinator?.dispose()
    }
    val lspEditors = LspProjects.editorsFor(this)
    CoroutineScope(AppDispatchers.IO).launch {
        lspEditors.forEach(LspEditor::dispose)
    }
}

internal object LspProjects {
    private val projects = ConcurrentHashMap<String, LspProject>()

    fun forRoot(projectRoot: String): LspProject {
        return projects.computeIfAbsent(projectRoot, ::LspProject)
    }

    fun editorsFor(editor: CodeEditor): List<LspEditor> {
        return projects.values.flatMap(LspProject::getEditors)
            .filter { it.editor === editor }
    }

    fun editorFor(uri: FileUri): LspEditor? {
        return projects.values.firstNotNullOfOrNull { project ->
            project.getEditor(uri)
        }
    }

    fun findActiveEditor(editor: CodeEditor? = null): LspEditor? {
        if (editor != null) {
            val found = editorsFor(editor).firstOrNull()
            if (found != null) return found
        }
        return projects.values.flatMap(LspProject::getEditors).firstOrNull { it.isConnected }
            ?: projects.values.flatMap(LspProject::getEditors).firstOrNull()
    }
}

internal fun handleLspShowDocument(
    request: ShowDocumentParams
): CompletableFuture<ShowDocumentResult> {
    if (request.external == true) {
        return CompletableFuture.completedFuture(ShowDocumentResult(false))
    }

    val fileUri = runCatching { request.uri.toURI().toFileUri() }.getOrNull()
        ?: return CompletableFuture.completedFuture(ShowDocumentResult(false))
    val editor = LspProjects.editorFor(fileUri)?.editor
        ?: return CompletableFuture.completedFuture(ShowDocumentResult(false))
    val result = CompletableFuture<ShowDocumentResult>()

    CoroutineScope(Dispatchers.Main.immediate).launch {
        val success = runCatching {
            request.selection?.let { selection ->
                val content = editor.text
                val startLine = selection.start.line.coerceIn(0, content.lineCount - 1)
                val endLine = selection.end.line.coerceIn(0, content.lineCount - 1)
                val startColumn = selection.start.character.coerceIn(
                    0,
                    content.getColumnCount(startLine)
                )
                val endColumn = selection.end.character.coerceIn(
                    0,
                    content.getColumnCount(endLine)
                )
                val cursorAnimationEnabled = editor.isCursorAnimationEnabled
                editor.isCursorAnimationEnabled = false
                try {
                    if (request.takeFocus == true) {
                        editor.requestFocus()
                    }
                    if (startLine == endLine && startColumn == endColumn) {
                        editor.setSelection(endLine, endColumn)
                    } else {
                        editor.setSelectionRegion(
                            startLine,
                            startColumn,
                            endLine,
                            endColumn
                        )
                    }
                } finally {
                    editor.isCursorAnimationEnabled = cursorAnimationEnabled
                }
            }
        }.isSuccess
        result.complete(ShowDocumentResult(success))
    }

    return result
}

@Synchronized
private fun ensureRequestTimeouts() {
    Timeouts.entries
        .filterNot { it == Timeouts.INIT || it == Timeouts.SHUTDOWN }
        .forEach { timeout ->
            if (Timeout[timeout] < MINIMUM_REQUEST_TIMEOUT_MILLIS) {
                Timeout[timeout] = MINIMUM_REQUEST_TIMEOUT_MILLIS
            }
        }
}

@Synchronized
private fun ensureInitializationTimeout(timeoutMillis: Int) {
    if (Timeout[Timeouts.INIT] < timeoutMillis) {
        Timeout[Timeouts.INIT] = timeoutMillis
    }
}

private const val MINIMUM_REQUEST_TIMEOUT_MILLIS = 10_000

private fun LspServerConnection.asStreamConnectionProvider(
    traceIncomingMessages: Boolean,
    logSource: String
): StreamConnectionProvider {
    return object : StreamConnectionProvider {
        private val serverInputStream: InputStream by lazy {
            this@asStreamConnectionProvider.inputStream.let { input ->
                if (traceIncomingMessages) {
                    LspMessageTracingInputStream(input, "KOTLIN-LSP-IN", logSource)
                } else {
                    input
                }
            }
        }

        override fun start() {
            this@asStreamConnectionProvider.start()
        }

        override val outputStream: OutputStream
            get() = this@asStreamConnectionProvider.outputStream

        override val inputStream: InputStream
            get() = serverInputStream

        override val isClosed: Boolean
            get() = this@asStreamConnectionProvider.isClosed

        override fun close() {
            this@asStreamConnectionProvider.close()
        }
    }
}

private class LspMessageTracingInputStream(
    input: InputStream,
    private val logTag: String,
    private val logSource: String
) : FilterInputStream(input) {

    private val pending = ByteArrayOutputStream()

    override fun read(): Int {
        return super.read().also { value ->
            if (value >= 0) trace(byteArrayOf(value.toByte()), 0, 1)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return super.read(buffer, offset, length).also { count ->
            if (count > 0) trace(buffer, offset, count)
        }
    }

    @Synchronized
    private fun trace(buffer: ByteArray, offset: Int, length: Int) {
        pending.write(buffer, offset, length)

        while (true) {
            val bytes = pending.toByteArray()
            val headerEnd = bytes.indexOfHeaderEnd()
            if (headerEnd < 0) return

            val headers = String(bytes, 0, headerEnd, Charsets.US_ASCII)
            val contentLength = headers.lineSequence()
                .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?.toIntOrNull()

            if (contentLength == null) {
                Log.w(logTag, "Unable to trace malformed LSP frame headers: $headers")
                LspLogStore.warning(
                    logSource,
                    "Unable to trace malformed LSP frame headers: $headers"
                )
                pending.reset()
                return
            }

            val bodyStart = headerEnd + HEADER_TERMINATOR.size
            val frameEnd = bodyStart + contentLength
            if (bytes.size < frameEnd) return

            logMessage(String(bytes, bodyStart, contentLength, Charsets.UTF_8))
            pending.reset()
            if (frameEnd < bytes.size) {
                pending.write(bytes, frameEnd, bytes.size - frameEnd)
            }
        }
    }

    private fun logMessage(message: String) {
        message.chunked(LOG_CHUNK_SIZE).forEachIndexed { index, chunk ->
            Log.d(logTag, "<-- [$index] $chunk")
            LspLogStore.debug(logSource, "<-- [$index] $chunk")
        }
    }

    private fun ByteArray.indexOfHeaderEnd(): Int {
        if (size < HEADER_TERMINATOR.size) return -1
        for (index in 0..size - HEADER_TERMINATOR.size) {
            if (HEADER_TERMINATOR.indices.all { offset ->
                    this[index + offset] == HEADER_TERMINATOR[offset]
                }) {
                return index
            }
        }
        return -1
    }

    private companion object {
        private val HEADER_TERMINATOR = "\r\n\r\n".toByteArray(Charsets.US_ASCII)
        private const val LOG_CHUNK_SIZE = 3_500
    }
}

class ExistingProcessLspConnection(
    private val processProvider: () -> Process?
) : LspServerConnection {

    private var process: Process? = null
    private var closed = false

    override fun start() {
        process = processProvider()
            ?: throw IllegalStateException("Language server process is not running")
        closed = false
    }

    override val outputStream: OutputStream
        get() = process?.outputStream
            ?: throw IllegalStateException("Language server process not started")

    override val inputStream: InputStream
        get() = process?.inputStream
            ?: throw IllegalStateException("Language server process not started")

    override val isClosed: Boolean
        get() = closed

    override fun close() {
        if (!closed) {
            process?.destroy()
            closed = true
        }
    }
}

private fun createTextMateLanguage(grammarScopeName: String): TextMateLanguage {
    MarkdownCodeHighlighterRegistry.global.withEditorHighlighter {
        Pair(
            TextMateLanguage.create(grammarScopeName, false),
            TextMateColorScheme.create(ThemeRegistry.getInstance())
        )
    }

    return TextMateLanguage.create(
        grammarScopeName, false
    )
}

@Synchronized
private fun createTextMateLanguage(
    context: Context,
    definition: LspServerDefinition
): io.github.rosemoe.sora.lang.Language {
    val grammarLink = definition.textMateGrammarLink
        ?: return definition.grammarScopeName?.let(::createTextMateLanguage) ?: EmptyLanguage()
    if (!grammarLink.startsWith("https://", ignoreCase = true)) {
        val grammarText = openGrammarStream(context, grammarLink).readGrammarText()
        return createTextMateLanguage(definition, grammarText)
    }

    val cachedGrammarText = runCatching {
        grammarCacheFile(context, grammarLink).takeIf(File::exists)?.readText()
    }.getOrNull()

    if (cachedGrammarText != null) {
        try {
            return createTextMateLanguage(definition, cachedGrammarText)
        } catch (e: Exception) {
            Log.w(TAG, "Discarding invalid grammar cache for $grammarLink", e)
            runCatching { grammarCacheFile(context, grammarLink).delete() }
        }
    }

    val refreshedGrammarText = openGrammarStream(context, grammarLink).readGrammarText()
    return createTextMateLanguage(definition, refreshedGrammarText).also {
        runCatching { grammarCacheFile(context, grammarLink).writeText(refreshedGrammarText) }
            .onFailure { error ->
                Log.w(TAG, "Unable to cache grammar from $grammarLink", error)
            }
    }
}

private fun createTextMateLanguage(
    definition: LspServerDefinition,
    rawGrammarText: String
): TextMateLanguage {
    val grammarText = rawGrammarText.removePrefix("\uFEFF")
    require(grammarText.isNotBlank()) { "Grammar file is empty" }
    val contentType = when (grammarText.firstOrNull { !it.isWhitespace() }) {
        '{', '[' -> IGrammarSource.ContentType.JSON
        '<' -> IGrammarSource.ContentType.XML
        else -> IGrammarSource.ContentType.YAML
    }

    fun createLanguage(): TextMateLanguage {
        val grammarSource = IGrammarSource.fromString(contentType, grammarText)
        val grammarDefinition = DefaultGrammarDefinition.withGrammarSource(
            grammarSource,
            definition.id,
            null
        )
        val themeRegistry = ThemeRegistry.getInstance()
        val grammarRegistry = GrammarRegistry(GrammarRegistry.getInstance()).apply {
            setTheme(themeRegistry.currentThemeModel)
        }
        return TextMateLanguage.create(
            grammarDefinition,
            grammarRegistry,
            themeRegistry,
            false
        )
    }

    val language = createLanguage()
    MarkdownCodeHighlighterRegistry.global.withEditorHighlighter {
        Pair(
            createLanguage(),
            TextMateColorScheme.create(ThemeRegistry.getInstance())
        )
    }
    return language
}

private fun grammarCacheFile(context: Context, grammarLink: String): File {
    val cacheKey = MessageDigest.getInstance("SHA-256")
        .digest(grammarLink.toByteArray(Charsets.UTF_8))
        .joinToString(separator = "") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    return context.cacheDir
        .resolve(GRAMMAR_CACHE_DIRECTORY)
        .also(File::mkdirs)
        .resolve("$cacheKey.grammar")
}

private fun openGrammarStream(context: Context, link: String): InputStream {
    val uri = link.toUri()
    return when (uri.scheme?.lowercase()) {
        "http", "https" -> URL(link).openConnection().apply {
            connectTimeout = GRAMMAR_CONNECT_TIMEOUT_MILLIS
            readTimeout = GRAMMAR_READ_TIMEOUT_MILLIS
        }.getInputStream()

        "content" -> context.contentResolver.openInputStream(uri)
            ?: error("Unable to open grammar content URI")

        "file" -> File(uri.path ?: error("Grammar file path is missing")).inputStream()
        null -> File(link).inputStream()
        else -> error("Unsupported grammar link: ${uri.scheme}")
    }
}

private fun InputStream.readGrammarText(): String = use { input ->
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var totalBytes = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        totalBytes += count
        require(totalBytes <= MAX_GRAMMAR_BYTES) {
            "Grammar file is larger than ${MAX_GRAMMAR_BYTES / (1024 * 1024)} MB"
        }
        output.write(buffer, 0, count)
    }
    output.toString(Charsets.UTF_8.name())
}

private const val MAX_GRAMMAR_BYTES = 5 * 1024 * 1024
private const val GRAMMAR_CONNECT_TIMEOUT_MILLIS = 15_000
private const val GRAMMAR_READ_TIMEOUT_MILLIS = 30_000
private const val GRAMMAR_CACHE_DIRECTORY = "textmate-grammar-cache"
