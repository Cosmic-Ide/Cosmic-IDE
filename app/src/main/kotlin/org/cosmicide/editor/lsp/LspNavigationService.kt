package org.cosmicide.editor.lsp

import androidx.compose.runtime.Immutable
import io.github.rosemoe.sora.lsp.client.languageserver.requestmanager.DefaultRequestManager
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.lsp.requests.Timeout
import io.github.rosemoe.sora.lsp.requests.Timeouts
import io.github.rosemoe.sora.lsp.utils.createTextDocumentIdentifier
import io.github.rosemoe.sora.text.batchEdit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.cosmicide.common.Prefs
import org.cosmicide.util.FileUtil
import org.eclipse.lsp4j.CallHierarchyIncomingCall
import org.eclipse.lsp4j.CallHierarchyIncomingCallsParams
import org.eclipse.lsp4j.CallHierarchyItem
import org.eclipse.lsp4j.CallHierarchyOutgoingCall
import org.eclipse.lsp4j.CallHierarchyOutgoingCallsParams
import org.eclipse.lsp4j.CallHierarchyPrepareParams
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionContext
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.CodeActionTriggerKind
import org.eclipse.lsp4j.CodeLens
import org.eclipse.lsp4j.CodeLensParams
import org.eclipse.lsp4j.Color
import org.eclipse.lsp4j.ColorInformation
import org.eclipse.lsp4j.ColorPresentation
import org.eclipse.lsp4j.ColorPresentationParams
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.DeclarationParams
import org.eclipse.lsp4j.DocumentColorParams
import org.eclipse.lsp4j.DocumentFormattingParams
import org.eclipse.lsp4j.DocumentHighlight
import org.eclipse.lsp4j.DocumentHighlightParams
import org.eclipse.lsp4j.DocumentLink
import org.eclipse.lsp4j.DocumentLinkParams
import org.eclipse.lsp4j.DocumentOnTypeFormattingParams
import org.eclipse.lsp4j.DocumentRangeFormattingParams
import org.eclipse.lsp4j.DocumentSymbol
import org.eclipse.lsp4j.DocumentSymbolParams
import org.eclipse.lsp4j.ExecuteCommandParams
import org.eclipse.lsp4j.FoldingRange
import org.eclipse.lsp4j.FoldingRangeRequestParams
import org.eclipse.lsp4j.FormattingOptions
import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.ImplementationParams
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.LocationLink
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.PrepareRenameDefaultBehavior
import org.eclipse.lsp4j.PrepareRenameResult
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.SelectionRange
import org.eclipse.lsp4j.SelectionRangeParams
import org.eclipse.lsp4j.SemanticTokensParams
import org.eclipse.lsp4j.ServerCapabilities
import org.eclipse.lsp4j.SymbolInformation
import org.eclipse.lsp4j.SymbolKind
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.TypeDefinitionParams
import org.eclipse.lsp4j.TypeHierarchyItem
import org.eclipse.lsp4j.TypeHierarchyPrepareParams
import org.eclipse.lsp4j.TypeHierarchySubtypesParams
import org.eclipse.lsp4j.TypeHierarchySupertypesParams
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.WorkspaceSymbolParams
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.jsonrpc.messages.Either3
import java.io.File
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Immutable
data class LspWorkspaceSymbolItem(
    val name: String,
    val kind: SymbolKind,
    val containerName: String?,
    val target: LspNavTarget
)

@Immutable
data class LspDocumentSymbolItem(
    val name: String,
    val detail: String?,
    val kind: SymbolKind,
    val range: Range,
    val selectionRange: Range,
    val children: List<LspDocumentSymbolItem> = emptyList()
) {
    fun flatten(): List<LspDocumentSymbolItem> {
        val list = mutableListOf(this)
        children.forEach { list.addAll(it.flatten()) }
        return list
    }
}

data class DecodedSemanticToken(
    val line: Int,
    val startChar: Int,
    val length: Int,
    val tokenType: String,
    val tokenModifiers: List<String>
)

@Immutable
data class LspNavTarget(
    val uri: String,
    val range: Range,
    val file: File?,
    val previewText: String? = null
) {
    val fileName: String
        get() = file?.name ?: uri.substringAfterLast('/')

    val lineNumber: Int
        get() = range.start.line + 1

    val columnNumber: Int
        get() = range.start.character + 1

    /**
     * Identity of the destination, used to collapse the same location returned by several
     * navigation requests (definition, declaration, type definition, implementation, reference).
     */
    val locationKey: String
        get() = "${(file?.absolutePath ?: uri).replace('\\', '/')}#" +
                "${range.start.line}:${range.start.character}"
}

object LspNavigationService {

    fun uriToFile(uriString: String): File? {
        return runCatching {
            val uri = URI(uriString)
            if (uri.scheme?.equals("file", ignoreCase = true) == true) {
                redirectLspFilePath(File(uri.path))
            } else {
                null
            }
        }.getOrNull()
    }

