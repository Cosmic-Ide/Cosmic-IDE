/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import android.util.Log
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.cosmicide.core.editor.lsp.LspServerClient
import org.cosmicide.core.editor.lsp.StandardLanguageServerClient
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.LspServerConnection
import org.cosmicide.editor.LspServerDefinition
import org.cosmicide.editor.LspServerRequest
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.project.Project
import org.eclipse.lsp4j.ApplyWorkspaceEditParams
import org.eclipse.lsp4j.ApplyWorkspaceEditResponse
import org.eclipse.lsp4j.CallHierarchyCapabilities
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.CodeActionCapabilities
import org.eclipse.lsp4j.CodeActionKind
import org.eclipse.lsp4j.CodeActionKindCapabilities
import org.eclipse.lsp4j.CodeActionLiteralSupportCapabilities
import org.eclipse.lsp4j.CodeActionResolveSupportCapabilities
import org.eclipse.lsp4j.CodeLensCapabilities
import org.eclipse.lsp4j.CodeLensResolveSupportCapabilities
import org.eclipse.lsp4j.CodeLensWorkspaceCapabilities
import org.eclipse.lsp4j.ColorProviderCapabilities
import org.eclipse.lsp4j.CompletionCapabilities
import org.eclipse.lsp4j.CompletionItemCapabilities
import org.eclipse.lsp4j.CompletionItemInsertTextModeSupportCapabilities
import org.eclipse.lsp4j.CompletionItemKind
import org.eclipse.lsp4j.CompletionItemKindCapabilities
import org.eclipse.lsp4j.CompletionItemResolveSupportCapabilities
import org.eclipse.lsp4j.CompletionItemTag
import org.eclipse.lsp4j.CompletionItemTagSupportCapabilities
import org.eclipse.lsp4j.CompletionListCapabilities
import org.eclipse.lsp4j.ConfigurationParams
import org.eclipse.lsp4j.DeclarationCapabilities
import org.eclipse.lsp4j.DefinitionCapabilities
import org.eclipse.lsp4j.DiagnosticCapabilities
import org.eclipse.lsp4j.DiagnosticTag
import org.eclipse.lsp4j.DiagnosticWorkspaceCapabilities
import org.eclipse.lsp4j.DiagnosticsTagSupport
import org.eclipse.lsp4j.DidChangeConfigurationCapabilities
import org.eclipse.lsp4j.DidChangeWatchedFilesCapabilities
import org.eclipse.lsp4j.DidCloseTextDocumentParams
import org.eclipse.lsp4j.DidSaveTextDocumentParams
import org.eclipse.lsp4j.DocumentHighlightCapabilities
import org.eclipse.lsp4j.DocumentLinkCapabilities
import org.eclipse.lsp4j.DocumentSymbolCapabilities
import org.eclipse.lsp4j.ExecuteCommandCapabilities
import org.eclipse.lsp4j.FileOperationsWorkspaceCapabilities
import org.eclipse.lsp4j.FiltersCapabilities
import org.eclipse.lsp4j.FoldingRangeCapabilities
import org.eclipse.lsp4j.FoldingRangeKind
import org.eclipse.lsp4j.FoldingRangeKindSupportCapabilities
import org.eclipse.lsp4j.FoldingRangeSupportCapabilities
import org.eclipse.lsp4j.FoldingRangeWorkspaceCapabilities
import org.eclipse.lsp4j.FormattingCapabilities
import org.eclipse.lsp4j.GeneralClientCapabilities
import org.eclipse.lsp4j.HoverCapabilities
import org.eclipse.lsp4j.ImplementationCapabilities
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InitializedParams
import org.eclipse.lsp4j.InlayHintCapabilities
import org.eclipse.lsp4j.InlayHintResolveSupportCapabilities
import org.eclipse.lsp4j.InlayHintWorkspaceCapabilities
import org.eclipse.lsp4j.InlineCompletionCapabilities
import org.eclipse.lsp4j.InlineValueCapabilities
import org.eclipse.lsp4j.InlineValueWorkspaceCapabilities
import org.eclipse.lsp4j.InsertTextMode
import org.eclipse.lsp4j.LinkedEditingRangeCapabilities
import org.eclipse.lsp4j.LogTraceParams
import org.eclipse.lsp4j.MarkdownCapabilities
import org.eclipse.lsp4j.MarkupKind
import org.eclipse.lsp4j.MessageActionItem
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.MonikerCapabilities
import org.eclipse.lsp4j.NotebookDocumentClientCapabilities
import org.eclipse.lsp4j.NotebookDocumentSyncClientCapabilities
import org.eclipse.lsp4j.OnTypeFormattingCapabilities
import org.eclipse.lsp4j.ParameterInformationCapabilities
import org.eclipse.lsp4j.PositionEncodingKind
import org.eclipse.lsp4j.ProgressParams
import org.eclipse.lsp4j.PublishDiagnosticsCapabilities
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.RangeFormattingCapabilities
import org.eclipse.lsp4j.ReferencesCapabilities
import org.eclipse.lsp4j.Registration
import org.eclipse.lsp4j.RegistrationParams
import org.eclipse.lsp4j.RegularExpressionsCapabilities
import org.eclipse.lsp4j.RenameCapabilities
import org.eclipse.lsp4j.SelectionRangeCapabilities
import org.eclipse.lsp4j.SemanticTokenModifiers
import org.eclipse.lsp4j.SemanticTokenTypes
import org.eclipse.lsp4j.SemanticTokensCapabilities
import org.eclipse.lsp4j.SemanticTokensClientCapabilitiesRequests
import org.eclipse.lsp4j.SemanticTokensClientCapabilitiesRequestsFull
import org.eclipse.lsp4j.SemanticTokensWorkspaceCapabilities
import org.eclipse.lsp4j.ServerCapabilities
import org.eclipse.lsp4j.ShowDocumentCapabilities
import org.eclipse.lsp4j.ShowDocumentParams
import org.eclipse.lsp4j.ShowDocumentResult
import org.eclipse.lsp4j.ShowMessageRequestParams
import org.eclipse.lsp4j.SignatureHelpCapabilities
import org.eclipse.lsp4j.SignatureInformationCapabilities
import org.eclipse.lsp4j.StaleRequestCapabilities
import org.eclipse.lsp4j.SymbolCapabilities
import org.eclipse.lsp4j.SymbolKind
import org.eclipse.lsp4j.SymbolKindCapabilities
import org.eclipse.lsp4j.SymbolTag
import org.eclipse.lsp4j.SymbolTagSupportCapabilities
import org.eclipse.lsp4j.SynchronizationCapabilities
import org.eclipse.lsp4j.TextDocumentClientCapabilities
import org.eclipse.lsp4j.TextDocumentContentCapabilities
import org.eclipse.lsp4j.TokenFormat
import org.eclipse.lsp4j.TypeDefinitionCapabilities
import org.eclipse.lsp4j.TypeHierarchyCapabilities
import org.eclipse.lsp4j.UnregistrationParams
import org.eclipse.lsp4j.WindowClientCapabilities
import org.eclipse.lsp4j.WindowShowMessageRequestActionItemCapabilities
import org.eclipse.lsp4j.WindowShowMessageRequestCapabilities
import org.eclipse.lsp4j.WorkDoneProgressBegin
import org.eclipse.lsp4j.WorkDoneProgressCreateParams
import org.eclipse.lsp4j.WorkDoneProgressEnd
import org.eclipse.lsp4j.WorkDoneProgressReport
import org.eclipse.lsp4j.WorkspaceClientCapabilities
import org.eclipse.lsp4j.WorkspaceEditCapabilities
import org.eclipse.lsp4j.WorkspaceEditChangeAnnotationSupportCapabilities
import org.eclipse.lsp4j.WorkspaceSymbolResolveSupportCapabilities
import org.eclipse.lsp4j.WorkspaceFolder
import org.eclipse.lsp4j.jsonrpc.Launcher
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.services.LanguageClient
import org.eclipse.lsp4j.services.LanguageServer
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val TAG = "LspSessionManager"

