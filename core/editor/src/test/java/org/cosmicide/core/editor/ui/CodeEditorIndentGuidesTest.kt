/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.ui

import org.cosmicide.core.editor.model.TextBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

class CodeEditorIndentGuidesTest {

    @Test
    fun testIndentSpacesOnNonEmptyLines() {
        val buffer = TextBuffer("    val a = 1\n        val b = 2")
        assertEquals(4, CodeEditorRenderer.getLineIndentSpaces(buffer, 0, 4))
        assertEquals(8, CodeEditorRenderer.getLineIndentSpaces(buffer, 1, 4))
    }

    @Test
    fun testIndentSpacesOnEmptyLineBetweenIndentedLines() {
        val code = """
            fun test() {
                val a = 1

                val b = 2
            }
        """.trimIndent()
        val buffer = TextBuffer(code)
        // Line 0: fun test() { (0 spaces)
        // Line 1:     val a = 1 (4 spaces)
        // Line 2: (empty line) -> should infer 4 spaces!
        // Line 3:     val b = 2 (4 spaces)
        // Line 4: } (0 spaces)
        assertEquals(0, CodeEditorRenderer.getLineIndentSpaces(buffer, 0, 4))
        assertEquals(4, CodeEditorRenderer.getLineIndentSpaces(buffer, 1, 4))
        assertEquals(4, CodeEditorRenderer.getLineIndentSpaces(buffer, 2, 4))
        assertEquals(4, CodeEditorRenderer.getLineIndentSpaces(buffer, 3, 4))
        assertEquals(0, CodeEditorRenderer.getLineIndentSpaces(buffer, 4, 4))
    }

    @Test
    fun testIndentSpacesOnEmptyLineAfterOpeningBrace() {
        val code = """
            fun test() {

                val a = 1
            }
        """.trimIndent()
        val buffer = TextBuffer(code)
        // Line 1 is empty immediately following '{' -> should infer 4 spaces!
        assertEquals(4, CodeEditorRenderer.getLineIndentSpaces(buffer, 1, 4))
    }

    @Test
    fun testIndentSpacesOnEmptyLineBeforeClosingBrace() {
        val code = """
            fun test() {
                val a = 1

            }
        """.trimIndent()
        val buffer = TextBuffer(code)
        // Line 2 is empty before '}' -> should continue block indent of 4 spaces!
        assertEquals(4, CodeEditorRenderer.getLineIndentSpaces(buffer, 2, 4))
    }

    @Test
    fun testIndentSpacesOnEmptyLineAtRootLevel() {
        val code = """
            fun a() {
            }

            fun b() {
            }
        """.trimIndent()
        val buffer = TextBuffer(code)
        // Line 2 is between '}' and 'fun b()' -> 0 spaces (no indent guides at root level)
        assertEquals(0, CodeEditorRenderer.getLineIndentSpaces(buffer, 2, 4))
    }

    @Test
    fun testIndentSpacesOnEmptyLineAfterIndentedClosingBraceDropsToOuterIndent() {
        val code = """
            fun outer() {
                if (true) {
                    work()
                }

            val topLevel = 1
        """.trimIndent()
        val buffer = TextBuffer(code)
        // Line 4 is blank after indented '}' (4 spaces) and before topLevel (0 spaces) -> 0 spaces
        assertEquals(0, CodeEditorRenderer.getLineIndentSpaces(buffer, 4, 4))
    }
}
