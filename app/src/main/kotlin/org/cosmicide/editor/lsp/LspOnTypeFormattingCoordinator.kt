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
import io.github.rosemoe.sora.event.SubscriptionReceipt
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Coordinates LSP on-type formatting (textDocument/onTypeFormatting).
 *
 * Intercepts character insertions and, if the character matches a server-advertised
 * formatting trigger (e.g. '}', ';', '\n'), queries formatting edits and applies them
 * automatically.
 */
class LspOnTypeFormattingCoordinator(
    private val codeEditor: CodeEditor,
    private val lspEditor: LspEditor
) {

    private var contentReceipt: SubscriptionReceipt<*>? = null
    private var formatJob: Job? = null
    private var isApplyingEdits = false

    fun start() {
        contentReceipt = codeEditor.subscribeAlways<ContentChangeEvent> { event ->
            if (isApplyingEdits || event.isCausedByUndoManager) return@subscribeAlways
            if (event.action != ContentChangeEvent.ACTION_INSERT) return@subscribeAlways

            val inserted = event.changedText.toString()
            if (inserted.length != 1) return@subscribeAlways

            val triggerChars = getTriggerCharacters()
            if (inserted !in triggerChars) return@subscribeAlways

            val line = event.changeEnd.line
            val col = event.changeEnd.column

            formatJob?.cancel()
            formatJob = lspEditor.coroutineScope.launch {
                val edits = LspNavigationService.queryOnTypeFormatting(
                    lspEditor = lspEditor,
                    line = line,
                    column = col,
                    ch = inserted,
                    tabSize = codeEditor.tabWidth,
                    insertSpaces = true
                )
                if (edits.isNotEmpty()) {
                    codeEditor.post {
                        isApplyingEdits = true
                        try {
                            LspNavigationService.applyTextEdits(codeEditor.text, edits)
                        } finally {
                            isApplyingEdits = false
                        }
                    }
                }
            }
        }
    }

    fun getTriggerCharacters(): Set<String> {
        val onTypeOptions = lspEditor.requestManager.capabilities?.documentOnTypeFormattingProvider
            ?: return emptySet()
        return buildSet {
            onTypeOptions.firstTriggerCharacter?.let { add(it) }
            onTypeOptions.moreTriggerCharacter?.let { addAll(it) }
        }
    }

    fun dispose() {
        formatJob?.cancel()
        contentReceipt?.unsubscribe()
        contentReceipt = null
    }
}
