package org.cosmicide.plugin

import org.cosmicide.project.CommandRequest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class AndroidCommandExecutionServiceTest {

    @Test
    fun `command request passes executable and arguments directly`() {
        val request = CommandRequest(
            command = "bash",
            arguments = listOf("-i", "-c", "gradle init --type basic"),
            workingDirectory = File("/tmp")
        )

        assertEquals("bash", request.command)
        assertEquals(listOf("-i", "-c", "gradle init --type basic"), request.arguments)
    }
}
