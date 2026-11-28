package org.cosmicide.core.editor.lsp.feature

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.lsp.LspEditorCallbacks
import org.cosmicide.core.editor.lsp.LspServerClient
import org.cosmicide.core.editor.model.TextPosition
import org.eclipse.lsp4j.DocumentLink
import org.eclipse.lsp4j.DocumentLinkParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import java.net.URI

/**
 * Handles document link queries, link resolution, and navigation.
 */
class LspDocumentLinkHandler(
    private val uri: URI,
    var client: LspServerClient,
    private val callbacks: () -> LspEditorCallbacks,
    private val ioDispatcher: CoroutineDispatcher,
    private val mainDispatcher: CoroutineDispatcher
) {

    suspend fun queryDocumentLinks(): List<DocumentLink> = withContext(ioDispatcher) {
        runCatching {
            val params = DocumentLinkParams(TextDocumentIdentifier(uri.toString()))
            client.documentLink(params).orEmpty()
        }.getOrDefault(emptyList())
    }

    suspend fun resolveDocumentLink(link: DocumentLink): DocumentLink? = withContext(ioDispatcher) {
        if (link.target != null) return@withContext link
        runCatching { client.resolveDocumentLink(link) }.getOrNull()
    }

    fun findDocumentLinkAt(links: List<DocumentLink>, position: TextPosition): DocumentLink? {
        return links.firstOrNull { link ->
            val r = link.range ?: return@firstOrNull false
            val start = TextPosition(r.start.line, r.start.character)
            val end = TextPosition(r.end.line, r.end.character)
            position in start..end
        }
    }

    suspend fun openDocumentLink(link: DocumentLink): Boolean = withContext(ioDispatcher) {
        val resolved = resolveDocumentLink(link) ?: link
        val target = resolved.target ?: return@withContext false
        val linkUri = runCatching { URI(target) }.getOrNull() ?: return@withContext false
        withContext(mainDispatcher) {
            callbacks().onOpenDocumentLink?.invoke(linkUri) ?: callbacks().onNavigate(linkUri, 0, 0)
        }
        true
    }
}
