/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import android.util.Log
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.SubscriptionReceipt
import io.github.rosemoe.sora.lsp.client.languageserver.requestmanager.DefaultRequestManager
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.lsp.utils.createTextDocumentIdentifier
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.lsp4j.SemanticTokensParams
import org.eclipse.lsp4j.ServerCapabilities
import java.util.concurrent.TimeUnit

private const val TAG = "LspSemanticCoordinator"

/**
 * Coordinates LSP semantic tokens requests between an [LspEditor] and an [LspSemanticAnalyzeManager].
 *
 * Automatically checks server capabilities, queries full semantic tokens on connect, debounces
 * document changes during editing, and updates the [LspSemanticAnalyzeManager].
 */
class LspSemanticTokensCoordinator(
    val lspEditor: LspEditor,
    val analyzeManager: LspSemanticAnalyzeManager,
    parentScope: CoroutineScope = lspEditor.coroutineScope
) {
    private val scope = CoroutineScope(SupervisorJob() + parentScope.coroutineContext)
    private var debounceJob: Job? = null
    private var eventSubscription: SubscriptionReceipt<ContentChangeEvent>? = null

    @Volatile
    private var isDisposed = false

    /**
     * Attaches to the editor and starts querying semantic tokens if supported by the server.
     */
    fun start() {
        if (isDisposed) return

        val editor = lspEditor.editor
        if (editor != null) {
            attachEditor(editor)
        }

        requestSemanticTokens()
    }

    /**
     * Subscribes to content changes on the given [CodeEditor] to trigger debounced semantic tokens requests.
     */
    fun attachEditor(codeEditor: CodeEditor) {
        eventSubscription?.unsubscribe()
        eventSubscription = codeEditor.subscribeAlways<ContentChangeEvent> {
            onContentChanged()
        }
    }

    private fun onContentChanged() {
        if (isDisposed) return
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(DEBOUNCE_MILLIS)
            requestSemanticTokens()
        }
    }

    /**
     * Requests semantic tokens from the language server and updates the analyze manager.
     */
    fun requestSemanticTokens() {
        if (isDisposed) return
        scope.launch {
            querySemanticTokensAsync()
        }
    }

    private suspend fun querySemanticTokensAsync() = withContext(Dispatchers.IO) {
        if (isDisposed) return@withContext
        runCatching {
            val activeManagers = lspEditor.requestManagers
            val manager = activeManagers.firstOrNull { it.capabilities.supportsSemanticTokens() }
                ?: return@withContext

            val legend = manager.capabilities?.semanticTokensProvider?.legend
            val tokenTypes = legend?.tokenTypes ?: SemanticTokensDecoder.DEFAULT_TOKEN_TYPES
            val tokenModifiers = legend?.tokenModifiers ?: SemanticTokensDecoder.DEFAULT_TOKEN_MODIFIERS

            val params = SemanticTokensParams(lspEditor.uri.createTextDocumentIdentifier())
            val textDocumentService = (manager as? DefaultRequestManager)?.server?.textDocumentService

            val future = runCatching {
                textDocumentService?.semanticTokensFull(params) ?: manager.semanticTokensFull(params)
            }.onFailure { e ->
                Log.d(TAG, "Server did not provide semantic tokens: ${e.message}")
            }.getOrNull() ?: return@withContext

            val result = runCatching {
                future.get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }.onFailure { e ->
                Log.d(TAG, "Semantic tokens query failed or timed out: ${e.message}")
            }.getOrNull() ?: return@withContext

            val data = result.data ?: return@withContext
            val tokensByLine = SemanticTokensDecoder.decodeByLine(data, tokenTypes, tokenModifiers)

            if (!isDisposed) {
                analyzeManager.updateSemanticTokens(tokensByLine)
            }
        }.onFailure { e ->
            Log.w(TAG, "Error querying semantic tokens: ${e.message}", e)
        }
    }

    /**
     * Disposes this coordinator, cancelling running jobs and releasing event listeners.
     */
    fun dispose() {
        isDisposed = true
        debounceJob?.cancel()
        eventSubscription?.unsubscribe()
        eventSubscription = null
        scope.cancel()
    }

    companion object {
        const val DEBOUNCE_MILLIS = 350L
        const val REQUEST_TIMEOUT_SECONDS = 5L

        /**
         * Checks if the [ServerCapabilities] indicates support for semantic tokens.
         */
        fun ServerCapabilities?.supportsSemanticTokens(): Boolean {
            return this?.semanticTokensProvider != null
        }
    }
}
