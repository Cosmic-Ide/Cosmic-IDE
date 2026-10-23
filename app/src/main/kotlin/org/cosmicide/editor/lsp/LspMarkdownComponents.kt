/*
 * Cosmic IDE - An Android IDE for mobile development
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
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.compose.components.markdownComponents
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/**
 * Creates custom Markdown components tailored for code snippets in LSP hover and documentation views.
 */
@Composable
fun lspMarkdownComponents(
    codeFontFamily: FontFamily = FontFamily.Monospace,
): MarkdownComponents {
    return markdownComponents(
        codeFence = { model ->
            LspCodeFenceBlock(model = model, codeFontFamily = codeFontFamily)
        },
        codeBlock = { model ->
            LspIndentedCodeBlock(model = model, codeFontFamily = codeFontFamily)
        }
    )
}

@Composable
fun LspCodeFenceBlock(
    model: MarkdownComponentModel,
    codeFontFamily: FontFamily,
) {
    val fullText = model.content.subSequence(model.node.startOffset, model.node.endOffset).toString()
    val parsed = parseCodeFence(fullText)
    if (parsed.code.isNotBlank()) {
        HoverCodeSnippet(
            code = parsed.code,
            language = parsed.language,
            fontFamily = codeFontFamily
        )
    }
}

@Composable
fun LspIndentedCodeBlock(
    model: MarkdownComponentModel,
    codeFontFamily: FontFamily,
) {
    val fullText = model.content.subSequence(model.node.startOffset, model.node.endOffset).toString().trimIndent().trimEnd()
    if (fullText.isNotBlank()) {
        HoverCodeSnippet(
            code = fullText,
            language = null,
            fontFamily = codeFontFamily
        )
    }
}

data class ParsedCodeFence(val code: String, val language: String?)

fun parseCodeFence(fullText: String): ParsedCodeFence {
    val lines = fullText.lines()
    if (lines.isEmpty()) return ParsedCodeFence("", null)

    val firstLine = lines.first().trim()
    val fenceChar = firstLine.firstOrNull { it == '`' || it == '~' } ?: '`'
    val fenceLen = firstLine.takeWhile { it == fenceChar }.length
    val language = firstLine.substring(fenceLen).trim().takeIf { it.isNotEmpty() }

    val codeLines = if (lines.size > 1) {
        val lastLine = lines.last().trim()
        if (lastLine.startsWith(fenceChar.toString().repeat(fenceLen.coerceAtLeast(3)))) {
            lines.subList(1, lines.lastIndex)
        } else {
            lines.drop(1)
        }
    } else {
        emptyList()
    }
    return ParsedCodeFence(codeLines.joinToString("\n").trim(), language)
}

@Composable
fun HoverCodeSnippet(
    code: String,
    language: String?,
    fontFamily: FontFamily,
    modifier: Modifier = Modifier,
) {
    val trimmedCode = remember(code) { code.trim() }
    if (trimmedCode.isBlank()) return

    val colorScheme = MaterialTheme.colorScheme
    val styledCode = remember(trimmedCode, language, colorScheme) {
        highlightCodeSyntax(trimmedCode, language, colorScheme)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (!language.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    ) {
                        Text(
                            text = language.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.5.sp,
                                fontSize = 11.sp
                            ),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                    thickness = 0.5.dp
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                SelectionContainer {
                    Text(
                        text = styledCode,
                        fontFamily = fontFamily,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = fontFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        ),
                        softWrap = false
                    )
                }
            }
        }
    }
}

private val KEYWORDS = setOf(
    "abstract", "as", "assert", "async", "await", "break", "byte", "case", "catch",
    "class", "const", "continue", "data", "default", "def", "do", "double", "else",
    "enum", "extends", "false", "final", "finally", "float", "fn", "for", "fun",
    "goto", "if", "implements", "import", "in", "infix", "inline", "instanceof",
    "int", "interface", "internal", "is", "let", "long", "mut", "native", "new",
    "null", "object", "open", "operator", "override", "package", "private", "protected",
    "public", "record", "return", "sealed", "short", "static", "strictfp", "struct",
    "super", "suspend", "switch", "synchronized", "tailrec", "this", "throw", "throws",
    "trait", "transient", "true", "try", "typealias", "val", "var", "void", "volatile",
    "when", "while", "yield"
)

private val COMMON_TYPES = setOf(
    "Boolean", "Byte", "Char", "Double", "Float", "Int", "Long", "Short", "String",
    "Unit", "Any", "Nothing", "List", "Set", "Map", "Array", "Sequence", "Iterable",
    "Collection", "CompletableFuture", "Future", "Optional", "File", "Path", "Uri"
)

private val TOKEN_REGEX = Regex(
    "(//[^\n]*|/\\*[\\s\\S]*?\\*/)|" + // 1: comments
            "(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*')|" + // 2: strings
            "(@[A-Za-z0-9_]+)|" + // 3: annotations
            "(\\b\\d+(?:\\.\\d+)?(?:[fFLlDd])?\\b)|" + // 4: numbers
            "(\\b[A-Za-z_$][A-Za-z0-9_$]*\\b)" // 5: words / identifiers
)

fun highlightCodeSyntax(
    code: String,
    language: String?,
    colorScheme: ColorScheme
): AnnotatedString {
    val keywordColor = colorScheme.primary
    val typeColor = colorScheme.tertiary
    val stringColor = Color(0xFF6AAB73)
    val numberColor = Color(0xFF6897BB)
    val annotationColor = Color(0xFFBBB529)
    val commentColor = colorScheme.outline

    return buildAnnotatedString {
        append(code)

        TOKEN_REGEX.findAll(code).forEach { match ->
            val range = match.range
            when {
                match.groups[1] != null -> { // comment
                    addStyle(
                        SpanStyle(color = commentColor, fontStyle = FontStyle.Italic),
                        range.first,
                        range.last + 1
                    )
                }
                match.groups[2] != null -> { // string
                    addStyle(
                        SpanStyle(color = stringColor),
                        range.first,
                        range.last + 1
                    )
                }
                match.groups[3] != null -> { // annotation
                    addStyle(
                        SpanStyle(color = annotationColor, fontWeight = FontWeight.Medium),
                        range.first,
                        range.last + 1
                    )
                }
                match.groups[4] != null -> { // number
                    addStyle(
                        SpanStyle(color = numberColor),
                        range.first,
                        range.last + 1
                    )
                }
                match.groups[5] != null -> { // word
                    val word = match.value
                    if (word in KEYWORDS) {
                        addStyle(
                            SpanStyle(color = keywordColor, fontWeight = FontWeight.Bold),
                            range.first,
                            range.last + 1
                        )
                    } else if (word in COMMON_TYPES || (word.length > 1 && word[0].isUpperCase() && word.any { it.isLowerCase() })) {
                        addStyle(
                            SpanStyle(color = typeColor, fontWeight = FontWeight.Medium),
                            range.first,
                            range.last + 1
                        )
                    }
                }
            }
        }
    }
}
