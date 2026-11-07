/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import org.eclipse.tm4e.core.internal.grammar.ScopeStack
import org.eclipse.tm4e.core.internal.theme.Theme
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves LSP semantic tokens to Sora Editor [TextStyle]s.
 *
 * Automatically matches token types and modifiers against the active TextMate theme scopes
 * so semantic token colors seamlessly match the selected TextMate color scheme, falling back
 * to standard [EditorColorScheme] colors when no theme rule is present.
 */
class SemanticColorMapper(
    val colorSchemeSupplier: () -> EditorColorScheme? = { null },
    val themeSupplier: (() -> Theme?)? = null,
    private val customTypeColors: Map<String, Int> = emptyMap(),
) {
    private val cache = ConcurrentHashMap<String, Long>()

    init {
        runCatching {
            ThemeRegistry.getInstance().addListener {
                clearCache()
            }
        }
    }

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

        val isDeprecated = token.hasModifier("deprecated", legendModifiers)
        val isStatic = token.hasModifier("static", legendModifiers)
        val isDeclaration = token.hasModifier("declaration", legendModifiers)
        val isReadonly = token.hasModifier("readonly", legendModifiers)

        val colorId = customTypeColors[token.tokenType]
            ?: resolveTextMateColorId(token.tokenType, isReadonly, isDeclaration)
            ?: defaultColorIdForType(token.tokenType, isReadonly)

        val bold = isDeclaration && (token.tokenType == "class" || token.tokenType == "function" || token.tokenType == "method")
        val italic = isStatic || (token.tokenType == "parameter")
        val strikeThrough = isDeprecated

        val style = TextStyle.makeStyle(
            colorId,
            0,
            bold,
            italic,
            strikeThrough
        )

        cache[cacheKey] = style
        return style
    }

    private fun getActiveTheme(): Theme? {
        themeSupplier?.invoke()?.let { return it }
        val scheme = colorSchemeSupplier()
        if (scheme is TextMateColorScheme) {
            runCatching {
                val field = TextMateColorScheme::class.java.getDeclaredField("theme")
                field.isAccessible = true
                val theme = field.get(scheme) as? Theme
                if (theme != null) return theme
            }
        }
        return runCatching {
            ThemeRegistry.getInstance().currentThemeModel?.theme
        }.getOrNull()
    }

    private fun resolveTextMateColorId(
        tokenType: String,
        isReadonly: Boolean,
        isDeclaration: Boolean
    ): Int? {
        val theme = getActiveTheme() ?: return null
        val scopes = textMateScopesForType(tokenType, isReadonly, isDeclaration)
        for (scope in scopes) {
            val matched = runCatching { theme.match(ScopeStack.from(scope)) }.getOrNull()
            if (matched != null && matched.foregroundId > 0) {
                // In Sora TextMateColorScheme, indices >= 255 map to theme.getColor(index - 255)
                return matched.foregroundId + 255
            }
        }
        return null
    }

    private fun textMateScopesForType(
        tokenType: String,
        isReadonly: Boolean,
        isDeclaration: Boolean
    ): List<String> {
        return when (tokenType) {
            "class" -> if (isDeclaration) {
                listOf(
                    "entity.name.type.class",
                    "entity.name.class",
                    "entity.name.type",
                    "support.class"
                )
            } else {
                listOf(
                    "support.class",
                    "entity.name.type.class",
                    "entity.name.class",
                    "entity.name.type"
                )
            }

            "type", "struct" -> listOf(
                "entity.name.type.struct",
                "entity.name.type",
                "support.type",
                "storage.type"
            )

            "interface" -> listOf(
                "entity.name.type.interface",
                "entity.name.type",
                "support.type"
            )

            "enum" -> listOf(
                "entity.name.type.enum",
                "entity.name.type",
                "support.type"
            )

            "typeParameter" -> listOf(
                "entity.name.type.parameter",
                "variable.parameter.type",
                "entity.name.type"
            )

            "function" -> listOf(
                "entity.name.function",
                "support.function"
            )

            "method" -> listOf(
                "entity.name.function.member",
                "entity.name.function",
                "support.function"
            )

            "macro" -> listOf(
                "entity.name.function.preprocessor",
                "entity.name.other.preprocessor",
                "meta.preprocessor",
                "entity.name.function"
            )

            "variable" -> if (isReadonly) {
                listOf(
                    "variable.other.constant",
                    "constant.other",
                    "variable.other",
                    "variable"
                )
            } else {
                listOf(
                    "variable.other.readwrite",
                    "variable.other",
                    "variable"
                )
            }

            "parameter" -> listOf(
                "variable.parameter",
                "variable.other"
            )

            "property" -> listOf(
                "variable.other.property",
                "variable.other.member",
                "variable.other"
            )

            "enumMember" -> listOf(
                "variable.other.enummember",
                "constant.other",
                "variable.other"
            )

            "event" -> listOf(
                "variable.other.event",
                "variable.other"
            )

            "modifier" -> listOf(
                "storage.modifier",
                "keyword"
            )

            "keyword" -> listOf(
                "keyword.control",
                "keyword"
            )

            "comment" -> listOf(
                "comment.block",
                "comment.line",
                "comment"
            )

            "string" -> listOf(
                "string.quoted",
                "string"
            )

            "number" -> listOf(
                "constant.numeric"
            )

            "regexp" -> listOf(
                "string.regexp",
                "string"
            )

            "operator" -> listOf(
                "keyword.operator"
            )

            "decorator" -> listOf(
                "meta.decorator",
                "entity.name.function.decorator",
                "annotation"
            )

            "namespace" -> listOf(
                "entity.name.namespace",
                "support.module"
            )

            else -> emptyList()
        }
    }

    private fun defaultColorIdForType(tokenType: String, isReadonly: Boolean = false): Int {
        if (isReadonly && tokenType == "variable") {
            return EditorColorScheme.LITERAL
        }
        return when (tokenType) {
            "type", "class", "interface", "enum", "struct", "typeParameter" -> EditorColorScheme.IDENTIFIER_NAME
            "function", "method" -> EditorColorScheme.FUNCTION_NAME
            "macro" -> EditorColorScheme.ANNOTATION
            "variable", "parameter" -> EditorColorScheme.IDENTIFIER_VAR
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
