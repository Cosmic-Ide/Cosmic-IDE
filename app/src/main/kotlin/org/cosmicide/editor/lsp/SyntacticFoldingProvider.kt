/*
 * Cosmic IDE - An Android-based extensible modern IDE
 * Copyright (C) 2026 Cosmic IDE Open Source Project
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import io.github.rosemoe.sora.text.Content
import org.eclipse.lsp4j.FoldingRange
import org.eclipse.lsp4j.FoldingRangeKind

/**
 * Fast, reliable syntactic code folding analyzer.
 *
 * Analyzes document structure to detect:
 * 1. Import blocks (Python, Java/Kotlin, C/C++, JS/TS, Rust, Go) -> [FoldingRangeKind.Imports]
 * 2. Comments & docstrings (multiline comments, docstrings, consecutive comment lines) -> [FoldingRangeKind.Comment]
 * 3. Code blocks (indentation-based blocks in Python, curly brace blocks in C-family languages) -> [FoldingRangeKind.Region]
 *
 * Used as a zero-latency fallback and enrichment layer when LSP servers do not provide folding
 * ranges or omit specific range kinds.
 */
object SyntacticFoldingProvider {

    fun computeFoldingRanges(content: Content): List<FoldingRange> {
        val lineCount = content.lineCount
        if (lineCount < 2) return emptyList()

        val lines = ArrayList<String>(lineCount)
        for (i in 0 until lineCount) {
            lines.add(content.getLine(i).toString())
        }

        val ranges = mutableListOf<FoldingRange>()

        // 1. Detect comments & docstrings
        detectCommentsAndDocstrings(lines, ranges)

        // 2. Detect import blocks
        detectImportBlocks(lines, ranges)

        // 3. Detect code blocks (braces and python indentation)
        detectCodeBlocks(lines, ranges)

        return ranges.distinctBy { Pair(it.startLine, it.endLine) }
            .sortedWith(compareBy({ it.startLine }, { it.endLine }))
    }

    private fun detectCommentsAndDocstrings(lines: List<String>, out: MutableList<FoldingRange>) {
        var i = 0
        val count = lines.size
        while (i < count) {
            val trimmed = lines[i].trim()

            // Check for multiline Python docstrings: """ or '''
            if (trimmed.startsWith("\"\"\"") || trimmed.startsWith("'''")) {
                val quote = if (trimmed.startsWith("\"\"\"")) "\"\"\"" else "'''"
                val startLine = i
                val afterQuote = trimmed.substring(3)
                if (afterQuote.contains(quote)) {
                    // Closed on same line, not multiline
                    i++
                    continue
                }
                var endLine = -1
                var j = i + 1
                while (j < count) {
                    if (lines[j].contains(quote)) {
                        endLine = j
                        break
                    }
                    j++
                }
                if (endLine > startLine) {
                    out.add(createRange(startLine, endLine, FoldingRangeKind.Comment))
                    i = endLine + 1
                    continue
                }
            }

            // Check for C-style block comments: /* ... */
            if (trimmed.startsWith("/*")) {
                val startLine = i
                if (trimmed.contains("*/") && trimmed.indexOf("*/") > 1) {
                    i++
                    continue
                }
                var endLine = -1
                var j = i + 1
                while (j < count) {
                    if (lines[j].contains("*/")) {
                        endLine = j
                        break
                    }
                    j++
                }
                if (endLine > startLine) {
                    out.add(createRange(startLine, endLine, FoldingRangeKind.Comment))
                    i = endLine + 1
                    continue
                }
            }

            // Check for consecutive single-line comments (# or // or --)
            val isSingleLineComment =
                trimmed.startsWith("#") || trimmed.startsWith("//") || trimmed.startsWith("--")
            if (isSingleLineComment) {
                val prefix = when {
                    trimmed.startsWith("#") -> "#"
                    trimmed.startsWith("//") -> "//"
                    else -> "--"
                }
                val startLine = i
                var j = i + 1
                while (j < count) {
                    val nextTrim = lines[j].trim()
                    if (nextTrim.startsWith(prefix)) {
                        j++
                    } else {
                        break
                    }
                }
                val endLine = j - 1
                if (endLine > startLine) {
                    out.add(createRange(startLine, endLine, FoldingRangeKind.Comment))
                    i = endLine + 1
                    continue
                }
            }

            i++
        }
    }

