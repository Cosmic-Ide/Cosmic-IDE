/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor

import org.cosmicide.ui.editor.ProblemSeverity
import org.cosmicide.ui.editor.ProblemSeverityFilter
import org.cosmicide.ui.editor.ProblemsAggregator
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.Range
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProblemsAggregatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `aggregates, counts, scopes to project root, and filters by severity and query`() {
        val root = tempFolder.newFolder("proj-diag")
        val otherRoot = tempFolder.newFolder("other-proj")
        val fileA = File(root, "src/A.kt").apply { parentFile?.mkdirs(); writeText("a") }
        val fileB = File(root, "src/B.kt").apply { parentFile?.mkdirs(); writeText("b") }
        val foreign = File(otherRoot, "Foreign.kt").apply { writeText("c") }

        val map = mapOf(
            fileA.canonicalPath to PublishDiagnosticsParams(
                fileA.toURI().toString(),
                listOf(
                    Diagnostic(Range(Position(2, 0), Position(2, 5)), "Unresolved symbol foo", DiagnosticSeverity.Error, "kotlin"),
                    Diagnostic(Range(Position(5, 0), Position(5, 4)), "Unused variable", DiagnosticSeverity.Warning, "kotlin")
                )
            ),
            fileB.canonicalPath to PublishDiagnosticsParams(
                fileB.toURI().toString(),
                listOf(
                    Diagnostic(Range(Position(0, 0), Position(0, 3)), "Deprecated API", DiagnosticSeverity.Information, "lint")
                )
            ),
            foreign.canonicalPath to PublishDiagnosticsParams(
                foreign.toURI().toString(),
                listOf(
                    Diagnostic(Range(Position(0, 0), Position(0, 1)), "Foreign error", DiagnosticSeverity.Error, "kotlin")
                )
            )
        )

        val all = ProblemsAggregator.aggregate(map, root)
        assertEquals(1, all.errorCount)
        assertEquals(1, all.warningCount)
        assertEquals(1, all.infoCount)
        assertEquals(2, all.groups.size)
        assertEquals("A.kt", all.groups.first().fileName)

        val errorsOnly = ProblemsAggregator.aggregate(map, root, filter = ProblemSeverityFilter.ERRORS)
        assertEquals(1, errorsOnly.groups.size)
        assertEquals(1, errorsOnly.groups.first().entries.size)
        assertEquals(ProblemSeverity.ERROR, errorsOnly.groups.first().entries.first().severity)

        val queried = ProblemsAggregator.aggregate(map, root, query = "Unused")
        assertEquals(1, queried.groups.size)
        assertEquals("Unused variable", queried.groups.first().entries.first().message)
    }
}
