package org.cosmicide.core.editor.completion

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState

/**
 * Manages active code completion suggestions, incremental prefix filtering,
 * navigation, and insertion for an [EditorState].
 */
class CompletionManager(private val state: EditorState) {

    var rawItems by mutableStateOf<List<CompletionItem>>(emptyList())
        private set

    var filteredItems by mutableStateOf<List<CompletionItem>>(emptyList())
        private set

    var selectedIndex by mutableIntStateOf(0)
        private set

    var isVisible by mutableStateOf(false)
        private set

    var prefix by mutableStateOf("")
        private set

    var anchorPosition by mutableStateOf<TextPosition?>(null)
        private set

    fun show(items: List<CompletionItem>, position: TextPosition = state.cursorPosition) {
        rawItems = items
        anchorPosition = position
        updatePrefixAndFilter()
    }

    fun dismiss() {
        isVisible = false
        filteredItems = emptyList()
        selectedIndex = 0
        prefix = ""
        anchorPosition = null
    }

    fun selectNext() {
        if (filteredItems.isNotEmpty()) {
            selectedIndex = (selectedIndex + 1) % filteredItems.size
        }
    }

    fun selectPrevious() {
        if (filteredItems.isNotEmpty()) {
            selectedIndex = if (selectedIndex - 1 < 0) filteredItems.size - 1 else selectedIndex - 1
        }
    }

    fun selectIndex(index: Int) {
        if (index in filteredItems.indices) {
            selectedIndex = index
        }
    }

    fun updateResolvedItem(updatedItem: CompletionItem) {
        val idx = filteredItems.indexOfFirst { it.label == updatedItem.label && it.kind == updatedItem.kind }
        if (idx >= 0) {
            val list = filteredItems.toMutableList()
            list[idx] = updatedItem
            filteredItems = list
        }
    }

    fun onCursorOrBufferChanged() {
        if (!isVisible) return
        updatePrefixAndFilter()
    }

    fun applySelected(): Boolean {
        val item = filteredItems.getOrNull(selectedIndex) ?: return false
        applyItem(item)
        return true
    }

    fun applyItem(item: CompletionItem) {
        val anchor = anchorPosition ?: state.cursorPosition
        val cursor = state.cursorPosition

        // If prefix starts before cursor on same line
        val startCol = anchor.column.coerceAtMost(cursor.column)
        val replaceRange = TextRange(
            TextPosition(cursor.line, startCol),
            cursor
        )

        val textToInsert = item.insertText ?: item.label
        if (item.onInsert != null) {
            item.onInsert.invoke(state, item)
        } else {
            val isCallable = item.kind == CompletionItemKind.Method ||
                    item.kind == CompletionItemKind.Function ||
                    item.kind == CompletionItemKind.Constructor ||
                    (!item.signature.isNullOrEmpty() && item.signature.startsWith("("))
            val lineText = if (cursor.line in 0 until state.buffer.lineCount) state.buffer.getLine(cursor.line) else ""
            val textAfter = if (cursor.column < lineText.length) lineText.substring(cursor.column).trimStart() else ""
            val needsParens = isCallable && !textToInsert.contains('(') && !textAfter.startsWith("(")

            val finalInsert = if (needsParens) "$textToInsert()" else textToInsert
            state.buffer.replace(replaceRange, finalInsert)
            val cursorOffset = if (needsParens) {
                val hasParams = !item.signature.isNullOrBlank() &&
                        item.signature.trim() != "()" &&
                        item.signature.trim() != "( )"
                if (hasParams || item.signature.isNullOrBlank()) finalInsert.length - 1 else finalInsert.length
            } else {
                finalInsert.length
            }
            val newCursorPos = TextPosition(cursor.line, startCol + cursorOffset)
            state.setCursor(newCursorPos)
        }

        dismiss()
    }

    private fun updatePrefixAndFilter() {
        val anchor = anchorPosition ?: state.cursorPosition
        val cursor = state.cursorPosition

        if (cursor.line !in 0 until state.buffer.lineCount ||
            cursor.line != anchor.line ||
            cursor.column < anchor.column
        ) {
            dismiss()
            return
        }

        val lineText = state.buffer.getLine(cursor.line)
        if (anchor.column !in 0..lineText.length || cursor.column !in anchor.column..lineText.length) {
            dismiss()
            return
        }
        prefix = lineText.substring(anchor.column, cursor.column)

        val filtered = if (prefix.isEmpty()) {
            rawItems
        } else {
            rawItems.filter { item ->
                val target = item.filterText ?: item.label
                target.contains(prefix, ignoreCase = true)
            }.sortedWith(
                compareBy<CompletionItem> { item ->
                    val target = item.filterText ?: item.label
                    if (target.startsWith(prefix, ignoreCase = true)) 0 else 1
                }.thenByDescending { it.priority }
                    .thenBy { it.sortText ?: it.label }
            )
        }

        filteredItems = filtered
        val preselectedIdx = filtered.indexOfFirst { it.isPreselected }
        selectedIndex = if (preselectedIdx >= 0) preselectedIdx else 0
        isVisible = filtered.isNotEmpty()
    }
}
