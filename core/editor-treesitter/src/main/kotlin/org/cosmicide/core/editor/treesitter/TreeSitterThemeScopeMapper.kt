/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.treesitter

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.cosmicide.core.editor.span.SpanStyle
import org.cosmicide.core.editor.syntax.textmate.styleForTreeSitterCapture
import org.cosmicide.core.editor.theme.EditorTheme

/**
 * Resolves Tree-sitter query capture names (e.g., `@keyword`, `@function.method`, `@string.escape`)
 * into editor [SpanStyle]s styled appropriately for the active [EditorTheme].
 */
object TreeSitterThemeScopeMapper {

    /**
     * Optional custom style provider lambda for plugins or custom theme overrides.
     */
    var customStyleProvider: ((captureName: String, isDark: Boolean) -> SpanStyle?)? = null

    /**
     * Resolves a capture name to a [SpanStyle] using theme heuristics and hierarchical scope fallback.
     */
    fun resolveStyle(captureName: String, theme: EditorTheme): SpanStyle {
        val cleanName = captureName.trimStart('@')
        val isDark = isThemeDark(theme)

        // 1. Check custom plugin override
        customStyleProvider?.invoke(cleanName, isDark)?.let { return it }

        // 2. Honor scope colors supplied by a user-provided TextMate theme
        theme.styleForTreeSitterCapture(cleanName)?.let { return it }

        // 3. Hierarchical scope matching (e.g., "keyword.control.conditional" -> "keyword.control" -> "keyword")
        var scope = cleanName
        while (scope.isNotEmpty()) {
            val style = matchDirectScope(scope, theme, isDark)
            if (style != null) return style
            val lastDot = scope.lastIndexOf('.')
            if (lastDot < 0) break
            scope = scope.substring(0, lastDot)
        }

        return SpanStyle(color = theme.text)
    }

    private fun matchDirectScope(scope: String, theme: EditorTheme, isDark: Boolean): SpanStyle? {
        val palette = resolveColorPalette(isDark)

        return when (scope) {
            // Keywords
            "keyword", "keyword.control", "keyword.coroutine", "keyword.function",
            "keyword.operator", "keyword.return", "keyword.type", "include", "conditional", "repeat" ->
                SpanStyle(color = palette.keyword, fontWeight = FontWeight.Bold)

            // Functions & Methods
            "function", "function.method", "function.call", "function.builtin", "function.macro", "method" ->
                SpanStyle(color = palette.function)

            // Types, Classes, Structs, Enums, Interfaces
            "type", "type.builtin", "type.qualifier", "type.definition", "class", "interface", "struct", "enum" ->
                SpanStyle(color = palette.type)

            // Strings & Characters
            "string", "string.special", "string.escape", "string.regex", "character", "character.special" ->
                SpanStyle(color = palette.string)

            // Comments & Documentation
            "comment", "comment.documentation", "comment.block", "comment.line" ->
                SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic)

            // Numbers & Booleans
            "number", "float", "boolean" ->
                SpanStyle(color = palette.number)

            // Constants
            "constant", "constant.builtin", "constant.macro" ->
                SpanStyle(color = palette.constant, fontWeight = FontWeight.SemiBold)

            // Variables, Parameters & Fields
            "variable.parameter", "parameter" ->
                SpanStyle(color = palette.parameter)
            "property", "field", "variable.member" ->
                SpanStyle(color = palette.property)
            "variable.builtin" ->
                SpanStyle(color = palette.variableBuiltin, fontStyle = FontStyle.Italic)
            "variable" ->
                SpanStyle(color = theme.text)

            // Operators & Punctuation
            "operator" ->
                SpanStyle(color = palette.operator)
            "punctuation.bracket", "punctuation.delimiter", "punctuation.special" ->
                SpanStyle(color = palette.punctuation)

            // Annotations, Decorators & Attributes
            "attribute", "decorator", "annotation", "label" ->
                SpanStyle(color = palette.annotation)

            // Markup & Tags (HTML, XML, Markdown)
            "tag", "tag.delimiter" ->
                SpanStyle(color = palette.keyword)
            "tag.attribute" ->
                SpanStyle(color = palette.property)
            "text.title", "markup.heading", "title" ->
                SpanStyle(color = palette.keyword, fontWeight = FontWeight.Bold)
            "text.literal", "markup.raw", "markup.raw.block", "markup.raw.inline" ->
                SpanStyle(color = palette.string)
            "text.uri", "markup.link.url", "markup.link" ->
                SpanStyle(color = palette.type, textDecoration = TextDecoration.Underline)
            "text.reference", "markup.link.label" ->
                SpanStyle(color = palette.constant)
            "text.emphasis", "markup.italic" ->
                SpanStyle(color = theme.text, fontStyle = FontStyle.Italic)
            "text.strong", "markup.bold" ->
                SpanStyle(color = theme.text, fontWeight = FontWeight.Bold)
            "markup.list", "markup.quote" ->
                SpanStyle(color = palette.comment)
            "none" ->
                SpanStyle.Default

            else -> null
        }
    }

    private fun isThemeDark(theme: EditorTheme): Boolean {
        // Luminance calculation: 0.299 R + 0.587 G + 0.114 B
        val bg = theme.background
        val lum = 0.299f * bg.red + 0.587f * bg.green + 0.114f * bg.blue
        return lum < 0.5f
    }

    private fun resolveColorPalette(isDark: Boolean): SyntaxColorPalette {
        return if (isDark) {
            SyntaxColorPalette(
                keyword = Color(0xFFCC7832),       // JetBrains Darcula orange
                function = Color(0xFFFFC66D),      // Golden yellow
                type = Color(0xFF6897BB),          // Teal / soft blue
                string = Color(0xFF6A8759),        // Soft green
                comment = Color(0xFF808080),       // Muted gray
                number = Color(0xFF6897BB),        // Cyan / light blue
                constant = Color(0xFF9876AA),      // Violet purple
                parameter = Color(0xFFA9B7C6),     // Off-white / light slate
                property = Color(0xFF9876AA),      // Purple
                variableBuiltin = Color(0xFFCC7832),
                operator = Color(0xFFA9B7C6),
                punctuation = Color(0xFFA9B7C6),
                annotation = Color(0xFFBBB529)     // Gold yellow
            )
        } else {
            SyntaxColorPalette(
                keyword = Color(0xFF000080),       // Deep navy
                function = Color(0xFF00627A),      // Deep teal
                type = Color(0xFF267F99),          // Blue
                string = Color(0xFF008000),        // Forest green
                comment = Color(0xFF808080),       // Gray
                number = Color(0xFF0000FF),        // Blue
                constant = Color(0xFF660E7A),      // Purple
                parameter = Color(0xFF2B2B2B),
                property = Color(0xFF660E7A),
                variableBuiltin = Color(0xFF000080),
                operator = Color(0xFF333333),
                punctuation = Color(0xFF333333),
                annotation = Color(0xFF808000)     // Olive
            )
        }
    }

    private data class SyntaxColorPalette(
        val keyword: Color,
        val function: Color,
        val type: Color,
        val string: Color,
        val comment: Color,
        val number: Color,
        val constant: Color,
        val parameter: Color,
        val property: Color,
        val variableBuiltin: Color,
        val operator: Color,
        val punctuation: Color,
        val annotation: Color
    )
}
