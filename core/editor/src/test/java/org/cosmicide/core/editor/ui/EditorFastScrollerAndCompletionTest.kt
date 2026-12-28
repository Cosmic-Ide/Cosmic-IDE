/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorFastScrollerAndCompletionTest {

    @Test
    fun `computeThumb returns null when content fits in viewport`() {
        assertNull(
            FastScrollGeometry.computeThumb(
                viewportHeight = 500f,
                totalContentHeight = 400f,
                scrollY = 0f,
                minThumbHeight = 32f,
            )
        )
        assertNull(
            FastScrollGeometry.computeThumb(
                viewportHeight = 0f,
                totalContentHeight = 1000f,
                scrollY = 0f,
                minThumbHeight = 32f,
            )
        )
    }

    @Test
    fun `computeThumb enforces minimum thumb height and maps scrollY bounds`() {
        val topThumb = FastScrollGeometry.computeThumb(
            viewportHeight = 400f,
            totalContentHeight = 40_000f,
            scrollY = 0f,
            minThumbHeight = 48f,
        )!!
        assertEquals(48f, topThumb.height, 0.01f)
        assertEquals(0f, topThumb.top, 0.01f)
        assertEquals(39_600f, topThumb.maxScroll, 0.01f)

        val bottomThumb = FastScrollGeometry.computeThumb(
            viewportHeight = 400f,
            totalContentHeight = 40_000f,
            scrollY = 39_600f,
            minThumbHeight = 48f,
        )!!
        assertEquals(400f - 48f, bottomThumb.top, 0.01f)
    }

    @Test
    fun `scrollYForTouch maps track midpoint and clamps extremes`() {
        val scrollMid = FastScrollGeometry.scrollYForTouch(
            touchY = 200f,
            viewportHeight = 400f,
            thumbHeight = 40f,
            maxScroll = 1000f,
        )
        assertEquals(500f, scrollMid, 0.01f)

        val scrollTop = FastScrollGeometry.scrollYForTouch(
            touchY = 0f,
            viewportHeight = 400f,
            thumbHeight = 40f,
            maxScroll = 1000f,
        )
        assertEquals(0f, scrollTop, 0.01f)

        val scrollBottom = FastScrollGeometry.scrollYForTouch(
            touchY = 450f,
            viewportHeight = 400f,
            thumbHeight = 40f,
            maxScroll = 1000f,
        )
        assertEquals(1000f, scrollBottom, 0.01f)
    }

    @Test
    fun `findMatchIndices highlights contiguous and camelCase subsequence matches`() {
        assertTrue(findMatchIndices("println", "").isEmpty())
        assertEquals(setOf(0, 1, 2), findMatchIndices("println", "pri"))
        assertEquals(setOf(2, 3, 4), findMatchIndices("onClickListener", "Cli"))
        assertEquals(setOf(0, 2, 6, 7), findMatchIndices("onClickListener", "oCkL"))
        assertTrue(findMatchIndices("println", "xyz").isEmpty())
    }
}
