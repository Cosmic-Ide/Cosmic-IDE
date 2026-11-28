/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.inlay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.state.EditorState

enum class InlayHintKind {
    Type,
    Parameter,
    Other
}

data class InlayHintItem(
    val position: TextPosition,
    val label: String,
    val kind: InlayHintKind = InlayHintKind.Other,
    val tooltip: String? = null,
    val paddingLeft: Boolean = false,
    val paddingRight: Boolean = false,
)

class InlayHintManager(private val state: EditorState) {
    var hints by mutableStateOf<List<InlayHintItem>>(emptyList())
        private set

    var version by mutableIntStateOf(0)
        private set

    private var hintsByLine: Map<Int, List<InlayHintItem>> = emptyMap()

    fun updateHints(newHints: List<InlayHintItem>) {
        hints = newHints
        hintsByLine = newHints.groupBy { it.position.line }
        version++
    }

    fun getHintsForLine(physicalLine: Int): List<InlayHintItem> {
        return hintsByLine[physicalLine] ?: emptyList()
    }

    fun clear() {
        hints = emptyList()
        hintsByLine = emptyMap()
        version++
    }
}
