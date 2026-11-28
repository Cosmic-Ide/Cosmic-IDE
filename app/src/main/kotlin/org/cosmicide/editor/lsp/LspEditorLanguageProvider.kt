/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import android.util.Log
import androidx.compose.material3.ColorScheme
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.EditorLanguageProvider
import org.cosmicide.editor.EditorLanguageRequest
import org.cosmicide.editor.LspServerProvider
import org.cosmicide.editor.LspServerRequest
import org.cosmicide.plugin.CosmicPluginHost

object LspEditorLanguageProvider : EditorLanguageProvider {
    override val id = "org.cosmicide.editor.lsp"
    override val displayName = "Language Server Protocol editor"
    override val description = "Connects editor documents to registered language servers"
    override val canDisable = false
    override val priority = 200
    private var colors: ColorScheme? = null

    fun updateColors(colorScheme: ColorScheme) {
        colors = colorScheme
    }

    override fun supports(request: EditorLanguageRequest): Boolean {
        return request.matchingLspProviders().any()
    }

    override fun configure(request: EditorLanguageRequest): Boolean {
        val lspRequest = LspServerRequest(
            project = request.project,
            file = request.file
        )
        val provider = request.matchingLspProviders().firstOrNull() ?: return false
        LspLogStore.info(
            provider.displayName,
            "Opening ${request.file.name} in ${request.project.name}"
        )
        LspSessionManager.ensureSessionStarted(request.project, request.file)
        return true
    }

    private fun EditorLanguageRequest.matchingLspProviders(): Sequence<LspServerProvider> {
        val lspRequest = LspServerRequest(
            project = project,
            file = file
        )
        return CosmicPluginHost
            .enabledExtensions(EditorExtensionPoints.LSP_SERVER_PROVIDER)
            .asSequence()
            .filter { provider ->
                runCatching { provider.supports(lspRequest) }
                    .onFailure {
                        val message = "LSP provider ${provider.id} failed to match"
                        Log.w(TAG, message, it)
                        LspLogStore.warning(TAG, message, it)
                    }
                    .getOrDefault(false)
            }
    }

    private const val TAG = "LspLanguageProvider"
}
