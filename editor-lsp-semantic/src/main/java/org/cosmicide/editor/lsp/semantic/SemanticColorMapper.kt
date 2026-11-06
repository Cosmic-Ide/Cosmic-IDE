/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves LSP semantic tokens directly to Sora Editor [TextStyle]s using Sora's native [EditorColorScheme].
 *
 * Fully decoupled from TextMate grammars and tm4e theme parsers, making token-to-color resolution
 * instantaneous with zero parsing overhead.
 */
class SemanticColorMapper(
    val colorSchemeSupplier: () -> EditorColorScheme? = { null },
    private val customTypeColors: Map<String, Int> = emptyMap(),
) {
    private val cache = ConcurrentHashMap<String, Long>()

    /**
     * Clears cached style resolutions (e.g. when editor color scheme changes).
     */
    fun clearCache() {
        cache.clear()
    }

    /**
     * Resolves the Sora [TextStyle] for the given [SemanticToken].
     */
    fun resolveStyle(
        token: SemanticToken,
        legendModifiers: List<String> = SemanticTokensDecoder.DEFAULT_TOKEN_MODIFIERS
    ): Long {
        val cacheKey = "${token.tokenType}:${token.tokenModifiers}"
        val cached = cache[cacheKey]
        if (cached != null) return cached

        val colorId = customTypeColors[token.tokenType] ?: defaultColorIdForType(token.tokenType)

        val isDeprecated = token.hasModifier("deprecated", legendModifiers)
        val isStatic = token.hasModifier("static", legendModifiers)
        val isDeclaration = token.hasModifier("declaration", legendModifiers)
        val isReadonly = token.hasModifier("readonly", legendModifiers)

        val bold = isDeclaration && (token.tokenType == "class" || token.tokenType == "function" || token.tokenType == "method")
        val italic = isStatic || (token.tokenType == "parameter")
        val strikeThrough = isDeprecated

        // When readonly variable, use literal color if available
        val effectiveColorId = if (isReadonly && token.tokenType == "variable") {
            EditorColorScheme.LITERAL
        } else {
            colorId
        }

        val style = TextStyle.makeStyle(
            effectiveColorId,
            0,
            bold,
            italic,
            strikeThrough
        )

        cache[cacheKey] = style
        return style
    }

    private fun defaultColorIdForType(tokenType: String): Int {
        return when (tokenType) {
            "type", "class", "interface", "enum", "struct", "typeParameter" -> EditorColorScheme.IDENTIFIER_NAME
            "function", "method" -> EditorColorScheme.FUNCTION_NAME
            "macro" -> EditorColorScheme.ANNOTATION
            "variable" -> EditorColorScheme.IDENTIFIER_VAR
            "parameter" -> EditorColorScheme.IDENTIFIER_VAR
            "property" -> EditorColorScheme.ATTRIBUTE_NAME
            "enumMember" -> EditorColorScheme.LITERAL
            "keyword", "modifier" -> EditorColorScheme.KEYWORD
            "comment" -> EditorColorScheme.COMMENT
            "string", "number" -> EditorColorScheme.LITERAL
            "operator" -> EditorColorScheme.OPERATOR
            "decorator" -> EditorColorScheme.ANNOTATION
            else -> EditorColorScheme.TEXT_NORMAL
        }
    }
}
