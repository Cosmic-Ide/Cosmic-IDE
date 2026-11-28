/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.cosmicide.core.editor.span.Span
import org.cosmicide.core.editor.span.SpanStyle

/**
 * Maps TextMate grammar scopes to LSP semantic token types and editor [SpanStyle]s.
 */
object TextMateScopeMapper {

    /**
     * Maps a TextMate scope identifier (e.g. `keyword.control.python`) to a standard LSP semantic token type.
     */
    fun scopeToTokenType(scope: String): String {
        val s = scope.lowercase()
        return when {
            s.startsWith("comment") -> "comment"
            s.startsWith("string") -> "string"
            s.startsWith("constant.numeric") -> "number"
            s.startsWith("constant.language") -> "keyword"
            s.startsWith("constant.character.escape") -> "regexp"
            s.startsWith("constant") -> "constant"
            s.startsWith("keyword.control") || s.startsWith("keyword.other") -> "keyword"
            s.startsWith("keyword.operator") -> "operator"
            s.startsWith("keyword") -> "keyword"
            s.startsWith("storage.type") -> "type"
            s.startsWith("storage.modifier") -> "modifier"
            s.startsWith("entity.name.function") || s.startsWith("support.function") -> "function"
            s.startsWith("entity.name.type") || s.startsWith("entity.name.class") ||
                    s.startsWith("entity.name.interface") || s.startsWith("entity.name.struct") ||
                    s.startsWith("entity.name.enum") || s.startsWith("support.type") ||
                    s.startsWith("support.class") -> "type"
            s.startsWith("entity.name.tag") -> "keyword"
            s.startsWith("entity.name.section") -> "decorator"
            s.startsWith("entity.other.attribute-name") -> "property"
            s.startsWith("variable.parameter") -> "parameter"
            s.startsWith("variable.other.property") || s.startsWith("variable.other.member") -> "property"
            s.startsWith("variable.language") -> "variable"
            s.startsWith("variable") -> "variable"
            s.startsWith("meta.decorator") -> "decorator"
            s.startsWith("meta.preprocessor") -> "macro"
            s.startsWith("punctuation") -> "operator"
            else -> "variable"
        }
    }

    /**
     * Maps a TextMate scope identifier to a styled [SpanStyle] for direct editor rendering.
     */
    fun scopeToSpanStyle(scope: String): SpanStyle {
        return when (scopeToTokenType(scope)) {
            "keyword", "modifier" -> SpanStyle(
                color = Color(0xFFCBA6F7), // Purple
                fontWeight = FontWeight.Bold
            )
            "function", "method", "decorator", "macro" -> SpanStyle(
                color = Color(0xFF89B4FA) // Blue
            )
            "type", "class", "interface", "struct", "enum", "typeParameter" -> SpanStyle(
                color = Color(0xFFF9E2AF) // Yellow
            )
            "namespace", "module" -> SpanStyle(
                color = Color(0xFF89DCEB) // Cyan
            )
            "string", "regexp" -> SpanStyle(
                color = Color(0xFFA6E3A1) // Green
            )
            "number" -> SpanStyle(
                color = Color(0xFFFAB387) // Peach/Orange
            )
            "comment" -> SpanStyle(
                color = Color(0xFF6C7086), // Grey
                fontStyle = FontStyle.Italic
            )
            "enumMember", "constant" -> SpanStyle(
                color = Color(0xFFF5C2E7) // Pink
            )
            "parameter", "variable", "property" -> SpanStyle(
                color = Color(0xFFCDD6F4) // Light text
            )
            "operator" -> SpanStyle(
                color = Color(0xFF94E2D5) // Teal
            )
            else -> SpanStyle.Default
        }
    }

    /**
     * Converts a list of [TextMateToken]s for a given line into editor [Span]s.
     */
    fun tokensToSpans(tokens: List<TextMateToken>, priority: Int = 40): List<Span> {
        if (tokens.isEmpty()) return emptyList()
        val spans = ArrayList<Span>(tokens.size)
        for (token in tokens) {
            val style = scopeToSpanStyle(token.scope)
            if (style != SpanStyle.Default) {
                spans.add(
                    Span(
                        startColumn = token.startCol,
                        endColumn = token.endCol,
                        style = style,
                        priority = priority
                    )
                )
            }
        }
        return spans
    }
}
