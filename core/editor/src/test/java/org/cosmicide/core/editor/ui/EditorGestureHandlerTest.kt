package org.cosmicide.core.editor.ui

import androidx.compose.ui.geometry.Offset
import org.cosmicide.core.editor.layout.LineMetrics
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.state.EditorState
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorGestureHandlerTest {

    private val metrics = LineMetrics(
        charWidth = 10f,
        lineHeight = 20f,
        baseline = 15f
    )

    @Test
    fun testOffsetToPositionClampingAtLineEnd() {
        val buffer = TextBuffer("val x = 1\nval y = 2")
        val state = EditorState(buffer)

        // Line 0 length is 9 ("val x = 1")
        // Tap far to the right of line 0: x = 500f, y = 5f
        val posFarRight = EditorGestureHandler.offsetToPosition(
            offset = Offset(500f, 5f),
            state = state,
            metrics = metrics,
            gutterWidth = 40f
        )

        assertEquals(0, posFarRight.line)
        assertEquals(9, posFarRight.column) // Strictly clamped to line length, cannot exceed!
    }

    @Test
    fun testOffsetToPositionClampingBeyondDocument() {
        val buffer = TextBuffer("fun main() {\n    println(\"hello\")\n}")
        val state = EditorState(buffer)

        // Document has 3 lines (0, 1, 2)
        // Tap way below the document: y = 2000f
        val posFarBottom = EditorGestureHandler.offsetToPosition(
            offset = Offset(100f, 2000f),
            state = state,
            metrics = metrics,
            gutterWidth = 40f
        )

        assertEquals(2, posFarBottom.line) // Clamped to last visual/physical line
    }

    @Test
    fun testScrollClamping() {
        val buffer = TextBuffer("line 0\nline 1\nline 2")
        val state = EditorState(buffer)
        state.viewportHeight = 1000f
        state.viewportWidth = 1000f

        // Try scrolling into negative space
        EditorGestureHandler.handleScroll(Offset(-100f, -100f), state, metrics)
        assertEquals(0f, state.scrollX)
        assertEquals(0f, state.scrollY)
    }

    @Test
    fun testOneToOneScrollDirectTracking() {
        val buffer = TextBuffer((0..100).joinToString("\n") { "line $it" })
        val state = EditorState(buffer)
        state.viewportHeight = 500f
        state.viewportWidth = 500f
        state.maxContentWidth = 1000f

        // Initial scroll is (0, 0)
        assertEquals(0f, state.scrollY)
        assertEquals(0f, state.scrollX)

        // Drag up by 35 pixels (finger moved up by 35px -> scrollY increases by exactly 35px)
        EditorGestureHandler.handleScroll(Offset(0f, -35f), state, metrics)
        assertEquals(35f, state.scrollY)

        // Drag down by 10 pixels -> scrollY decreases by exactly 10px to 25px
        EditorGestureHandler.handleScroll(Offset(0f, 10f), state, metrics)
        assertEquals(25f, state.scrollY)

        // Drag left by 50 pixels (finger moved left by 50px -> scrollX increases by exactly 50px)
        EditorGestureHandler.handleScroll(Offset(-50f, 0f), state, metrics)
        assertEquals(50f, state.scrollX)
    }

    @Test
    fun testLineSpacingAffectsVerticalHitTesting() {
        val buffer = TextBuffer("line 0\nline 1\nline 2")
        val state = EditorState(buffer)

        // With standard metrics: lineHeight = 20f
        // Offset at y = 25f hits line 1 (since line 0 is 0..20)
        val posNormal = EditorGestureHandler.offsetToPosition(
            offset = Offset(50f, 25f),
            state = state,
            metrics = metrics,
            gutterWidth = 40f
        )
        assertEquals(1, posNormal.line)

        // With expanded line spacing: lineHeight = 30f (e.g. 1.5x multiplier)
        val spacedMetrics = metrics.copy(lineHeight = 30f, spaceWidth = 15f)
        val posSpaced = EditorGestureHandler.offsetToPosition(
            offset = Offset(50f, 25f),
            state = state,
            metrics = spacedMetrics,
            gutterWidth = 40f
        )
        // Offset at y = 25f hits line 0 (since line 0 is now 0..30)
        assertEquals(0, posSpaced.line)
    }

    @Test
    fun testCodeEditorOptionsSpacingDefaults() {
        val options = CodeEditorOptions.Default
        assertEquals(1.0f, options.lineSpacingMultiplier, 0.001f)
        assertEquals(0f, options.lineSpacingExtra, 0.001f)
        assertEquals(1.0f, options.spaceWidthMultiplier, 0.001f)
    }
}
