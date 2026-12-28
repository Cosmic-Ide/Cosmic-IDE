package org.cosmicide.core.editor.lsp

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.cosmicide.core.editor.span.Span
import org.cosmicide.core.editor.span.SpanManager
import org.cosmicide.core.editor.span.SpanStyle
import org.eclipse.lsp4j.SemanticTokens
import org.eclipse.lsp4j.SemanticTokensLegend

/**
 * Decodes 5-tuple delta-encoded LSP semantic tokens and applies them to the SpanManager.
 */
object LspSemanticTokensAdapter {

    const val BASELINE_LEXICAL_PRIORITY = 40
    const val SEMANTIC_TOKENS_PRIORITY = 50

    @Volatile
    var customStyleProvider: ((type: String) -> SpanStyle?)? = null

    fun applySemanticTokens(
        tokens: SemanticTokens,
        legend: SemanticTokensLegend?,
        spanManager: SpanManager,
        priority: Int = SEMANTIC_TOKENS_PRIORITY
    ) {
        val data = tokens.data ?: return
        if (data.isEmpty()) {
            spanManager.clearSpansWithPriority(priority)
            return
        }
        if (data.size % 5 != 0) return

        val tokenTypes = legend?.tokenTypes ?: DEFAULT_TOKEN_TYPES

        var currentLine = 0
        var currentColumn = 0

        val lineSpans = HashMap<Int, MutableList<Span>>()

        var i = 0
        while (i < data.size) {
            val deltaLine = data[i]
            val deltaStartChar = data[i + 1]
            val length = data[i + 2]
            val tokenTypeIdx = data[i + 3]
            // val tokenModifiers = data[i + 4]

            if (deltaLine != 0) {
                currentLine += deltaLine
                currentColumn = deltaStartChar
            } else {
                currentColumn += deltaStartChar
            }

            val typeName = tokenTypes.getOrNull(tokenTypeIdx) ?: "variable"
            val style = styleForTokenType(typeName)
            if (style != SpanStyle.Default && length > 0) {
                val span = Span(
                    startColumn = currentColumn,
                    endColumn = currentColumn + length,
                    style = style,
                    priority = priority
                )
                lineSpans.getOrPut(currentLine) { ArrayList() }.add(span)
            }
            i += 5
        }

        spanManager.setPrioritySpans(priority, lineSpans)
    }

    private fun styleForTokenType(type: String): SpanStyle {
        customStyleProvider?.invoke(type)?.let { return it }
        return when (type) {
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

    internal val DEFAULT_TOKEN_TYPES = listOf(
        "namespace", "type", "class", "enum", "interface", "struct",
        "typeParameter", "parameter", "variable", "property", "enumMember",
        "event", "function", "method", "macro", "keyword", "modifier",
        "comment", "string", "number", "regexp", "operator", "decorator"
    )
}
