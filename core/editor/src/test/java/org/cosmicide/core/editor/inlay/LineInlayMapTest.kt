/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.inlay

import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.state.EditorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineInlayMapTest {

    @Test
    fun testEmptyMapBiDirectional() {
        val map = LineInlayMap(IntArray(0), IntArray(0))
        assertEquals(0, map.toAnnotated(0))
        assertEquals(0, map.toAnnotated(10))
        assertEquals(0, map.toBuffer(0))
        assertEquals(0, map.toBuffer(10))
    }

    @Test
    fun testSingleInlayHintMapping() {
        // Line: "val x = 42"
        // Inlay hint at col 5 with label ": Int" (length 5)
        // Buffer columns: 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10
        // Annotated indices:
        // 0..4: 0..4
        // 5: 5 (insertion point)
        // 6: 11
        val bufToAnn = intArrayOf(0, 1, 2, 3, 4, 5, 11, 12, 13, 14, 15)
        val annToBuf = intArrayOf(
            0, 1, 2, 3, 4, // 0..4
            5, 5, 5, 5, 5, 5, // 5..10 (hint ": Int")
            6, 7, 8, 9, 10 // 11..15
        )
        val map = LineInlayMap(bufToAnn, annToBuf)

        // Before hint: 1-to-1
        assertEquals(0, map.toAnnotated(0))
        assertEquals(4, map.toAnnotated(4))
        assertEquals(5, map.toAnnotated(5)) // at insertion point

        // After hint: shifted by 5
        assertEquals(11, map.toAnnotated(6))

        // Inverse mapping
        assertEquals(4, map.toBuffer(4))
        // Tapping inside the hint lands at insertion col 5
        assertEquals(5, map.toBuffer(5))
        assertEquals(5, map.toBuffer(7))
        assertEquals(5, map.toBuffer(10))
        // Past the hint
        assertEquals(6, map.toBuffer(11))
    }

    @Test
    fun testInlayHintManagerLifecycle() {
        val buffer = TextBuffer("fun test() {}\nval a = 1")
        val state = EditorState(buffer)
        val manager = state.inlayHintManager

        val hints = listOf(
            InlayHintItem(TextPosition(0, 8), "param: ", InlayHintKind.Parameter),
            InlayHintItem(TextPosition(1, 7), ": Int", InlayHintKind.Type)
        )

        val v0 = manager.version
        manager.updateHints(hints)
        assertEquals(v0 + 1, manager.version)
        assertEquals(2, manager.hints.size)

        val line0Hints = manager.getHintsForLine(0)
        assertEquals(1, line0Hints.size)
        assertEquals("param: ", line0Hints.first().label)

        val line1Hints = manager.getHintsForLine(1)
        assertEquals(1, line1Hints.size)
        assertEquals(": Int", line1Hints.first().label)

        manager.clear()
        assertTrue(manager.hints.isEmpty())
        assertEquals(v0 + 2, manager.version)
    }

    @Test
    fun testInlayHintSpansPreservedInMap() {
        val bufToAnn = intArrayOf(0, 1, 2, 3, 11)
        val annToBuf = intArrayOf(0, 1, 2, 3, 3, 3, 3, 3, 3, 3, 3, 4)
        val spans = listOf(
            InlayHintSpan(start = 4, end = 10, kind = InlayHintKind.Type)
        )
        val map = LineInlayMap(bufToAnn, annToBuf, spans)

        assertEquals(1, map.hintSpans.size)
        assertEquals(4, map.hintSpans[0].start)
        assertEquals(10, map.hintSpans[0].end)
        assertEquals(InlayHintKind.Type, map.hintSpans[0].kind)
        assertEquals(3, map.toBuffer(4))
        assertEquals(3, map.toBuffer(9))
        assertEquals(11, map.toAnnotated(4))
    }
}
