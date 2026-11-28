/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.lsp

/**
 * Result of parsing an LSP/TextMate snippet string.
 *
 * @property cleanText The plain text with placeholders substituted by their default values.
 * @property cursorOffset The 0-based character offset within [cleanText] where the cursor
 *                         should be placed (pointing at the first tabstop, e.g. $1 or $0).
 */
data class ParsedSnippet(
    val cleanText: String,
    val cursorOffset: Int
)

/**
 * Parser for LSP 3.17 / TextMate snippets, handling tabstops ($1, $2, $0),
 * placeholders (${1:default}), choice elements (${1|one,two|}), and escape sequences.
 */
object LspSnippetParser {

    fun parse(snippet: String): ParsedSnippet {
        val sb = StringBuilder()
        var cursorOffset: Int? = null
        var lowestTabstop = Int.MAX_VALUE
        var exitOffset: Int? = null

        var i = 0
        val len = snippet.length

        while (i < len) {
            val c = snippet[i]
            if (c == '\\' && i + 1 < len) {
                val next = snippet[i + 1]
                if (next == '$' || next == '}' || next == '\\') {
                    sb.append(next)
                    i += 2
                    continue
                }
            }

            if (c == '$') {
                if (i + 1 < len && snippet[i + 1].isDigit()) {
                    var numEnd = i + 1
                    while (numEnd < len && snippet[numEnd].isDigit()) {
                        numEnd++
                    }
                    val num = snippet.substring(i + 1, numEnd).toIntOrNull() ?: 0
                    val currentPos = sb.length
                    if (num == 0) {
                        exitOffset = currentPos
                    } else if (num < lowestTabstop) {
                        lowestTabstop = num
                        cursorOffset = currentPos
                    }
                    i = numEnd
                    continue
                } else if (i + 1 < len && snippet[i + 1] == '{') {
                    val closeBrace = findClosingBrace(snippet, i + 1)
                    if (closeBrace != -1) {
                        val content = snippet.substring(i + 2, closeBrace)
                        val colonIdx = content.indexOf(':')
                        val pipeIdx = content.indexOf('|')

                        val (num, defaultVal) = when {
                            colonIdx != -1 -> {
                                val n = content.substring(0, colonIdx).toIntOrNull() ?: 0
                                val def = content.substring(colonIdx + 1)
                                n to def
                            }
                            pipeIdx != -1 -> {
                                val n = content.substring(0, pipeIdx).toIntOrNull() ?: 0
                                val choices = content.substring(pipeIdx + 1).removeSuffix("|").split(',')
                                n to (choices.firstOrNull() ?: "")
                            }
                            else -> {
                                val n = content.toIntOrNull() ?: 0
                                n to ""
                            }
                        }

                        val parsedDefault = if (defaultVal.contains('$')) parse(defaultVal) else ParsedSnippet(defaultVal, defaultVal.length)
                        val startPos = sb.length
                        sb.append(parsedDefault.cleanText)

                        if (num == 0) {
                            if (exitOffset == null) exitOffset = startPos
                        } else if (num < lowestTabstop) {
                            lowestTabstop = num
                            cursorOffset = startPos
                        }

                        i = closeBrace + 1
                        continue
                    }
                }
            }

            sb.append(c)
            i++
        }

        val finalOffset = cursorOffset ?: exitOffset ?: sb.length
        return ParsedSnippet(sb.toString(), finalOffset.coerceIn(0, sb.length))
    }

    private fun findClosingBrace(str: String, openBraceIdx: Int): Int {
        var depth = 0
        for (i in openBraceIdx until str.length) {
            if (str[i] == '\\' && i + 1 < str.length) continue
            if (str[i] == '{') depth++
            else if (str[i] == '}') {
                depth--
                if (depth == 0) return i
            }
        }
        return -1
    }
}