class CosmicLanguageClient(
    private val project: Project? = null,
    private val onDiagnosticsPublished: ((PublishDiagnosticsParams) -> Unit)? = null
) : LanguageClient {
    private val diagnosticsFlow = MutableSharedFlow<PublishDiagnosticsParams>(replay = 1, extraBufferCapacity = 64)
    val diagnostics: SharedFlow<PublishDiagnosticsParams> get() = diagnosticsFlow

    private val refreshRequestsFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val refreshRequests: SharedFlow<String> get() = refreshRequestsFlow

    private val progressReportsFlow = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 64)
    val progressReports: SharedFlow<Pair<String, String>> get() = progressReportsFlow

    private val cachedDiagnostics = ConcurrentHashMap<String, PublishDiagnosticsParams>()
    private val allDiagnosticsState = MutableStateFlow<Map<String, PublishDiagnosticsParams>>(emptyMap())
    val allCachedDiagnostics: StateFlow<Map<String, PublishDiagnosticsParams>> = allDiagnosticsState.asStateFlow()

    private val dynamicRegistrations = ConcurrentHashMap<String, Registration>()

    fun getDiagnosticsFor(uriString: String, fileName: String = ""): PublishDiagnosticsParams? {
        val direct = cachedDiagnostics[uriString]
        if (direct != null) return direct
        val targetPath = normalizeUriPath(uriString)
        if (targetPath != null) {
            return cachedDiagnostics.values.firstOrNull { params ->
                normalizeUriPath(params.uri) == targetPath
            }
        }
        return cachedDiagnostics.values.firstOrNull {
            it.uri.trimEnd('/') == uriString.trimEnd('/')
        }
    }

    fun getAllCachedDiagnostics(): Map<String, PublishDiagnosticsParams> =
        cachedDiagnostics.toMap()

    fun hasDynamicCapability(method: String): Boolean =
        dynamicRegistrations.values.any { it.method == method }

    fun getDynamicRegistration(id: String): Registration? =
        dynamicRegistrations[id]

    override fun telemetryEvent(`object`: Any?) {}

    override fun publishDiagnostics(diagnostics: PublishDiagnosticsParams) {
        val key = normalizeUriPath(diagnostics.uri) ?: diagnostics.uri
        if (diagnostics.diagnostics.isNullOrEmpty()) {
            cachedDiagnostics.remove(diagnostics.uri)
            cachedDiagnostics.remove(key)
        } else {
            cachedDiagnostics[diagnostics.uri] = diagnostics
        }
        allDiagnosticsState.value = cachedDiagnostics.toMap()
        diagnosticsFlow.tryEmit(diagnostics)
        onDiagnosticsPublished?.invoke(diagnostics)
    }

    override fun showMessage(messageParams: MessageParams) {
        Log.i(TAG, "LSP showMessage: ${messageParams.message}")
        LspLogStore.info("LSP", messageParams.message)
    }

    override fun showMessageRequest(requestParams: ShowMessageRequestParams): CompletableFuture<MessageActionItem> {
        return CompletableFuture.completedFuture(null)
    }

    override fun logMessage(message: MessageParams) {
        Log.d(TAG, "LSP log: ${message.message}")
        LspLogStore.debug("LSP", message.message)
    }

    override fun refreshDiagnostics(): CompletableFuture<Void> {
        Log.d(TAG, "LSP refreshDiagnostics requested by server")
        refreshRequestsFlow.tryEmit("diagnostics")
        return CompletableFuture.completedFuture(null)
    }

    override fun refreshSemanticTokens(): CompletableFuture<Void> {
        Log.d(TAG, "LSP refreshSemanticTokens requested by server")
        refreshRequestsFlow.tryEmit("semanticTokens")
        return CompletableFuture.completedFuture(null)
    }

    override fun refreshInlayHints(): CompletableFuture<Void> {
        refreshRequestsFlow.tryEmit("inlayHints")
        return CompletableFuture.completedFuture(null)
    }

    override fun refreshInlineValues(): CompletableFuture<Void> {
        refreshRequestsFlow.tryEmit("inlineValues")
        return CompletableFuture.completedFuture(null)
    }

    override fun refreshCodeLenses(): CompletableFuture<Void> {
        refreshRequestsFlow.tryEmit("codeLenses")
        return CompletableFuture.completedFuture(null)
    }

    override fun refreshFoldingRanges(): CompletableFuture<Void> {
        refreshRequestsFlow.tryEmit("foldingRanges")
        return CompletableFuture.completedFuture(null)
    }

    override fun createProgress(params: WorkDoneProgressCreateParams): CompletableFuture<Void> {
        Log.d(TAG, "LSP createProgress token: ${params.token}")
        return CompletableFuture.completedFuture(null)
    }

    override fun notifyProgress(params: ProgressParams) {
        val token = when {
            params.token.isLeft -> params.token.left
            params.token.isRight -> params.token.right.toString()
            else -> "LSP"
        }
        val value = params.value
        if (value.isLeft) {
            when (val notif = value.left) {
                is WorkDoneProgressBegin -> {
                    val msg = notif.message ?: notif.title
                    LspLogStore.info(token, "${notif.title}: ${notif.message.orEmpty()}")
                    progressReportsFlow.tryEmit(token to msg)
                }
                is WorkDoneProgressReport -> {
                    val pct = if (notif.percentage != null) " (${notif.percentage}%)" else ""
                    val msg = "${notif.message.orEmpty()}$pct"
                    LspLogStore.debug(token, msg)
                    progressReportsFlow.tryEmit(token to msg)
                }
                is WorkDoneProgressEnd -> {
                    val msg = notif.message ?: "Completed"
                    LspLogStore.info(token, "Finished: $msg")
                    progressReportsFlow.tryEmit(token to "")
                }
            }
        }
    }

    override fun logTrace(params: LogTraceParams) {
        Log.d(TAG, "LSP trace: ${params.message}")
    }

    override fun registerCapability(params: RegistrationParams): CompletableFuture<Void> {
        params.registrations.forEach { reg ->
            dynamicRegistrations[reg.id] = reg
            Log.d(TAG, "LSP registerCapability: ${reg.method} (id=${reg.id})")
        }
        return CompletableFuture.completedFuture(null)
    }

    override fun unregisterCapability(params: UnregistrationParams): CompletableFuture<Void> {
        params.unregisterations.forEach { unreg ->
            val removed = dynamicRegistrations.remove(unreg.id)
            Log.d(TAG, "LSP unregisterCapability: ${removed?.method ?: unreg.id}")
        }
        return CompletableFuture.completedFuture(null)
    }

    override fun workspaceFolders(): CompletableFuture<List<WorkspaceFolder>> {
        val root = project?.root
        val folders = if (root != null) {
            val folder = WorkspaceFolder().apply {
                uri = root.toURI().toString()
                name = root.name
            }
            listOf(folder)
        } else {
            emptyList()
        }
        return CompletableFuture.completedFuture(folders)
    }

    override fun configuration(configurationParams: ConfigurationParams): CompletableFuture<List<Any>> {
        val results = configurationParams.items.map { item ->
            val section = item.section?.lowercase() ?: ""
            when {
                section == "java" -> mapOf(
                    "completion" to mapOf(
                        "guessMethodArguments" to true,
                        "postfix" to mapOf("enabled" to true)
                    ),
                    "inlayHints" to mapOf(
                        "parameterNames" to mapOf("enabled" to "all"),
                        "typeHints" to mapOf("enabled" to true)
                    )
                )
                section == "java.completion" -> mapOf(
                    "guessMethodArguments" to true,
                    "postfix" to mapOf("enabled" to true),
                    "favoriteStaticMembers" to listOf(
                        "org.junit.Assert.*",
                        "org.junit.Assume.*",
                        "org.junit.jupiter.api.Assertions.*",
                        "org.junit.jupiter.api.Assumptions.*",
                        "org.mockito.Mockito.*",
                        "org.mockito.ArgumentMatchers.*"
                    )
                )
                section.startsWith("java.inlayhints") -> mapOf(
                    "parameterNames" to mapOf("enabled" to "all"),
                    "typeHints" to mapOf("enabled" to true)
                )
                section.startsWith("java.") -> mapOf(
                    "completion" to mapOf(
                        "guessMethodArguments" to true,
                        "postfix" to mapOf("enabled" to true)
                    ),
                    "inlayHints" to mapOf(
                        "parameterNames" to mapOf("enabled" to "all"),
                        "typeHints" to mapOf("enabled" to true)
                    )
                )
                section == "rust-analyzer" || section.startsWith("rust-analyzer.") -> {
                    mapOf(
                        "inlayHints" to mapOf(
                            "typeHints" to mapOf("enable" to true),
                            "parameterHints" to mapOf("enable" to true),
                            "chainingHints" to mapOf("enable" to true)
                        ),
                        "completion" to mapOf(
                            "autoimport" to mapOf("enable" to true)
                        )
                    )
                }
                section.contains("inlayhint") -> {
                    mapOf(
                        "enable" to true,
                        "typeHints" to mapOf("enable" to true),
                        "parameterHints" to mapOf("enable" to true)
                    )
                }
                else -> emptyMap<String, Any>()
            }
        }
        return CompletableFuture.completedFuture(results)
    }

    override fun applyEdit(params: ApplyWorkspaceEditParams): CompletableFuture<ApplyWorkspaceEditResponse> {
        Log.d(TAG, "LSP applyEdit: ${params.label}")
        val success = WorkspaceEditManager.applyWorkspaceEdit(params.edit)
        return CompletableFuture.completedFuture(ApplyWorkspaceEditResponse(success))
    }

    override fun showDocument(params: ShowDocumentParams): CompletableFuture<ShowDocumentResult> {
        val targetFile = LspNavigationService.uriToFile(params.uri)
        if (targetFile != null && targetFile.exists()) {
            val sel = params.selection
            val startLine = sel?.start?.line ?: 0
            val startCol = sel?.start?.character ?: 0
            val endLine = sel?.end?.line ?: startLine
            val endCol = sel?.end?.character ?: startCol
            val navTarget = org.cosmicide.editor.navigation.NavigationTarget(
                file = targetFile,
                startLine = startLine,
                startColumn = startCol,
                endLine = endLine,
                endColumn = endCol
            )
            val mainLooper = runCatching { android.os.Looper.getMainLooper() }.getOrNull()
            if (mainLooper != null && android.os.Looper.myLooper() != mainLooper) {
                android.os.Handler(mainLooper).post {
                    org.cosmicide.editor.navigation.EditorNavigationCoordinator.navigate(navTarget)
                }
            } else {
                org.cosmicide.editor.navigation.EditorNavigationCoordinator.navigate(navTarget)
            }
            return CompletableFuture.completedFuture(ShowDocumentResult(true))
        }
        return CompletableFuture.completedFuture(ShowDocumentResult(false))
    }
}

