/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.span.Span
import org.cosmicide.core.editor.span.SpanManager
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.syntax.textmate.StackFrame
import org.cosmicide.core.editor.syntax.textmate.TextMateGrammarRegistry
import org.cosmicide.core.editor.syntax.textmate.TextMateScopeMapper
import org.cosmicide.core.editor.ui.CodeEditor
import org.cosmicide.core.editor.ui.CodeEditorOptions
import org.cosmicide.core.markdown.ui.LocalMarkdownTheme

@Composable
fun MarkdownCodeBlock(
    code: String,
    language: String? = null,
    modifier: Modifier = Modifier,
    showLineNumbers: Boolean = false
) {
    val theme = LocalMarkdownTheme.current
    val density = LocalDensity.current

    val cleanCode = remember(code) { code.trimEnd() }
    val buffer = remember(cleanCode) { TextBuffer(cleanCode) }

    val editorState = remember(buffer, language, theme.typography.code.fontSize) {
        EditorState(buffer).apply {
            isReadOnly = true
            fontSize = theme.typography.code.fontSize
            highlightBuffer(buffer, spanManager, language)
        }
    }

    val codeTheme = remember(theme.editorTheme) {
        theme.editorTheme.copy(background = theme.editorTheme.gutterBackground)
    }

    val shape = RoundedCornerShape(6.dp)
    val lineCount = buffer.lineCount.coerceAtLeast(1)
    val lineHeightDp = editorState.lineMetrics?.let { with(density) { it.lineHeight.toDp() } } ?: 18.dp
    val editorHeight = (lineHeightDp * lineCount).coerceIn(18.dp, 360.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(width = 1.dp, color = theme.colors.tableBorder, shape = shape)
            .background(codeTheme.background)
            .padding(vertical = 4.dp)
            .height(editorHeight)
    ) {
        CodeEditor(
            state = editorState,
            modifier = Modifier.fillMaxSize(),
            theme = codeTheme,
            options = CodeEditorOptions(
                readOnly = true,
                lineNumbers = showLineNumbers,
                codeFolding = false
            )
        )
    }
}

private fun highlightBuffer(
    buffer: TextBuffer,
    spanManager: SpanManager,
    language: String?
) {
    if (language.isNullOrBlank()) return
    val grammar = TextMateGrammarRegistry.getGrammarForLanguage(language.trim().lowercase()) ?: return

    var state: StackFrame? = null
    for (line in 0 until buffer.lineCount) {
        val text = buffer.getLine(line)
        val result = grammar.tokenizeLine(text, state)
        state = result.endState

        val spans = result.tokens.map { token ->
            Span(
                startColumn = token.startCol,
                endColumn = token.endCol,
                style = TextMateScopeMapper.scopeToSpanStyle(token.scope)
            )
        }
        spanManager.setLineSpans(line, spans)
    }
}
