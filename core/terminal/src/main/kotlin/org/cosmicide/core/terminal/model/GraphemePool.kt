/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.model

/**
 * Sparse storage for multi-codepoint grapheme clusters (e.g., base char + combining marks,
 * emoji ZWJ sequences, or variation selectors).
 *
 * Cells holding single BMP or supplementary codepoints store the codepoint directly as a
 * non-negative integer in `TerminalRow.chars`. Multi-codepoint graphemes store a negative
 * encoded index (`-1 - id`) pointing into this pool.
 */
class GraphemePool {
    private val clusters = ArrayList<String>()
    private val lookup = HashMap<String, Int>()

    fun intern(cluster: String): Int {
        lookup[cluster]?.let { return -1 - it }
        val id = clusters.size
        clusters.add(cluster)
        lookup[cluster] = id
        return -1 - id
    }

    fun appendToCell(existingCellValue: Int, appendCodePoint: Int): Int {
        val sb = StringBuilder()
        appendCellTo(existingCellValue, sb)
        sb.appendCodePoint(appendCodePoint)
        return intern(sb.toString())
    }

    fun get(cellValue: Int): String? {
        if (cellValue >= 0) return null
        val idx = -1 - cellValue
        return clusters.getOrNull(idx)
    }

    fun appendCellTo(cellValue: Int, out: StringBuilder) {
        if (cellValue >= 0) {
            out.appendCodePoint(cellValue)
        } else {
            val s = get(cellValue)
            if (s != null) out.append(s) else out.append(' ')
        }
    }

    fun clear() {
        clusters.clear()
        lookup.clear()
    }
}
