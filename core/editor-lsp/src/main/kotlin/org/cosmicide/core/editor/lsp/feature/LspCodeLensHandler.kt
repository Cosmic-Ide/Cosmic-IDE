package org.cosmicide.core.editor.lsp.feature

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.lsp.LspEditorCallbacks
import org.cosmicide.core.editor.lsp.LspServerClient
import org.eclipse.lsp4j.CodeLens
import org.eclipse.lsp4j.CodeLensParams
import org.eclipse.lsp4j.ExecuteCommandParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import java.net.URI

/**
 * Handles code lens queries, resolution, and command execution.
 */
class LspCodeLensHandler(
    private val uri: URI,
    var client: LspServerClient,
    private val callbacks: () -> LspEditorCallbacks,
    private val onModified: () -> Unit,
    private val ioDispatcher: CoroutineDispatcher,
    private val mainDispatcher: CoroutineDispatcher
) {

    suspend fun queryCodeLenses(): List<CodeLens> = withContext(ioDispatcher) {
        runCatching {
            val params = CodeLensParams(TextDocumentIdentifier(uri.toString()))
            client.codeLens(params).orEmpty()
        }.getOrDefault(emptyList())
    }

    suspend fun resolveCodeLens(codeLens: CodeLens): CodeLens? = withContext(ioDispatcher) {
        if (codeLens.command != null) return@withContext codeLens
        runCatching { client.resolveCodeLens(codeLens) }.getOrNull()
    }

    suspend fun executeCodeLens(codeLens: CodeLens): Boolean = withContext(ioDispatcher) {
        val lens = if (codeLens.command == null) resolveCodeLens(codeLens) ?: codeLens else codeLens
        val cmd = lens.command ?: return@withContext false
        runCatching {
            client.executeCommand(ExecuteCommandParams(cmd.command, cmd.arguments))
            withContext(mainDispatcher) {
                callbacks().onShowMessage("Executed: ${cmd.title}", false)
            }
            onModified()
            true
        }.getOrDefault(false)
    }
}
