package org.cosmicide.core.editor.completion

import androidx.compose.runtime.Immutable
import org.cosmicide.core.editor.state.EditorState

enum class CompletionItemKind {
    Text,
    Method,
    Function,
    Constructor,
    Field,
    Variable,
    Class,
    Interface,
    Module,
    Property,
    Unit,
    Value,
    Enum,
    Keyword,
    Snippet,
    Color,
    File,
    Reference,
    Folder,
    EnumMember,
    Constant,
    Struct,
    Event,
    Operator,
    TypeParameter
}

/**
 * Represents a single code completion suggestion with rich parameter, signature,
 * deprecation, and documentation info.
 */
@Immutable
data class CompletionItem(
    val label: String,
    val kind: CompletionItemKind = CompletionItemKind.Text,
    val detail: String? = null,
    val signature: String? = null,
    val returnType: String? = null,
    val originModule: String? = null,
    val isDeprecated: Boolean = false,
    val isPreselected: Boolean = false,
    val isSnippet: Boolean = false,
    val documentation: String? = null,
    val insertText: String? = null,
    val filterText: String? = null,
    val sortText: String? = null,
    val priority: Int = 0,
    val rawLspItem: Any? = null,
    val onInsert: ((state: EditorState, item: CompletionItem) -> Unit)? = null
)
