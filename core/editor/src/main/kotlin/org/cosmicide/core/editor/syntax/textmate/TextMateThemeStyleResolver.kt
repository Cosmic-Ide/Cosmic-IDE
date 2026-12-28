/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.span.SpanStyle
import org.cosmicide.core.editor.theme.EditorTheme
import java.util.Locale

/** Converts parsed TextMate scope rules into the editor theme and style lookups. */
fun TextMateTheme.toEditorTheme(preferDark: Boolean = true): EditorTheme {
    val parsedBackground = TextMateThemeParser.parseColor(globalSettings["background"])
    val themePrefersDark = when (globalSettings["type"]) {
        "light" -> false
        "dark" -> true
        else -> preferDark
    }
    val fallback = if (parsedBackground?.let(::isDark) ?: themePrefersDark) {
        EditorTheme.CosmicDark
    } else {
        EditorTheme.CosmicLight
    }

    val background = parsedBackground ?: fallback.background
    val foreground = TextMateThemeParser.parseColor(globalSettings["foreground"]) ?: fallback.text

    return EditorTheme(
        name = name,
        background = background,
        text = foreground,
        gutterBackground = TextMateThemeParser.parseColor(globalSettings["gutter.background"])
            ?: blend(background, foreground, 0.08f),
        gutterText = TextMateThemeParser.parseColor(globalSettings["gutter.foreground"])
            ?: foreground.copy(alpha = 0.6f),
        gutterActiveText = foreground,
        currentLineBackground = TextMateThemeParser.parseColor(globalSettings["linehighlight"])
            ?: foreground.copy(alpha = 0.08f),
        selectionColor = TextMateThemeParser.parseColor(globalSettings["selection"])
            ?: foreground.copy(alpha = 0.22f),
        cursorColor = TextMateThemeParser.parseColor(globalSettings["caret"]) ?: foreground,
        indentGuideColor = TextMateThemeParser.parseColor(globalSettings["indentguide"])
            ?: foreground.copy(alpha = 0.18f),
        bracketMatchColor = TextMateThemeParser.parseColor(globalSettings["bracketmatch"])
            ?: scopeStyles.styleForScope("punctuation")?.color
                ?.takeIf { it != Color.Unspecified }
                ?.copy(alpha = 0.35f)
                ?: foreground.copy(alpha = 0.25f),
        foldChevronColor = TextMateThemeParser.parseColor(globalSettings["foldchevron"])
            ?: scopeStyles.styleForScope("keyword")?.color
                ?.takeIf { it != Color.Unspecified }
                ?: foreground,
        textStyle = TextStyle(
            color = foreground,
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp,
        ),
        syntaxStyles = scopeStyles.toMap(),
    )
}

/** Resolves a TextMate scope against the active theme using longest-prefix matching. */
fun EditorTheme.styleForScope(scope: String): SpanStyle? = syntaxStyles.styleForScope(scope)

/** Resolves a Tree-sitter capture (e.g. `@function.method`) to a TextMate theme style. */
fun EditorTheme.styleForTreeSitterCapture(capture: String): SpanStyle? {
    val name = capture.trim().removePrefix("@").lowercase(Locale.ROOT)
    return syntaxStyles.styleForScope(name)
        ?: syntaxStyles.styleForAliases(name, TREE_SITTER_SCOPE_ALIASES)
}

/** Resolves an LSP semantic token type to a TextMate theme style. */
fun EditorTheme.styleForSemanticToken(type: String): SpanStyle? {
    val name = type.trim().removePrefix("@").lowercase(Locale.ROOT)
    return syntaxStyles.styleForScope(name)
        ?: syntaxStyles.styleForAliases(name, SEMANTIC_SCOPE_ALIASES)
}

private fun Map<String, SpanStyle>.styleForScope(scope: String): SpanStyle? {
    if (isEmpty()) return null
    val target = scope.trim().removePrefix("@").lowercase(Locale.ROOT)
    var bestSelector: String? = null
    var bestScore = -1
    for ((selector, style) in this) {
        val score = when {
            target == selector -> 1000 + selector.length
            target.startsWith("$selector.") -> selector.length
            else -> continue
        }
        if (score > bestScore) {
            bestScore = score
            bestSelector = selector
        }
    }
    return bestSelector?.let(::get)
}

private fun Map<String, SpanStyle>.styleForAliases(
    name: String,
    aliases: Map<String, List<String>>,
): SpanStyle? {
    var candidate = name.trim().removePrefix("@").lowercase(Locale.ROOT)
    while (candidate.isNotEmpty()) {
        aliases[candidate]?.let { scopes ->
            for (scope in scopes) {
                styleForScope(scope)?.let { return it }
            }
        }
        val lastDot = candidate.lastIndexOf('.')
        if (lastDot < 0) break
        candidate = candidate.substring(0, lastDot)
    }
    return null
}

