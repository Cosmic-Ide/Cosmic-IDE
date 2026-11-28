package org.cosmicide.core.editor.gutter

import androidx.compose.ui.graphics.Color
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GutterManagerTest {

    @Test
    fun testBreakpointToggle() {
        val buffer = TextBuffer("line 0\nline 1\nline 2")
        val manager = GutterManager(buffer)

        // Toggle on line 1 -> created
        val bp = manager.toggleBreakpoint(1, Color.Red)
        assertNotNull(bp)
        assertEquals(1, manager.items.size)
        assertTrue(manager.hasItemsAtLine(1))

        // Toggle again on line 1 -> removed
        val bpRemoved = manager.toggleBreakpoint(1)
        assertNull(bpRemoved)
        assertEquals(0, manager.items.size)
    }

    @Test
    fun testGutterItemsShiftOnDocumentEdit() {
        val buffer = TextBuffer("line 0\nline 1\nline 2")
        val manager = GutterManager(buffer)

        manager.toggleBreakpoint(2, Color.Red)
        assertEquals(1, manager.getItemsForLine(2).size)

        // Insert newline before line 2
        buffer.insert(TextPosition(0, 6), "\nnew intermediate line")

        // Old line 2 should now be shifted to line 3!
        assertEquals(0, manager.getItemsForLine(2).size)
        assertEquals(1, manager.getItemsForLine(3).size)
    }
}
