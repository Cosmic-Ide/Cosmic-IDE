package org.cosmicide.core.editor.diagnostic

import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticManagerTest {

    @Test
    fun testDiagnosticManagementAndSquiggles() {
        val buffer = TextBuffer("fun main() {\n    val unresolved = 1\n}")
        val state = EditorState(buffer)

        var actionExecuted = false
        val action = DiagnosticAction("Quick Fix") {
            actionExecuted = true
        }

        val diag = DiagnosticItem(
            range = TextRange(TextPosition(1, 8), TextPosition(1, 18)),
            message = "Unresolved symbol",
            severity = DiagnosticSeverity.Error,
            source = "compiler",
            actions = listOf(action)
        )

        val manager = state.diagnosticManager
        manager.updateDiagnostics(listOf(diag))

        assertEquals(1, manager.diagnostics.size)
        val spans = state.spanManager.getSpansForLine(1)
        assertTrue(spans.isNotEmpty())
        assertEquals(DiagnosticManager.SQUIGGLE_PRIORITY, spans.first().priority)

        // Move cursor inside diagnostic
        state.setCursor(TextPosition(1, 10))
        assertNotNull(manager.activeDiagnostic)
        assertEquals("Unresolved symbol", manager.activeDiagnostic?.message)

        // Execute quick fix
        manager.activeDiagnostic?.actions?.firstOrNull()?.apply?.invoke(state)
        assertTrue(actionExecuted)

        // Move cursor outside diagnostic
        state.setCursor(TextPosition(0, 0))
        assertNull(manager.activeDiagnostic)

        // Clear
        manager.clearDiagnostics()
        assertTrue(manager.diagnostics.isEmpty())
        assertTrue(state.spanManager.getSpansForLine(1).isEmpty())
    }

    @Test
    fun testBackspaceRetainsSquiggleOnRemainingText() {
        val buffer = TextBuffer("val bad_variable = 1")
        val state = EditorState(buffer)
        val manager = state.diagnosticManager

        val diag = DiagnosticItem(
            range = TextRange(TextPosition(0, 4), TextPosition(0, 16)),
            message = "Variable is invalid",
            severity = DiagnosticSeverity.Error
        )
        manager.updateDiagnostics(listOf(diag))

        assertEquals(1, manager.diagnostics.size)
        assertEquals("bad_variable", manager.diagnostics.first().associatedText)
        var line0Spans = state.spanManager.getSpansForLine(0)
        assertEquals(4, line0Spans.first().startColumn)
        assertEquals(16, line0Spans.first().endColumn)

        // User presses backspace at col 16 (deleting 'e')
        state.buffer.delete(TextRange(TextPosition(0, 15), TextPosition(0, 16)))

        // Diagnostic range should now shrink to 4..15
        assertEquals(1, manager.diagnostics.size)
        val updated = manager.diagnostics.first()
        assertEquals(4, updated.range.start.column)
        assertEquals(15, updated.range.end.column)
        assertEquals("bad_variabl", updated.associatedText)

        // Squiggle in SpanManager should also shrink to 4..15
        line0Spans = state.spanManager.getSpansForLine(0)
        assertEquals(1, line0Spans.size)
        assertEquals(4, line0Spans.first().startColumn)
        assertEquals(15, line0Spans.first().endColumn)

        // User deletes entire remaining word "bad_variabl" (cols 4..15)
        state.buffer.delete(TextRange(TextPosition(0, 4), TextPosition(0, 15)))

        // Diagnostic and squiggle should be completely removed
        assertTrue(manager.diagnostics.isEmpty())
        assertTrue(state.spanManager.getSpansForLine(0).isEmpty())
    }

    @Test
    fun testReconciliationReusesMatchesRedrawsCommonAndRemovesResolved() {
        val buffer = TextBuffer("val a = 1\nval b = 2\nval c = 3")
        val state = EditorState(buffer)
        val manager = state.diagnosticManager

        val diagA = DiagnosticItem(
            range = TextRange(TextPosition(0, 4), TextPosition(0, 5)),
            message = "Unused a",
            severity = DiagnosticSeverity.Warning
        )
        val diagB = DiagnosticItem(
            range = TextRange(TextPosition(1, 4), TextPosition(1, 5)),
            message = "Unused b",
            severity = DiagnosticSeverity.Warning
        )

        manager.updateDiagnostics(listOf(diagA, diagB))
        assertEquals(2, manager.diagnostics.size)
        val originalIdA = manager.diagnostics[0].id

        // New analysis arrives:
        // - diagA is unchanged -> should be REUSED (same ID)
        // - diagB is resolved -> should be REMOVED
        // - diagC is new -> should be ADDED
        val incomingA = DiagnosticItem(
            range = TextRange(TextPosition(0, 4), TextPosition(0, 5)),
            message = "Unused a",
            severity = DiagnosticSeverity.Warning
        )
        val incomingC = DiagnosticItem(
            range = TextRange(TextPosition(2, 4), TextPosition(2, 5)),
            message = "Unused c",
            severity = DiagnosticSeverity.Warning
        )

        manager.updateDiagnostics(listOf(incomingA, incomingC))

        assertEquals(2, manager.diagnostics.size)
        // diagA reused with same ID
        assertEquals(originalIdA, manager.diagnostics[0].id)
        assertEquals("Unused a", manager.diagnostics[0].message)
        // diagC added
        assertEquals("Unused c", manager.diagnostics[1].message)
        // Line 1 squiggle removed
        assertTrue(state.spanManager.getSpansForLine(1).isEmpty())
        // Line 2 squiggle present
        assertTrue(state.spanManager.getSpansForLine(2).isNotEmpty())
    }
}
