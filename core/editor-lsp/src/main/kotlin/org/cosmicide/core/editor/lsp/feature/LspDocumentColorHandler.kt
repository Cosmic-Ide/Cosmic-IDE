package org.cosmicide.core.editor.lsp.feature

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.lsp.LspServerClient
import org.eclipse.lsp4j.ColorInformation
import org.eclipse.lsp4j.ColorPresentation
import org.eclipse.lsp4j.ColorPresentationParams
import org.eclipse.lsp4j.DocumentColorParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import java.net.URI

/**
 * Handles document colors and color presentation requests.
 */
class LspDocumentColorHandler(
    private val uri: URI,
    var client: LspServerClient,
    private val ioDispatcher: CoroutineDispatcher
) {

    suspend fun queryDocumentColors(): List<ColorInformation> = withContext(ioDispatcher) {
        runCatching {
            val params = DocumentColorParams(TextDocumentIdentifier(uri.toString()))
            client.documentColor(params).orEmpty()
        }.getOrDefault(emptyList())
    }

    suspend fun queryColorPresentations(colorInfo: ColorInformation): List<ColorPresentation> =
        withContext(ioDispatcher) {
            runCatching {
                val params = ColorPresentationParams(
                    TextDocumentIdentifier(uri.toString()),
                    colorInfo.color,
                    colorInfo.range
                )
                client.colorPresentation(params).orEmpty()
            }.getOrDefault(emptyList())
        }
}
