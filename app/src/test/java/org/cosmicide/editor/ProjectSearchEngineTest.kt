/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor

import kotlinx.coroutines.runBlocking
import org.cosmicide.ui.editor.ProjectSearchEngine
import org.cosmicide.ui.editor.ProjectSearchOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectSearchEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `regex search matches patterns that do not appear literally`() = runBlocking {
        val root = tempFolder.newFolder("proj")
        File(root, "Main.kt").writeText("fun greetUser(name: String) {}\nfun helper() {}\nval x = 1\n")

        val results = ProjectSearchEngine.searchAll(
            projectRoot = root,
            query = "fun\\s+\\w+",
            options = ProjectSearchOptions(isRegex = true)
        )

        assertEquals(1, results.size)
        assertEquals(2, results.first().matches.size)
        assertEquals(0, results.first().matches[0].line)
        assertEquals(1, results.first().matches[1].line)
    }

    @Test
    fun `glob include and exclude filters restrict searched files`() = runBlocking {
        val root = tempFolder.newFolder("proj-glob")
        val src = File(root, "src").apply { mkdirs() }
        File(src, "App.kt").writeText("val target = 1")
        File(src, "AppTest.kt").writeText("val target = 2")
        File(src, "README.md").writeText("target docs")

        val results = ProjectSearchEngine.searchAll(
            projectRoot = root,
            query = "target",
            options = ProjectSearchOptions(
                includeGlob = "*.kt",
                excludeGlob = "*Test.kt"
            )
        )

        assertEquals(1, results.size)
        assertEquals("App.kt", results.first().file.name)
    }

    @Test
    fun `search prefers open in-memory buffers over stale disk content`() = runBlocking {
        val root = tempFolder.newFolder("proj-buf")
        val file = File(root, "Live.kt").apply { writeText("val staleToken = 0") }

        val results = ProjectSearchEngine.searchAll(
            projectRoot = root,
            query = "freshToken",
            openBuffers = mapOf(file to "val freshToken = 42")
        )

        assertEquals(1, results.size)
        assertEquals(1, results.first().matches.size)
    }

    @Test
    fun `replaceInFiles updates disk files and routes open files to callback`() = runBlocking {
        val root = tempFolder.newFolder("proj-replace")
        val diskFile = File(root, "Disk.kt").apply { writeText("val oldVal = 1\nval oldVal2 = 2") }
        val openFile = File(root, "Open.kt").apply { writeText("val oldVal = 3") }
        var replacedOpenText: String? = null

        val summary = ProjectSearchEngine.replaceInFiles(
            targetFiles = listOf(diskFile, openFile),
            query = "oldVal",
            replacement = "newVal",
            options = ProjectSearchOptions(wholeWord = true),
            openBuffers = mapOf(openFile to "val oldVal = 99"),
            onReplaceOpenBuffer = { _, updated -> replacedOpenText = updated }
        )

        assertEquals(2, summary.filesModified)
        assertEquals(2, summary.replacementsCount)
        assertEquals("val newVal = 1\nval oldVal2 = 2", diskFile.readText())
        assertEquals("val newVal = 99", replacedOpenText)
        // Open file on disk was untouched because callback owned the buffer update
        assertTrue(openFile.readText().contains("oldVal"))
    }
}
