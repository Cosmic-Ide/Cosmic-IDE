package org.cosmicide.core.editor.lsp

import androidx.compose.ui.graphics.Color
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.span.SpanManager
import org.cosmicide.core.editor.span.SpanStyle
import org.cosmicide.core.editor.span.SquiggleStyle
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.jsonrpc.messages.Either

/**
 * Maps LSP diagnostics to squiggled spans in the Compose editor's [SpanManager].
 */
object LspDiagnosticAdapter {

    const val DIAGNOSTIC_PRIORITY = 100

    fun clearDiagnostics(spanManager: SpanManager) {
        spanManager.clearSpansWithPriority(DIAGNOSTIC_PRIORITY)
    }

    fun applyDiagnostics(diagnostics: List<Diagnostic>, spanManager: SpanManager) {
        for (diag in diagnostics) {
            val range = diag.range ?: continue
            val style = when (diag.severity) {
                DiagnosticSeverity.Error -> SpanStyle(
                    squiggleColor = Color(0xFFF38BA8), // Red
                    squiggleStyle = SquiggleStyle.Wave
                )
                DiagnosticSeverity.Warning -> SpanStyle(
                    squiggleColor = Color(0xFFFAB387), // Peach/Yellow
                    squiggleStyle = SquiggleStyle.Wave
                )
                DiagnosticSeverity.Information -> SpanStyle(
                    squiggleColor = Color(0xFF89B4FA), // Blue
                    squiggleStyle = SquiggleStyle.Solid
                )
                DiagnosticSeverity.Hint -> SpanStyle(
                    squiggleColor = Color(0xFF9399B2), // Grey
                    squiggleStyle = SquiggleStyle.Dotted
                )
                else -> SpanStyle(
                    squiggleColor = Color(0xFFF38BA8),
                    squiggleStyle = SquiggleStyle.Wave
                )
            }

            val textRange = TextRange(
                TextPosition(range.start.line, range.start.character),
                TextPosition(range.end.line, range.end.character)
            )

            spanManager.addRangeSpan(textRange, style, priority = DIAGNOSTIC_PRIORITY)
        }
    }

    fun findDiagnosticAt(diagnostics: List<Diagnostic>, line: Int, column: Int): Diagnostic? {
        return diagnostics.firstOrNull { diag ->
            val range = diag.range ?: return@firstOrNull false
            val start = range.start
            val end = range.end
            when {
                line < start.line || line > end.line -> false
                line == start.line && line == end.line -> column in start.character..end.character
                line == start.line -> column >= start.character
                line == end.line -> column <= end.character
                else -> true
            }
        }
    }

    fun extractMessage(diagnostic: Diagnostic): String {
        val m: Any? = diagnostic.message
        if (m is String) return m
        if (m is Either<*, *>) {
            return (m.left ?: m.right)?.toString() ?: ""
        }
        return m?.toString() ?: ""
    }

    fun toDiagnosticItem(
        diagnostic: Diagnostic,
        actions: List<org.cosmicide.core.editor.diagnostic.DiagnosticAction> = emptyList(),
        associatedText: String = ""
    ): org.cosmicide.core.editor.diagnostic.DiagnosticItem {
        val range = diagnostic.range ?: org.eclipse.lsp4j.Range(
            org.eclipse.lsp4j.Position(0, 0),
            org.eclipse.lsp4j.Position(0, 0)
        )
        val severity = when (diagnostic.severity) {
            DiagnosticSeverity.Error -> org.cosmicide.core.editor.diagnostic.DiagnosticSeverity.Error
            DiagnosticSeverity.Warning -> org.cosmicide.core.editor.diagnostic.DiagnosticSeverity.Warning
            DiagnosticSeverity.Information -> org.cosmicide.core.editor.diagnostic.DiagnosticSeverity.Information
            DiagnosticSeverity.Hint -> org.cosmicide.core.editor.diagnostic.DiagnosticSeverity.Hint
            else -> org.cosmicide.core.editor.diagnostic.DiagnosticSeverity.Error
        }
        val textRange = TextRange(
            TextPosition(range.start.line, range.start.character),
            TextPosition(range.end.line, range.end.character)
        )
        val codeStr = diagnostic.code?.let { if (it.isLeft) it.left else it.right?.toString() }
        return org.cosmicide.core.editor.diagnostic.DiagnosticItem(
            range = textRange,
            message = extractMessage(diagnostic),
            severity = severity,
            source = diagnostic.source,
            code = codeStr,
            actions = actions,
            associatedText = associatedText
        )
    }
}
