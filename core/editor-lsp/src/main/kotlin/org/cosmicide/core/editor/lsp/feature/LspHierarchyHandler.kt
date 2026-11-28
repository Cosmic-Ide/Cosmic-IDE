package org.cosmicide.core.editor.lsp.feature

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.lsp.LspServerClient
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.state.EditorState
import org.eclipse.lsp4j.CallHierarchyIncomingCall
import org.eclipse.lsp4j.CallHierarchyIncomingCallsParams
import org.eclipse.lsp4j.CallHierarchyItem
import org.eclipse.lsp4j.CallHierarchyOutgoingCall
import org.eclipse.lsp4j.CallHierarchyOutgoingCallsParams
import org.eclipse.lsp4j.CallHierarchyPrepareParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TypeHierarchyItem
import org.eclipse.lsp4j.TypeHierarchyPrepareParams
import org.eclipse.lsp4j.TypeHierarchySubtypesParams
import org.eclipse.lsp4j.TypeHierarchySupertypesParams
import java.net.URI

/**
 * Handles Call Hierarchy and Type Hierarchy operations.
 */
class LspHierarchyHandler(
    private val state: EditorState,
    private val uri: URI,
    var client: LspServerClient,
    private val ioDispatcher: CoroutineDispatcher
) {

    suspend fun prepareCallHierarchy(position: TextPosition = state.cursorPosition): List<CallHierarchyItem> =
        withContext(ioDispatcher) {
            runCatching {
                val params = CallHierarchyPrepareParams(
                    TextDocumentIdentifier(uri.toString()),
                    Position(position.line, position.column)
                )
                client.prepareCallHierarchy(params).orEmpty()
            }.getOrDefault(emptyList())
        }

    suspend fun getIncomingCalls(item: CallHierarchyItem): List<CallHierarchyIncomingCall> =
        withContext(ioDispatcher) {
            runCatching {
                client.callHierarchyIncomingCalls(CallHierarchyIncomingCallsParams(item)).orEmpty()
            }.getOrDefault(emptyList())
        }

    suspend fun getOutgoingCalls(item: CallHierarchyItem): List<CallHierarchyOutgoingCall> =
        withContext(ioDispatcher) {
            runCatching {
                client.callHierarchyOutgoingCalls(CallHierarchyOutgoingCallsParams(item)).orEmpty()
            }.getOrDefault(emptyList())
        }

    suspend fun prepareTypeHierarchy(position: TextPosition = state.cursorPosition): List<TypeHierarchyItem> =
        withContext(ioDispatcher) {
            runCatching {
                val params = TypeHierarchyPrepareParams(
                    TextDocumentIdentifier(uri.toString()),
                    Position(position.line, position.column)
                )
                client.prepareTypeHierarchy(params).orEmpty()
            }.getOrDefault(emptyList())
        }

    suspend fun getSupertypes(item: TypeHierarchyItem): List<TypeHierarchyItem> =
        withContext(ioDispatcher) {
            runCatching {
                client.typeHierarchySupertypes(TypeHierarchySupertypesParams(item)).orEmpty()
            }.getOrDefault(emptyList())
        }

    suspend fun getSubtypes(item: TypeHierarchyItem): List<TypeHierarchyItem> =
        withContext(ioDispatcher) {
            runCatching {
                client.typeHierarchySubtypes(TypeHierarchySubtypesParams(item)).orEmpty()
            }.getOrDefault(emptyList())
        }
}
