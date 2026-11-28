/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.parser

import org.cosmicide.core.markdown.model.*

/**
 * High-performance Markdown parser generating a structured [MarkdownDocument] AST.
 *
 * Implements CommonMark and GitHub Flavored Markdown (GFM) specifications, including:
 * - GFM Tables with column alignment
 * - Fenced code blocks with language detection
 * - Headings (H1 to H6)
 * - Blockquotes (with recursive nesting)
 * - Ordered, unordered, and task checkbox lists
 * - Rich inlines (bold, italic, strikethrough, code, links, images, auto-links)
 */
object MarkdownParser {

    fun parse(markdown: String): MarkdownDocument {
        if (markdown.isBlank()) return MarkdownDocument(emptyList())

        val rawLines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = parseBlocks(rawLines)
        return MarkdownDocument(blocks)
    }

    private fun parseBlocks(lines: List<String>): List<MarkdownBlock> {
        val blocks = mutableListOf<MarkdownBlock>()
        var i = 0
        val n = lines.size

        while (i < n) {
            val line = lines[i]
            val trimmed = line.trim()

            // 1. Skip empty lines
            if (trimmed.isEmpty()) {
                i++
                continue
            }

            // 2. Fenced Code Blocks (``` or ~~~)
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                val fence = if (trimmed.startsWith("```")) "```" else "~~~"
                val lang = trimmed.removePrefix(fence).trim().takeIf { it.isNotEmpty() }
                val codeLines = mutableListOf<String>()
                i++
                while (i < n) {
                    val cur = lines[i]
                    if (cur.trim().startsWith(fence)) {
                        i++
                        break
                    }
                    codeLines.add(cur)
                    i++
                }
                blocks.add(CodeFenceBlock(code = codeLines.joinToString("\n"), language = lang))
                continue
            }

            // 3. Horizontal Rules (---, ***, ___)
            if (isHr(trimmed)) {
                blocks.add(HorizontalRuleBlock)
                i++
                continue
            }

            // 4. ATX Headings (# Heading)
            if (trimmed.startsWith("#")) {
                val level = trimmed.takeWhile { it == '#' }.length
                if (level in 1..6 && (trimmed.length == level || trimmed[level] == ' ')) {
                    val headingText = trimmed.substring(level).trim()
                    blocks.add(HeadingBlock(level = level, inlines = parseInlines(headingText)))
                    i++
                    continue
                }
            }

            // 5. GFM Tables (| Header | ...)
            if (trimmed.startsWith("|") || (trimmed.contains("|") && i + 1 < n && isTableSeparator(lines[i + 1]))) {
                val tableBlock = tryParseTable(lines, i)
                if (tableBlock != null) {
                    blocks.add(tableBlock.first)
                    i = tableBlock.second
                    continue
                }
            }

            // 6. Blockquotes (> quote)
            if (trimmed.startsWith(">")) {
                val quoteLines = mutableListOf<String>()
                while (i < n) {
                    val cur = lines[i].trim()
                    if (cur.startsWith(">")) {
                        quoteLines.add(cur.removePrefix(">").removePrefix(" "))
                        i++
                    } else if (cur.isNotEmpty() && !isBlockStarter(cur)) {
                        // Lazy continuation
                        quoteLines.add(cur)
                        i++
                    } else {
                        break
                    }
                }
                val childBlocks = parseBlocks(quoteLines)
                blocks.add(BlockQuoteBlock(childBlocks))
                continue
            }

            // 7. Lists (Unordered, Ordered, Task Lists)
            if (isListStarter(trimmed)) {
                val listResult = parseList(lines, i)
                blocks.add(listResult.first)
                i = listResult.second
                continue
            }

            // 8. Paragraphs (Accumulate until blank line or next block element)
            val paragraphLines = mutableListOf<String>()
            while (i < n) {
                val cur = lines[i]
                val curTrim = cur.trim()
                if (curTrim.isEmpty() || isBlockStarter(curTrim)) {
                    break
                }
                paragraphLines.add(curTrim)
                i++
            }
            if (paragraphLines.isNotEmpty()) {
                val text = paragraphLines.joinToString(" ")
                blocks.add(ParagraphBlock(parseInlines(text)))
            }
        }

