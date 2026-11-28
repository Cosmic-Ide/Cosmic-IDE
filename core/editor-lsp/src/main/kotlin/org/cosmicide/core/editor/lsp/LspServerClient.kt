package org.cosmicide.core.editor.lsp

import org.eclipse.lsp4j.CallHierarchyIncomingCall
import org.eclipse.lsp4j.CallHierarchyIncomingCallsParams
import org.eclipse.lsp4j.CallHierarchyItem
import org.eclipse.lsp4j.CallHierarchyOutgoingCall
import org.eclipse.lsp4j.CallHierarchyOutgoingCallsParams
import org.eclipse.lsp4j.CallHierarchyPrepareParams
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.CodeLens
import org.eclipse.lsp4j.CodeLensParams
import org.eclipse.lsp4j.ColorInformation
import org.eclipse.lsp4j.ColorPresentation
import org.eclipse.lsp4j.ColorPresentationParams
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.CreateFilesParams
import org.eclipse.lsp4j.DeclarationParams
import org.eclipse.lsp4j.DefinitionParams
import org.eclipse.lsp4j.DeleteFilesParams
import org.eclipse.lsp4j.DidChangeConfigurationParams
import org.eclipse.lsp4j.DidChangeTextDocumentParams
import org.eclipse.lsp4j.DidChangeWatchedFilesParams
import org.eclipse.lsp4j.DidChangeWorkspaceFoldersParams
import org.eclipse.lsp4j.DidCloseTextDocumentParams
import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.DidSaveTextDocumentParams
import org.eclipse.lsp4j.DocumentColorParams
import org.eclipse.lsp4j.DocumentFormattingParams
import org.eclipse.lsp4j.DocumentHighlight
import org.eclipse.lsp4j.DocumentHighlightParams
import org.eclipse.lsp4j.DocumentLink
import org.eclipse.lsp4j.DocumentLinkParams
import org.eclipse.lsp4j.DocumentOnTypeFormattingParams
import org.eclipse.lsp4j.DocumentRangeFormattingParams
import org.eclipse.lsp4j.DocumentRangesFormattingParams
import org.eclipse.lsp4j.DocumentSymbol
import org.eclipse.lsp4j.DocumentSymbolParams
import org.eclipse.lsp4j.ExecuteCommandParams
import org.eclipse.lsp4j.FoldingRange
import org.eclipse.lsp4j.FoldingRangeRequestParams
import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.ImplementationParams
import org.eclipse.lsp4j.InlayHint
import org.eclipse.lsp4j.InlayHintParams
import org.eclipse.lsp4j.InlineCompletionItem
import org.eclipse.lsp4j.InlineCompletionList
import org.eclipse.lsp4j.InlineCompletionParams
import org.eclipse.lsp4j.InlineValue
import org.eclipse.lsp4j.InlineValueParams
import org.eclipse.lsp4j.LinkedEditingRangeParams
import org.eclipse.lsp4j.LinkedEditingRanges
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.LocationLink
import org.eclipse.lsp4j.Moniker
import org.eclipse.lsp4j.MonikerParams
import org.eclipse.lsp4j.PrepareRenameDefaultBehavior
import org.eclipse.lsp4j.PrepareRenameParams
import org.eclipse.lsp4j.PrepareRenameResult
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.ReferenceParams
import org.eclipse.lsp4j.RenameFilesParams
import org.eclipse.lsp4j.RenameParams
import org.eclipse.lsp4j.SelectionRange
import org.eclipse.lsp4j.SelectionRangeParams
import org.eclipse.lsp4j.SemanticTokens
import org.eclipse.lsp4j.SemanticTokensParams
import org.eclipse.lsp4j.ServerCapabilities
import org.eclipse.lsp4j.SignatureHelp
import org.eclipse.lsp4j.SignatureHelpParams
import org.eclipse.lsp4j.SymbolInformation
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.TypeDefinitionParams
import org.eclipse.lsp4j.TypeHierarchyItem
import org.eclipse.lsp4j.TypeHierarchyPrepareParams
import org.eclipse.lsp4j.TypeHierarchySubtypesParams
import org.eclipse.lsp4j.TypeHierarchySupertypesParams
import org.eclipse.lsp4j.WillSaveTextDocumentParams
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.WorkspaceSymbol
import org.eclipse.lsp4j.WorkspaceSymbolParams
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.jsonrpc.messages.Either3
import org.eclipse.lsp4j.services.LanguageServer

/**
 * Common abstraction for LSP communications, allowing [LspEditorCoordinator] to work
 * seamlessly with standard LSP4J [LanguageServer] or custom proxies.
 */
