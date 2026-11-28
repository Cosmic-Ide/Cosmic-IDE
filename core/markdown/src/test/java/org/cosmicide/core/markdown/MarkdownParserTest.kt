/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown

import org.cosmicide.core.editor.syntax.textmate.TextMateGrammarRegistry
import org.cosmicide.core.markdown.dsl.registerMarkdownGrammars
import org.cosmicide.core.markdown.model.*
import org.cosmicide.core.markdown.parser.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    @Test
    fun testHeadings() {
        val md = """
            # Heading 1
            ## Heading 2
            ### Heading 3
            ###### Heading 6
        """.trimIndent()

        val doc = MarkdownParser.parse(md)
        assertEquals(4, doc.blocks.size)

        val h1 = doc.blocks[0] as HeadingBlock
        assertEquals(1, h1.level)
        assertEquals("Heading 1", (h1.inlines.first() as TextInline).text)

        val h2 = doc.blocks[1] as HeadingBlock
        assertEquals(2, h2.level)
        assertEquals("Heading 2", (h2.inlines.first() as TextInline).text)

        val h3 = doc.blocks[2] as HeadingBlock
        assertEquals(3, h3.level)

        val h6 = doc.blocks[3] as HeadingBlock
        assertEquals(6, h6.level)
    }

    @Test
    fun testFencedCodeBlock() {
        val md = """
            ```kotlin
            fun main() {
                println("Hello Markdown")
            }
            ```
        """.trimIndent()

        val doc = MarkdownParser.parse(md)
        assertEquals(1, doc.blocks.size)

        val codeBlock = doc.blocks[0] as CodeFenceBlock
        assertEquals("kotlin", codeBlock.language)
        assertTrue(codeBlock.code.contains("fun main()"))
        assertTrue(codeBlock.code.contains("println(\"Hello Markdown\")"))
    }

    @Test
    fun testGfmTable() {
        val md = """
            | Item | Quantity | Price |
            | :--- | :---: | ---: |
            | Apple | 10 | $1.50 |
            | Orange | 5 | $2.00 |
        """.trimIndent()

        val doc = MarkdownParser.parse(md)
        assertEquals(1, doc.blocks.size)

        val table = doc.blocks[0] as TableBlock
        assertEquals(3, table.headers.size)
        assertEquals("Item", (table.headers[0].inlines[0] as TextInline).text)
        assertEquals("Quantity", (table.headers[1].inlines[0] as TextInline).text)
        assertEquals("Price", (table.headers[2].inlines[0] as TextInline).text)

        assertEquals(listOf(TableAlignment.LEFT, TableAlignment.CENTER, TableAlignment.RIGHT), table.alignments)
        assertEquals(2, table.rows.size)

        assertEquals("Apple", (table.rows[0][0].inlines[0] as TextInline).text)
        assertEquals("10", (table.rows[0][1].inlines[0] as TextInline).text)
        assertEquals("Orange", (table.rows[1][0].inlines[0] as TextInline).text)
    }

    @Test
    fun testBlockQuotes() {
        val md = """
            > This is a quote.
            > It spans multiple lines.
        """.trimIndent()

        val doc = MarkdownParser.parse(md)
        assertEquals(1, doc.blocks.size)

        val quote = doc.blocks[0] as BlockQuoteBlock
        assertEquals(1, quote.blocks.size)
        val para = quote.blocks[0] as ParagraphBlock
        val text = para.inlines.joinToString("") { (it as? TextInline)?.text ?: "" }
        assertTrue(text.contains("This is a quote"))
        assertTrue(text.contains("It spans multiple lines"))
    }

    @Test
    fun testListsAndTaskCheckboxes() {
        val md = """
            - [x] Completed task
            - [ ] Incomplete task
            - Normal bullet item
        """.trimIndent()

        val doc = MarkdownParser.parse(md)
        assertEquals(1, doc.blocks.size)

        val list = doc.blocks[0] as ListBlock
        assertFalse(list.isOrdered)
        assertEquals(3, list.items.size)

        val item1 = list.items[0]
        assertTrue(item1.isTask)
        assertTrue(item1.isChecked)
        assertEquals("Completed task", (item1.inlines[0] as TextInline).text)

        val item2 = list.items[1]
        assertTrue(item2.isTask)
        assertFalse(item2.isChecked)
        assertEquals("Incomplete task", (item2.inlines[0] as TextInline).text)

        val item3 = list.items[2]
        assertFalse(item3.isTask)
        assertEquals("Normal bullet item", (item3.inlines[0] as TextInline).text)
    }

    @Test
    fun testOrderedList() {
        val md = """
            1. First step
            2. Second step
            3. Third step
        """.trimIndent()

        val doc = MarkdownParser.parse(md)
        assertEquals(1, doc.blocks.size)

        val list = doc.blocks[0] as ListBlock
        assertTrue(list.isOrdered)
        assertEquals(1, list.startNumber)
        assertEquals(3, list.items.size)
    }

    @Test
    fun testInlineFormatting() {
        val text = "This is **bold**, *italic*, ***bold italic***, ~~struck~~, and `inline code` with a [link](https://cosmicide.org)."
        val inlines = MarkdownParser.parseInlines(text)

        assertTrue(inlines.any { it is BoldInline })
        assertTrue(inlines.any { it is ItalicInline })
        assertTrue(inlines.any { it is BoldItalicInline })
        assertTrue(inlines.any { it is StrikeThroughInline })
        assertTrue(inlines.any { it is CodeInline && it.code == "inline code" })

        val link = inlines.filterIsInstance<LinkInline>().firstOrNull()
        assertNotNull(link)
        assertEquals("https://cosmicide.org", link?.url)
    }

    @Test
    fun testMarkdownGrammarDslRegistration() {
        registerMarkdownGrammars {
            grammar(language = "customdsl", scopeName = "source.customdsl", fileTypes = listOf("cdsl")) {
                rule("keyword.control", "\\b(action|trigger|when)\\b")
                rule("string.quoted", "\"[^\"]*\"")
            }
        }

        val compiled = TextMateGrammarRegistry.getGrammarForLanguage("customdsl")
        assertNotNull(compiled)
        assertEquals("source.customdsl", compiled?.rawGrammar?.scopeName)
    }
}
