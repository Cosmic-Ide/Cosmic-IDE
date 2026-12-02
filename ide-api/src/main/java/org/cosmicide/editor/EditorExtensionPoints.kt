/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor

import org.cosmicide.plugin.api.ExtensionPoint

object EditorExtensionPoints {
    @JvmField
    val LANGUAGE_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.languageProvider",
        EditorLanguageProvider::class.java,
    )

    @JvmField
    val LSP_SERVER_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.lspServerProvider",
        LspServerProvider::class.java
    )

    @JvmField
    val FORMATTER_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.formatterProvider",
        EditorFormatterProvider::class.java
    )

    @JvmField
    val PREVIEW_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.previewProvider",
        EditorPreviewProvider::class.java
    )

    @JvmField
    val THEME_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.themeProvider",
        EditorThemeProvider::class.java
    )

    @JvmField
    val EDITOR_ACTION_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.action",
        EditorActionProvider::class.java
    )

    @JvmField
    val CONTEXT_MENU_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.contextMenu",
        EditorContextMenuProvider::class.java
    )

    @JvmField
    val TEXT_ACTION_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.textAction",
        EditorTextActionProvider::class.java
    )

    @JvmField
    val EVENT_SUBSCRIBER = ExtensionPoint(
        "org.cosmicide.editor.eventSubscriber",
        EditorEventSubscriber::class.java
    )

    @JvmField
    val TEXTMATE_GRAMMAR_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.textMateGrammarProvider",
        TextMateGrammarProvider::class.java
    )

    @JvmField
    val TREE_SITTER_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.treeSitterProvider",
        TreeSitterGrammarProvider::class.java
    )

    @JvmField
    val TOOL_WINDOW_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.toolWindowProvider",
        EditorToolWindowProvider::class.java
    )

    @JvmField
    val OVERLAY_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.overlayProvider",
        EditorOverlayProvider::class.java
    )

    @JvmField
    val SESSION_SUBSCRIBER = ExtensionPoint(
        "org.cosmicide.editor.sessionSubscriber",
        EditorSessionSubscriber::class.java
    )

    @JvmField
    val CODE_ACTION_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.codeActionProvider",
        CodeActionProvider::class.java
    )

    @JvmField
    val DIAGNOSTIC_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.diagnosticProvider",
        DiagnosticProvider::class.java
    )

    @JvmField
    val GUTTER_DECORATION_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.gutterDecorationProvider",
        GutterDecorationProvider::class.java
    )

    @JvmField
    val INLAY_HINT_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.inlayHintProvider",
        InlayHintProvider::class.java
    )

    @JvmField
    val HOVER_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.hoverProvider",
        HoverProvider::class.java
    )

    @JvmField
    val COMPLETION_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.completionProvider",
        CompletionProvider::class.java
    )

    @JvmField
    val FOLDING_RANGE_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.foldingRangeProvider",
        FoldingRangeProvider::class.java
    )

    @JvmField
    val CUSTOM_EDITOR_TAB_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.customEditorTabProvider",
        CustomEditorTabProvider::class.java
    )
}