        return blocks
    }

    private fun isHr(line: String): Boolean {
        val s = line.replace(" ", "")
        return (s.length >= 3 && (s.all { it == '-' } || s.all { it == '*' } || s.all { it == '_' }))
    }

    private fun isBlockStarter(line: String): Boolean {
        return line.startsWith("#") ||
                line.startsWith("```") ||
                line.startsWith("~~~") ||
                line.startsWith(">") ||
                isHr(line) ||
                isListStarter(line)
    }

    private fun isListStarter(line: String): Boolean {
        if (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")) return true
        val dotIdx = line.indexOf(". ")
        if (dotIdx in 1..4 && line.substring(0, dotIdx).all { it.isDigit() }) return true
        return false
    }

    private fun isTableSeparator(line: String): Boolean {
        val trimmed = line.trim().trim('|')
        if (trimmed.isEmpty()) return false
        val parts = trimmed.split('|')
        return parts.isNotEmpty() && parts.all { col ->
            val c = col.trim()
            c.isNotEmpty() && c.all { it == '-' || it == ':' } && c.contains('-')
        }
    }

    private fun tryParseTable(lines: List<String>, startIndex: Int): Pair<TableBlock, Int>? {
        if (startIndex + 1 >= lines.size) return null
        val headerLine = lines[startIndex].trim()
        val sepLine = lines[startIndex + 1].trim()

        if (!isTableSeparator(sepLine)) return null

        val sepCells = sepLine.trim('|').split('|').map { it.trim() }
        val alignments = sepCells.map { cell ->
            val starts = cell.startsWith(":")
            val ends = cell.endsWith(":")
            when {
                starts && ends -> TableAlignment.CENTER
                starts -> TableAlignment.LEFT
                ends -> TableAlignment.RIGHT
                else -> TableAlignment.NONE
            }
        }

        val headerCells = headerLine.trim('|').split('|').map { cell ->
            TableCell(parseInlines(cell.trim()))
        }

        val rows = mutableListOf<List<TableCell>>()
        var idx = startIndex + 2

        while (idx < lines.size) {
            val line = lines[idx].trim()
            if (line.isEmpty() || !line.contains("|") || isBlockStarter(line)) {
                break
            }
            val cells = line.trim('|').split('|').map { cell ->
                TableCell(parseInlines(cell.trim()))
            }
            rows.add(cells)
            idx++
        }

        return TableBlock(headers = headerCells, alignments = alignments, rows = rows) to idx
    }

    private fun parseList(lines: List<String>, startIndex: Int): Pair<ListBlock, Int> {
        val firstLine = lines[startIndex].trim()
        val isOrdered = firstLine.indexOf(". ").let { it in 1..4 && firstLine.substring(0, it).all { c -> c.isDigit() } }
        val startNumber = if (isOrdered) firstLine.substringBefore(". ").toIntOrNull() ?: 1 else 1

        val items = mutableListOf<ListItemBlock>()
        var idx = startIndex

        while (idx < lines.size) {
            val line = lines[idx]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                // Check if next line is continuation of list
                if (idx + 1 < lines.size && (lines[idx + 1].startsWith("  ") || isListStarter(lines[idx + 1].trim()))) {
                    idx++
                    continue
                } else {
                    break
                }
            }

            val isItemOrdered = trimmed.indexOf(". ").let { it in 1..4 && trimmed.substring(0, it).all { c -> c.isDigit() } }
            val isItemUnordered = trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")

            if (!isItemOrdered && !isItemUnordered) {
                // Check indentation continuation
                if (line.startsWith("  ") || line.startsWith("\t")) {
                    // Handled within item
                    idx++
                    continue
                } else {
                    break
                }
            }

            val rawContent = if (isItemOrdered) {
                trimmed.substringAfter(". ").trim()
            } else {
                trimmed.substring(2).trim()
            }

            // Check for task checkbox: [ ] or [x] or [X]
            val isTask = rawContent.startsWith("[ ] ") || rawContent.startsWith("[x] ") || rawContent.startsWith("[X] ")
            val isChecked = rawContent.startsWith("[x] ") || rawContent.startsWith("[X] ")
            val itemText = if (isTask) rawContent.substring(4).trim() else rawContent

            items.add(
                ListItemBlock(
                    inlines = parseInlines(itemText),
                    isTask = isTask,
                    isChecked = isChecked
                )
            )
            idx++
        }

        return ListBlock(items = items, isOrdered = isOrdered, startNumber = startNumber) to idx
    }

    /**
     * Parses inline Markdown text into structured [MarkdownInline] tokens.
     */
    fun parseInlines(text: String): List<MarkdownInline> {
        if (text.isEmpty()) return emptyList()

        val inlines = mutableListOf<MarkdownInline>()
        var i = 0
        val len = text.length
        val currentText = StringBuilder()

        fun flushText() {
            if (currentText.isNotEmpty()) {
                inlines.add(TextInline(currentText.toString()))
                currentText.setLength(0)
            }
        }

        while (i < len) {
            val c = text[i]

            // 1. Escaped characters (\*, \_, \`, etc.)
            if (c == '\\' && i + 1 < len) {
                currentText.append(text[i + 1])
                i += 2
                continue
            }

            // 2. Inline Code (`code`)
            if (c == '`') {
                val closingIdx = text.indexOf('`', i + 1)
                if (closingIdx != -1) {
                    flushText()
                    val codeContent = text.substring(i + 1, closingIdx)
                    inlines.add(CodeInline(codeContent))
                    i = closingIdx + 1
                    continue
                }
            }

            // 3. Images (![alt](url "title"))
            if (c == '!' && i + 1 < len && text[i + 1] == '[') {
                val endAlt = text.indexOf(']', i + 2)
                if (endAlt != -1 && endAlt + 1 < len && text[endAlt + 1] == '(') {
                    val endUrl = text.indexOf(')', endAlt + 2)
                    if (endUrl != -1) {
                        flushText()
                        val alt = text.substring(i + 2, endAlt)
                        val urlAndTitle = text.substring(endAlt + 2, endUrl).trim()
                        val (url, title) = parseUrlAndTitle(urlAndTitle)
                        inlines.add(ImageInline(altText = alt, url = url, title = title))
                        i = endUrl + 1
                        continue
                    }
                }
            }

            // 4. Links ([text](url "title"))
            if (c == '[') {
                val endText = text.indexOf(']', i + 1)
                if (endText != -1 && endText + 1 < len && text[endText + 1] == '(') {
                    val endUrl = text.indexOf(')', endText + 2)
                    if (endUrl != -1) {
                        flushText()
                        val linkText = text.substring(i + 1, endText)
                        val urlAndTitle = text.substring(endText + 2, endUrl).trim()
                        val (url, title) = parseUrlAndTitle(urlAndTitle)
                        inlines.add(LinkInline(children = parseInlines(linkText), url = url, title = title))
                        i = endUrl + 1
                        continue
                    }
                }
            }

            // 5. Bold & Italic (***bold italic***, **bold**, *italic*, __bold__, _italic_)
            if (c == '*' || c == '_') {
                val isTriple = i + 2 < len && text[i + 1] == c && text[i + 2] == c
                val isDouble = !isTriple && i + 1 < len && text[i + 1] == c

                if (isTriple) {
                    val closing = text.indexOf("$c$c$c", i + 3)
                    if (closing != -1) {
                        flushText()
                        val inner = text.substring(i + 3, closing)
                        inlines.add(BoldItalicInline(parseInlines(inner)))
                        i = closing + 3
                        continue
                    }
                } else if (isDouble) {
                    val closing = text.indexOf("$c$c", i + 2)
                    if (closing != -1) {
                        flushText()
                        val inner = text.substring(i + 2, closing)
                        inlines.add(BoldInline(parseInlines(inner)))
                        i = closing + 2
                        continue
                    }
                } else {
                    // Single * or _
                    val closing = text.indexOf(c, i + 1)
                    if (closing != -1) {
                        flushText()
                        val inner = text.substring(i + 1, closing)
                        inlines.add(ItalicInline(parseInlines(inner)))
                        i = closing + 1
                        continue
                    }
                }
            }

            // 6. Strikethrough (~~text~~)
            if (c == '~' && i + 1 < len && text[i + 1] == '~') {
                val closing = text.indexOf("~~", i + 2)
                if (closing != -1) {
                    flushText()
                    val inner = text.substring(i + 2, closing)
                    inlines.add(StrikeThroughInline(parseInlines(inner)))
                    i = closing + 2
                    continue
                }
            }

            // 7. Auto-links (https://... or http://...)
            if (text.startsWith("https://", i) || text.startsWith("http://", i)) {
                var urlEnd = i
                while (urlEnd < len && !text[urlEnd].isWhitespace() && text[urlEnd] !in setOf(')', ']', '>', '"', '\'')) {
                    urlEnd++
                }
                val url = text.substring(i, urlEnd)
                flushText()
                inlines.add(LinkInline(children = listOf(TextInline(url)), url = url))
                i = urlEnd
                continue
            }

            currentText.append(c)
            i++
        }

        flushText()
        return inlines
    }

    private fun parseUrlAndTitle(raw: String): Pair<String, String?> {
        val quoteIdx = raw.indexOf('"')
        return if (quoteIdx != -1) {
            val url = raw.substring(0, quoteIdx).trim()
            val title = raw.substring(quoteIdx + 1).trimEnd('"')
            url to title
        } else {
            raw to null
        }
    }
}
