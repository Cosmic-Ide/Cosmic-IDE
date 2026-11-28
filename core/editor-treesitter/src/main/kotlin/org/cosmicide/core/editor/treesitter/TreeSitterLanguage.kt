/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.treesitter

import io.github.treesitter.ktreesitter.Language
import io.github.treesitter.ktreesitter.Query

/**
 * Encapsulates a Tree-sitter [Language] grammar together with its S-expression highlight query (`highlights.scm`)
 * and associated file extensions.
 */
class TreeSitterLanguage(
    val languageId: String,
    val language: Language,
    val highlightQuerySource: String,
    val fileExtensions: List<String> = emptyList()
) : AutoCloseable {

    private var compiledQuery: Query? = null

    /**
     * Lazily compiles and caches the Tree-sitter [Query].
     */
    val query: Query
        @Synchronized
        get() {
            var q = compiledQuery
            if (q == null) {
                q = Query(language, highlightQuerySource)
                compiledQuery = q
            }
            return q
        }

    override fun close() {
        compiledQuery?.close()
        compiledQuery = null
    }

    override fun toString(): String = "TreeSitterLanguage(id='$languageId', extensions=$fileExtensions)"
}