internal fun normalizeUriPath(uriString: String?): String? {
    if (uriString.isNullOrBlank()) return null
    val parsed = runCatching { java.net.URI(uriString) }.getOrNull() ?: return null
    val rawPath = parsed.path ?: parsed.schemeSpecificPart ?: return null
    val file = runCatching { File(rawPath) }.getOrNull()
    val redirected = if (file != null) redirectLspFilePath(file) else null
    return (redirected?.let { f -> runCatching { f.canonicalPath }.getOrElse { f.absolutePath } }
        ?: rawPath).trimEnd('/')
}

class LspSession(
    val definition: LspServerDefinition,
    val connection: LspServerConnection,
    val server: LanguageServer,
    val client: CosmicLanguageClient,
    val capabilities: ServerCapabilities?,
    val listeningFuture: Future<Void>? = null
) {
    val serverClient: LspServerClient = StandardLanguageServerClient(server, capabilities)
    val openDocuments = ConcurrentHashMap.newKeySet<String>()
    private val isShuttingDown = AtomicBoolean(false)

    val isAlive: Boolean
        get() = !isShuttingDown.get() && !connection.isClosed

    fun trackDocumentOpened(uri: String) {
        openDocuments.add(uri)
    }

    fun trackDocumentClosed(uri: String) {
        openDocuments.remove(uri)
    }

    fun notifyDocumentSaved(uri: String, content: String? = null) {
        if (!isAlive) return
        runCatching {
            val params = DidSaveTextDocumentParams(TextDocumentIdentifier(uri), content)
            server.textDocumentService.didSave(params)
        }
    }

    fun notifyDocumentClosed(uri: String) {
        trackDocumentClosed(uri)
        if (!isAlive) return
        runCatching {
            server.textDocumentService.didClose(
                DidCloseTextDocumentParams(TextDocumentIdentifier(uri))
            )
        }
    }

    fun shutdown(timeoutMs: Long = 5000L) {
        if (!isShuttingDown.compareAndSet(false, true)) return
        LspLogStore.info(definition.displayName, "Shutting down language server...")
        try {
            // 1. Close all currently open documents with didClose so the workspace state is marked clean
            openDocuments.forEach { uri ->
                runCatching {
                    server.textDocumentService.didClose(
                        DidCloseTextDocumentParams(TextDocumentIdentifier(uri))
                    )
                }
            }
            openDocuments.clear()

            // 2. Standard LSP shutdown request (allows server to persist workspace snapshots)
            runCatching {
                val shutdownFuture = server.shutdown()
                shutdownFuture.get(timeoutMs, TimeUnit.MILLISECONDS)
            }.onFailure { e ->
                LspLogStore.warning(definition.displayName, "LSP shutdown request timed out or failed: ${e.message}")
            }

            // 3. Standard LSP exit notification
            runCatching {
                server.exit()
            }

            // 4. Cancel JSON-RPC listening thread
            runCatching {
                listeningFuture?.cancel(true)
            }

            // 5. Close transport connection gracefully
            runCatching {
                connection.close()
            }
            LspLogStore.info(definition.displayName, "Language server stopped")
        } catch (e: Exception) {
            LspLogStore.error(definition.displayName, "Error during language server shutdown", e)
            runCatching { connection.close() }
        }
    }
}

