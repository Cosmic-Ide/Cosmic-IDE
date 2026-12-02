package org.cosmicide.core.editor.ui

import androidx.compose.ui.geometry.Offset
import org.cosmicide.core.editor.layout.LineMetrics
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.state.EditorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        assertTrue(options.enableBreakpoints)
    }

    @Test
    fun testGutterTapRespectsEnableBreakpointsFlag() {
        val buffer = TextBuffer("line 0\nline 1\nline 2")
        val state = EditorState(buffer)

        // When enableBreakpoints = false, tapping gutter is handled without adding a breakpoint
        val handledDisabled = EditorGestureHandler.handleTap(
            offset = Offset(10f, 25f),
            state = state,
            metrics = metrics,
            gutterWidth = 40f,
            enableBreakpoints = false
        )
        assertTrue(handledDisabled)
        assertFalse(state.gutterManager.hasBreakpointAt(1))

        // When enableBreakpoints = true, tapping gutter toggles breakpoint at line 1
        val handledEnabled = EditorGestureHandler.handleTap(
            offset = Offset(10f, 25f),
            state = state,
            metrics = metrics,
            gutterWidth = 40f,
            enableBreakpoints = true
        )
        assertTrue(handledEnabled)
        assertTrue(state.gutterManager.hasBreakpointAt(1))
    }

    @Test
    fun testPinchTransformPreservesDocumentPointUnderCentroid() {
        val buffer = TextBuffer((0..500).joinToString("\n") { "val line_$it = $it // sample code line" })
        val state = EditorState(buffer)
        state.viewportWidth = 800f
        state.viewportHeight = 1200f
        state.maxContentWidth = 2000f
        state.scrollX = 180f
        state.scrollY = 1400f

        val centroid = Offset(200f, 300f)
        val baseFontSize = 14f
        val docXBefore = state.scrollX + centroid.x
        val docYBefore = state.scrollY + centroid.y

        val scale1 = EditorGestureHandler.handlePinchTransform(
            state = state,
            baseFontSize = baseFontSize,
            currentScale = 1f,
            zoomFactor = 1.5f,
            panDelta = Offset.Zero,
            centroid = centroid,
            metrics = metrics
        )
        assertEquals(1.5f, scale1, 0.0001f)
        assertEquals(docXBefore, state.scrollX + centroid.x / scale1, 0.01f)
        assertEquals(docYBefore, state.scrollY + centroid.y / scale1, 0.01f)

        val scale2 = EditorGestureHandler.handlePinchTransform(
            state = state,
            baseFontSize = baseFontSize,
            currentScale = scale1,
            zoomFactor = 0.8f,
            panDelta = Offset.Zero,
            centroid = centroid,
            metrics = metrics
        )
        assertEquals(1.2f, scale2, 0.0001f)
        assertEquals(docXBefore, state.scrollX + centroid.x / scale2, 0.01f)
        assertEquals(docYBefore, state.scrollY + centroid.y / scale2, 0.01f)
    }

    @Test
    fun testPinchTransformSimultaneousZoomAndPan() {
        val buffer = TextBuffer((0..500).joinToString("\n") { "val line_$it = $it // sample code line" })
        val state = EditorState(buffer)
        state.viewportWidth = 800f
        state.viewportHeight = 1200f
        state.maxContentWidth = 2000f
        state.scrollX = 240f
        state.scrollY = 1000f

        val prevCentroid = Offset(250f, 350f)
        val panDelta = Offset(30f, -40f)
        val newCentroid = prevCentroid + panDelta
        val docXAnchor = state.scrollX + prevCentroid.x
        val docYAnchor = state.scrollY + prevCentroid.y

        val newScale = EditorGestureHandler.handlePinchTransform(
            state = state,
            baseFontSize = 14f,
            currentScale = 1f,
            zoomFactor = 1.25f,
            panDelta = panDelta,
            centroid = newCentroid,
            metrics = metrics
        )
        assertEquals(1.25f, newScale, 0.0001f)
        assertEquals(docXAnchor, state.scrollX + newCentroid.x / newScale, 0.01f)
        assertEquals(docYAnchor, state.scrollY + newCentroid.y / newScale, 0.01f)
    }

    @Test
    fun testPinchTransformClampsScaleToFontSizeBounds() {
        val buffer = TextBuffer((0..500).joinToString("\n") { "line $it" })
        val state = EditorState(buffer)
        state.viewportWidth = 800f
        state.viewportHeight = 1200f
        state.maxContentWidth = 2000f

        val baseFontSize = 14f
        val maxScale = EditorGestureHandler.handlePinchTransform(
            state = state,
            baseFontSize = baseFontSize,
            currentScale = 1f,
            zoomFactor = 10f,
            panDelta = Offset.Zero,
            centroid = Offset(100f, 100f),
            metrics = metrics
        )
        assertEquals(40f / baseFontSize, maxScale, 0.0001f)

        val minScale = EditorGestureHandler.handlePinchTransform(
            state = state,
            baseFontSize = baseFontSize,
            currentScale = maxScale,
            zoomFactor = 0.01f,
            panDelta = Offset.Zero,
            centroid = Offset(100f, 100f),
            metrics = metrics
        )
        assertEquals(8f / baseFontSize, minScale, 0.0001f)
    }

    @Test
    fun testCommitPinchZoomPreservesVisualLineAcrossQuantizedLineHeight() {
        val buffer = TextBuffer((0..500).joinToString("\n") { "val item_$it = \"value\"" })
        val state = EditorState(buffer)
        state.viewportWidth = 800f
        state.viewportHeight = 1200f
        state.maxContentWidth = 2000f
        state.scrollX = 200f
        state.scrollY = 1200f

        val pinchScale = 1.37f
        val centroid = Offset(260f, 340f)
        val oldMetrics = LineMetrics(charWidth = 10f, lineHeight = 20f, baseline = 15f)
        // Simulate integer FontMetricsInt rounding + lineSpacingExtra so newMetrics != oldMetrics * pinchScale
        val newMetrics = LineMetrics(charWidth = 13.5f, lineHeight = 29f, baseline = 22f)
        val oldGutter = 40f
        val newGutter = 52f
        val textGap = 8f // Density(1f): 8.dp == 8f

        val anchorVisualLineBefore = (state.scrollY + centroid.y / pinchScale) / oldMetrics.lineHeight
        val anchorCharBefore = (state.scrollX + centroid.x / pinchScale - (oldGutter + textGap)) / oldMetrics.charWidth

        EditorGestureHandler.commitPinchZoom(
            state = state,
            pinchScale = pinchScale,
            anchorCentroid = centroid,
            oldMetrics = oldMetrics,
            newMetrics = newMetrics,
            oldGutterWidth = oldGutter,
            newGutterWidth = newGutter
        )

        val anchorVisualLineAfter = (state.scrollY + centroid.y) / newMetrics.lineHeight
        val anchorCharAfter = (state.scrollX + centroid.x - (newGutter + textGap)) / newMetrics.charWidth

        assertEquals(anchorVisualLineBefore, anchorVisualLineAfter, 0.001f)
        assertEquals(anchorCharBefore, anchorCharAfter, 0.001f)
    }

    @Test
    fun testReadOnlyEditorHasNoBottomOverscroll() {
        // Short content that fits inside viewport
        val shortBuffer = TextBuffer("line 0\nline 1\nline 2")
        val shortState = EditorState(shortBuffer).apply {
            isReadOnly = true
            viewportWidth = 500f
            viewportHeight = 200f
        }
        EditorGestureHandler.handleScroll(Offset(0f, -500f), shortState, metrics)
        assertEquals(0f, shortState.scrollY, 0.001f)

        // Taller content: 20 lines * 20f = 400f totalHeight, viewportHeight = 200f
        val longBuffer = TextBuffer((0 until 20).joinToString("\n") { "line $it" })
        val readOnlyState = EditorState(longBuffer).apply {
            isReadOnly = true
            viewportWidth = 500f
            viewportHeight = 200f
        }
        EditorGestureHandler.handleScroll(Offset(0f, -1000f), readOnlyState, metrics)
        assertEquals(200f, readOnlyState.scrollY, 0.001f)

        // Editable editor keeps 200f bottom overscroll at Density(1f)
        val editableState = EditorState(longBuffer).apply {
            isReadOnly = false
            viewportWidth = 500f
            viewportHeight = 200f
        }
        EditorGestureHandler.handleScroll(Offset(0f, -1000f), editableState, metrics)
        assertEquals(400f, editableState.scrollY, 0.001f)
    }

    @Test
    fun testReadOnlyEditorHasNoHorizontalOverscroll() {
        val buffer = TextBuffer("val x = 1")
        val readOnlyState = EditorState(buffer).apply {
            isReadOnly = true
            viewportWidth = 500f
            viewportHeight = 200f
            maxContentWidth = 700f
        }
        EditorGestureHandler.handleScroll(Offset(-1000f, 0f), readOnlyState, metrics)
        assertEquals(200f, readOnlyState.scrollX, 0.001f)

        val shortReadOnlyState = EditorState(buffer).apply {
            isReadOnly = true
            viewportWidth = 500f
            viewportHeight = 200f
            maxContentWidth = 200f
        }
        EditorGestureHandler.handleScroll(Offset(-500f, 0f), shortReadOnlyState, metrics)
        assertEquals(0f, shortReadOnlyState.scrollX, 0.001f)
    }
}
