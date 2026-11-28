package org.cosmicide.core.editor.diagnostic

import androidx.compose.runtime.Immutable
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import java.util.UUID

enum class DiagnosticSeverity {
    Error,
    Warning,
    Information,
    Hint
}

@Immutable
data class DiagnosticAction(
    val title: String,
    val isPreferred: Boolean = false,
    val apply: (EditorState) -> Unit
)

/**
 * Represents a code diagnostic (error, warning, info, hint) with optional quick fixes.
 */
@Immutable
data class DiagnosticItem(
    val id: String = UUID.randomUUID().toString(),
    val range: TextRange,
    val message: String,
    val severity: DiagnosticSeverity = DiagnosticSeverity.Error,
    val source: String? = null,
    val code: String? = null,
    val actions: List<DiagnosticAction> = emptyList(),
    val associatedText: String = ""
)
