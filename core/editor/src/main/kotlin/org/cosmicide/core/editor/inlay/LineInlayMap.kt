/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.inlay

/**
 * Annotated-string range `[start, end)` for a rendered inlay hint pill on a line.
 */
data class InlayHintSpan(
    val start: Int,
    val end: Int,
    val kind: InlayHintKind = InlayHintKind.Other,
)

/**
 * Maps between buffer column offsets and layout annotated string offsets
 * on lines that contain inline inlay hints.
 */
class LineInlayMap(
    val bufferToAnnotated: IntArray,
    val annotatedToBuffer: IntArray,
    val hintSpans: List<InlayHintSpan> = emptyList(),
) {
    fun toAnnotated(bufferCol: Int): Int {
        if (bufferCol < 0) return 0
        if (bufferCol >= bufferToAnnotated.size) return bufferToAnnotated.lastOrNull() ?: 0
        return bufferToAnnotated[bufferCol]
    }

    fun toBuffer(annotatedOffset: Int): Int {
        if (annotatedOffset < 0) return 0
        if (annotatedOffset >= annotatedToBuffer.size) return annotatedToBuffer.lastOrNull() ?: 0
        return annotatedToBuffer[annotatedOffset]
    }

    companion object {
        val Identity = LineInlayMap(IntArray(0), IntArray(0))
    }
}
