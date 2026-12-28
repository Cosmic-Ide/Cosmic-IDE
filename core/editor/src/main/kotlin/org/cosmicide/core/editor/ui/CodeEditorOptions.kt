package org.cosmicide.core.editor.ui

import androidx.compose.runtime.Immutable
import org.cosmicide.core.editor.key.EditorKeyAction
import org.cosmicide.core.editor.key.KeyBindingManager

@Immutable
data class CodeEditorOptions(
    val lineNumbers: Boolean = true,
    val codeFolding: Boolean = true,
    val indentGuides: Boolean = true,
    val bracketMatching: Boolean = true,
    val autoCloseBrackets: Boolean = true,
    val tabSize: Int = 4,
    val useSpaces: Boolean = true,
    val showScrollbar: Boolean = true,
    val showNonPrintableCharacters: Boolean = false,
    val useLigatures: Boolean = false,
    val readOnly: Boolean = false,
    val wordWrap: Boolean = false,
    val lineSpacingMultiplier: Float = 1.0f,
    val lineSpacingExtra: Float = 0f,
    val spaceWidthMultiplier: Float = 1.0f,
    val showSelectionMenu: Boolean = true,
    val enableBreakpoints: Boolean = true,
    val highlightCurrentLine: Boolean = true,
    val relativeLineNumbers: Boolean = false,
    val printMarginColumn: Int = 0,
    val autoIndent: Boolean = true,
    val pinchToZoom: Boolean = true,
    val customSelectionActions: List<SelectionAction> = emptyList(),
    val customKeyActions: List<EditorKeyAction> = emptyList(),
    val keyBindingManager: KeyBindingManager? = null
) {
    companion object {
        val Default = CodeEditorOptions()
    }
}