private fun isDark(color: Color): Boolean =
    0.299f * color.red + 0.587f * color.green + 0.114f * color.blue < 0.5f

private fun blend(background: Color, foreground: Color, amount: Float): Color = Color(
    alpha = background.alpha,
    red = background.red + (foreground.red - background.red) * amount,
    green = background.green + (foreground.green - background.green) * amount,
    blue = background.blue + (foreground.blue - background.blue) * amount,
)

private val TREE_SITTER_SCOPE_ALIASES = mapOf(
    "keyword" to listOf("keyword", "storage"),
    "function" to listOf("entity.name.function", "support.function"),
    "function.method" to listOf("entity.name.function", "support.function"),
    "function.builtin" to listOf("support.function", "entity.name.function"),
    "method" to listOf("entity.name.function", "support.function"),
    "type" to listOf("entity.name.type", "support.type"),
    "type.builtin" to listOf("support.type", "entity.name.type"),
    "class" to listOf("entity.name.type", "support.class"),
    "interface" to listOf("entity.name.type", "support.class"),
    "struct" to listOf("entity.name.type", "support.class"),
    "enum" to listOf("entity.name.type", "support.class"),
    "string" to listOf("string"),
    "string.escape" to listOf("constant.character.escape"),
    "character" to listOf("constant.character", "string"),
    "comment" to listOf("comment"),
    "number" to listOf("constant.numeric"),
    "float" to listOf("constant.numeric"),
    "boolean" to listOf("constant.language"),
    "constant" to listOf("constant"),
    "parameter" to listOf("variable.parameter"),
    "property" to listOf("variable.other.property", "entity.other.attribute-name"),
    "field" to listOf("variable.other.property"),
    "variable.member" to listOf("variable.other.property"),
    "variable.builtin" to listOf("variable.language", "support.variable"),
    "operator" to listOf("keyword.operator"),
    "punctuation.bracket" to listOf("punctuation.definition.bracket", "punctuation"),
    "punctuation.delimiter" to listOf("punctuation", "punctuation.separator"),
    "attribute" to listOf("entity.other.attribute-name"),
    "annotation" to listOf("entity.other.attribute-name"),
    "tag" to listOf("entity.name.tag"),
    "tag.attribute" to listOf("entity.other.attribute-name"),
    "text.title" to listOf("markup.heading", "entity.name.section", "keyword"),
    "markup.heading" to listOf("markup.heading", "entity.name.section", "keyword"),
    "text.literal" to listOf("markup.raw", "markup.inline.raw", "string"),
    "markup.raw" to listOf("markup.raw", "markup.inline.raw", "string"),
    "text.uri" to listOf("markup.underline.link", "string.other.link", "support.type"),
    "markup.link" to listOf("markup.underline.link", "string.other.link", "support.type"),
    "text.reference" to listOf("string.other.link.title", "constant"),
    "text.emphasis" to listOf("markup.italic"),
    "text.strong" to listOf("markup.bold"),
)

private val SEMANTIC_SCOPE_ALIASES = mapOf(
    "keyword" to listOf("keyword", "storage"),
    "modifier" to listOf("storage.modifier"),
    "function" to listOf("entity.name.function", "support.function"),
    "method" to listOf("entity.name.function", "support.function"),
    "decorator" to listOf("entity.name.section", "meta.decorator"),
    "macro" to listOf("meta.preprocessor", "support.function"),
    "type" to listOf("entity.name.type", "support.type"),
    "class" to listOf("entity.name.type", "support.class"),
    "enum" to listOf("entity.name.type", "support.class"),
    "interface" to listOf("entity.name.type", "support.class"),
    "struct" to listOf("entity.name.type", "support.class"),
    "typeparameter" to listOf("entity.name.type", "support.type"),
    "namespace" to listOf("entity.name.namespace", "support.class"),
    "module" to listOf("entity.name.namespace", "support.class"),
    "string" to listOf("string"),
    "regexp" to listOf("string.regexp", "constant.character.escape"),
    "number" to listOf("constant.numeric"),
    "comment" to listOf("comment"),
    "enummember" to listOf("constant", "constant.language"),
    "constant" to listOf("constant"),
    "parameter" to listOf("variable.parameter"),
    "variable" to listOf("variable"),
    "property" to listOf("variable.other.property", "entity.other.attribute-name"),
    "event" to listOf("entity.name.function"),
    "operator" to listOf("keyword.operator"),
)
