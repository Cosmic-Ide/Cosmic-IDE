/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor

import org.cosmicide.plugin.api.ConfigurableExtension

/**
 * Extension point enabling plugins to provide Tree-sitter grammar definitions
 * and custom highlight queries (`highlights.scm`) for rich, incremental AST-based syntax highlighting.
 */
interface TreeSitterGrammarProvider : ConfigurableExtension {
    override val id: String
    override val displayName: String
    val languageId: String
    val fileExtensions: List<String>

    /**
     * The S-expression query source (e.g. contents of `highlights.scm`) for Tree-sitter highlighting.
     */
    val highlightQuery: String

    /**
     * Optional native TSLanguage pointer if available, or 0L.
     */
    val languagePointer: Long get() = 0L
}

