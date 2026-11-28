/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

import org.cosmicide.core.editor.span.Span
import org.cosmicide.core.editor.state.EditorState

/**
 * Bridges an [EditorState] with a [CompiledGrammar] to provide fine-grained,
 * real-time, incremental syntax highlighting without requiring an active LSP server.
 */
class IncrementalGrammarHighlighter(
    val state: EditorState,
    val grammar: CompiledGrammar,
    val priority: Int = 40
) {
    val cache = IncrementalTextMateTokenCache(grammar, state.buffer)

    init {
        // Wire incremental line updates directly to state.spanManager
        cache.onLineRetokenized = { line, tokens ->
            val spans = TextMateScopeMapper.tokensToSpans(tokens, priority)
            state.spanManager.setLinePrioritySpans(line, priority, spans)
        }
        applyInitialHighlighting()
    }

    private fun applyInitialHighlighting() {
        val spansByLine = HashMap<Int, List<Span>>()
        for (i in 0 until state.buffer.lineCount) {
            val tokens = cache.getTokensForLine(i)
            val spans = TextMateScopeMapper.tokensToSpans(tokens, priority)
            if (spans.isNotEmpty()) {
                spansByLine[i] = spans
            }
        }
        state.spanManager.setPrioritySpans(priority, spansByLine)
    }

    /**
     * Retokenizes the entire document and updates all spans.
     */
    fun refresh() {
        cache.retokenizeAll()
        applyInitialHighlighting()
    }

    /**
     * Cleans up listeners and removes highlighting spans from the editor.
     */
    fun dispose() {
        cache.onLineRetokenized = null
        cache.dispose()
        state.spanManager.clearSpansWithPriority(priority)
    }
}