    fun isPositionInRange(line: Int, column: Int, range: Range): Boolean {
        if (line < range.start.line || line > range.end.line) return false
        if (line == range.start.line && column < range.start.character) return false
        if (line == range.end.line && column > range.end.character) return false
        return true
    }

    fun resolvePreviewText(
        file: File?,
        line: Int,
        currentFile: File? = null,
        currentContent: String? = null
    ): String? {
        if (file == null) return null
        if (currentFile != null && currentContent != null && file.absolutePath == currentFile.absolutePath) {
            val lines = currentContent.lineSequence()
            return findBestPreviewLine(lines.drop(line))
        }
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            file.useLines { lines ->
                findBestPreviewLine(lines.drop(line))
            }
        }.getOrNull()
    }

    private fun findBestPreviewLine(lines: Sequence<String>): String? {
        val candidates = lines.take(5).map { it.trim() }.filter { it.isNotBlank() }.toList()
        if (candidates.isEmpty()) return null
        return candidates.firstOrNull { line ->
            !line.startsWith("@") && line != "{" && line != "}"
        } ?: candidates.first()
    }

    private fun Location.toNavTarget(
        currentFile: File? = null,
        currentContent: String? = null
    ): LspNavTarget {
        val f = uriToFile(uri)
        val preview = resolvePreviewText(f, range.start.line, currentFile, currentContent)
        return LspNavTarget(uri, range, f, preview)
    }

    private fun LocationLink.toNavTarget(
        currentFile: File? = null,
        currentContent: String? = null
    ): LspNavTarget {
        val targetRange = targetSelectionRange ?: targetRange
        val f = uriToFile(targetUri)
        val preview = resolvePreviewText(f, targetRange.start.line, currentFile, currentContent)
        return LspNavTarget(targetUri, targetRange, f, preview)
    }

    suspend fun queryDefinitions(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<LspNavTarget> = withContext(Dispatchers.IO) {
        val currentFile = lspEditor.uri.toFile()
        val currentContent = lspEditor.editorContent
        runCatching {
            val result = lspEditor.requestDefinition(Position(line, column))
                ?: return@runCatching emptyList()
            if (result.isLeft) {
                result.left.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
            } else {
                result.right.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryDeclarations(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<LspNavTarget> = withContext(Dispatchers.IO) {
        val currentFile = lspEditor.uri.toFile()
        val currentContent = lspEditor.editorContent
        val params = DeclarationParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(8.seconds) {
                val result = lspEditor.requestManager.declaration(params)?.await() ?: return@withTimeout emptyList()
                if (result.isLeft) {
                    result.left.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                } else {
                    result.right.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryImplementations(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<LspNavTarget> = withContext(Dispatchers.IO) {
        val currentFile = lspEditor.uri.toFile()
        val currentContent = lspEditor.editorContent
        val params = ImplementationParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(8.seconds) {
                val result = lspEditor.requestManager.implementation(params)?.await() ?: return@withTimeout emptyList()
                if (result.isLeft) {
                    result.left.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                } else {
                    result.right.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryTypeDefinitions(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<LspNavTarget> = withContext(Dispatchers.IO) {
        val currentFile = lspEditor.uri.toFile()
        val currentContent = lspEditor.editorContent
        val params = TypeDefinitionParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(8.seconds) {
                val result = lspEditor.requestManager.typeDefinition(params)?.await() ?: return@withTimeout emptyList()
                if (result.isLeft) {
                    result.left.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                } else {
                    result.right.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryReferences(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<LspNavTarget> = withContext(Dispatchers.IO) {
        val currentFile = lspEditor.uri.toFile()
        val currentContent = lspEditor.editorContent
        runCatching {
            val result =
                lspEditor.requestReferences(Position(line, column), includeDeclaration = true)
                    .orEmpty()
            result.filterNotNull().map { it.toNavTarget(currentFile, currentContent) }
        }.getOrDefault(emptyList())
    }

    suspend fun queryRename(
        lspEditor: LspEditor,
        line: Int,
        column: Int,
        newName: String
    ): WorkspaceEdit? = withContext(Dispatchers.IO) {
        runCatching {
            lspEditor.requestRename(newName, Position(line, column))
        }.getOrNull()
    }

    suspend fun queryPrepareRename(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): Either3<Range, PrepareRenameResult, PrepareRenameDefaultBehavior>? =
        withContext(Dispatchers.IO) {
            runCatching {
                lspEditor.requestPrepareRename(Position(line, column))
        }.getOrNull()
    }

    fun sendNotification(
        lspEditor: LspEditor,
        method: String,
        params: Any? = null
    ) {
        lspEditor.notify(method, params)
    }

    suspend fun sendRequest(
        lspEditor: LspEditor,
        method: String,
        params: Any? = null
    ): Any? = withContext(Dispatchers.IO) {
        runCatching {
            lspEditor.request(method, params).await()
        }.getOrNull()
    }

    suspend fun cancelProgress(
        lspEditor: LspEditor,
        token: Either<String, Int>
    ) {
        lspEditor.cancelProgress(token)
    }

    suspend fun setTrace(
        lspEditor: LspEditor,
        value: String
    ) {
        lspEditor.setTrace(value)
    }

    suspend fun queryCodeActions(
        lspEditor: LspEditor,
        range: Range
    ): List<Either<Command, CodeAction>> = withContext(Dispatchers.IO) {
        val params = CodeActionParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            range,
            CodeActionContext(emptyList()).apply {
                triggerKind = CodeActionTriggerKind.Invoked
            }
        )
        runCatching {
            withTimeout(Timeout[Timeouts.CODEACTION].toLong().milliseconds.coerceAtLeast(8.seconds)) {
                lspEditor.requestManager.codeAction(params)?.await().orEmpty()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryHover(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): String? = withContext(Dispatchers.IO) {
        val params = HoverParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(Timeout[Timeouts.HOVER].toLong().milliseconds.coerceAtLeast(8.seconds)) {
                val hover: Hover = lspEditor.requestManager.hover(params)?.await() ?: return@withTimeout null
                LspHoverFormatter.format(hover)
            }
        }.getOrNull()?.takeIf(String::isNotBlank)
    }

    fun getActiveManagers(lspEditor: LspEditor): List<DefaultRequestManager> {
        return lspEditor.requestManager.activeManagers.filterIsInstance<DefaultRequestManager>()
    }

    suspend fun queryWorkspaceSymbols(
        lspEditor: LspEditor,
        query: String
    ): List<LspWorkspaceSymbolItem> = withContext(Dispatchers.IO) {
        val managers = getActiveManagers(lspEditor)
        val params = WorkspaceSymbolParams(query)
        val results = mutableListOf<LspWorkspaceSymbolItem>()
        for (mgr in managers) {
            if (!mgr.capabilities.supportsWorkspaceSymbol()) continue
            runCatching {
                withTimeout(8.seconds) {
                    val future = mgr.server.workspaceService.symbol(params)
                    val response = future?.await() ?: return@withTimeout
                    if (response.isLeft) {
                        response.left?.forEach { sym ->
                            val target = sym.location.toNavTarget()
                            results.add(
                                LspWorkspaceSymbolItem(
                                    name = sym.name,
                                    kind = sym.kind,
                                    containerName = sym.containerName,
                                    target = target
                                )
                            )
                        }
                    } else {
                        response.right?.forEach { sym ->
                            val loc = sym.location
                            val target = if (loc.isLeft) {
                                loc.left.toNavTarget()
                            } else {
                                val wsLoc = loc.right
                                val f = uriToFile(wsLoc.uri)
                                LspNavTarget(wsLoc.uri, Range(Position(0, 0), Position(0, 0)), f, null)
                            }
                            results.add(
                                LspWorkspaceSymbolItem(
                                    name = sym.name,
                                    kind = sym.kind,
                                    containerName = sym.containerName,
                                    target = target
                                )
                            )
                        }
                    }
                }
            }
        }
        results
    }

    suspend fun queryDocumentSymbols(
        lspEditor: LspEditor
    ): List<LspDocumentSymbolItem> = withContext(Dispatchers.IO) {
        val params = DocumentSymbolParams(lspEditor.uri.createTextDocumentIdentifier())
        runCatching {
            withTimeout(8.seconds) {
                val response = lspEditor.requestManager.documentSymbol(params)?.await().orEmpty()
                parseDocumentSymbols(response)
            }
        }.getOrDefault(emptyList())
    }

    private fun parseDocumentSymbols(
        raw: List<Either<SymbolInformation, DocumentSymbol>>
    ): List<LspDocumentSymbolItem> {
        return raw.mapNotNull { either ->
            if (either.isLeft) {
                val info = either.left ?: return@mapNotNull null
                LspDocumentSymbolItem(
                    name = info.name,
                    detail = info.containerName,
                    kind = info.kind,
                    range = info.location.range,
                    selectionRange = info.location.range,
                    children = emptyList()
                )
            } else {
                val docSym = either.right ?: return@mapNotNull null
                toDocumentSymbolItem(docSym)
            }
        }
    }

    private fun toDocumentSymbolItem(docSym: DocumentSymbol): LspDocumentSymbolItem {
        return LspDocumentSymbolItem(
            name = docSym.name,
            detail = docSym.detail,
            kind = docSym.kind,
            range = docSym.range,
            selectionRange = docSym.selectionRange ?: docSym.range,
            children = docSym.children.orEmpty().map { toDocumentSymbolItem(it) }
        )
    }

    suspend fun prepareCallHierarchy(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<CallHierarchyItem> = withContext(Dispatchers.IO) {
        val managers = getActiveManagers(lspEditor)
        val params = CallHierarchyPrepareParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        val items = mutableListOf<CallHierarchyItem>()
        for (mgr in managers) {
            if (!mgr.capabilities.supportsCallHierarchy()) continue
            runCatching {
                withTimeout(8.seconds) {
                    val result = mgr.server.textDocumentService.prepareCallHierarchy(params)?.await().orEmpty()
                    items.addAll(result.filterNotNull())
                }
            }
        }
        items
    }

    suspend fun queryIncomingCalls(
        lspEditor: LspEditor,
        item: CallHierarchyItem
    ): List<CallHierarchyIncomingCall> = withContext(Dispatchers.IO) {
        val managers = getActiveManagers(lspEditor)
        val params = CallHierarchyIncomingCallsParams(item)
        val calls = mutableListOf<CallHierarchyIncomingCall>()
        for (mgr in managers) {
            if (!mgr.capabilities.supportsCallHierarchy()) continue
            runCatching {
                withTimeout(8.seconds) {
                    val result = mgr.server.textDocumentService.callHierarchyIncomingCalls(params)?.await().orEmpty()
                    calls.addAll(result.filterNotNull())
                }
            }
        }
        calls
    }

    suspend fun queryOutgoingCalls(
        lspEditor: LspEditor,
        item: CallHierarchyItem
    ): List<CallHierarchyOutgoingCall> = withContext(Dispatchers.IO) {
        val managers = getActiveManagers(lspEditor)
        val params = CallHierarchyOutgoingCallsParams(item)
        val calls = mutableListOf<CallHierarchyOutgoingCall>()
        for (mgr in managers) {
            if (!mgr.capabilities.supportsCallHierarchy()) continue
            runCatching {
                withTimeout(8.seconds) {
                    val result = mgr.server.textDocumentService.callHierarchyOutgoingCalls(params)?.await().orEmpty()
                    calls.addAll(result.filterNotNull())
                }
            }
        }
        calls
    }

    val SEMANTIC_TOKEN_TYPES = listOf(
        "type", "class", "enum", "interface", "struct", "typeParameter",
        "parameter", "variable", "property", "enumMember", "event",
        "function", "method", "macro", "keyword", "modifier", "comment",
        "string", "number", "regexp", "operator"
    )

    val SEMANTIC_TOKEN_MODIFIERS = listOf(
        "declaration", "definition", "readonly", "static", "deprecated",
        "abstract", "async", "modification", "documentation", "defaultLibrary"
    )

    suspend fun querySemanticTokens(
        lspEditor: LspEditor
    ): List<DecodedSemanticToken> = withContext(Dispatchers.IO) {
        val managers = getActiveManagers(lspEditor)
        val params = SemanticTokensParams(lspEditor.uri.createTextDocumentIdentifier())
        val decoded = mutableListOf<DecodedSemanticToken>()
        for (mgr in managers) {
            if (!mgr.capabilities.supportsSemanticTokens()) continue
            runCatching {
                withTimeout(8.seconds) {
                    val tokens = mgr.server.textDocumentService.semanticTokensFull(params)?.await() ?: return@withTimeout
                    val data = tokens.data ?: return@withTimeout
                    decoded.addAll(decodeSemanticTokens(data, SEMANTIC_TOKEN_TYPES, SEMANTIC_TOKEN_MODIFIERS))
                }
            }
        }
        decoded
    }

    fun decodeSemanticTokens(
        data: List<Int>,
        tokenTypes: List<String>,
        tokenModifiers: List<String>
    ): List<DecodedSemanticToken> {
        val result = mutableListOf<DecodedSemanticToken>()
        var currentLine = 0
        var currentStartChar = 0
        var i = 0
        while (i + 4 < data.size) {
            val deltaLine = data[i]
            val deltaStartChar = data[i + 1]
            val length = data[i + 2]
            val tokenTypeIdx = data[i + 3]
            val tokenModifiersBitmask = data[i + 4]

            currentLine += deltaLine
            if (deltaLine > 0) {
                currentStartChar = deltaStartChar
            } else {
                currentStartChar += deltaStartChar
            }

            val type = tokenTypes.getOrNull(tokenTypeIdx) ?: "unknown"
            val mods = mutableListOf<String>()
            for (bit in tokenModifiers.indices) {
                if ((tokenModifiersBitmask and (1 shl bit)) != 0) {
                    mods.add(tokenModifiers[bit])
                }
            }

            result.add(DecodedSemanticToken(currentLine, currentStartChar, length, type, mods))
            i += 5
        }
        return result
    }

    suspend fun queryDocumentFormatting(
        lspEditor: LspEditor,
        options: FormattingOptions = FormattingOptions(Prefs.tabSize, Prefs.useSpaces)
    ): List<TextEdit> = withContext(Dispatchers.IO) {
        val params = DocumentFormattingParams().apply {
            textDocument = lspEditor.uri.createTextDocumentIdentifier()
            this.options = options
        }
        runCatching {
            withTimeout(Timeout[Timeouts.FORMATTING].toLong().milliseconds.coerceAtLeast(10.seconds)) {
                val managers = getActiveManagers(lspEditor)
                for (mgr in managers) {
                    if (mgr.capabilities.supportsFormatting()) {
                        val future = mgr.server?.textDocumentService?.formatting(params)
                            ?: mgr.formatting(params)
                        val edits = future?.await()
                        if (!edits.isNullOrEmpty()) {
                            return@withTimeout edits
                        }
                    }
                }
                lspEditor.requestManager.formatting(params)?.await().orEmpty()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryRangeFormatting(
        lspEditor: LspEditor,
        range: Range,
        options: FormattingOptions = FormattingOptions(Prefs.tabSize, Prefs.useSpaces)
    ): List<TextEdit> = withContext(Dispatchers.IO) {
        val params = DocumentRangeFormattingParams().apply {
            textDocument = lspEditor.uri.createTextDocumentIdentifier()
            this.range = range
            this.options = options
        }
        runCatching {
            withTimeout(Timeout[Timeouts.FORMATTING].toLong().milliseconds.coerceAtLeast(10.seconds)) {
                val managers = getActiveManagers(lspEditor)
                for (mgr in managers) {
                    if (mgr.capabilities.supportsRangeFormatting()) {
                        val future = mgr.server?.textDocumentService?.rangeFormatting(params)
                            ?: mgr.rangeFormatting(params)
                        val edits = future?.await()
                        if (!edits.isNullOrEmpty()) {
                            return@withTimeout edits
                        }
                    }
                }
                lspEditor.requestManager.rangeFormatting(params)?.await().orEmpty()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryDocumentHighlights(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<DocumentHighlight> = withContext(Dispatchers.IO) {
        val params = DocumentHighlightParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(Timeout[Timeouts.DOC_HIGHLIGHT].toLong().milliseconds.coerceAtLeast(4.seconds)) {
                val managers = getActiveManagers(lspEditor)
                for (mgr in managers) {
                    if (mgr.capabilities.supportsDocumentHighlight()) {
                        val future = mgr.server?.textDocumentService?.documentHighlight(params)
                            ?: mgr.documentHighlight(params)
                        val highlights = future?.await()
                        if (highlights != null) {
                            return@withTimeout highlights
                        }
                    }
                }
                lspEditor.requestManager.documentHighlight(params)?.await().orEmpty()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun querySelectionRanges(
        lspEditor: LspEditor,
        positions: List<Position>
    ): List<SelectionRange> = withContext(Dispatchers.IO) {
        val params = SelectionRangeParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            positions
        )
        runCatching {
            withTimeout(8.seconds) {
                val managers = getActiveManagers(lspEditor)
                for (mgr in managers) {
                    if (mgr.capabilities.supportsSelectionRange()) {
                        val future = mgr.server?.textDocumentService?.selectionRange(params)
                            ?: mgr.selectionRange(params)
                        val res = future?.await()
                        if (!res.isNullOrEmpty()) {
                            return@withTimeout res
                        }
                    }
                }
                emptyList()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryDocumentLinks(
        lspEditor: LspEditor
    ): List<DocumentLink> = withContext(Dispatchers.IO) {
        val params = DocumentLinkParams(
            lspEditor.uri.createTextDocumentIdentifier()
        )
        runCatching {
            withTimeout(8.seconds) {
                val managers = getActiveManagers(lspEditor)
                val results = mutableListOf<DocumentLink>()
                for (mgr in managers) {
                    if (mgr.capabilities.supportsDocumentLink()) {
                        val future = mgr.server?.textDocumentService?.documentLink(params)
                            ?: mgr.documentLink(params)
                        val res = future?.await()
                        if (!res.isNullOrEmpty()) {
                            results.addAll(res.filterNotNull())
                        }
                    }
                }
                results
            }
        }.getOrDefault(emptyList())
    }

    suspend fun resolveDocumentLink(
        lspEditor: LspEditor,
        link: DocumentLink
    ): DocumentLink = withContext(Dispatchers.IO) {
        if (link.target != null) return@withContext link
        val managers = getActiveManagers(lspEditor)
        for (mgr in managers) {
            if (mgr.capabilities.supportsDocumentLink() && mgr.capabilities.documentLinkProvider?.resolveProvider == true) {
                val resolved = runCatching {
                    withTimeout(5.seconds) {
                        mgr.server?.textDocumentService?.documentLinkResolve(link)?.await()
                    }
                }.getOrNull()
                if (resolved?.target != null) return@withContext resolved
            }
        }
        link
    }

    suspend fun queryDocumentColors(
        lspEditor: LspEditor
    ): List<ColorInformation> = withContext(Dispatchers.IO) {
        val params = DocumentColorParams(
            lspEditor.uri.createTextDocumentIdentifier()
        )
        runCatching {
            withTimeout(8.seconds) {
                val managers = getActiveManagers(lspEditor)
                val results = mutableListOf<ColorInformation>()
                for (mgr in managers) {
                    if (mgr.capabilities.supportsDocumentColor()) {
                        val future = mgr.server?.textDocumentService?.documentColor(params)
                            ?: mgr.documentColor(params)
                        val res = future?.await()
                        if (!res.isNullOrEmpty()) {
                            results.addAll(res.filterNotNull())
                        }
                    }
                }
                results
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryColorPresentations(
        lspEditor: LspEditor,
        color: Color,
        range: Range
    ): List<ColorPresentation> = withContext(Dispatchers.IO) {
        val params = ColorPresentationParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            color,
            range
        )
        runCatching {
            withTimeout(8.seconds) {
                val managers = getActiveManagers(lspEditor)
                val results = mutableListOf<ColorPresentation>()
                for (mgr in managers) {
                    if (mgr.capabilities.supportsDocumentColor()) {
                        val future = mgr.server?.textDocumentService?.colorPresentation(params)
                        val res = future?.await()
                        if (!res.isNullOrEmpty()) {
                            results.addAll(res.filterNotNull())
                        }
                    }
                }
                results
            }
        }.getOrDefault(emptyList())
    }

    suspend fun prepareTypeHierarchy(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<TypeHierarchyItem> = withContext(Dispatchers.IO) {
        val params = TypeHierarchyPrepareParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(8.seconds) {
                val managers = getActiveManagers(lspEditor)
                val items = mutableListOf<TypeHierarchyItem>()
                for (mgr in managers) {
                    if (mgr.capabilities.supportsTypeHierarchy()) {
                        val future = mgr.server?.textDocumentService?.prepareTypeHierarchy(params)
                        val res = future?.await()
                        if (!res.isNullOrEmpty()) {
                            items.addAll(res.filterNotNull())
                        }
                    }
                }
                items
            }
        }.getOrDefault(emptyList())
    }

    suspend fun querySupertypes(
        lspEditor: LspEditor,
        item: TypeHierarchyItem
    ): List<TypeHierarchyItem> = withContext(Dispatchers.IO) {
        val params = TypeHierarchySupertypesParams(item)
        runCatching {
            withTimeout(8.seconds) {
                val managers = getActiveManagers(lspEditor)
                val items = mutableListOf<TypeHierarchyItem>()
                for (mgr in managers) {
                    if (mgr.capabilities.supportsTypeHierarchy()) {
                        val future =
                            mgr.server?.textDocumentService?.typeHierarchySupertypes(params)
                        val res = future?.await()
                        if (!res.isNullOrEmpty()) {
                            items.addAll(res.filterNotNull())
                        }
                    }
                }
                items
            }
        }.getOrDefault(emptyList())
    }

    suspend fun querySubtypes(
        lspEditor: LspEditor,
        item: TypeHierarchyItem
    ): List<TypeHierarchyItem> = withContext(Dispatchers.IO) {
        val params = TypeHierarchySubtypesParams(item)
        runCatching {
            withTimeout(8.seconds) {
                val managers = getActiveManagers(lspEditor)
                val items = mutableListOf<TypeHierarchyItem>()
                for (mgr in managers) {
                    if (mgr.capabilities.supportsTypeHierarchy()) {
                        val future = mgr.server?.textDocumentService?.typeHierarchySubtypes(params)
                        val res = future?.await()
                        if (!res.isNullOrEmpty()) {
                            items.addAll(res.filterNotNull())
                        }
                    }
                }
                items
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryFoldingRanges(
        lspEditor: LspEditor
    ): List<FoldingRange> = withContext(Dispatchers.IO) {
        val params = FoldingRangeRequestParams(
            lspEditor.uri.createTextDocumentIdentifier()
        )
        runCatching {
            withTimeout(8.seconds) {
                val managers = getActiveManagers(lspEditor)
                val results = mutableListOf<FoldingRange>()
                for (mgr in managers) {
                    if (mgr.capabilities.supportsFoldingRange()) {
                        val future = mgr.server?.textDocumentService?.foldingRange(params)
                            ?: mgr.foldingRange(params)
                        val res = future?.await()
                        if (!res.isNullOrEmpty()) {
                            results.addAll(res.filterNotNull())
                        }
                    }
                }
                results
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryOnTypeFormatting(
        lspEditor: LspEditor,
        line: Int,
        column: Int,
        ch: String,
        tabSize: Int = 4,
        insertSpaces: Boolean = true
    ): List<TextEdit> = withContext(Dispatchers.IO) {
        val options = FormattingOptions(tabSize, insertSpaces)
        val params = DocumentOnTypeFormattingParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            options,
            Position(line, column),
            ch
        )
        runCatching {
            withTimeout(5.seconds) {
                val managers = getActiveManagers(lspEditor)
                val edits = mutableListOf<TextEdit>()
                for (mgr in managers) {
                    val onTypeCaps = mgr.capabilities?.documentOnTypeFormattingProvider
                    if (onTypeCaps != null) {
                        val triggers = buildSet {
                            add(onTypeCaps.firstTriggerCharacter)
                            onTypeCaps.moreTriggerCharacter?.let { addAll(it) }
                        }
                        if (ch in triggers) {
                            val future = mgr.server?.textDocumentService?.onTypeFormatting(params)
                                ?: mgr.onTypeFormatting(params)
                            val res = future?.await()
                            if (!res.isNullOrEmpty()) {
                                edits.addAll(res.filterNotNull())
                            }
                        }
                    }
                }
                edits
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryCodeLenses(
        lspEditor: LspEditor
    ): List<CodeLens> = withContext(Dispatchers.IO) {
        val params = CodeLensParams(
            lspEditor.uri.createTextDocumentIdentifier()
        )
        runCatching {
            withTimeout(8.seconds) {
                val managers = getActiveManagers(lspEditor)
                val results = mutableListOf<CodeLens>()
                for (mgr in managers) {
                    if (mgr.capabilities.supportsCodeLens()) {
                        val future = mgr.server?.textDocumentService?.codeLens(params)
                            ?: mgr.codeLens(params)
                        val res = future?.await()
                        if (!res.isNullOrEmpty()) {
                            results.addAll(res.filterNotNull())
                        }
                    }
                }
                results
            }
        }.getOrDefault(emptyList())
    }

    suspend fun resolveCodeLens(
        lspEditor: LspEditor,
        codeLens: CodeLens
    ): CodeLens = withContext(Dispatchers.IO) {
        if (codeLens.command != null) return@withContext codeLens
        runCatching {
            withTimeout(5.seconds) {
                val managers = getActiveManagers(lspEditor)
                for (mgr in managers) {
                    if (mgr.capabilities.supportsCodeLens()) {
                        val future = mgr.server?.textDocumentService?.resolveCodeLens(codeLens)
                            ?: mgr.resolveCodeLens(codeLens)
                        val res = future?.await()
                        if (res != null) {
                            return@withTimeout res
                        }
                    }
                }
                codeLens
            }
        }.getOrDefault(codeLens)
    }

    suspend fun executeCommand(
        lspEditor: LspEditor,
        command: String,
        arguments: List<Any>? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val params = ExecuteCommandParams(command, arguments ?: emptyList())
        runCatching {
            withTimeout(8.seconds) {
                val managers = getActiveManagers(lspEditor)
                for (mgr in managers) {
                    val future = mgr.server?.workspaceService?.executeCommand(params)
                        ?: mgr.executeCommand(params)
                    future?.await()
                }
                true
            }
        }.getOrDefault(false)
    }

    fun calculateIndices(
        content: io.github.rosemoe.sora.text.Content,
        range: Range
    ): Pair<Int, Int> {
        val startLine = range.start.line.coerceIn(0, (content.lineCount - 1).coerceAtLeast(0))
        val startCol = range.start.character.coerceIn(0, content.getColumnCount(startLine))
        val startIndex = content.getCharIndex(startLine, startCol)

        val endLine = range.end.line.coerceIn(0, (content.lineCount - 1).coerceAtLeast(0))
        val endCol = range.end.character.coerceIn(0, content.getColumnCount(endLine))
        val endIndex = content.getCharIndex(endLine, endCol)

        return if (startIndex <= endIndex) {
            startIndex to endIndex
        } else {
            endIndex to startIndex
        }
    }

    fun comparePositions(a: Position, b: Position): Int {
        val lineDiff = a.line.compareTo(b.line)
        return if (lineDiff != 0) lineDiff else a.character.compareTo(b.character)
    }

    fun applyTextEdits(content: io.github.rosemoe.sora.text.Content, edits: List<TextEdit>) {
        if (edits.isEmpty()) return
        val sorted = edits.withIndex().sortedWith { a, b ->
            val endCmp = comparePositions(b.value.range.end, a.value.range.end)
            if (endCmp != 0) endCmp
            else {
                val startCmp = comparePositions(b.value.range.start, a.value.range.start)
                if (startCmp != 0) startCmp else b.index.compareTo(a.index)
            }
        }
        content.batchEdit {
            sorted.forEach { indexedEdit ->
                val (startIdx, endIdx) = calculateIndices(content, indexedEdit.value.range)
                content.replace(startIdx, endIdx, indexedEdit.value.newText)
            }
        }
    }
}

fun ServerCapabilities?.supportsFormatting(): Boolean {
    val p = this?.documentFormattingProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsRangeFormatting(): Boolean {
    val p = this?.documentRangeFormattingProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsDocumentHighlight(): Boolean {
    val p = this?.documentHighlightProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsDefinition(): Boolean {
    val p = this?.definitionProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsDeclaration(): Boolean {
    val p = this?.declarationProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsImplementation(): Boolean {
    val p = this?.implementationProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsTypeDefinition(): Boolean {
    val p = this?.typeDefinitionProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsReferences(): Boolean {
    val p = this?.referencesProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsRename(): Boolean {
    val p = this?.renameProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsPrepareRename(): Boolean {
    val p = this?.renameProvider ?: return false
    return p.isRight && p.right?.prepareProvider == true
}

fun ServerCapabilities?.supportsCodeAction(): Boolean {
    val p = this?.codeActionProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsHover(): Boolean {
    val p = this?.hoverProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsWorkspaceSymbol(): Boolean {
    val p = this?.workspaceSymbolProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsDocumentSymbol(): Boolean {
    val p = this?.documentSymbolProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsCallHierarchy(): Boolean {
    val p = this?.callHierarchyProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsTypeHierarchy(): Boolean {
    val p = this?.typeHierarchyProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsSelectionRange(): Boolean {
    val p = this?.selectionRangeProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsDocumentLink(): Boolean {
    return this?.documentLinkProvider != null
}

fun ServerCapabilities?.supportsDocumentColor(): Boolean {
    val p = this?.colorProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsInlayHints(): Boolean {
    val p = this?.inlayHintProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsSemanticTokens(): Boolean {
    return this?.semanticTokensProvider != null
}

fun ServerCapabilities?.supportsFoldingRange(): Boolean {
    val p = this?.foldingRangeProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsCodeLens(): Boolean {
    return this?.codeLensProvider != null
}

fun ServerCapabilities?.supportsOnTypeFormatting(): Boolean {
    return this?.documentOnTypeFormattingProvider != null
}

fun ServerCapabilities?.hasAnySymbolAction(): Boolean {
    return supportsDefinition() || supportsDeclaration() || supportsImplementation() ||
            supportsTypeDefinition() || supportsReferences() || supportsRename() ||
            supportsCodeAction() || supportsHover() || supportsCallHierarchy() ||
            supportsTypeHierarchy() || supportsDocumentLink() || supportsDocumentColor() ||
            supportsCodeLens()
}

fun io.github.rosemoe.sora.text.Content.getIdentifierRangeAt(line: Int, column: Int): Range? {
    if (line < 0 || line >= lineCount) return null
    val lineText = getLineString(line)
    if (lineText.isEmpty()) return null
    val col = column.coerceIn(0, lineText.length)
    val checkIdx = if (col < lineText.length && (lineText[col].isJavaIdentifierPart() || lineText[col] == '$')) {
        col
    } else {
        return null
    }

    var start = checkIdx
    while (start > 0 && (lineText[start - 1].isJavaIdentifierPart() || lineText[start - 1] == '$')) {
        start--
    }
    var end = checkIdx
    while (end < lineText.length && (lineText[end].isJavaIdentifierPart() || lineText[end] == '$')) {
        end++
    }
    if (start >= end) return null
    return Range(Position(line, start), Position(line, end))
}

fun io.github.rosemoe.sora.text.Content.getIdentifierAt(line: Int, column: Int): String? {
    val range = getIdentifierRangeAt(line, column) ?: return null
    return getLineString(line).substring(range.start.character, range.end.character)
}

/**
 * Resolves a `file:///tmp/...` URI reported by a language server to the app-private directory that
 * the glibc path shim mounted as `/tmp` inside the server process.
 */
fun redirectLspFilePath(file: File): File {
    val path = file.absolutePath
    if (!path.startsWith("/tmp/")) return file
    val relative = path.removePrefix("/tmp/")

    val tmpRoots = buildList {
        System.getenv("TMPDIR")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
        System.getenv("TEMP")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
        System.getenv("TMP")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
        if (FileUtil.isInitialized) {
            add(FileUtil.dataDir.resolve("arch/tmp"))
            add(FileUtil.dataDir.resolve("glibc/tmp"))
        }
    }.distinctBy { it.absolutePath }

    // Exact mapping first. This is the common case while the server instance is still alive.
    tmpRoots.forEach { root ->
        val candidate = File(root, relative)
        if (candidate.exists()) return candidate
    }

    // Language servers stamp a per-instance directory under /tmp. After a restart that prefix is
    // gone, so fall back to matching the tail of the path inside the same tmp root.
    tmpRoots.forEach { root ->
        if (!root.isDirectory) return@forEach
        findAllBySuffix(root, relative)?.let { return it }
        val nameMatches = findAll(root, relative.substringAfterLast('/'))
        nameMatches.firstOrNull { it.absolutePath.replace('\\', '/').endsWith(relative) }
            ?.let { return it }
        nameMatches.firstOrNull()?.let { return it }
    }

    return file
}

private fun findAllBySuffix(dir: File, suffix: String): File? {
    if (!dir.isDirectory) return null
    val children = runCatching { dir.listFiles() }.getOrNull() ?: return null
    for (child in children) {
        if (child.isDirectory) {
            findAllBySuffix(child, suffix)?.let { return it }
        } else if (child.isFile && child.absolutePath.replace('\\', '/').endsWith(suffix)) {
            return child
        }
    }
    return null
}

private fun findAll(dir: File, name: String): List<File> {
    if (!dir.exists() || !dir.isDirectory) return emptyList()
    val result = mutableListOf<File>()
    val direct = File(dir, name)
    if (direct.exists()) result.add(direct)
    dir.listFiles()?.forEach { child ->
        if (child.isDirectory) {
            result.addAll(findAll(child, name))
        }
    }
    return result
}