object LspSessionManager {
    private val sessions = ConcurrentHashMap<String, LspSession>()
    private val initializationJobs = ConcurrentHashMap<String, Deferred<LspSession?>>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _allDiagnostics = MutableStateFlow<Map<String, PublishDiagnosticsParams>>(emptyMap())
    val allDiagnostics: StateFlow<Map<String, PublishDiagnosticsParams>> = _allDiagnostics.asStateFlow()

    private val _activeProgress = MutableStateFlow<Pair<String, String>?>(null)
    val activeProgress: StateFlow<Pair<String, String>?> = _activeProgress.asStateFlow()

    fun matchesFileUri(uriString: String?, file: File): Boolean {
        val incomingPath = normalizeUriPath(uriString) ?: return false
        val filePath = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }.trimEnd('/')
        return incomingPath == filePath
    }

    fun activeSessionsForProject(project: Project): List<LspSession> {
        val prefix = "${project.root.absolutePath}:"
        return sessions.entries.filter { it.key.startsWith(prefix) }.map { it.value }
    }

    fun updateCachedDiagnostics(params: PublishDiagnosticsParams) {
        val key = normalizeUriPath(params.uri) ?: params.uri
        _allDiagnostics.update { current ->
            val next = current.toMutableMap()
            if (params.diagnostics.isNullOrEmpty()) {
                next.remove(key)
            } else {
                next[key] = params
            }
            next
        }
    }

    fun clearCachedDiagnosticsFor(file: File) {
        val key = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }.trimEnd('/')
        _allDiagnostics.update { current ->
            if (key in current) current - key else current
        }
    }

    init {
        runCatching {
            Runtime.getRuntime().addShutdownHook(Thread({
                closeAllSessions()
            }, "LspShutdownHook"))
        }
    }

    /**
     * Checks whether an LSP server provider is registered and supports the given [file] in [project].
     */
    fun hasServerFor(project: Project, file: File): Boolean {
        val request = LspServerRequest(project, file)
        return CosmicPluginHost
            .enabledExtensions(EditorExtensionPoints.LSP_SERVER_PROVIDER)
            .any { runCatching { it.supports(request) }.getOrDefault(false) }
    }

    /**
     * Fast non-blocking lookup for an already-connected [LspSession].
     * Returns null immediately if not started or still connecting.
     */
    fun peekSession(project: Project, file: File): LspSession? {
        val request = LspServerRequest(project, file)
        val provider = CosmicPluginHost
            .enabledExtensions(EditorExtensionPoints.LSP_SERVER_PROVIDER)
            .firstOrNull { runCatching { it.supports(request) }.getOrDefault(false) }
            ?: return null

        val definition = runCatching { provider.createDefinition(request) }.getOrNull()
            ?: return null

        val sessionKey = "${project.root.absolutePath}:${definition.id}"
        return sessions[sessionKey]
    }

    /**
     * Ensures that the language server is starting or running in the background.
     * Returns a [Deferred] that resolves to the [LspSession] once initialization completes.
     * Multiple concurrent calls for the same session share the single initialization Job.
     */
    fun ensureSessionStarted(project: Project, file: File): Deferred<LspSession?> {
        val request = LspServerRequest(project, file)
        val provider = CosmicPluginHost
            .enabledExtensions(EditorExtensionPoints.LSP_SERVER_PROVIDER)
            .firstOrNull { runCatching { it.supports(request) }.getOrDefault(false) }
            ?: return CompletableDeferred(null)

        val definition = runCatching { provider.createDefinition(request) }.getOrNull()
            ?: return CompletableDeferred(null)

        val sessionKey = "${project.root.absolutePath}:${definition.id}"
        val existing = sessions[sessionKey]
        if (existing != null) {
            return CompletableDeferred(existing)
        }

        return initializationJobs.computeIfAbsent(sessionKey) {
            scope.async(Dispatchers.IO) {
                try {
                    startSessionInternal(project, definition, request, sessionKey)
                } finally {
                    initializationJobs.remove(sessionKey)
                }
            }
        }
    }

    /**
     * Asynchronously retrieves or initializes an [LspSession] on [Dispatchers.IO].
     */
    suspend fun getSessionAsync(project: Project, file: File): LspSession? {
        return ensureSessionStarted(project, file).await()
    }

    /**
     * Synchronous access for callers that need a session.
     * If called from the main thread and not yet cached, returns [peekSession]
     * and kicks off background initialization to keep the editor and UI responsive.
     */
    fun getSessionFor(project: Project, file: File): LspSession? {
        val peek = peekSession(project, file)
        if (peek != null) return peek

        val isMainThread = runCatching {
            android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
        }.getOrDefault(false)

        if (isMainThread) {
            // Never block the main thread; trigger async launch and return null
            ensureSessionStarted(project, file)
            return null
        }

        // On background worker threads, await the session initialization safely
        return runBlocking(Dispatchers.IO) {
            getSessionAsync(project, file)
        }
    }

    private suspend fun startSessionInternal(
        project: Project,
        definition: LspServerDefinition,
        request: LspServerRequest,
        sessionKey: String
    ): LspSession? = withContext(Dispatchers.IO) {
        val existing = sessions[sessionKey]
        if (existing != null) return@withContext existing

        try {
            LspLogStore.info(definition.displayName, "Connecting to language server")
            val connection = definition.connectionFactory.create(request)
            connection.start()

            val client = CosmicLanguageClient(
                project = project,
                onDiagnosticsPublished = { params -> updateCachedDiagnostics(params) }
            )
            val launcher = Launcher.createLauncher(
                client,
                LanguageServer::class.java,
                connection.inputStream,
                connection.outputStream
            )
            val listeningFuture = launcher.startListening()
            val server = launcher.remoteProxy

            val rootUri = project.root.toURI().toString()
            val initParams = InitializeParams().apply {
                this.rootUri = rootUri
                val folder = WorkspaceFolder().apply {
                    uri = rootUri
                    name = project.root.name
                }
                workspaceFolders = listOf(folder)
                capabilities = createClientCapabilities()
                initializationOptions = definition.initializationOptions
            }

            val timeout = definition.initializationTimeoutMillis.toLong().coerceAtLeast(15_000L)
            val initFuture = server.initialize(initParams)
            val initResult = withTimeoutOrNull(timeout) {
                suspendCancellableCoroutine { cont ->
                    initFuture.whenComplete { result, throwable ->
                        if (throwable != null) {
                            cont.resumeWithException(throwable)
                        } else {
                            cont.resume(result)
                        }
                    }
                    cont.invokeOnCancellation {
                        initFuture.cancel(true)
                    }
                }
            }

            server.initialized(InitializedParams())
            LspLogStore.info(definition.displayName, "Language server connected")

            val session = LspSession(
                definition = definition,
                connection = connection,
                server = server,
                client = client,
                capabilities = initResult?.capabilities,
                listeningFuture = listeningFuture
            )
            sessions[sessionKey] = session
            session
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start language server for ${definition.displayName}", e)
            LspLogStore.error(definition.displayName, "Failed to start language server", e)
            null
        }
    }

    private fun createClientCapabilities(): ClientCapabilities {
        val workspace = WorkspaceClientCapabilities().apply {
            applyEdit = true
            workspaceFolders = true
            configuration = true
            workspaceEdit = WorkspaceEditCapabilities().apply {
                documentChanges = true
                resourceOperations = listOf("create", "rename", "delete")
                failureHandling = "abort"
                normalizesLineEndings = true
                changeAnnotationSupport = WorkspaceEditChangeAnnotationSupportCapabilities(true)
                snippetEditSupport = true
                metadataSupport = true
            }
            didChangeConfiguration = DidChangeConfigurationCapabilities().apply {
                dynamicRegistration = true
            }
            didChangeWatchedFiles = DidChangeWatchedFilesCapabilities().apply {
                dynamicRegistration = true
                relativePatternSupport = true
            }
            symbol = SymbolCapabilities().apply {
                dynamicRegistration = true
                symbolKind = SymbolKindCapabilities(SymbolKind.entries.toList())
                tagSupport = SymbolTagSupportCapabilities(listOf(SymbolTag.Deprecated))
                resolveSupport = WorkspaceSymbolResolveSupportCapabilities(listOf("location.range"))
            }
            executeCommand = ExecuteCommandCapabilities().apply {
                dynamicRegistration = true
            }
            semanticTokens = SemanticTokensWorkspaceCapabilities().apply {
                refreshSupport = true
            }
            codeLens = CodeLensWorkspaceCapabilities().apply {
                refreshSupport = true
            }
            fileOperations = FileOperationsWorkspaceCapabilities().apply {
                didCreate = true
                willCreate = true
                didRename = true
                willRename = true
                didDelete = true
                willDelete = true
            }
            inlayHint = InlayHintWorkspaceCapabilities().apply {
                refreshSupport = true
            }
            inlineValue = InlineValueWorkspaceCapabilities().apply {
                refreshSupport = true
            }
            diagnostics = DiagnosticWorkspaceCapabilities().apply {
                refreshSupport = true
            }
            foldingRange = FoldingRangeWorkspaceCapabilities().apply {
                refreshSupport = true
            }
            textDocumentContent = TextDocumentContentCapabilities().apply {
                dynamicRegistration = true
            }
        }

        val textDocument = TextDocumentClientCapabilities().apply {
            synchronization = SynchronizationCapabilities().apply {
                dynamicRegistration = true
                willSave = true
                willSaveWaitUntil = true
                didSave = true
            }
            filters = FiltersCapabilities().apply {
                relativePatternSupport = true
            }
            completion = CompletionCapabilities(
                CompletionItemCapabilities(true).apply {
                    deprecatedSupport = true
                    labelDetailsSupport = true
                    commitCharactersSupport = true
                    insertReplaceSupport = true
                    preselectSupport = true
                    snippetSupport = true
                    documentationFormat = listOf(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT)
                    resolveSupport = CompletionItemResolveSupportCapabilities(
                        listOf("documentation", "detail", "additionalTextEdits", "textEdit", "command", "insertText")
                    )
                    insertTextModeSupport = CompletionItemInsertTextModeSupportCapabilities(
                        listOf(InsertTextMode.AsIs, InsertTextMode.AdjustIndentation)
                    )
                    tagSupport = CompletionItemTagSupportCapabilities(listOf(CompletionItemTag.Deprecated))
                }
            ).apply {
                dynamicRegistration = true
                contextSupport = true
                completionItemKind = CompletionItemKindCapabilities(CompletionItemKind.entries.toList())
                insertTextMode = InsertTextMode.AsIs
                completionList = CompletionListCapabilities().apply {
                    itemDefaults = listOf("commitCharacters", "editRange", "insertTextFormat", "insertTextMode", "data")
                    applyKindSupport = true
                }
            }
            hover = HoverCapabilities(listOf(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT), true).apply {
                dynamicRegistration = true
            }
            signatureHelp = SignatureHelpCapabilities().apply {
                dynamicRegistration = true
                contextSupport = true
                signatureInformation = SignatureInformationCapabilities().apply {
                    parameterInformation = ParameterInformationCapabilities(true).apply {
                        labelOffsetSupport = true
                    }
                    documentationFormat = listOf(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT)
                    activeParameterSupport = true
                }
            }
            declaration = DeclarationCapabilities(true, true)
            definition = DefinitionCapabilities(true, true)
            typeDefinition = TypeDefinitionCapabilities(true, true)
            implementation = ImplementationCapabilities(true, true)
            references = ReferencesCapabilities(true)
            documentHighlight = DocumentHighlightCapabilities(true)
            documentSymbol = DocumentSymbolCapabilities().apply {
                dynamicRegistration = true
                hierarchicalDocumentSymbolSupport = true
                symbolKind = SymbolKindCapabilities(SymbolKind.entries.toList())
                tagSupport = SymbolTagSupportCapabilities(listOf(SymbolTag.Deprecated))
                labelSupport = true
            }
            codeAction = CodeActionCapabilities().apply {
                dynamicRegistration = true
                codeActionLiteralSupport = CodeActionLiteralSupportCapabilities(
                    CodeActionKindCapabilities(
                        listOf(
                            CodeActionKind.QuickFix,
                            CodeActionKind.Refactor,
                            CodeActionKind.RefactorExtract,
                            CodeActionKind.RefactorInline,
                            CodeActionKind.RefactorMove,
                            CodeActionKind.RefactorRewrite,
                            CodeActionKind.Source,
                            CodeActionKind.SourceOrganizeImports,
                            CodeActionKind.SourceFixAll
                        )
                    )
                )
                isPreferredSupport = true
                disabledSupport = true
                dataSupport = true
                resolveSupport = CodeActionResolveSupportCapabilities(listOf("edit", "command"))
                honorsChangeAnnotations = true
            }
            codeLens = CodeLensCapabilities().apply {
                dynamicRegistration = true
                resolveSupport = CodeLensResolveSupportCapabilities(listOf("command"))
            }
            documentLink = DocumentLinkCapabilities().apply {
                dynamicRegistration = true
                tooltipSupport = true
            }
            colorProvider = ColorProviderCapabilities(true)
            formatting = FormattingCapabilities(true)
            rangeFormatting = RangeFormattingCapabilities(true).apply {
                rangesSupport = true
            }
            onTypeFormatting = OnTypeFormattingCapabilities().apply {
                dynamicRegistration = true
            }
            rename = RenameCapabilities().apply {
                dynamicRegistration = true
                prepareSupport = true
                honorsChangeAnnotations = true
            }
            publishDiagnostics = PublishDiagnosticsCapabilities(true).apply {
                relatedInformation = true
                tagSupport = Either.forRight(DiagnosticsTagSupport(listOf(DiagnosticTag.Unnecessary, DiagnosticTag.Deprecated)))
                versionSupport = true
                codeDescriptionSupport = true
                dataSupport = true
            }
            foldingRange = FoldingRangeCapabilities().apply {
                dynamicRegistration = true
                lineFoldingOnly = false
                foldingRangeKind = FoldingRangeKindSupportCapabilities(
                    listOf(FoldingRangeKind.Comment, FoldingRangeKind.Imports, FoldingRangeKind.Region)
                )
                foldingRange = FoldingRangeSupportCapabilities(true)
            }
            selectionRange = SelectionRangeCapabilities().apply {
                dynamicRegistration = true
            }
            callHierarchy = CallHierarchyCapabilities().apply {
                dynamicRegistration = true
            }
            typeHierarchy = TypeHierarchyCapabilities().apply {
                dynamicRegistration = true
            }
            semanticTokens = SemanticTokensCapabilities(
                SemanticTokensClientCapabilitiesRequests().apply {
                    full = Either.forRight(SemanticTokensClientCapabilitiesRequestsFull().apply { delta = true })
                    range = Either.forLeft(true)
                },
                listOf(
                    SemanticTokenTypes.Namespace, SemanticTokenTypes.Type, SemanticTokenTypes.Class,
                    SemanticTokenTypes.Enum, SemanticTokenTypes.Interface, SemanticTokenTypes.Struct,
                    SemanticTokenTypes.TypeParameter, SemanticTokenTypes.Parameter, SemanticTokenTypes.Variable,
                    SemanticTokenTypes.Property, SemanticTokenTypes.EnumMember, SemanticTokenTypes.Event,
                    SemanticTokenTypes.Function, SemanticTokenTypes.Method, SemanticTokenTypes.Macro,
                    SemanticTokenTypes.Keyword, SemanticTokenTypes.Modifier, SemanticTokenTypes.Comment,
                    SemanticTokenTypes.String, SemanticTokenTypes.Number, SemanticTokenTypes.Regexp,
                    SemanticTokenTypes.Operator, SemanticTokenTypes.Decorator, SemanticTokenTypes.Label,
                ),
                listOf(
                    SemanticTokenModifiers.Declaration, SemanticTokenModifiers.Definition,
                    SemanticTokenModifiers.Readonly, SemanticTokenModifiers.Static,
                    SemanticTokenModifiers.Deprecated, SemanticTokenModifiers.Abstract,
                    SemanticTokenModifiers.Async, SemanticTokenModifiers.Modification,
                    SemanticTokenModifiers.Documentation, SemanticTokenModifiers.DefaultLibrary
                ),
                listOf(TokenFormat.Relative)
            ).apply {
                dynamicRegistration = true
                multilineTokenSupport = true
                overlappingTokenSupport = true
                serverCancelSupport = true
                augmentsSyntaxTokens = true
            }
            inlayHint = InlayHintCapabilities().apply {
                dynamicRegistration = true
                resolveSupport = InlayHintResolveSupportCapabilities(
                    listOf("tooltip", "textEdits", "label.tooltip", "label.location", "label.command")
                )
            }
            inlineValue = InlineValueCapabilities().apply {
                dynamicRegistration = true
            }
            moniker = MonikerCapabilities().apply {
                dynamicRegistration = true
            }
            linkedEditingRange = LinkedEditingRangeCapabilities().apply {
                dynamicRegistration = true
            }
            diagnostic = DiagnosticCapabilities().apply {
                dynamicRegistration = true
                relatedDocumentSupport = true
                relatedInformation = true
                tagSupport = DiagnosticsTagSupport(listOf(DiagnosticTag.Unnecessary, DiagnosticTag.Deprecated))
                codeDescriptionSupport = true
                dataSupport = true
            }
            inlineCompletion = InlineCompletionCapabilities(true)
        }

        val notebookDocument = NotebookDocumentClientCapabilities(
            NotebookDocumentSyncClientCapabilities(true, true)
        )

        val window = WindowClientCapabilities().apply {
            workDoneProgress = true
            showDocument = ShowDocumentCapabilities(true)
            showMessage = WindowShowMessageRequestCapabilities().apply {
                messageActionItem = WindowShowMessageRequestActionItemCapabilities(true)
            }
        }

        val general = GeneralClientCapabilities().apply {
            positionEncodings = listOf(PositionEncodingKind.UTF16, PositionEncodingKind.UTF8)
            markdown = MarkdownCapabilities("marked", "1.1.0")
            regularExpressions = RegularExpressionsCapabilities("ECMAScript")
            staleRequestSupport = StaleRequestCapabilities(true, listOf(
                "textDocument/semanticTokens/full",
                "textDocument/semanticTokens/range",
                "textDocument/semanticTokens/full/delta",
                "textDocument/inlayHint",
                "textDocument/codeLens",
                "textDocument/documentSymbol",
                "textDocument/diagnostic"
            ))
        }

        return ClientCapabilities(workspace, textDocument, window, null).apply {
            this.general = general
            this.notebookDocument = notebookDocument
        }
    }

    fun notifyDocumentOpened(project: Project, file: File) {
        val session = peekSession(project, file) ?: return
        session.trackDocumentOpened(file.toURI().toString())
    }

    fun notifyDocumentSaved(project: Project, file: File, content: String? = null) {
        val session = peekSession(project, file) ?: return
        session.notifyDocumentSaved(file.toURI().toString(), content)
    }

    fun notifyDocumentClosed(project: Project, file: File) {
        val session = peekSession(project, file) ?: return
        session.notifyDocumentClosed(file.toURI().toString())
    }

    fun notifyFileRenamed(project: Project, oldFile: File, newFile: File) {
        clearCachedDiagnosticsFor(oldFile)
        val params = org.eclipse.lsp4j.RenameFilesParams(
            listOf(
                org.eclipse.lsp4j.FileRename(
                    oldFile.toURI().toString(),
                    newFile.toURI().toString()
                )
            )
        )
        activeSessionsForProject(project).forEach { session ->
            if (session.isAlive) {
                runCatching { session.serverClient.didRenameFiles(params) }
            }
        }
    }

    fun notifyFileDeleted(project: Project, file: File) {
        clearCachedDiagnosticsFor(file)
        val params = org.eclipse.lsp4j.DeleteFilesParams(
            listOf(org.eclipse.lsp4j.FileDelete(file.toURI().toString()))
        )
        activeSessionsForProject(project).forEach { session ->
            if (session.isAlive) {
                runCatching { session.serverClient.didDeleteFiles(params) }
            }
        }
    }

    fun closeSession(project: Project, file: File) {
        val request = LspServerRequest(project, file)
        val provider = CosmicPluginHost
            .enabledExtensions(EditorExtensionPoints.LSP_SERVER_PROVIDER)
            .firstOrNull { runCatching { it.supports(request) }.getOrDefault(false) }
            ?: return

        val definition = runCatching { provider.createDefinition(request) }.getOrNull()
            ?: return

        val sessionKey = "${project.root.absolutePath}:${definition.id}"
        initializationJobs.remove(sessionKey)?.cancel()
        sessions.remove(sessionKey)?.shutdown()
    }

    fun closeSessionsForProject(project: Project) {
        val prefix = "${project.root.absolutePath}:"
        val rootPath = runCatching { project.root.canonicalPath }.getOrElse { project.root.absolutePath }.trimEnd('/')
        initializationJobs.keys.filter { it.startsWith(prefix) }.forEach { key ->
            initializationJobs.remove(key)?.cancel()
        }
        sessions.keys.filter { it.startsWith(prefix) }.forEach { key ->
            val session = sessions.remove(key)
            session?.shutdown()
        }
        _allDiagnostics.update { current ->
            current.filterKeys { !it.startsWith(rootPath) }
        }
    }

    fun closeAllSessions() {
        initializationJobs.values.forEach { it.cancel() }
        initializationJobs.clear()
        val currentSessions = ArrayList(sessions.values)
        sessions.clear()
        currentSessions.forEach { session ->
            session.shutdown()
        }
    }
}
