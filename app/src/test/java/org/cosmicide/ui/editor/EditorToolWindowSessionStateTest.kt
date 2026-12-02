package org.cosmicide.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class EditorToolWindowSessionStateTest {

    @Test
    fun `terminal commands always receive independent tabs`() {
        val state = EditorToolWindowSessionState()
            .openTerminal("Terminal", "bash", listOf("-i"))
            .openTerminal("Tests", "bash", listOf("-lc", "make test"))

        assertEquals(listOf(1, 2), state.buildSessions.map { it.id })
        assertEquals("build:2", state.selectedTabId)
        assertNull(state.buildSessions.first().workingDirectory)
        assertEquals(emptyMap<String, String>(), state.buildSessions.first().environment)
    }

    @Test
    fun `terminal commands preserve custom working directory and environment`() {
        val customDir = File("/tmp/custom-work")
        val env = mapOf("RUST_BACKTRACE" to "1")
        val state = EditorToolWindowSessionState()
            .openTerminal(
                title = "Cargo Run",
                command = "bash",
                arguments = listOf("-c", "cargo run"),
                workingDirectory = customDir,
                environment = env
            )

        val session = state.buildSessions.single()
        assertEquals("Cargo Run", session.task)
        assertEquals(customDir, session.workingDirectory)
        assertEquals(env, session.environment)
    }
}