interface LspServerClient {
    val serverCapabilities: ServerCapabilities? get() = null

    // Document synchronization
    fun didOpen(params: DidOpenTextDocumentParams) {}
    fun didChange(params: DidChangeTextDocumentParams) {}
    fun didClose(params: DidCloseTextDocumentParams) {}
    fun didSave(params: DidSaveTextDocumentParams) {}
    fun willSave(params: WillSaveTextDocumentParams) {}
    suspend fun willSaveWaitUntil(params: WillSaveTextDocumentParams): List<TextEdit>? = null

    // Language features
    suspend fun completion(params: org.eclipse.lsp4j.CompletionParams): Either<List<org.eclipse.lsp4j.CompletionItem>, org.eclipse.lsp4j.CompletionList>? = null
    suspend fun resolveCompletionItem(item: org.eclipse.lsp4j.CompletionItem): org.eclipse.lsp4j.CompletionItem? = null
    suspend fun inlineCompletion(params: InlineCompletionParams): Either<List<InlineCompletionItem>, InlineCompletionList>? = null
    suspend fun hover(params: HoverParams): Hover? = null
    suspend fun signatureHelp(params: SignatureHelpParams): SignatureHelp? = null
    suspend fun declaration(params: DeclarationParams): Either<List<Location>, List<LocationLink>>? = null
    suspend fun definition(params: DefinitionParams): Either<List<Location>, List<LocationLink>>? = null
    suspend fun typeDefinition(params: TypeDefinitionParams): Either<List<Location>, List<LocationLink>>? = null
    suspend fun implementation(params: ImplementationParams): Either<List<Location>, List<LocationLink>>? = null
    suspend fun references(params: ReferenceParams): List<Location>? = null
    suspend fun documentHighlight(params: DocumentHighlightParams): List<DocumentHighlight>? = null
    suspend fun documentSymbol(params: DocumentSymbolParams): List<Either<SymbolInformation, DocumentSymbol>>? = null
    suspend fun codeAction(params: CodeActionParams): List<Either<Command, CodeAction>>? = null
    suspend fun resolveCodeAction(action: CodeAction): CodeAction? = null
    suspend fun codeLens(params: CodeLensParams): List<CodeLens>? = null
    suspend fun resolveCodeLens(codeLens: CodeLens): CodeLens? = null
    suspend fun documentLink(params: DocumentLinkParams): List<DocumentLink>? = null
    suspend fun resolveDocumentLink(link: DocumentLink): DocumentLink? = null
    suspend fun documentColor(params: DocumentColorParams): List<ColorInformation>? = null
    suspend fun colorPresentation(params: ColorPresentationParams): List<ColorPresentation>? = null
    suspend fun formatting(params: DocumentFormattingParams): List<TextEdit>? = null
    suspend fun rangeFormatting(params: DocumentRangeFormattingParams): List<TextEdit>? = null
    suspend fun rangesFormatting(params: DocumentRangesFormattingParams): List<TextEdit>? = null
    suspend fun onTypeFormatting(params: DocumentOnTypeFormattingParams): List<TextEdit>? = null
    suspend fun prepareRename(params: PrepareRenameParams): Either3<Range, PrepareRenameResult, PrepareRenameDefaultBehavior>? = null
    suspend fun rename(params: RenameParams): WorkspaceEdit? = null
    suspend fun foldingRange(params: FoldingRangeRequestParams): List<FoldingRange>? = null
    suspend fun selectionRange(params: SelectionRangeParams): List<SelectionRange>? = null
    suspend fun prepareCallHierarchy(params: CallHierarchyPrepareParams): List<CallHierarchyItem>? = null
    suspend fun callHierarchyIncomingCalls(params: CallHierarchyIncomingCallsParams): List<CallHierarchyIncomingCall>? = null
    suspend fun callHierarchyOutgoingCalls(params: CallHierarchyOutgoingCallsParams): List<CallHierarchyOutgoingCall>? = null
    suspend fun prepareTypeHierarchy(params: TypeHierarchyPrepareParams): List<TypeHierarchyItem>? = null
    suspend fun typeHierarchySupertypes(params: TypeHierarchySupertypesParams): List<TypeHierarchyItem>? = null
    suspend fun typeHierarchySubtypes(params: TypeHierarchySubtypesParams): List<TypeHierarchyItem>? = null
    suspend fun semanticTokensFull(params: SemanticTokensParams): SemanticTokens? = null
    suspend fun inlayHint(params: InlayHintParams): List<InlayHint>? = null
    suspend fun resolveInlayHint(hint: InlayHint): InlayHint? = null
    suspend fun inlineValue(params: InlineValueParams): List<InlineValue>? = null
    suspend fun moniker(params: MonikerParams): List<Moniker>? = null
    suspend fun linkedEditingRange(params: LinkedEditingRangeParams): LinkedEditingRanges? = null

