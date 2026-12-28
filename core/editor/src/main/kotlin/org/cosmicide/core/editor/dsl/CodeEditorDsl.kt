package org.cosmicide.core.editor.dsl

import org.cosmicide.core.editor.key.EditorKeyAction
import org.cosmicide.core.editor.key.EditorKeyContext
import org.cosmicide.core.editor.key.KeyBindingManager
import org.cosmicide.core.editor.key.KeyShortcut
import org.cosmicide.core.editor.ui.CodeEditorOptions
import org.cosmicide.core.editor.ui.SelectionAction

/**
 * Expressive DSL builder for configuring editor options.
 */
class CodeEditorOptionsBuilder {
    var lineNumbers: Boolean = true
    var codeFolding: Boolean = true
    var indentGuides: Boolean = true
    var bracketMatching: Boolean = true
    var autoCloseBrackets: Boolean = true
    var tabSize: Int = 4
    var useSpaces: Boolean = true
    var showScrollbar: Boolean = true
    var showNonPrintableCharacters: Boolean = false
    var useLigatures: Boolean = false
    var readOnly: Boolean = false
    var wordWrap: Boolean = false
    var lineSpacingMultiplier: Float = 1.0f
    var lineSpacingExtra: Float = 0f
    var spaceWidthMultiplier: Float = 1.0f
    var showSelectionMenu: Boolean = true
    var enableBreakpoints: Boolean = true
    var highlightCurrentLine: Boolean = true
    var relativeLineNumbers: Boolean = false
    var printMarginColumn: Int = 0
    var autoIndent: Boolean = true
    var pinchToZoom: Boolean = true
    var customSelectionActions: List<SelectionAction> = emptyList()
    var customKeyActions: List<EditorKeyAction> = emptyList()
    var keyBindingManager: KeyBindingManager? = null

    private val mutableKeyActions = mutableListOf<EditorKeyAction>()

    fun keyAction(
        id: String,
        name: String,
        shortcut: KeyShortcut? = null,
        isEnabled: (EditorKeyContext) -> Boolean = { true },
        execute: (EditorKeyContext) -> Boolean
    ) {
        mutableKeyActions.add(
            EditorKeyAction(
                id = id,
                name = name,
                defaultShortcut = shortcut,
                isEnabled = isEnabled,
                execute = execute
            )
        )
    }

    fun build(): CodeEditorOptions = CodeEditorOptions(
        lineNumbers = lineNumbers,
        codeFolding = codeFolding,
        indentGuides = indentGuides,
        bracketMatching = bracketMatching,
        autoCloseBrackets = autoCloseBrackets,
        tabSize = tabSize,
        useSpaces = useSpaces,
        showScrollbar = showScrollbar,
        showNonPrintableCharacters = showNonPrintableCharacters,
        useLigatures = useLigatures,
        readOnly = readOnly,
        wordWrap = wordWrap,
        lineSpacingMultiplier = lineSpacingMultiplier,
        lineSpacingExtra = lineSpacingExtra,
        spaceWidthMultiplier = spaceWidthMultiplier,
        showSelectionMenu = showSelectionMenu,
        enableBreakpoints = enableBreakpoints,
        highlightCurrentLine = highlightCurrentLine,
        relativeLineNumbers = relativeLineNumbers,
        printMarginColumn = printMarginColumn,
        autoIndent = autoIndent,
        pinchToZoom = pinchToZoom,
        customSelectionActions = customSelectionActions,
        customKeyActions = customKeyActions + mutableKeyActions,
        keyBindingManager = keyBindingManager
    )
}

inline fun codeEditorOptions(configure: CodeEditorOptionsBuilder.() -> Unit): CodeEditorOptions {
    return CodeEditorOptionsBuilder().apply(configure).build()
}
