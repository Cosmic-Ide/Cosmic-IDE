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
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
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
            val startPos = event.oldRange.start
            val startByte = computeUtf8ByteOffset(state.buffer, startPos.line, startPos.column)
            val oldTextBytes = event.oldText.toByteArray(Charsets.UTF_8).size
            val newTextBytes = event.newText.toByteArray(Charsets.UTF_8).size
            val oldEndByte = startByte + oldTextBytes
            val newEndByte = startByte + newTextBytes

            val startColBytes = utf8ByteColumn(state.buffer, startPos.line, startPos.column)
            val oldEndColBytes = utf8EndColumnBytes(startColBytes, event.oldText)
            val newEndColBytes = utf8EndColumnBytes(startColBytes, event.newText)

            val edit = InputEdit(
                startByte = startByte.toUInt(),
                oldEndByte = oldEndByte.toUInt(),
                newEndByte = newEndByte.toUInt(),
                startPoint = Point(startPos.line.toUInt(), startColBytes.toUInt()),
                oldEndPoint = Point(event.oldRange.end.line.toUInt(), oldEndColBytes.toUInt()),
                newEndPoint = Point(event.newRange.end.line.toUInt(), newEndColBytes.toUInt())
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
        val lineCount = state.buffer.lineCount

        runCatching {
            val cursor = query(tree.rootNode)
            cursor.use { c ->
                val matches = c.matches()
                for (match in matches) {
                    for (capture in match.captures) {
                        val (node, captureName) = capture
                        if (captureName == "none" || captureName == "_") continue
                        val style = TreeSitterThemeScopeMapper.resolveStyle(captureName, theme)
                        if (style == org.cosmicide.core.editor.span.SpanStyle.Default) continue
                        val startP = node.startPoint
                        val endP = node.endPoint

                        val startLine = startP.row.toInt()
                        val endLine = endP.row.toInt()
                        if (startLine !in 0 until lineCount || endLine !in 0 until lineCount) continue

                        if (startLine == endLine) {
                            val lineText = state.buffer.getLine(startLine)
                            val startCol = utf8ByteColToCharCol(lineText, startP.column.toInt())
                            val endCol = utf8ByteColToCharCol(lineText, endP.column.toInt())
                            if (endCol > startCol) {
                                spansByLine.getOrPut(startLine) { mutableListOf() }
                                    .add(Span(startCol, endCol, style, priority))
                            }
                        } else {
                            // Multi-line syntax elements (multi-line strings, block comments, docstrings)
                            for (line in startLine..endLine) {
                                val lineText = state.buffer.getLine(line)
                                val lineLen = lineText.length
                                val sCol = if (line == startLine) {
                                    utf8ByteColToCharCol(lineText, startP.column.toInt())
                                } else 0
                                val eCol = if (line == endLine) {
                                    utf8ByteColToCharCol(lineText, endP.column.toInt())
                                } else lineLen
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

        // Apply spans to line-bucketed SpanManager on the main thread to avoid UI draw races
        withContext(mainDispatcher) {
            state.spanManager.setPrioritySpans(priority, spansByLine)
        }
    }

    companion object {
        internal fun computeUtf8ByteOffset(
            buffer: org.cosmicide.core.editor.model.TextBuffer,
            targetLine: Int,
            targetCol: Int
        ): Int {
            val clampedLine = targetLine.coerceIn(0, (buffer.lineCount - 1).coerceAtLeast(0))
            var bytes = 0
            for (line in 0 until clampedLine) {
                bytes += buffer.getLine(line).toByteArray(Charsets.UTF_8).size + 1 // +1 for '\n'
            }
            if (buffer.lineCount > 0) {
                val lineText = buffer.getLine(clampedLine)
                val col = targetCol.coerceIn(0, lineText.length)
                bytes += lineText.substring(0, col).toByteArray(Charsets.UTF_8).size
            }
            return bytes
        }

        internal fun utf8ByteColumn(
            buffer: org.cosmicide.core.editor.model.TextBuffer,
            line: Int,
            charCol: Int
        ): Int {
            if (line !in 0 until buffer.lineCount) return 0
            val lineText = buffer.getLine(line)
            val clamped = charCol.coerceIn(0, lineText.length)
            return lineText.substring(0, clamped).toByteArray(Charsets.UTF_8).size
        }

        internal fun utf8EndColumnBytes(startColBytes: Int, text: String): Int {
            val lastNewline = text.lastIndexOf('\n')
            return if (lastNewline < 0) {
                startColBytes + text.toByteArray(Charsets.UTF_8).size
            } else {
                text.substring(lastNewline + 1).toByteArray(Charsets.UTF_8).size
            }
        }

        internal fun utf8ByteColToCharCol(lineText: String, byteCol: Int): Int {
            if (byteCol <= 0 || lineText.isEmpty()) return 0
            var bytesSoFar = 0
            var i = 0
            val len = lineText.length
            while (i < len && bytesSoFar < byteCol) {
                val cp = Character.codePointAt(lineText, i)
                val charCount = Character.charCount(cp)
                val utf8Len = when {
                    cp <= 0x7F -> 1
                    cp <= 0x7FF -> 2
                    cp <= 0xFFFF -> 3
                    else -> 4
                }
                bytesSoFar += utf8Len
                i += charCount
            }
            return i.coerceIn(0, len)
        }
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