    // Workspace features
    suspend fun executeCommand(params: ExecuteCommandParams): Any? = null
    suspend fun workspaceSymbol(params: WorkspaceSymbolParams): Either<List<SymbolInformation>, List<WorkspaceSymbol>>? = null
    suspend fun resolveWorkspaceSymbol(symbol: WorkspaceSymbol): WorkspaceSymbol? = null
    fun didChangeConfiguration(params: DidChangeConfigurationParams) {}
    fun didChangeWatchedFiles(params: DidChangeWatchedFilesParams) {}
    fun didChangeWorkspaceFolders(params: DidChangeWorkspaceFoldersParams) {}
    suspend fun willCreateFiles(params: CreateFilesParams): WorkspaceEdit? = null
    fun didCreateFiles(params: CreateFilesParams) {}
    suspend fun willRenameFiles(params: RenameFilesParams): WorkspaceEdit? = null
    fun didRenameFiles(params: RenameFilesParams) {}
    suspend fun willDeleteFiles(params: DeleteFilesParams): WorkspaceEdit? = null
    fun didDeleteFiles(params: DeleteFilesParams) {}

    // Server lifecycle
    suspend fun shutdown(): Any? = null
    fun exit() {}
}

/**
 * Standard implementation wrapping an LSP4J [LanguageServer].
 */
