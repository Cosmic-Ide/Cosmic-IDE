/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMateGrammarEngineTest {

    @Test
    fun testJsonGrammarParser() {
        val json = """
            {
              "scopeName": "source.sample",
              "fileTypes": ["sample", "smp"],
              "patterns": [
                {
                  "name": "comment.line.sample",
                  "match": "//.*$"
                },
                {
                  "name": "string.quoted.sample",
                  "match": "\"(?:\\\\.|[^\"\\\\])*\""
                },
                {
                  "include": "#keywords"
                }
              ],
              "repository": {
                "keywords": {
                  "name": "keyword.control.sample",
                  "match": "\\b(?:function|let|return)\\b"
                }
              }
            }
        """.trimIndent()

        val grammar = TextMateGrammarParser.parse(json)
        assertEquals("source.sample", grammar.scopeName)
        assertEquals(listOf("sample", "smp"), grammar.fileTypes)
        assertEquals(3, grammar.patterns.size)
        assertTrue(grammar.repository.containsKey("keywords"))

        val compiled = CompiledGrammar(grammar)
        assertEquals(3, compiled.rootRules.size)

        val result = compiled.tokenizeLine("let x = \"hello\"; // test", null)
        assertTrue(result.tokens.any { it.scope == "keyword.control.sample" && it.startCol == 0 && it.endCol == 3 })
        assertTrue(result.tokens.any { it.scope == "string.quoted.sample" && it.startCol == 8 && it.endCol == 15 })
        assertTrue(result.tokens.any { it.scope == "comment.line.sample" && it.startCol == 17 })
    }

    @Test
    fun testIncrementalTokenizationAndBailout() {
        val grammar = BuiltinGrammars.PYTHON
        val compiled = CompiledGrammar(grammar)

        val code = """
            # Header comment
            def foo():
                '''Multi
                line
                docstring'''
                return 42
        """.trimIndent()
        val buffer = TextBuffer(code)

        val cache = IncrementalTextMateTokenCache(compiled, buffer)
        assertEquals(6, cache.lineCount)

        // Line 2: '''Multi -> starts multi-line docstring
        val tokensLine2 = cache.getTokensForLine(2)
        assertTrue(tokensLine2.isNotEmpty())

        // Line 3: inside docstring
        val tokensLine3 = cache.getTokensForLine(3)
        assertEquals(1, tokensLine3.size)
        assertEquals("comment.block.python", tokensLine3[0].scope)

        // Line 4: docstring''' -> ends docstring
        val tokensLine4 = cache.getTokensForLine(4)
        assertTrue(tokensLine4.isNotEmpty())

        // Now test single-line edit that doesn't change line boundary state
        // Editing "return 42" to "return 100" at line 5
        buffer.replace(
            TextRange(TextPosition(5, 11), TextPosition(5, 13)),
            "100"
        )
        val tokensLine5 = cache.getTokensForLine(5)
        assertTrue(tokensLine5.any { it.scope == "keyword.control.python" })
        assertTrue(tokensLine5.any { it.scope == "constant.numeric.python" })
    }

    @Test
    fun testIncrementalGrammarHighlighter() {
        val code = """
            def greet():
                return "hello"
        """.trimIndent()
        val buffer = TextBuffer(code)
        val state = EditorState(buffer)

        val grammar = TextMateGrammarRegistry.getGrammarForLanguage("python")
        assertNotNull(grammar)

        val highlighter = IncrementalGrammarHighlighter(state, grammar!!)

        // Check line 0 spans
        val line0Spans = state.spanManager.getSpansForLine(0)
        assertTrue(line0Spans.any { it.startColumn == 0 && it.endColumn == 3 }) // "def"
        assertTrue(line0Spans.any { it.startColumn == 4 && it.endColumn == 9 }) // "greet"

        // Type a comment before "def"
        state.setCursor(TextPosition(0, 0))
        state.insertText("# comment\n")

        // Now line 0 is comment, line 1 is "def greet():"
        val newLine0 = state.spanManager.getSpansForLine(0)
        assertTrue(newLine0.any { it.startColumn == 0 })

        val newLine1 = state.spanManager.getSpansForLine(1)
        assertTrue(newLine1.any { it.startColumn == 0 && it.endColumn == 3 }) // "def"

        highlighter.dispose()
        // Spans of priority 40 should be cleared
        assertEquals(0, state.spanManager.getSpansForLine(0).filter { it.priority == 40 }.size)
    }

    @Test
    fun testGenerateSemanticTokens5Tuples() {
        val code = """
            val x = 123
            fun test() {
                return x
            }
        """.trimIndent()
        val buffer = TextBuffer(code)

        val tokenTypes = listOf("keyword", "number", "function", "variable")
        val data = TextMateGrammarRegistry.generateSemanticTokenData(buffer, "kotlin", tokenTypes)

        assertTrue(data.isNotEmpty())
        assertEquals(0, data.size % 5)
    }
}
