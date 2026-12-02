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

    private val REF_DEF_REGEX = Regex(
        """^\s{0,3}\[([^\]]+)\]:\s*<?([^\s>]+)>?(?:\s+(?:"([^"]*)"|'([^']*)'|\(([^)]*)\)))?\s*$"""
    )

    fun parse(markdown: String): MarkdownDocument {
        if (markdown.isBlank()) return MarkdownDocument(emptyList())

        val rawLines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val (contentLines, refLinks) = extractReferenceDefinitions(rawLines)
        val blocks = parseBlocks(contentLines, refLinks)
        return MarkdownDocument(blocks)
    }

    private fun extractReferenceDefinitions(
        rawLines: List<String>,
    ): Pair<List<String>, Map<String, Pair<String, String?>>> {
        val refLinks = LinkedHashMap<String, Pair<String, String?>>()
        val contentLines = ArrayList<String>(rawLines.size)
        var activeFence: String? = null

        for (line in rawLines) {
            val trimmed = line.trim()
            if (activeFence == null) {
                if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                    activeFence = if (trimmed.startsWith("```")) "```" else "~~~"
                    contentLines.add(line)
                    continue
                }
                val match = REF_DEF_REGEX.matchEntire(line)
                if (match != null) {
                    val key = match.groupValues[1].trim().lowercase()
                    val url = match.groupValues[2].trim()
                    val title = match.groupValues[3].takeIf { it.isNotEmpty() }
                        ?: match.groupValues[4].takeIf { it.isNotEmpty() }
                        ?: match.groupValues[5].takeIf { it.isNotEmpty() }
                    refLinks[key] = url to title
                    continue
                }
            } else if (trimmed.startsWith(activeFence)) {
                activeFence = null
            }
            contentLines.add(line)
        }
        return contentLines to refLinks
    }

    private fun parseBlocks(
        lines: List<String>,
        refLinks: Map<String, Pair<String, String?>> = emptyMap(),
    ): List<MarkdownBlock> {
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
                    blocks.add(HeadingBlock(level = level, inlines = parseInlines(headingText, refLinks)))
                    i++
                    continue
                }
            }

            // 4b. HTML Comments & Block HTML (<details>, <p>, <div>, <h1>-<h6>, <hr>, <pre>, <ul>/<ol>, <blockquote>)
            if (trimmed.startsWith("<")) {
                val htmlResult = tryParseHtmlBlock(lines, i, refLinks)
                if (htmlResult != null) {
                    blocks.addAll(htmlResult.first)
                    i = htmlResult.second
                    continue
                }
            }

            // 5. GFM Tables (| Header | ...)
            if (trimmed.startsWith("|") || (trimmed.contains("|") && i + 1 < n && isTableSeparator(lines[i + 1]))) {
                val tableBlock = tryParseTable(lines, i, refLinks)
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
                val childBlocks = parseBlocks(quoteLines, refLinks)
                blocks.add(BlockQuoteBlock(childBlocks))
                continue
            }

            // 7. Lists (Unordered, Ordered, Task Lists)
            if (isListStarter(trimmed)) {
                val listResult = parseList(lines, i, refLinks)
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
                blocks.add(ParagraphBlock(parseInlines(text, refLinks)))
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
                isListStarter(line) ||
                isHtmlBlockStarter(line)
    }

    private fun isHtmlBlockStarter(line: String): Boolean {
        val lower = line.lowercase()
        return lower.startsWith("<!--") ||
            lower.startsWith("<details") ||
            lower.startsWith("<p") && (lower.length == 2 || lower[2] == '>' || lower[2].isWhitespace()) ||
            lower.startsWith("<div") && (lower.length == 4 || lower[4] == '>' || lower[4].isWhitespace()) ||
            lower.startsWith("<hr") ||
            lower.startsWith("<pre") ||
            lower.startsWith("<ul") ||
            lower.startsWith("<ol") ||
            lower.startsWith("<blockquote") ||
            Regex("""^<h[1-6](\s|>)""").containsMatchIn(lower)
    }

    private fun tryParseHtmlBlock(
        lines: List<String>,
        startIndex: Int,
        refLinks: Map<String, Pair<String, String?>>,
    ): Pair<List<MarkdownBlock>, Int>? {
        val firstTrim = lines[startIndex].trim()
        val lower = firstTrim.lowercase()

        // HTML comments <!-- ... -->
        if (lower.startsWith("<!--")) {
            var idx = startIndex
            while (idx < lines.size) {
                if (lines[idx].contains("-->")) {
                    return emptyList<MarkdownBlock>() to (idx + 1)
                }
                idx++
            }
            return emptyList<MarkdownBlock>() to lines.size
        }

        // <hr> / <hr/>
        if (Regex("""^<hr\b[^>]*/?>\s*$""", RegexOption.IGNORE_CASE).matches(firstTrim)) {
            return listOf(HorizontalRuleBlock) to (startIndex + 1)
        }

        // <h1..h6>...</h1..h6>
        val headingMatch = Regex("""^<h([1-6])\b[^>]*>(.*?)</h\1>\s*$""", RegexOption.IGNORE_CASE)
            .find(firstTrim)
        if (headingMatch != null) {
            val level = headingMatch.groupValues[1].toInt()
            val inner = headingMatch.groupValues[2].trim()
            return listOf(HeadingBlock(level, parseInlines(inner, refLinks))) to (startIndex + 1)
        }

        // Collect multi-line tag block for container tags
        val tagName = when {
            lower.startsWith("<details") -> "details"
            lower.startsWith("<p") && (lower.length == 2 || lower[2] == '>' || lower[2].isWhitespace()) -> "p"
            lower.startsWith("<div") && (lower.length == 4 || lower[4] == '>' || lower[4].isWhitespace()) -> "div"
            lower.startsWith("<blockquote") -> "blockquote"
            lower.startsWith("<pre") -> "pre"
            lower.startsWith("<ul") -> "ul"
            lower.startsWith("<ol") -> "ol"
            else -> return null
        }

        val collected = StringBuilder()
        var depth = 0
        var idx = startIndex
        val openRegex = Regex("""<$tagName\b[^>]*>""", RegexOption.IGNORE_CASE)
        val closeRegex = Regex("""</$tagName\s*>""", RegexOption.IGNORE_CASE)

        while (idx < lines.size) {
            val cur = lines[idx]
            if (collected.isNotEmpty()) collected.append('\n')
            collected.append(cur)
            depth += openRegex.findAll(cur).count()
            depth -= closeRegex.findAll(cur).count()
            idx++
            if (depth <= 0) break
        }

        val fullHtml = collected.toString().trim()
        val openEnd = fullHtml.indexOf('>')
        val closeStart = fullHtml.lastIndexOf("</", ignoreCase = true)
        if (openEnd == -1 || closeStart <= openEnd) return null
        val innerHtml = fullHtml.substring(openEnd + 1, closeStart).trim()

        return when (tagName) {
            "details" -> {
                val summaryRegex = Regex("""<summary\b[^>]*>(.*?)</summary>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                val summaryMatch = summaryRegex.find(innerHtml)
                val summaryInlines = if (summaryMatch != null) {
                    parseInlines(summaryMatch.groupValues[1].trim(), refLinks)
                } else {
                    listOf(TextInline("Details"))
                }
                val bodyHtml = if (summaryMatch != null) {
                    innerHtml.removeRange(summaryMatch.range).trim()
                } else {
                    innerHtml
                }
                val bodyBlocks = parseBlocks(bodyHtml.split('\n'), refLinks)
                listOf(DetailsBlock(summary = summaryInlines, blocks = bodyBlocks)) to idx
            }
            "blockquote" -> {
                val quoteBlocks = parseBlocks(innerHtml.split('\n'), refLinks)
                listOf(BlockQuoteBlock(quoteBlocks)) to idx
            }
            "pre" -> {
                val codeMatch = Regex("""^<code\b[^>]*>(.*?)</code>$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(innerHtml)
                val codeText = unescapeBasicHtmlEntities(codeMatch?.groupValues?.get(1) ?: innerHtml)
                listOf(CodeFenceBlock(code = codeText)) to idx
            }
            "ul", "ol" -> {
                val liRegex = Regex("""<li\b[^>]*>(.*?)</li>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                val listItems = liRegex.findAll(innerHtml).map { m ->
                    ListItemBlock(inlines = parseInlines(m.groupValues[1].trim(), refLinks))
                }.toList()
                if (listItems.isEmpty()) return null
                listOf(ListBlock(items = listItems, isOrdered = tagName == "ol")) to idx
            }
            else -> {
                // <p> or <div>: parse inner content as blocks
                val innerBlocks = parseBlocks(innerHtml.split('\n'), refLinks)
                innerBlocks to idx
            }
        }
    }

    private fun unescapeBasicHtmlEntities(text: String): String {
        return text
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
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

    private fun tryParseTable(
        lines: List<String>,
        startIndex: Int,
        refLinks: Map<String, Pair<String, String?>> = emptyMap(),
    ): Pair<TableBlock, Int>? {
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
            TableCell(parseInlines(cell.trim(), refLinks))
        }

        val rows = mutableListOf<List<TableCell>>()
        var idx = startIndex + 2

        while (idx < lines.size) {
            val line = lines[idx].trim()
            if (line.isEmpty() || !line.contains("|") || isBlockStarter(line)) {
                break
            }
            val cells = line.trim('|').split('|').map { cell ->
                TableCell(parseInlines(cell.trim(), refLinks))
            }
            rows.add(cells)
            idx++
        }

        return TableBlock(headers = headerCells, alignments = alignments, rows = rows) to idx
    }

    private fun leadingIndent(line: String): Int {
        var count = 0
        for (ch in line) {
            when (ch) {
                ' ' -> count++
                '\t' -> count += 2
                else -> return count
            }
        }
        return count
    }

    private fun stripLeadingIndent(line: String, maxSpaces: Int): String {
        var removed = 0
        var idx = 0
        while (idx < line.length && removed < maxSpaces) {
            when (line[idx]) {
                ' ' -> {
                    removed++
                    idx++
                }
                '\t' -> {
                    removed += 2
                    idx++
                }
                else -> break
            }
        }
        return line.substring(idx)
    }

    private fun parseList(
        lines: List<String>,
        startIndex: Int,
        refLinks: Map<String, Pair<String, String?>> = emptyMap(),
    ): Pair<ListBlock, Int> {
        val baseIndent = leadingIndent(lines[startIndex])
        val firstLine = lines[startIndex].trim()
        val isOrdered = firstLine.indexOf(". ").let { it in 1..4 && firstLine.substring(0, it).all { c -> c.isDigit() } }
        val startNumber = if (isOrdered) firstLine.substringBefore(". ").toIntOrNull() ?: 1 else 1

        val items = mutableListOf<ListItemBlock>()
        var idx = startIndex

        while (idx < lines.size) {
            val line = lines[idx]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                var nextNonBlank = idx + 1
                while (nextNonBlank < lines.size && lines[nextNonBlank].trim().isEmpty()) {
                    nextNonBlank++
                }
                if (nextNonBlank < lines.size &&
                    (leadingIndent(lines[nextNonBlank]) > baseIndent || isListStarter(lines[nextNonBlank].trim()))
                ) {
                    idx++
                    continue
                } else {
                    break
                }
            }

            val indent = leadingIndent(line)
            if (indent != baseIndent) {
                break
            }

            val isItemOrdered = trimmed.indexOf(". ").let { it in 1..4 && trimmed.substring(0, it).all { c -> c.isDigit() } }
            val isItemUnordered = trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")

            if ((!isItemOrdered && !isItemUnordered) || (isItemOrdered != isOrdered)) {
                break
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
            idx++

            // Collect indented child blocks (nested lists, code blocks, paragraphs, etc.)
            val childLines = mutableListOf<String>()
            while (idx < lines.size) {
                val cur = lines[idx]
                val curTrimmed = cur.trim()
                if (curTrimmed.isEmpty()) {
                    var nextNonBlank = idx + 1
                    while (nextNonBlank < lines.size && lines[nextNonBlank].trim().isEmpty()) {
                        nextNonBlank++
                    }
                    if (nextNonBlank < lines.size && leadingIndent(lines[nextNonBlank]) > baseIndent) {
                        childLines.add("")
                        idx++
                        continue
                    } else {
                        break
                    }
                }
                if (leadingIndent(cur) > baseIndent) {
                    childLines.add(cur)
                    idx++
                } else {
                    break
                }
            }

            val childBlocks = if (childLines.isNotEmpty()) {
                val minChildIndent = childLines
                    .filter { it.isNotBlank() }
                    .minOfOrNull { leadingIndent(it) } ?: 0
                val dedented = childLines.map { cl ->
                    if (cl.isBlank()) "" else stripLeadingIndent(cl, minChildIndent)
                }
                parseBlocks(dedented, refLinks)
            } else {
                emptyList()
            }

            items.add(
                ListItemBlock(
                    inlines = parseInlines(itemText, refLinks),
                    isTask = isTask,
                    isChecked = isChecked,
                    childBlocks = childBlocks
                )
            )
        }

        return ListBlock(items = items, isOrdered = isOrdered, startNumber = startNumber) to idx
    }

    private fun findMatchingBracket(text: String, openIdx: Int): Int {
        if (openIdx < 0 || openIdx >= text.length || text[openIdx] != '[') return -1
        var depth = 0
        var i = openIdx
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\' && i + 1 < text.length) {
                i += 2
                continue
            }
            if (ch == '[') {
                depth++
            } else if (ch == ']') {
                depth--
                if (depth == 0) return i
            }
            i++
        }
        return -1
    }

    private fun findClosingParen(text: String, openIdx: Int): Int {
        if (openIdx < 0 || openIdx >= text.length || text[openIdx] != '(') return -1
        var depth = 0
        var i = openIdx
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\' && i + 1 < text.length) {
                i += 2
                continue
            }
            if (ch == '(') {
                depth++
            } else if (ch == ')') {
                depth--
                if (depth == 0) return i
            }
            i++
        }
        return -1
    }

    /**
     * Parses inline Markdown text into structured [MarkdownInline] tokens.
     */
    fun parseInlines(text: String): List<MarkdownInline> = parseInlines(text, emptyMap())

    internal fun parseInlines(
        text: String,
        refLinks: Map<String, Pair<String, String?>>,
    ): List<MarkdownInline> {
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

            // 3. Images (![alt](url "title") or ![alt][ref])
            if (c == '!' && i + 1 < len && text[i + 1] == '[') {
                val endAlt = findMatchingBracket(text, i + 1)
                if (endAlt != -1 && endAlt + 1 < len) {
                    val alt = text.substring(i + 2, endAlt)
                    if (text[endAlt + 1] == '(') {
                        val endUrl = findClosingParen(text, endAlt + 1)
                        if (endUrl != -1) {
                            flushText()
                            val urlAndTitle = text.substring(endAlt + 2, endUrl).trim()
                            val (url, title) = parseUrlAndTitle(urlAndTitle)
                            inlines.add(ImageInline(altText = alt, url = url, title = title))
                            i = endUrl + 1
                            continue
                        }
                    } else if (text[endAlt + 1] == '[' && refLinks.isNotEmpty()) {
                        val endRef = findMatchingBracket(text, endAlt + 1)
                        if (endRef != -1) {
                            val refKey = text.substring(endAlt + 2, endRef).ifBlank { alt }.trim().lowercase()
                            val target = refLinks[refKey]
                            if (target != null) {
                                flushText()
                                inlines.add(ImageInline(altText = alt, url = target.first, title = target.second))
                                i = endRef + 1
                                continue
                            }
                        }
                    }
                }
            }

            // 4. Links ([text](url "title") or [text][ref])
            if (c == '[') {
                val endText = findMatchingBracket(text, i)
                if (endText != -1 && endText + 1 < len) {
                    val linkText = text.substring(i + 1, endText)
                    if (text[endText + 1] == '(') {
                        val endUrl = findClosingParen(text, endText + 1)
                        if (endUrl != -1) {
                            flushText()
                            val urlAndTitle = text.substring(endText + 2, endUrl).trim()
                            val (url, title) = parseUrlAndTitle(urlAndTitle)
                            inlines.add(
                                LinkInline(
                                    children = parseInlines(linkText, refLinks),
                                    url = url,
                                    title = title
                                )
                            )
                            i = endUrl + 1
                            continue
                        }
                    } else if (text[endText + 1] == '[' && refLinks.isNotEmpty()) {
                        val endRef = findMatchingBracket(text, endText + 1)
                        if (endRef != -1) {
                            val refKey = text.substring(endText + 2, endRef).ifBlank { linkText }.trim().lowercase()
                            val target = refLinks[refKey]
                            if (target != null) {
                                flushText()
                                inlines.add(
                                    LinkInline(
                                        children = parseInlines(linkText, refLinks),
                                        url = target.first,
                                        title = target.second
                                    )
                                )
                                i = endRef + 1
                                continue
                            }
                        }
                    }
                }
            }

            // 5. Angle-bracket autolinks & inline HTML tags (<https://...>, <img ...>, <a ...>, <b>, <i>, <code>, <kbd>, <br>)
            if (c == '<') {
                if (text.startsWith("<!--", i)) {
                    val endComment = text.indexOf("-->", i + 4)
                    if (endComment != -1) {
                        i = endComment + 3
                        continue
                    }
                }
                val htmlInline = tryParseHtmlInline(text, i, refLinks)
                if (htmlInline != null) {
                    flushText()
                    inlines.add(htmlInline.first)
                    i = htmlInline.second
                    continue
                }
                val closeAngle = text.indexOf('>', i + 1)
                if (closeAngle != -1) {
                    val inner = text.substring(i + 1, closeAngle)
                    if (!inner.any { it.isWhitespace() } &&
                        (inner.startsWith("https://") || inner.startsWith("http://") || inner.startsWith("mailto:"))
                    ) {
                        flushText()
                        val display = inner.removePrefix("mailto:")
                        inlines.add(LinkInline(children = listOf(TextInline(display)), url = inner))
                        i = closeAngle + 1
                        continue
                    }
                }
            }

            // 6. Bold & Italic (***bold italic***, **bold**, *italic*, __bold__, _italic_)
            if (c == '*' || c == '_') {
                val isTriple = i + 2 < len && text[i + 1] == c && text[i + 2] == c
                val isDouble = !isTriple && i + 1 < len && text[i + 1] == c

                if (isTriple) {
                    val closing = text.indexOf("$c$c$c", i + 3)
                    if (closing != -1) {
                        flushText()
                        val inner = text.substring(i + 3, closing)
                        inlines.add(BoldItalicInline(parseInlines(inner, refLinks)))
                        i = closing + 3
                        continue
                    }
                } else if (isDouble) {
                    val closing = text.indexOf("$c$c", i + 2)
                    if (closing != -1) {
                        flushText()
                        val inner = text.substring(i + 2, closing)
                        inlines.add(BoldInline(parseInlines(inner, refLinks)))
                        i = closing + 2
                        continue
                    }
                } else {
                    // Single * or _
                    val closing = text.indexOf(c, i + 1)
                    if (closing != -1) {
                        flushText()
                        val inner = text.substring(i + 1, closing)
                        inlines.add(ItalicInline(parseInlines(inner, refLinks)))
                        i = closing + 1
                        continue
                    }
                }
            }

            // 7. Strikethrough (~~text~~)
            if (c == '~' && i + 1 < len && text[i + 1] == '~') {
                val closing = text.indexOf("~~", i + 2)
                if (closing != -1) {
                    flushText()
                    val inner = text.substring(i + 2, closing)
                    inlines.add(StrikeThroughInline(parseInlines(inner, refLinks)))
                    i = closing + 2
                    continue
                }
            }

            // 8. Auto-links (https://... or http://...)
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

    private fun tryParseHtmlInline(
        text: String,
        startIdx: Int,
        refLinks: Map<String, Pair<String, String?>>,
    ): Pair<MarkdownInline, Int>? {
        val rest = text.substring(startIdx)
        val lower = rest.lowercase()

        // <br> or <br/>
        val brMatch = Regex("""^<br\s*/?>""", RegexOption.IGNORE_CASE).find(rest)
        if (brMatch != null) {
            return TextInline("\n") to (startIdx + brMatch.value.length)
        }

        // <img src="..." ...>
        if (lower.startsWith("<img")) {
            val closeIdx = rest.indexOf('>')
            if (closeIdx != -1) {
                val tag = rest.substring(0, closeIdx + 1)
                val src = extractHtmlAttr(tag, "src")
                if (!src.isNullOrBlank()) {
                    val alt = extractHtmlAttr(tag, "alt").orEmpty()
                    val title = extractHtmlAttr(tag, "title")
                    val width = extractHtmlAttr(tag, "width")?.toIntOrNull()
                    val height = extractHtmlAttr(tag, "height")?.toIntOrNull()
                    return ImageInline(
                        altText = alt,
                        url = src,
                        title = title,
                        widthDp = width,
                        heightDp = height
                    ) to (startIdx + closeIdx + 1)
                }
            }
        }

        // <a href="...">...</a>
        if (lower.startsWith("<a")) {
            val openEnd = rest.indexOf('>')
            if (openEnd != -1) {
                val closeTag = rest.indexOf("</a>", openEnd + 1, ignoreCase = true)
                if (closeTag != -1) {
                    val tag = rest.substring(0, openEnd + 1)
                    val href = extractHtmlAttr(tag, "href")
                    if (!href.isNullOrBlank()) {
                        val title = extractHtmlAttr(tag, "title")
                        val inner = rest.substring(openEnd + 1, closeTag)
                        return LinkInline(
                            children = parseInlines(inner, refLinks),
                            url = href,
                            title = title
                        ) to (startIdx + closeTag + 4)
                    }
                }
            }
        }

        // Paired inline formatting tags: b, strong, i, em, s, del, strike, code, kbd
        val pairedMatch = Regex(
            """^<(b|strong|i|em|s|del|strike|code|kbd)\b[^>]*>(.*?)</\1>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(rest)
        if (pairedMatch != null) {
            val tag = pairedMatch.groupValues[1].lowercase()
            val inner = pairedMatch.groupValues[2]
            val inline = when (tag) {
                "b", "strong" -> BoldInline(parseInlines(inner, refLinks))
                "i", "em" -> ItalicInline(parseInlines(inner, refLinks))
                "s", "del", "strike" -> StrikeThroughInline(parseInlines(inner, refLinks))
                "code", "kbd" -> CodeInline(unescapeBasicHtmlEntities(inner))
                else -> TextInline(inner)
            }
            return inline to (startIdx + pairedMatch.value.length)
        }

        return null
    }

    private fun extractHtmlAttr(tag: String, attrName: String): String? {
        val regex = Regex(
            """\b$attrName\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""",
            RegexOption.IGNORE_CASE
        )
        val match = regex.find(tag) ?: return null
        return (match.groupValues[1].takeIf { it.isNotEmpty() }
            ?: match.groupValues[2].takeIf { it.isNotEmpty() }
            ?: match.groupValues[3].takeIf { it.isNotEmpty() })
            ?.trim()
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
