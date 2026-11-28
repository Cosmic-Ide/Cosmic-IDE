/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

/**
 * A lexical token emitted by the TextMate grammar engine for a specific line span.
 *
 * @property startCol 0-based character index of token start.
 * @property endCol 0-based character index of token end (exclusive).
 * @property scope TextMate scope name associated with this token (e.g. `keyword.control`, `string.quoted`).
 */
data class TextMateToken(
    val startCol: Int,
    val endCol: Int,
    val scope: String
) {
    val length: Int get() = (endCol - startCol).coerceAtLeast(0)
}

/**
 * Single pattern rule in a TextMate grammar.
 */
data class GrammarRule(
    val name: String? = null,
    val match: String? = null,
    val captures: Map<Int, String> = emptyMap(),
    val begin: String? = null,
    val beginCaptures: Map<Int, String> = emptyMap(),
    val end: String? = null,
    val endCaptures: Map<Int, String> = emptyMap(),
    val patterns: List<GrammarRule> = emptyList(),
    val include: String? = null,
    val contentName: String? = null
)

/**
 * Complete TextMate grammar definition.
 *
 * @property scopeName Primary root scope identifier (e.g. `source.python`, `source.rust`).
 * @property fileTypes List of file extensions without dot (e.g. `["py", "pyw"]`).
 * @property patterns Top-level rule patterns.
 * @property repository Dictionary of reusable rule definitions referenced via `#ruleName`.
 */
data class TextMateGrammar(
    val scopeName: String,
    val fileTypes: List<String> = emptyList(),
    val patterns: List<GrammarRule> = emptyList(),
    val repository: Map<String, GrammarRule> = emptyMap()
)