@Suppress("UNCHECKED_CAST")
class StandardLanguageServerClient(
    val server: LanguageServer,
    override val serverCapabilities: ServerCapabilities? = null
) : LspServerClient {

    override fun didOpen(params: DidOpenTextDocumentParams) {
        server.textDocumentService.didOpen(params)
    }

    override fun didChange(params: DidChangeTextDocumentParams) {
        server.textDocumentService.didChange(params)
    }

    override fun didClose(params: DidCloseTextDocumentParams) {
        server.textDocumentService.didClose(params)
    }

    override fun didSave(params: DidSaveTextDocumentParams) {
        server.textDocumentService.didSave(params)
    }

    override fun willSave(params: WillSaveTextDocumentParams) {
        server.textDocumentService.willSave(params)
    }

    override suspend fun willSaveWaitUntil(params: WillSaveTextDocumentParams): List<TextEdit>? {
        return runCatching { server.textDocumentService.willSaveWaitUntil(params)?.get() }.getOrNull()
    }

    override suspend fun completion(params: org.eclipse.lsp4j.CompletionParams): Either<List<org.eclipse.lsp4j.CompletionItem>, org.eclipse.lsp4j.CompletionList>? {
        return runCatching { server.textDocumentService.completion(params)?.get() }.getOrNull()
    }

    override suspend fun resolveCompletionItem(item: org.eclipse.lsp4j.CompletionItem): org.eclipse.lsp4j.CompletionItem? {
        return runCatching { server.textDocumentService.resolveCompletionItem(item)?.get() }.getOrNull()
    }

    override suspend fun inlineCompletion(params: InlineCompletionParams): Either<List<InlineCompletionItem>, InlineCompletionList>? {
        return runCatching { server.textDocumentService.inlineCompletion(params)?.get() }.getOrNull()
    }

    override suspend fun hover(params: HoverParams): Hover? {
        return runCatching { server.textDocumentService.hover(params)?.get() }.getOrNull()
    }

    override suspend fun signatureHelp(params: SignatureHelpParams): SignatureHelp? {
        return runCatching { server.textDocumentService.signatureHelp(params)?.get() }.getOrNull()
    }

    override suspend fun declaration(params: DeclarationParams): Either<List<Location>, List<LocationLink>>? {
        return runCatching { server.textDocumentService.declaration(params)?.get() as? Either<List<Location>, List<LocationLink>> }.getOrNull()
    }

    override suspend fun definition(params: DefinitionParams): Either<List<Location>, List<LocationLink>>? {
        return runCatching { server.textDocumentService.definition(params)?.get() as? Either<List<Location>, List<LocationLink>> }.getOrNull()
    }

    override suspend fun typeDefinition(params: TypeDefinitionParams): Either<List<Location>, List<LocationLink>>? {
        return runCatching { server.textDocumentService.typeDefinition(params)?.get() as? Either<List<Location>, List<LocationLink>> }.getOrNull()
    }

    override suspend fun implementation(params: ImplementationParams): Either<List<Location>, List<LocationLink>>? {
        return runCatching { server.textDocumentService.implementation(params)?.get() as? Either<List<Location>, List<LocationLink>> }.getOrNull()
    }

    override suspend fun references(params: ReferenceParams): List<Location>? {
        return runCatching { server.textDocumentService.references(params)?.get() as? List<Location> }.getOrNull()
    }

    override suspend fun documentHighlight(params: DocumentHighlightParams): List<DocumentHighlight>? {
        return runCatching { server.textDocumentService.documentHighlight(params)?.get() as? List<DocumentHighlight> }.getOrNull()
    }

    override suspend fun documentSymbol(params: DocumentSymbolParams): List<Either<SymbolInformation, DocumentSymbol>>? {
        return runCatching { server.textDocumentService.documentSymbol(params)?.get() }.getOrNull()
    }

    override suspend fun codeAction(params: CodeActionParams): List<Either<Command, CodeAction>>? {
        return runCatching { server.textDocumentService.codeAction(params)?.get() }.getOrNull()
    }

    override suspend fun resolveCodeAction(action: CodeAction): CodeAction? {
        return runCatching { server.textDocumentService.resolveCodeAction(action)?.get() }.getOrNull()
    }

    override suspend fun codeLens(params: CodeLensParams): List<CodeLens>? {
        return runCatching { server.textDocumentService.codeLens(params)?.get() as? List<CodeLens> }.getOrNull()
    }

    override suspend fun resolveCodeLens(codeLens: CodeLens): CodeLens? {
        return runCatching { server.textDocumentService.resolveCodeLens(codeLens)?.get() }.getOrNull()
    }

    override suspend fun documentLink(params: DocumentLinkParams): List<DocumentLink>? {
        return runCatching { server.textDocumentService.documentLink(params)?.get() }.getOrNull()
    }

    override suspend fun resolveDocumentLink(link: DocumentLink): DocumentLink? {
        return runCatching { server.textDocumentService.documentLinkResolve(link)?.get() }.getOrNull()
    }

    override suspend fun documentColor(params: DocumentColorParams): List<ColorInformation>? {
        return runCatching { server.textDocumentService.documentColor(params)?.get() }.getOrNull()
    }

    override suspend fun colorPresentation(params: ColorPresentationParams): List<ColorPresentation>? {
        return runCatching { server.textDocumentService.colorPresentation(params)?.get() }.getOrNull()
    }

    override suspend fun formatting(params: DocumentFormattingParams): List<TextEdit>? {
        return runCatching { server.textDocumentService.formatting(params)?.get() as? List<TextEdit> }.getOrNull()
    }

    override suspend fun rangeFormatting(params: DocumentRangeFormattingParams): List<TextEdit>? {
        return runCatching { server.textDocumentService.rangeFormatting(params)?.get() as? List<TextEdit> }.getOrNull()
    }

    override suspend fun rangesFormatting(params: DocumentRangesFormattingParams): List<TextEdit>? {
        return runCatching { server.textDocumentService.rangesFormatting(params)?.get() as? List<TextEdit> }.getOrNull()
    }

    override suspend fun onTypeFormatting(params: DocumentOnTypeFormattingParams): List<TextEdit>? {
        return runCatching { server.textDocumentService.onTypeFormatting(params)?.get() as? List<TextEdit> }.getOrNull()
    }

    override suspend fun prepareRename(params: PrepareRenameParams): Either3<Range, PrepareRenameResult, PrepareRenameDefaultBehavior>? {
        return runCatching { server.textDocumentService.prepareRename(params)?.get() }.getOrNull()
    }

    override suspend fun rename(params: RenameParams): WorkspaceEdit? {
        return runCatching { server.textDocumentService.rename(params)?.get() }.getOrNull()
    }

    override suspend fun foldingRange(params: FoldingRangeRequestParams): List<FoldingRange>? {
        return runCatching { server.textDocumentService.foldingRange(params)?.get() }.getOrNull()
    }

    override suspend fun selectionRange(params: SelectionRangeParams): List<SelectionRange>? {
        return runCatching { server.textDocumentService.selectionRange(params)?.get() }.getOrNull()
    }

    override suspend fun prepareCallHierarchy(params: CallHierarchyPrepareParams): List<CallHierarchyItem>? {
        return runCatching { server.textDocumentService.prepareCallHierarchy(params)?.get() }.getOrNull()
    }

    override suspend fun callHierarchyIncomingCalls(params: CallHierarchyIncomingCallsParams): List<CallHierarchyIncomingCall>? {
        return runCatching { server.textDocumentService.callHierarchyIncomingCalls(params)?.get() }.getOrNull()
    }

    override suspend fun callHierarchyOutgoingCalls(params: CallHierarchyOutgoingCallsParams): List<CallHierarchyOutgoingCall>? {
        return runCatching { server.textDocumentService.callHierarchyOutgoingCalls(params)?.get() }.getOrNull()
    }

    override suspend fun prepareTypeHierarchy(params: TypeHierarchyPrepareParams): List<TypeHierarchyItem>? {
        return runCatching { server.textDocumentService.prepareTypeHierarchy(params)?.get() }.getOrNull()
    }

    override suspend fun typeHierarchySupertypes(params: TypeHierarchySupertypesParams): List<TypeHierarchyItem>? {
        return runCatching { server.textDocumentService.typeHierarchySupertypes(params)?.get() }.getOrNull()
    }

    override suspend fun typeHierarchySubtypes(params: TypeHierarchySubtypesParams): List<TypeHierarchyItem>? {
        return runCatching { server.textDocumentService.typeHierarchySubtypes(params)?.get() }.getOrNull()
    }

    override suspend fun semanticTokensFull(params: SemanticTokensParams): SemanticTokens? {
        return runCatching { server.textDocumentService.semanticTokensFull(params)?.get() }.getOrNull()
    }

    override suspend fun inlayHint(params: InlayHintParams): List<InlayHint>? {
        return runCatching { server.textDocumentService.inlayHint(params)?.get() }.getOrNull()
    }

    override suspend fun resolveInlayHint(hint: InlayHint): InlayHint? {
        return runCatching { server.textDocumentService.resolveInlayHint(hint)?.get() }.getOrNull()
    }

    override suspend fun inlineValue(params: InlineValueParams): List<InlineValue>? {
        return runCatching { server.textDocumentService.inlineValue(params)?.get() }.getOrNull()
    }

    override suspend fun moniker(params: MonikerParams): List<Moniker>? {
        return runCatching { server.textDocumentService.moniker(params)?.get() }.getOrNull()
    }

    override suspend fun linkedEditingRange(params: LinkedEditingRangeParams): LinkedEditingRanges? {
        return runCatching { server.textDocumentService.linkedEditingRange(params)?.get() }.getOrNull()
    }

    override suspend fun executeCommand(params: ExecuteCommandParams): Any? {
        return runCatching { server.workspaceService.executeCommand(params)?.get() }.getOrNull()
    }

    override suspend fun workspaceSymbol(params: WorkspaceSymbolParams): Either<List<SymbolInformation>, List<WorkspaceSymbol>>? {
        return runCatching { server.workspaceService.symbol(params)?.get() as? Either<List<SymbolInformation>, List<WorkspaceSymbol>> }.getOrNull()
    }

    override suspend fun resolveWorkspaceSymbol(symbol: WorkspaceSymbol): WorkspaceSymbol? {
        return runCatching { server.workspaceService.resolveWorkspaceSymbol(symbol)?.get() }.getOrNull()
    }

    override fun didChangeConfiguration(params: DidChangeConfigurationParams) {
        server.workspaceService.didChangeConfiguration(params)
    }

    override fun didChangeWatchedFiles(params: DidChangeWatchedFilesParams) {
        server.workspaceService.didChangeWatchedFiles(params)
    }

    override fun didChangeWorkspaceFolders(params: DidChangeWorkspaceFoldersParams) {
        server.workspaceService.didChangeWorkspaceFolders(params)
    }

    override suspend fun willCreateFiles(params: CreateFilesParams): WorkspaceEdit? {
        return runCatching { server.workspaceService.willCreateFiles(params)?.get() }.getOrNull()
    }

    override fun didCreateFiles(params: CreateFilesParams) {
        server.workspaceService.didCreateFiles(params)
    }

    override suspend fun willRenameFiles(params: RenameFilesParams): WorkspaceEdit? {
        return runCatching { server.workspaceService.willRenameFiles(params)?.get() }.getOrNull()
    }

    override fun didRenameFiles(params: RenameFilesParams) {
        server.workspaceService.didRenameFiles(params)
    }

    override suspend fun willDeleteFiles(params: DeleteFilesParams): WorkspaceEdit? {
        return runCatching { server.workspaceService.willDeleteFiles(params)?.get() }.getOrNull()
    }

    override fun didDeleteFiles(params: DeleteFilesParams) {
        server.workspaceService.didDeleteFiles(params)
    }

    override suspend fun shutdown(): Any? {
        return runCatching { server.shutdown()?.get() }.getOrNull()
    }

    override fun exit() {
        runCatching { server.exit() }
    }
}
