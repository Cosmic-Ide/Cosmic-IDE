/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.treesitter

import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme

/**
 * Attaches a Tree-sitter highlighter to this [EditorState] for the given [language].
 *
 * @param language The [TreeSitterLanguage] grammar and query to highlight with.
 * @param theme The active [EditorTheme] for resolving syntax tokens to colors.
 * @param priority The span layer priority (defaults to 45, rendering above base syntax and below diagnostics).
 * @return The created [TreeSitterHighlighter] instance.
 */
fun EditorState.attachTreeSitter(
    language: TreeSitterLanguage,
    theme: EditorTheme,
    priority: Int = 45
): TreeSitterHighlighter {
    return TreeSitterHighlighter(this, language, theme, priority)
}

/**
 * Attaches a Tree-sitter highlighter to this [EditorState] by resolving a registered [languageId].
 *
 * @param languageId Identifier for the language (e.g. "kotlin", "java", "python", "json").
 * @param theme The active [EditorTheme].
 * @param priority The span layer priority (defaults to 45).
 * @return The created [TreeSitterHighlighter] or null if no language is registered for [languageId].
 */
fun EditorState.attachTreeSitter(
    languageId: String,
    theme: EditorTheme,
    priority: Int = 45
): TreeSitterHighlighter? {
    val language = TreeSitterLanguageRegistry.getLanguage(languageId) ?: return null
    return TreeSitterHighlighter(this, language, theme, priority)
}

/**
 * Attaches a Tree-sitter highlighter to this [EditorState] based on the file name or extension.
 *
 * @param fileNameOrPath File path or name (e.g. "MainActivity.kt", "script.py").
 * @param theme The active [EditorTheme].
 * @param priority The span layer priority (defaults to 45).
 * @return The created [TreeSitterHighlighter] or null if the extension is unhandled.
 */
fun EditorState.attachTreeSitterForFile(
    fileNameOrPath: String,
    theme: EditorTheme,
    priority: Int = 45
): TreeSitterHighlighter? {
    val ext = fileNameOrPath.substringAfterLast('.', "")
    if (ext.isEmpty()) return null
    val language = TreeSitterLanguageRegistry.getLanguageForExtension(ext) ?: return null
    return TreeSitterHighlighter(this, language, theme, priority)
}
