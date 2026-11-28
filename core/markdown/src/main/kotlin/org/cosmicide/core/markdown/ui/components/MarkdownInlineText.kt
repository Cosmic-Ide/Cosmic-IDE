/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui.components

import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import org.cosmicide.core.markdown.model.*
import org.cosmicide.core.markdown.ui.LocalMarkdownTheme
import org.cosmicide.core.markdown.ui.MarkdownTheme

@Composable
fun MarkdownInlineText(
    inlines: List<MarkdownInline>,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalMarkdownTheme.current.typography.body,
    onUrlClick: ((String) -> Unit)? = null
) {
    val theme = LocalMarkdownTheme.current
    val annotatedString = buildInlineAnnotatedString(inlines, theme)

    val hasLinks = inlines.anyHasLinks()

    if (hasLinks && onUrlClick != null) {
        @Suppress("DEPRECATION")
        ClickableText(
            text = annotatedString,
            modifier = modifier,
            style = style,
            onClick = { offset ->
                annotatedString.getStringAnnotations(tag = "URL", start = offset, end = offset)
                    .firstOrNull()?.let { annotation ->
                        onUrlClick(annotation.item)
                    }
            }
        )
    } else {
        Text(
            text = annotatedString,
            modifier = modifier,
            style = style
        )
    }
}

fun buildInlineAnnotatedString(
    inlines: List<MarkdownInline>,
    theme: MarkdownTheme
): AnnotatedString {
    return buildAnnotatedString {
        appendInlines(inlines, theme)
    }
}

private fun AnnotatedString.Builder.appendInlines(
    inlines: List<MarkdownInline>,
    theme: MarkdownTheme
) {
    for (inline in inlines) {
        when (inline) {
            is TextInline -> append(inline.text)
            is BoldInline -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    appendInlines(inline.children, theme)
                }
            }
            is ItalicInline -> {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    appendInlines(inline.children, theme)
                }
            }
            is BoldItalicInline -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)) {
                    appendInlines(inline.children, theme)
                }
            }
            is StrikeThroughInline -> {
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                    appendInlines(inline.children, theme)
                }
            }
            is CodeInline -> {
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = theme.colors.codeBackground,
                        color = theme.colors.codeText
                    )
                ) {
                    append(" ${inline.code} ")
                }
            }
            is LinkInline -> {
                pushStringAnnotation(tag = "URL", annotation = inline.url)
                withStyle(
                    SpanStyle(
                        color = theme.colors.link,
                        textDecoration = TextDecoration.Underline,
                        fontWeight = FontWeight.Medium
                    )
                ) {
                    appendInlines(inline.children, theme)
                }
                pop()
            }
            is ImageInline -> {
                // Inline image placeholder/alt
                withStyle(SpanStyle(color = theme.colors.text.copy(alpha = 0.6f), fontStyle = FontStyle.Italic)) {
                    append("[Image: ${inline.altText}]")
                }
            }
        }
    }
}

private fun List<MarkdownInline>.anyHasLinks(): Boolean {
    return any { inline ->
        when (inline) {
            is LinkInline -> true
            is BoldInline -> inline.children.anyHasLinks()
            is ItalicInline -> inline.children.anyHasLinks()
            is BoldItalicInline -> inline.children.anyHasLinks()
            is StrikeThroughInline -> inline.children.anyHasLinks()
            else -> false
        }
    }
}
