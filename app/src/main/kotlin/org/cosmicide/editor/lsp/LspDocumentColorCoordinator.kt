/*
 * Cosmic IDE - An Android-based extensible modern IDE
 * Copyright (C) 2026 Cosmic IDE Open Source Project
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.graphics.inlayHint.ColorInlayHintRenderer
import io.github.rosemoe.sora.lang.styling.color.ConstColor
import io.github.rosemoe.sora.lang.styling.inlayHint.ColorInlayHint
import io.github.rosemoe.sora.lang.styling.inlayHint.InlayHintProvider
import io.github.rosemoe.sora.lang.styling.inlayHint.InlayHintsContainer
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.TextRange
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.lsp4j.ColorInformation
import org.eclipse.lsp4j.ColorPresentation
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TextEdit
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/**
 * Coordinates LSP document colors (`textDocument/documentColor`, `textDocument/colorPresentation`)
 * and inline color swatches rendered in the Sora editor gutter/inlay hints.
 */
class LspDocumentColorCoordinator(
    private val codeEditor: CodeEditor,
    private val lspEditor: LspEditor
) : InlayHintProvider {

    private var queryJob: Job? = null
    private var subscription: io.github.rosemoe.sora.event.SubscriptionReceipt<*>? = null
    private var cachedColors = listOf<ColorInformation>()
    private var cachedHints = listOf<ColorInlayHint>()

    fun start() {
        codeEditor.registerInlayHintRenderers(ColorInlayHintRenderer.DefaultInstance)
        codeEditor.registerInlayHintProvider(this)
        subscription = codeEditor.subscribeAlways<ContentChangeEvent> {
            refreshDebounced()
        }
        refresh()
    }

    fun refreshDebounced() {
        queryJob?.cancel()
        queryJob = lspEditor.coroutineScope.launch {
            delay(350.milliseconds)
            loadColors()
        }
    }

    fun refresh() {
        queryJob?.cancel()
        queryJob = lspEditor.coroutineScope.launch {
            loadColors()
        }
    }

    private suspend fun loadColors() {
        if (!lspEditor.isConnected) return
        val colors = LspNavigationService.queryDocumentColors(lspEditor)
        cachedColors = colors

        val hints = colors.map { info ->
            val c = info.color
            val a = (c.alpha * 255f).roundToInt().coerceIn(0, 255)
            val r = (c.red * 255f).roundToInt().coerceIn(0, 255)
            val g = (c.green * 255f).roundToInt().coerceIn(0, 255)
            val b = (c.blue * 255f).roundToInt().coerceIn(0, 255)
            val argb = (a shl 24) or (r shl 16) or (g shl 8) or b

            val range = info.range
            val startPos = CharPosition(range.start.line, range.start.character)
            val endPos = CharPosition(range.end.line, range.end.character)

            ColorInlayHint(
                line = range.start.line,
                column = range.start.character,
                color = ConstColor(argb),
                colorRange = TextRange(startPos, endPos)
            )
        }
        cachedHints = hints

        withContext(Dispatchers.Main) {
            codeEditor.invalidateInlayHints()
        }
    }

    fun getColors(): List<ColorInformation> = cachedColors

    fun getColorAt(line: Int, column: Int): ColorInformation? {
        return cachedColors.firstOrNull { isPositionInRange(line, column, it.range) }
    }

    suspend fun getColorPresentations(colorInfo: ColorInformation): List<ColorPresentation> {
        return LspNavigationService.queryColorPresentations(
            lspEditor,
            colorInfo.color,
            colorInfo.range
        )
    }

    fun applyColorPresentation(colorInfo: ColorInformation, presentation: ColorPresentation) {
        val edit = presentation.textEdit ?: TextEdit(colorInfo.range, presentation.label)
        val edits = buildList {
            add(edit)
            presentation.additionalTextEdits.orEmpty().forEach { add(it) }
        }
        LspNavigationService.applyTextEdits(codeEditor.text, edits)
        refresh()
    }

    override fun provideInlayHints(container: InlayHintsContainer) {
        cachedHints.forEach(container::add)
    }

    fun dispose() {
        queryJob?.cancel()
        subscription?.unsubscribe()
        codeEditor.unregisterInlayHintProvider(this)
        cachedColors = emptyList()
        cachedHints = emptyList()
        codeEditor.post { codeEditor.invalidateInlayHints() }
    }

    companion object {
        fun isPositionInRange(line: Int, column: Int, range: Range): Boolean =
            LspNavigationService.isPositionInRange(line, column, range)
    }
}
