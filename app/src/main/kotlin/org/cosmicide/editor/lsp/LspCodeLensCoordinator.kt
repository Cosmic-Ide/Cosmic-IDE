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
import io.github.rosemoe.sora.event.InlayHintClickEvent
import io.github.rosemoe.sora.event.SubscriptionReceipt
import io.github.rosemoe.sora.graphics.inlayHint.TextInlayHintRenderer
import io.github.rosemoe.sora.lang.styling.inlayHint.InlayHintProvider
import io.github.rosemoe.sora.lang.styling.inlayHint.InlayHintsContainer
import io.github.rosemoe.sora.lang.styling.inlayHint.TextInlayHint
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.lsp4j.CodeLens
import kotlin.time.Duration.Companion.milliseconds

/**
 * Custom InlayHint subclass carrying CodeLens reference.
 */
class CodeLensInlayHint(
    line: Int,
    column: Int,
    val codeLens: CodeLens,
    text: String
) : TextInlayHint(line, column, text)

/**
 * Coordinates LSP Code Lens (`textDocument/codeLens`, `codeLens/resolve`).
 *
 * Discovers actionable inline annotations (e.g. references, run/debug actions),
 * renders them via Sora's TextInlayHint mechanism, and handles execution when clicked.
 */
class LspCodeLensCoordinator(
    private val codeEditor: CodeEditor,
    private val lspEditor: LspEditor
) : InlayHintProvider {

    private var queryJob: Job? = null
    private var contentSubscription: SubscriptionReceipt<*>? = null
    private var clickSubscription: SubscriptionReceipt<*>? = null
    private var cachedLenses = listOf<CodeLens>()
    private var cachedHints = listOf<CodeLensInlayHint>()

    var onCodeLensAction: ((CodeLens) -> Unit)? = null

    fun start() {
        codeEditor.registerInlayHintRenderers(TextInlayHintRenderer.DefaultInstance)
        codeEditor.registerInlayHintProvider(this)

        contentSubscription = codeEditor.subscribeAlways<ContentChangeEvent> {
            refreshDebounced()
        }

        clickSubscription = codeEditor.subscribeAlways<InlayHintClickEvent> { event ->
            val hint = event.inlayHint
            if (hint is CodeLensInlayHint) {
                event.intercept()
                executeLens(hint.codeLens)
            }
        }

        refresh()
    }

    fun refreshDebounced() {
        queryJob?.cancel()
        queryJob = lspEditor.coroutineScope.launch {
            delay(500.milliseconds)
            loadLenses()
        }
    }

    fun refresh() {
        queryJob?.cancel()
        queryJob = lspEditor.coroutineScope.launch {
            loadLenses()
        }
    }

    private suspend fun loadLenses() {
        if (!lspEditor.isConnected) return
        val lenses = LspNavigationService.queryCodeLenses(lspEditor)
        if (lenses.isEmpty()) {
            cachedLenses = emptyList()
            cachedHints = emptyList()
            withContext(Dispatchers.Main) {
                codeEditor.invalidateInlayHints()
            }
            return
        }

        val resolvedLenses = lenses.map { lens ->
            if (lens.command == null) {
                LspNavigationService.resolveCodeLens(lspEditor, lens)
            } else {
                lens
            }
        }

        cachedLenses = resolvedLenses

        val hints = resolvedLenses.mapNotNull { lens ->
            val title = lens.command?.title ?: return@mapNotNull null
            CodeLensInlayHint(
                line = lens.range.start.line,
                column = lens.range.start.character,
                codeLens = lens,
                text = "▶ $title"
            )
        }
        cachedHints = hints

        withContext(Dispatchers.Main) {
            codeEditor.invalidateInlayHints()
        }
    }

    fun executeLens(lens: CodeLens) {
        val command = lens.command ?: return
        onCodeLensAction?.invoke(lens)
        lspEditor.coroutineScope.launch {
            LspNavigationService.executeCommand(lspEditor, command.command, command.arguments)
        }
    }

    fun getCodeLenses(): List<CodeLens> = cachedLenses

    fun getCodeLensesAt(line: Int): List<CodeLens> {
        return cachedLenses.filter { it.range.start.line == line || (line in it.range.start.line..it.range.end.line) }
    }

    override fun provideInlayHints(container: InlayHintsContainer) {
        cachedHints.forEach(container::add)
    }

    fun dispose() {
        queryJob?.cancel()
        contentSubscription?.unsubscribe()
        contentSubscription = null
        clickSubscription?.unsubscribe()
        clickSubscription = null
        codeEditor.unregisterInlayHintProvider(this)
        cachedLenses = emptyList()
        cachedHints = emptyList()
        codeEditor.post { codeEditor.invalidateInlayHints() }
    }
}
