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
import org.cosmicide.core.markdown.ui.components.parseSvgIntrinsicSize
import org.cosmicide.core.markdown.ui.components.resolveLocalImageFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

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

    @Test
    fun testAngleBracketAutolinks() {
        val inlines = MarkdownParser.parseInlines(
            "Visit <https://cosmicide.org> or email <mailto:dev@cosmicide.org>."
        )
        val links = inlines.filterIsInstance<LinkInline>()
        assertEquals(2, links.size)
        assertEquals("https://cosmicide.org", links[0].url)
        assertEquals("https://cosmicide.org", (links[0].children.first() as TextInline).text)
        assertEquals("mailto:dev@cosmicide.org", links[1].url)
        assertEquals("dev@cosmicide.org", (links[1].children.first() as TextInline).text)
    }

    @Test
    fun testLinkedImageParsing() {
        val inlines = MarkdownParser.parseInlines(
            "[![Build](https://img.shields.io/badge/build-passing-green)](https://github.com/Cosmic-IDE)"
        )
        assertEquals(1, inlines.size)
        val link = inlines[0] as LinkInline
        assertEquals("https://github.com/Cosmic-IDE", link.url)
        assertEquals(1, link.children.size)
        val img = link.children[0] as ImageInline
        assertEquals("Build", img.altText)
        assertEquals("https://img.shields.io/badge/build-passing-green", img.url)
    }

    @Test
    fun testReferenceStyleLinksAndImages() {
        val md = """
            Check out [Cosmic IDE][site] and see ![Logo][logo].

            [site]: https://cosmicide.org "Cosmic IDE"
            [logo]: ./assets/logo.png
        """.trimIndent()

        val doc = MarkdownParser.parse(md)
        assertEquals(1, doc.blocks.size)
        val para = doc.blocks[0] as ParagraphBlock

        val link = para.inlines.filterIsInstance<LinkInline>().single()
        assertEquals("https://cosmicide.org", link.url)
        assertEquals("Cosmic IDE", link.title)
        assertEquals("Cosmic IDE", (link.children.single() as TextInline).text)

        val img = para.inlines.filterIsInstance<ImageInline>().single()
        assertEquals("Logo", img.altText)
        assertEquals("./assets/logo.png", img.url)
    }

    @Test
    fun testNestedLists() {
        val md = """
            - Parent item
              - Nested bullet
              - Another nested bullet
            - Second parent
        """.trimIndent()

        val doc = MarkdownParser.parse(md)
        assertEquals(1, doc.blocks.size)
        val list = doc.blocks[0] as ListBlock
        assertEquals(2, list.items.size)

        val firstItem = list.items[0]
        assertEquals("Parent item", (firstItem.inlines.single() as TextInline).text)
        assertEquals(1, firstItem.childBlocks.size)
        val nestedList = firstItem.childBlocks[0] as ListBlock
        assertEquals(2, nestedList.items.size)
        assertEquals("Nested bullet", (nestedList.items[0].inlines.single() as TextInline).text)
        assertEquals("Another nested bullet", (nestedList.items[1].inlines.single() as TextInline).text)
    }

    @Test
    fun testLocalImagePathConfinement() {
        val tempRoot = Files.createTempDirectory("md-img-test").toFile()
        val outsideFile = Files.createTempFile("outside", ".png").toFile()
        try {
            val docsDir = java.io.File(tempRoot, "docs").apply { mkdirs() }
            val insideImage = java.io.File(docsDir, "diagram.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }

            val resolved = resolveLocalImageFile("./diagram.png?raw=true", baseDir = docsDir, rootDir = tempRoot)
            assertNotNull(resolved)
            assertEquals(insideImage.canonicalPath, resolved?.canonicalPath)

            val escaped = resolveLocalImageFile("../../${outsideFile.name}", baseDir = docsDir, rootDir = tempRoot)
            assertNull(escaped)

            assertNull(resolveLocalImageFile("https://example.com/a.png", baseDir = docsDir, rootDir = tempRoot))
        } finally {
            outsideFile.delete()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun testHtmlElementsAndDetailsParsing() {
        val md = """
            <p align="center">
              <img src="https://example.com/logo.png" alt="Logo" width="120" height="40"/>
            </p>

            Press <kbd>Ctrl+S</kbd> or visit <a href="https://cosmicide.org">Website</a>.

            <details>
            <summary>More Info</summary>
            Hidden **details** text
            </details>
        """.trimIndent()

        val doc = MarkdownParser.parse(md)
        assertEquals(3, doc.blocks.size)

        val imgPara = doc.blocks[0] as ParagraphBlock
        val img = imgPara.inlines.filterIsInstance<ImageInline>().single()
        assertEquals("https://example.com/logo.png", img.url)
        assertEquals("Logo", img.altText)
        assertEquals(120, img.widthDp)
        assertEquals(40, img.heightDp)

        val textPara = doc.blocks[1] as ParagraphBlock
        assertTrue(textPara.inlines.any { it is CodeInline && it.code == "Ctrl+S" })
        val link = textPara.inlines.filterIsInstance<LinkInline>().single()
        assertEquals("https://cosmicide.org", link.url)

        val details = doc.blocks[2] as DetailsBlock
        assertEquals("More Info", (details.summary.single() as TextInline).text)
        assertEquals(1, details.blocks.size)
        assertTrue((details.blocks[0] as ParagraphBlock).inlines.any { it is BoldInline })
    }

    @Test
    fun testSvgIntrinsicSizeParsing() {
        val badgeSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="104" height="20" role="img"></svg>"""
        assertEquals(104f to 20f, parseSvgIntrinsicSize(badgeSvg))

        val viewBoxSvg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 240 48"></svg>"""
        assertEquals(240f to 48f, parseSvgIntrinsicSize(viewBoxSvg))

        val xmlPrologSvg = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!-- badge -->
            <svg xmlns="http://www.w3.org/2000/svg" width="120" height="20"></svg>
        """.trimIndent()
        assertEquals(120f to 20f, parseSvgIntrinsicSize(xmlPrologSvg))
    }
}
