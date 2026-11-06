/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

/**
 * Represents a single decoded semantic token from an LSP language server.
 *
 * @property line 0-based line index in the document
 * @property startColumn 0-based character offset on the line
 * @property length Length of the token in characters
 * @property tokenType Semantic token type (e.g. "class", "function", "variable", "parameter")
 * @property tokenModifiers Bitmask of active modifier flags from the server legend
 */
data class SemanticToken(
    val line: Int,
    val startColumn: Int,
    val length: Int,
    val tokenType: String,
    val tokenModifiers: Int = 0
) {
    /** 0-based exclusive end column on the line. */
    val endColumn: Int get() = startColumn + length

    /**
     * Checks if the modifier bit at [bitIndex] is enabled.
     */
    fun hasModifier(bitIndex: Int): Boolean {
        if (bitIndex < 0 || bitIndex >= 32) return false
        return (tokenModifiers and (1 shl bitIndex)) != 0
    }

    /**
     * Checks if the modifier named [modifierName] is enabled according to the given [legendModifiers].
     */
    fun hasModifier(modifierName: String, legendModifiers: List<String>): Boolean {
        val idx = legendModifiers.indexOf(modifierName)
        return if (idx >= 0) hasModifier(idx) else false
    }
}
