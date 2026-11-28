/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.treesitter

import io.github.treesitter.ktreesitter.InputEdit
import io.github.treesitter.ktreesitter.Parser
import io.github.treesitter.ktreesitter.Point
import io.github.treesitter.ktreesitter.Tree
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.model.TextBufferListener
import org.cosmicide.core.editor.model.TextChangeEvent
import org.cosmicide.core.editor.span.Span
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme

/**
 * High-performance, real-time incremental code highlighter powered by Tree-sitter.
 *
 * Listens to text changes from [EditorState.buffer], applies incremental [InputEdit]s,
 * re-parses with Tree-sitter's AST reuse, and produces line-bucketed [Span]s for [EditorState.spanManager].
 */
class TreeSitterHighlighter(
    val state: EditorState,
    val language: TreeSitterLanguage,
    var theme: EditorTheme,
    val priority: Int = 45,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) : TextBufferListener, AutoCloseable {

    private val scope = CoroutineScope(dispatcher + SupervisorJob())
    private val parser = Parser(language.language)

    @Volatile
    private var currentTree: Tree? = null
    private var parseJob: Job? = null

    init {
        state.buffer.addListener(this)
        initialParse()
    }

    private fun initialParse() {
        scope.launch {
            val text = state.buffer.getText()
            val newTree = runCatching { parser.parse(text) }.getOrNull() ?: return@launch
            currentTree?.close()
            currentTree = newTree
            highlightTree(newTree)
        }
    }

    override fun onContentChanged(event: TextChangeEvent) {
        val oldTree = currentTree
        if (oldTree != null) {
            val startOffset = state.buffer.positionToOffset(event.oldRange.start)
            val oldEndOffset = state.buffer.positionToOffset(event.oldRange.end)
            val newEndOffset = state.buffer.positionToOffset(event.newRange.end)

            val startPoint =
                Point(event.oldRange.start.line.toUInt(), event.oldRange.start.column.toUInt())
            val oldEndPoint =
                Point(event.oldRange.end.line.toUInt(), event.oldRange.end.column.toUInt())
            val newEndPoint =
                Point(event.newRange.end.line.toUInt(), event.newRange.end.column.toUInt())

            val edit = InputEdit(
                startByte = startOffset.toUInt(),
                oldEndByte = oldEndOffset.toUInt(),
                newEndByte = newEndOffset.toUInt(),
                startPoint = startPoint,
                oldEndPoint = oldEndPoint,
                newEndPoint = newEndPoint
            )

            runCatching {
                oldTree.edit(edit)
            }
        }

        scheduleIncrementalParse()
    }

    private fun scheduleIncrementalParse() {
        parseJob?.cancel()
        parseJob = scope.launch {
            // Short debounce (20ms) to coalesce rapid typing while maintaining 60fps responsiveness
            delay(20L)
            val fullText = state.buffer.getText()
            val previousTree = currentTree
            val newTree = runCatching {
                parser.parse(fullText, oldTree = previousTree)
            }.getOrNull()

            if (newTree != null) {
                if (newTree !== previousTree) {
                    previousTree?.close()
                }
                currentTree = newTree
                highlightTree(newTree)
            }
        }
    }

    private suspend fun highlightTree(tree: Tree) = withContext(dispatcher) {
        val query = language.query
        val spansByLine = HashMap<Int, MutableList<Span>>()

        runCatching {
            val cursor = query(tree.rootNode)
            cursor.use { c ->
                val matches = c.matches()
                for (match in matches) {
                    for (capture in match.captures) {
                        val (node, captureName) = capture
                        val style = TreeSitterThemeScopeMapper.resolveStyle(captureName, theme)
                        val startP = node.startPoint
                        val endP = node.endPoint

                        val startLine = startP.row.toInt()
                        val endLine = endP.row.toInt()

                        if (startLine == endLine) {
                            val startCol = startP.column.toInt()
                            val endCol = endP.column.toInt()
                            if (endCol > startCol) {
                                spansByLine.getOrPut(startLine) { mutableListOf() }
                                    .add(Span(startCol, endCol, style, priority))
                            }
                        } else {
                            // Multi-line syntax elements (multi-line strings, block comments, docstrings)
                            for (line in startLine..endLine) {
                                val lineLen = state.buffer.getLineLength(line)
                                val sCol = if (line == startLine) startP.column.toInt()
                                    .coerceIn(0, lineLen) else 0
                                val eCol = if (line == endLine) endP.column.toInt()
                                    .coerceIn(0, lineLen) else lineLen
                                if (eCol > sCol) {
                                    spansByLine.getOrPut(line) { mutableListOf() }
                                        .add(Span(sCol, eCol, style, priority))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Apply spans to line-bucketed SpanManager
        state.spanManager.setPrioritySpans(priority, spansByLine)
    }

    /**
     * Re-runs highlighting when the theme changes.
     */
    fun refreshTheme(newTheme: EditorTheme) {
        theme = newTheme
        currentTree?.let { tree ->
            scope.launch {
                highlightTree(tree)
            }
        }
    }

    /**
     * Forces a full re-parse of the buffer.
     */
    fun refresh() {
        initialParse()
    }

    override fun close() {
        dispose()
    }

    fun dispose() {
        state.buffer.removeListener(this)
        parseJob?.cancel()
        scope.cancel()
        currentTree?.close()
        currentTree = null
        parser.close()
        state.spanManager.clearSpansWithPriority(priority)
    }
}
