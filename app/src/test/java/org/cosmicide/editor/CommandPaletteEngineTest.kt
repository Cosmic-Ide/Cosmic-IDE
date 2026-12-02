/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor

import org.cosmicide.ui.editor.CommandPaletteEngine
import org.cosmicide.ui.editor.PaletteCandidate
import org.cosmicide.ui.editor.PaletteMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CommandPaletteEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parseInput detects all palette prefixes`() {
        assertEquals(PaletteMode.COMMANDS, CommandPaletteEngine.parseInput(">format").mode)
        assertEquals("format", CommandPaletteEngine.parseInput("> format").query)
        assertEquals(PaletteMode.DOCUMENT_SYMBOLS, CommandPaletteEngine.parseInput("@onCreate").mode)
        assertEquals(PaletteMode.WORKSPACE_SYMBOLS, CommandPaletteEngine.parseInput("#EditorViewModel").mode)
        assertEquals(PaletteMode.FILES, CommandPaletteEngine.parseInput("Main.kt").mode)

        val lineParsed = CommandPaletteEngine.parseInput(":42:7")
        assertEquals(PaletteMode.GO_TO_LINE, lineParsed.mode)
        assertEquals(42, lineParsed.lineNumber)
        assertEquals(7, lineParsed.columnNumber)
    }

    @Test
    fun `parseLineColumn validates bounds and converts to zero-based`() {
        assertEquals(0 to 0, CommandPaletteEngine.parseLineColumn("1", 10))
        assertEquals(9 to 4, CommandPaletteEngine.parseLineColumn("10:5", 10))
        assertNull(CommandPaletteEngine.parseLineColumn("0", 10))
        assertNull(CommandPaletteEngine.parseLineColumn("11", 10))
    }

    @Test
    fun `fuzzyMatch ranks camelCase and exact matches above loose subsequences`() {
        val candidates = listOf(
            PaletteCandidate("1", "EditorViewModel.kt", "app/model"),
            PaletteCandidate("2", "ExampleDifferentValuesMap.kt", "app/other"),
            PaletteCandidate("3", "README.md", "")
        )

        val ranked = CommandPaletteEngine.rankCandidates("EVM", candidates)
        assertEquals(2, ranked.size)
        assertEquals("1", ranked.first().item)
        assertNotNull(CommandPaletteEngine.fuzzyMatch("evm", "EditorViewModel.kt"))
        assertNull(CommandPaletteEngine.fuzzyMatch("xyz", "EditorViewModel.kt"))
    }

    @Test
    fun `collectProjectFiles skips ignored build and hidden directories`() {
        val root = tempFolder.newFolder("proj-palette")
        File(root, "src/Main.kt").apply { parentFile?.mkdirs(); writeText("") }
        File(root, "build/Gen.kt").apply { parentFile?.mkdirs(); writeText("") }
        File(root, ".git/config").apply { parentFile?.mkdirs(); writeText("") }

        val files = CommandPaletteEngine.collectProjectFiles(root)
        assertEquals(1, files.size)
        assertTrue(files.first().name == "Main.kt")
    }
}