    private fun detectImportBlocks(lines: List<String>, out: MutableList<FoldingRange>) {
        var i = 0
        val count = lines.size
        while (i < count) {
            val trimmed = lines[i].trim()
            if (isImportLine(trimmed)) {
                val startLine = i
                var j = i
                var openParen = trimmed.count { it == '(' } - trimmed.count { it == ')' }

                while (j + 1 < count) {
                    val nextTrim = lines[j + 1].trim()
                    if (openParen > 0) {
                        openParen += nextTrim.count { it == '(' } - nextTrim.count { it == ')' }
                        j++
                        continue
                    }
                    if (isImportLine(nextTrim)) {
                        openParen = nextTrim.count { it == '(' } - nextTrim.count { it == ')' }
                        j++
                    } else if (nextTrim.isEmpty() && j + 2 < count && isImportLine(lines[j + 2].trim())) {
                        // Allow 1 blank line inside an imports block
                        j += 2
                    } else {
                        break
                    }
                }

                if (j > startLine) {
                    out.add(createRange(startLine, j, FoldingRangeKind.Imports))
                    i = j + 1
                    continue
                }
            }
            i++
        }
    }

    private fun isImportLine(line: String): Boolean {
        return line.startsWith("import ") ||
                line.startsWith("from ") ||
                line.startsWith("#include") ||
                line.startsWith("use ") ||
                line.startsWith("require(") ||
                (line.startsWith("const ") && line.contains("= require("))
    }

    private fun detectCodeBlocks(lines: List<String>, out: MutableList<FoldingRange>) {
        detectBraceBlocks(lines, out)
        detectPythonIndentedBlocks(lines, out)
    }

    private fun detectBraceBlocks(lines: List<String>, out: MutableList<FoldingRange>) {
        val stack = ArrayDeque<Int>()
        for (i in lines.indices) {
            val line = lines[i]
            for (ch in line) {
                if (ch == '{') {
                    stack.addLast(i)
                } else if (ch == '}' && stack.isNotEmpty()) {
                    val openLine = stack.removeLast()
                    if (i > openLine) {
                        out.add(createRange(openLine, i, FoldingRangeKind.Region))
                    }
                }
            }
        }
    }

    private fun detectPythonIndentedBlocks(lines: List<String>, out: MutableList<FoldingRange>) {
        val count = lines.size
        for (i in 0 until count) {
            val line = lines[i]
            val trimmed = line.trim()
            if (isPythonBlockHeader(trimmed)) {
                val startIndent = line.indexOfFirst { !it.isWhitespace() }
                if (startIndent < 0) continue

                var endLine = -1
                for (j in i + 1 until count) {
                    val nextLine = lines[j]
                    if (nextLine.isBlank()) continue
                    val nextIndent = nextLine.indexOfFirst { !it.isWhitespace() }
                    if (nextIndent <= startIndent) {
                        endLine = j - 1
                        break
                    }
                    endLine = j
                }

                while (endLine > i && lines[endLine].isBlank()) {
                    endLine--
                }

                if (endLine > i) {
                    out.add(createRange(i, endLine, FoldingRangeKind.Region))
                }
            }
        }
    }

    private fun isPythonBlockHeader(trimmed: String): Boolean {
        if (!trimmed.endsWith(":")) return false
        return trimmed.startsWith("def ") ||
                trimmed.startsWith("class ") ||
                trimmed.startsWith("if ") ||
                trimmed.startsWith("elif ") ||
                trimmed == "else:" ||
                trimmed.startsWith("for ") ||
                trimmed.startsWith("while ") ||
                trimmed == "try:" ||
                trimmed.startsWith("except ") ||
                trimmed == "except:" ||
                trimmed == "finally:" ||
                trimmed.startsWith("with ") ||
                trimmed.startsWith("async def ") ||
                trimmed.startsWith("@")
    }

    private fun createRange(startLine: Int, endLine: Int, kind: String?): FoldingRange {
        val range = FoldingRange(startLine, endLine)
        range.kind = kind
        return range
    }
}
