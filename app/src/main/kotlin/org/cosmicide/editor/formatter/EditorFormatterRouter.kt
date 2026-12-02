/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.formatter

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.EditorFormatterRequest
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.project.Project
import java.io.File

object EditorFormatters {
    fun format(
        project: Project?,
        file: File,
        state: EditorState,
        range: TextRange? = null
    ): Boolean {
        val originalText = state.buffer.getText()
        val request = EditorFormatterRequest(
            project = project,
            file = file,
            text = originalText,
            range = range
        )

        val result = CosmicPluginHost
            .enabledExtensions(EditorExtensionPoints.FORMATTER_PROVIDER)
            .asSequence()
            .filter { provider ->
                runCatching { provider.supports(request) }
                    .onFailure {
                        Log.w(TAG, "Formatter provider ${provider.id} failed to match", it)
                    }
                    .getOrDefault(false)
            }
            .firstNotNullOfOrNull { provider ->
                runCatching {
                    provider.format(request)
                }.onFailure {
                    Log.w(TAG, "Formatter provider ${provider.id} failed", it)
                }.getOrNull()
            } ?: return false

        applyResult(state, result)
        return true
    }

    /**
     * Non-blocking formatter dispatch: executes matching formatter on [Dispatchers.IO]
     * and applies the resulting text edits on [Dispatchers.Main].
     */
    suspend fun formatAsync(
        project: Project?,
        file: File,
        state: EditorState,
        range: TextRange? = null
    ): Boolean {
        val originalText = withContext(Dispatchers.Main.immediate) { state.buffer.getText() }
        val request = EditorFormatterRequest(
            project = project,
            file = file,
            text = originalText,
            range = range
        )

        val result = withContext(Dispatchers.IO) {
            val providers = CosmicPluginHost
                .enabledExtensions(EditorExtensionPoints.FORMATTER_PROVIDER)
                .filter { provider ->
                    runCatching { provider.supports(request) }
                        .onFailure {
                            Log.w(TAG, "Formatter provider ${provider.id} failed to match", it)
                        }
                        .getOrDefault(false)
                }
            for (provider in providers) {
                val formatted = runCatching {
                    provider.formatAsync(request)
                }.onFailure {
                    Log.w(TAG, "Formatter provider ${provider.id} failed", it)
                }.getOrNull()
                if (formatted != null) return@withContext formatted
            }
            null
        } ?: return false

        withContext(Dispatchers.Main.immediate) {
            applyResult(state, result)
        }
        return true
    }

    private fun applyResult(
        state: EditorState,
        result: org.cosmicide.editor.EditorFormatterResult
    ) {
        val replacementRange: TextRange? = result.replacementRange
        if (replacementRange == null) {
            if (result.text != state.buffer.getText()) {
                state.buffer.setText(result.text)
            }
        } else {
            state.buffer.replace(replacementRange, result.text)
        }
    }

    private const val TAG = "EditorFormatters"
}
