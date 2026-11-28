/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    var isCopied by remember { mutableStateOf(false) }

    val cleanCode = remember(code) { code.trimEnd() }
    val buffer = remember(cleanCode) { TextBuffer(cleanCode) }

    val editorState = remember(buffer, language) {
        EditorState(buffer).apply {
            isReadOnly = true
            highlightBuffer(buffer, spanManager, language)
        }
    }

    val shape = RoundedCornerShape(8.dp)
    val displayLanguage = remember(language) {
        language?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: "CODE"
    }

    val lineCount = buffer.lineCount
    val calculatedHeight = remember(lineCount) {
        val estimatedLineHeight = 22.dp
        (estimatedLineHeight * lineCount + 20.dp).coerceIn(52.dp, 380.dp)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(width = 1.dp, color = theme.colors.tableBorder, shape = shape)
            .background(theme.editorTheme.gutterBackground)
    ) {
        // Code Block Header Bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .background(theme.editorTheme.gutterBackground.copy(alpha = 0.95f))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            // Language badge pill
            Surface(
                color = theme.colors.quoteBar.copy(alpha = 0.15f),
                shape = RoundedCornerShape(4.dp)
            ) {
                Text(
                    text = displayLanguage,
                    color = theme.colors.quoteBar,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            // Copy button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable {
                        clipboardManager.setText(AnnotatedString(cleanCode))
                        isCopied = true
                        coroutineScope.launch {
                            delay(2000L)
                            isCopied = false
                        }
                    }
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                AnimatedContent(
                    targetState = isCopied,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "CopyAnimation"
                ) { copied ->
                    if (copied) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Copied",
                                tint = Color(0xFFA6E3A1),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Copied",
                                color = Color(0xFFA6E3A1),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy code",
                                tint = theme.editorTheme.gutterText,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Copy",
                                color = theme.editorTheme.gutterText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        // Code Editor Renderer in Read-Only Mode
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(calculatedHeight)
                .background(theme.editorTheme.background)
        ) {
            CodeEditor(
                state = editorState,
                theme = theme.editorTheme,
                options = CodeEditorOptions(
                    readOnly = true,
                    lineNumbers = showLineNumbers,
                    codeFolding = false
                )
            )
        }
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
