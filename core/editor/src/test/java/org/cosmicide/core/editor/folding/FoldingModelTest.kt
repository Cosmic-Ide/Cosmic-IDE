package org.cosmicide.core.editor.folding

import org.cosmicide.core.editor.model.TextBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FoldingModelTest {

    @Test
    fun testFoldingAndCoordinateMapping() {
        // 10 lines: 0 to 9
        val content = (0..9).joinToString("\n") { "line $it" }
        val buffer = TextBuffer(content)
        val folding = FoldingModel(buffer)

        assertEquals(10, folding.visualLineCount)

        // Fold region from line 2 to 5 (hides 3, 4, 5; line 2 stays visible)
        folding.addRegion(FoldRegion(startLine = 2, endLine = 5, isCollapsed = true))

        // Hidden count = 5 - 2 = 3 lines. Visual lines should be 10 - 3 = 7
        assertEquals(7, folding.visualLineCount)

        // Physical lines:
        // 0 -> visual 0
        // 1 -> visual 1
        // 2 -> visual 2 (shows line 2 + fold indicator)
        // 3 -> hidden -> visual 2
        // 4 -> hidden -> visual 2
        // 5 -> hidden -> visual 2
        // 6 -> visual 3
        // 7 -> visual 4
        // 8 -> visual 5
        // 9 -> visual 6
        assertEquals(0, folding.physicalToVisual(0))
        assertEquals(1, folding.physicalToVisual(1))
        assertEquals(2, folding.physicalToVisual(2))
        assertEquals(2, folding.physicalToVisual(3))
        assertEquals(2, folding.physicalToVisual(4))
        assertEquals(2, folding.physicalToVisual(5))
        assertEquals(3, folding.physicalToVisual(6))
        assertEquals(4, folding.physicalToVisual(7))
        assertEquals(5, folding.physicalToVisual(8))
        assertEquals(6, folding.physicalToVisual(9))

        // Visual to physical:
        assertEquals(0, folding.visualToPhysical(0))
        assertEquals(1, folding.visualToPhysical(1))
        assertEquals(2, folding.visualToPhysical(2))
        assertEquals(6, folding.visualToPhysical(3))
        assertEquals(7, folding.visualToPhysical(4))
        assertEquals(8, folding.visualToPhysical(5))
        assertEquals(9, folding.visualToPhysical(6))

        assertTrue(folding.isPhysicalLineHidden(3))
        assertTrue(folding.isPhysicalLineHidden(4))
        assertTrue(folding.isPhysicalLineHidden(5))
        assertFalse(folding.isPhysicalLineHidden(2))
        assertFalse(folding.isPhysicalLineHidden(6))

        // Unfold
        folding.toggleFold(2)
        assertEquals(10, folding.visualLineCount)
        assertEquals(5, folding.visualToPhysical(5))
        assertFalse(folding.isPhysicalLineHidden(3))
    }

    @Test
    fun testNestedFoldRegions() {
        val buffer = TextBuffer((0..20).joinToString("\n") { "line $it" })
        val folding = FoldingModel(buffer)

        // Outer: [2, 10]
        // Inner: [4, 7]
        folding.addRegion(FoldRegion(2, 10, isCollapsed = false))
        folding.addRegion(FoldRegion(4, 7, isCollapsed = true))

        // Only inner collapsed: lines 5, 6, 7 hidden (3 lines) -> 21 - 3 = 18
        assertEquals(18, folding.visualLineCount)

        // Now collapse outer: hides 3..10 (8 lines) -> 21 - 8 = 13
        folding.toggleFold(2)
        assertEquals(13, folding.visualLineCount)
        assertEquals(2, folding.visualToPhysical(2))
        assertEquals(11, folding.visualToPhysical(3))
    }
}
