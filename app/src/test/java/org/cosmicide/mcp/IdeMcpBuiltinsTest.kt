/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.cosmicide.plugin.HostWorkspaceService
import org.cosmicide.project.CommandExecutionService
import org.cosmicide.project.CommandRequest
import org.cosmicide.project.CommandResult
import org.cosmicide.project.Language
import org.cosmicide.project.Project
import org.cosmicide.project.TerminalHostService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class IdeMcpBuiltinsTest {

    private val fakeExec = object : CommandExecutionService {
        override fun isCommandAvailable(command: String, workingDirectory: File) = true
        override suspend fun execute(request: CommandRequest, onOutput: (String) -> Unit) =
            CommandResult(0, "ok")
    }

    private val fakeTerminal = object : TerminalHostService {
        override fun openTerminal(title: String, workingDirectory: File, command: String?, arguments: List<String>) = true
    }

    @Test
    fun `ide_read_file and template resource enforce project confinement`() = runBlocking {
        val root = Files.createTempDirectory("cosmic-ide-mcp-test").toFile()
        try {
            val project = Project(root, Language.Empty)
            val workspace = HostWorkspaceService()
            workspace.updateSession(project, null, emptyList())
            val src = File(root, "src/App.kt").apply {
                parentFile?.mkdirs()
                writeText("fun main() {\n    println(\"hi\")\n}")
            }

            val builtins = IdeMcpBuiltins(workspace, fakeExec, fakeTerminal, null)
            val readTool = builtins.tools().first { it.tool.name == "ide_read_file" }

            val ok = readTool.handler(buildJsonObject { put("path", "src/App.kt") })
            assertTrue(!ok.isError)
            assertTrue(ok.plainText().contains("println"))

            val escape = readTool.handler(buildJsonObject { put("path", "../etc/passwd") })
            assertTrue(escape.isError)

            val res = builtins.readTemplateResource("cosmic://project/file/src/App.kt")
            assertEquals(src.readText(), res?.firstOrNull()?.text)
        } finally {
            root.deleteRecursively()
        }
    }
}
