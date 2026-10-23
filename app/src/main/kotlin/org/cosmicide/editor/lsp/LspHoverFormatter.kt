/*
 * Cosmic IDE - An Android IDE for mobile development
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
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.MarkedString
import org.eclipse.lsp4j.MarkupKind

/**
 * Normalizes and formats LSP hover payloads into clean CommonMark/GFM markdown.
 *
 * Language servers (such as Python language servers Pyright/Jedi, Eclipse JDT-LS, Kotlin Language
 * Server, Rust Analyzer, and others) often return a mix of legacy [MarkedString] lists, raw HTML
 * javadoc fragments (`<pre><code>`, `<code>`, `{@code}`), unencoded HTML entities, plain text
 * signatures, or docstring parameter definitions (`:param`, `Args:`, `@param`).
 * This formatter cleans and standardizes code snippets and documentation into structured Markdown.
 */
object LspHoverFormatter {

    private val brRegex = Regex("(?i)<br\\s*/?>")
    private val preCodeRegex = Regex("(?is)<pre><code(?:\\s+class=['\"](?:language-)?([a-zA-Z0-9_-]+)['\"])?>(.*?)</code></pre>")
    private val preRegex = Regex("(?is)<pre[^>]*>(.*?)</pre>")
    private val codeRegex = Regex("(?is)<code[^>]*>(.*?)</code>")
    private val javadocCodeRegex = Regex("(?is)\\{@code\\s+([^}]+)\\}")
    private val javadocLinkRegex = Regex("(?is)\\{@(?:link|linkplain)\\s+([^}]+)\\}")
    private val javadocValueRegex = Regex("(?is)\\{@value\\s+([^}]+)\\}")
    private val javadocLiteralRegex = Regex("(?is)\\{@literal\\s+([^}]+)\\}")
    private val pOpenRegex = Regex("(?is)<p[^>]*>")
    private val pCloseRegex = Regex("(?is)</p>")
    private val strongRegex = Regex("(?is)<(?:strong|b)[^>]*>(.*?)</(?:strong|b)>")
    private val emRegex = Regex("(?is)<(?:em|i)[^>]*>(.*?)</(?:em|i)>")
    private val liRegex = Regex("(?is)<li[^>]*>(.*?)</li>")
    private val listTagRegex = Regex("(?is)</?[ou]l[^>]*>")
    private val multiNewlineRegex = Regex("\n{3,}")
    private val codeFenceRegex = Regex("(?s)```([a-zA-Z0-9_-]*)\n(.*?)\n```")

    // Docstring parameter section regexes
    private val sphinxParamRegex = Regex("^:(?:param(?:eter)?|arg(?:ument)?|key(?:word)?)\\s+(?:([a-zA-Z0-9_\\[\\], *]+)\\s+)?([a-zA-Z0-9_*]+)(?:\\s*\\(([^)]+)\\))?\\s*:\\s*(.*)$")
    private val sphinxTypeRegex = Regex("^:(?:type|vartype)\\s+([a-zA-Z0-9_*]+)\\s*:\\s*(.*)$")
    private val sphinxReturnRegex = Regex("^:(?:returns?|return)(?:\\s+([a-zA-Z0-9_\\[\\], *]+))?\\s*:\\s*(.*)$")
    private val sphinxRtypeRegex = Regex("^:rtype\\s*:\\s*(.*)$")
    private val sphinxRaisesRegex = Regex("^:(?:raises?|except(?:ion)?)\\s+([a-zA-Z0-9_.]+)\\s*:\\s*(.*)$")

    private val googleArgsHeader = Regex("^(?i)(?:args|arguments|parameters):$")
    private val googleReturnsHeader = Regex("^(?i)(?:returns|return):$")
    private val googleRaisesHeader = Regex("^(?i)(?:raises|raise|exceptions|throws):$")
    private val googleParamItem = Regex("^\\s+([a-zA-Z0-9_*]+)\\s*(?:\\(([^)]+)\\))?\\s*:\\s*(.*)$")
    private val googleReturnItem = Regex("^\\s+(?:([a-zA-Z0-9_.\\[\\], ]+):\\s*)?(.*)$")
    private val googleRaisesItem = Regex("^\\s+([a-zA-Z0-9_.]+)\\s*(?::\\s*(.*))?$")

    private val javadocParamRegex = Regex("^[\\\\@]param\\s+(?:([a-zA-Z0-9_*]+)|<([a-zA-Z0-9_]+)>)\\s*(.*)$")
    private val javadocReturnRegex = Regex("^[\\\\@]returns?\\s+(.*)$")
    private val javadocThrowsRegex = Regex("^[\\\\@](?:throws?|exception)\\s+([a-zA-Z0-9_.]+)\\s*(.*)$")

    fun format(hover: Hover?): String {
        if (hover == null) return ""
        val contents = hover.contents ?: return ""
        val result = if (contents.isLeft) {
            contents.left.orEmpty()
                .mapNotNull { either ->
                    if (either == null) null
                    else if (either.isLeft) {
                        either.left?.let { normalizeHtml(it) }
                    } else {
                        either.right?.let { formatMarkedString(it) }
                    }
                }
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
        } else {
            val markup = contents.right ?: return ""
            if (markup.kind == MarkupKind.PLAINTEXT) {
                formatPlainText(markup.value.orEmpty())
            } else {
                normalizeMarkdown(markup.value.orEmpty())
            }
        }
        return result.trim()
    }

    fun formatMarkedString(markedString: MarkedString): String {
        val value = markedString.value.orEmpty().trim()
        if (value.isEmpty()) return ""
        if (value.startsWith("```")) {
            return value
        }
        val language = markedString.language.orEmpty().trim()
        return "```$language\n$value\n```"
    }

    fun formatPlainText(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""

        val lines = trimmed.lines()
        val firstLine = lines.firstOrNull()?.trim().orEmpty()

        if (!looksLikeCode(firstLine)) {
            return normalizeDocstringSections(trimmed)
        }

        val codeLines = mutableListOf<String>()
        val docLines = mutableListOf<String>()
        var inCode = true

        for (line in lines) {
            val l = line.trim()
            if (inCode) {
                if (l.isEmpty() && codeLines.isNotEmpty()) {
                    inCode = false
                } else if (looksLikeDocLine(l) && codeLines.isNotEmpty()) {
                    inCode = false
                    docLines.add(line)
                } else {
                    codeLines.add(line)
                }
            } else {
                docLines.add(line)
            }
        }

        val codePart = codeLines.joinToString("\n").trim()
        val docPart = normalizeDocstringSections(docLines.joinToString("\n").trim())

        return buildString {
            if (codePart.isNotEmpty()) {
                append("```\n")
                append(codePart)
                append("\n```")
            }
            if (docPart.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append(docPart)
            }
        }
    }

    fun normalizeHtml(input: String): String {
        var text = input.replace("\r\n", "\n").replace('\r', '\n')

        // Pre/code blocks
        text = preCodeRegex.replace(text) { match ->
            val lang = match.groupValues[1].trim()
            val code = decodeHtmlEntities(match.groupValues[2]).trim()
            "\n\n```$lang\n$code\n```\n\n"
        }
        text = preRegex.replace(text) { match ->
            val code = decodeHtmlEntities(match.groupValues[1]).trim()
            "\n\n```\n$code\n```\n\n"
        }

        // Inline code and javadoc tags
        text = codeRegex.replace(text) { match ->
            val code = decodeHtmlEntities(match.groupValues[1]).trim()
            "`$code`"
        }
        text = javadocCodeRegex.replace(text) { match ->
            val code = decodeHtmlEntities(match.groupValues[1]).trim()
            "`$code`"
        }
        text = javadocLinkRegex.replace(text) { match ->
            val link = decodeHtmlEntities(match.groupValues[1]).trim()
            "`$link`"
        }
        text = javadocValueRegex.replace(text) { match ->
            val value = decodeHtmlEntities(match.groupValues[1]).trim()
            "`$value`"
        }
        text = javadocLiteralRegex.replace(text) { match ->
            decodeHtmlEntities(match.groupValues[1]).trim()
        }

        // Paragraphs and breaks
        text = brRegex.replace(text, "\n")
        text = pCloseRegex.replace(text, "\n\n")
        text = pOpenRegex.replace(text, "\n\n")

        // Formatting
        text = strongRegex.replace(text, "**$1**")
        text = emRegex.replace(text, "*$1*")
        text = liRegex.replace(text) { match ->
            "- ${match.groupValues[1].trim()}\n"
        }
        text = listTagRegex.replace(text, "\n")

        // Entities
        text = decodeHtmlEntities(text)

        // Process docstring parameter sections
        text = normalizeDocstringSections(text)
        text = multiNewlineRegex.replace(text, "\n\n")
        return text.trim()
    }

    fun normalizeMarkdown(input: String): String {
        var text = input.replace("\r\n", "\n").replace('\r', '\n')

        // Convert any embedded HTML pre/code blocks into markdown code blocks
        text = preCodeRegex.replace(text) { match ->
            val lang = match.groupValues[1].trim()
            val code = decodeHtmlEntities(match.groupValues[2]).trim()
            "\n\n```$lang\n$code\n```\n\n"
        }
        text = preRegex.replace(text) { match ->
            val code = decodeHtmlEntities(match.groupValues[1]).trim()
            "\n\n```\n$code\n```\n\n"
        }
        text = codeRegex.replace(text) { match ->
            val code = decodeHtmlEntities(match.groupValues[1]).trim()
            "`$code`"
        }
        text = javadocCodeRegex.replace(text) { match ->
            val code = decodeHtmlEntities(match.groupValues[1]).trim()
            "`$code`"
        }
        text = javadocLinkRegex.replace(text) { match ->
            val link = decodeHtmlEntities(match.groupValues[1]).trim()
            "`$link`"
        }

        // Ensure markdown code blocks do not absorb description text
        text = codeFenceRegex.replace(text) { match ->
            val lang = match.groupValues[1].trim()
            val inner = match.groupValues[2]
            val lines = inner.lines()
            val codeLines = mutableListOf<String>()
            val docLines = mutableListOf<String>()
            var inCode = true
            for (line in lines) {
                val l = line.trim()
                if (inCode) {
                    if (l.isEmpty() && codeLines.isNotEmpty()) {
                        inCode = false
                    } else if (looksLikeDocLine(l) && codeLines.isNotEmpty()) {
                        inCode = false
                        docLines.add(line)
                    } else {
                        codeLines.add(line)
                    }
                } else {
                    docLines.add(line)
                }
            }
            val codePart = codeLines.joinToString("\n").trim()
            val docPart = docLines.joinToString("\n").trim()
            if (docPart.isNotEmpty()) {
                "```$lang\n$codePart\n```\n\n$docPart"
            } else {
                "```$lang\n$codePart\n```"
            }
        }

        // Clean up common entities in documentation text
        text = decodeHtmlEntities(text)

        // Process docstring sections in documentation text outside of code blocks
        text = processNonCodeBlocks(text) { doc ->
            normalizeDocstringSections(doc)
        }

        text = multiNewlineRegex.replace(text, "\n\n")
        return text.trim()
    }

    fun processNonCodeBlocks(text: String, transform: (String) -> String): String {
        val parts = text.split("```")
        if (parts.size <= 1) return transform(text)

        val builder = StringBuilder()
        for (i in parts.indices) {
            if (i % 2 == 0) {
                val raw = parts[i]
                if (raw.isNotBlank()) {
                    val transformed = transform(raw.trim())
                    if (transformed.isNotEmpty()) {
                        if (i > 0) builder.append("\n\n")
                        builder.append(transformed)
                        if (i < parts.size - 1) builder.append("\n\n")
                    }
                } else if (i > 0 && i < parts.size - 1) {
                    builder.append("\n\n")
                }
            } else {
                builder.append("```")
                builder.append(parts[i])
                builder.append("```")
            }
        }
        return builder.toString()
    }

    private data class ParamItem(val name: String, var type: String? = null, var desc: String = "")

    fun normalizeDocstringSections(text: String): String {
        val lines = text.lines()
        val result = mutableListOf<String>()

        var currentSection: String? = null // "params", "returns", "raises", "numpy_params", "numpy_returns", "numpy_raises"
        val paramsList = mutableListOf<ParamItem>()
        val returnsList = mutableListOf<String>()
        val raisesList = mutableListOf<String>()

        fun flushSection() {
            if (paramsList.isNotEmpty()) {
                if (result.isNotEmpty() && result.last().isNotBlank()) {
                    result.add("")
                }
                result.add("**Parameters:**")
                for (p in paramsList) {
                    val typeStr = if (!p.type.isNullOrBlank()) " *(${p.type?.trim()})*" else ""
                    val descStr = if (p.desc.isNotBlank()) ": ${p.desc.trim()}" else ""
                    result.add("- `${p.name}`$typeStr$descStr")
                }
                result.add("")
                paramsList.clear()
            }
            if (returnsList.isNotEmpty()) {
                if (result.isNotEmpty() && result.last().isNotBlank()) {
                    result.add("")
                }
                result.add("**Returns:**")
                for (r in returnsList) {
                    result.add("- ${r.trim()}")
                }
                result.add("")
                returnsList.clear()
            }
            if (raisesList.isNotEmpty()) {
                if (result.isNotEmpty() && result.last().isNotBlank()) {
                    result.add("")
                }
                result.add("**Raises:**")
                for (r in raisesList) {
                    result.add("- ${r.trim()}")
                }
                result.add("")
                raisesList.clear()
            }
            currentSection = null
        }

        var idx = 0
        while (idx < lines.size) {
            val line = lines[idx]
            val trimmed = line.trim()

            // 0. Check for NumPy style section headers:
            // Parameters / Returns / Raises followed by underline like '----------'
            if (idx + 1 < lines.size) {
                val nextTrimmed = lines[idx + 1].trim()
                if (nextTrimmed.length >= 3 && (nextTrimmed.all { it == '-' } || nextTrimmed.all { it == '=' })) {
                    val headerName = trimmed.removeSuffix(":").lowercase()
                    if (headerName in setOf("parameters", "arguments", "args")) {
                        flushSection()
                        currentSection = "numpy_params"
                        idx += 2
                        continue
                    } else if (headerName in setOf("returns", "return")) {
                        flushSection()
                        currentSection = "numpy_returns"
                        idx += 2
                        continue
                    } else if (headerName in setOf("raises", "raise", "exceptions", "throws")) {
                        flushSection()
                        currentSection = "numpy_raises"
                        idx += 2
                        continue
                    }
                }
            }

            // Handle NumPy-style items
            if (currentSection == "numpy_params") {
                val isIndented = line.startsWith(" ") || line.startsWith("\t")
                if (isIndented && trimmed.isNotEmpty() && paramsList.isNotEmpty()) {
                    paramsList.last().desc = (paramsList.last().desc + " " + trimmed).trim()
                    idx++
                    continue
                } else if (!isIndented && trimmed.isNotEmpty()) {
                    val numpyParamMatch = Regex("^([a-zA-Z0-9_*]+)\\s*(?::\\s*(.*))?$").matchEntire(trimmed)
                    if (numpyParamMatch != null) {
                        val name = numpyParamMatch.groupValues[1]
                        val type = numpyParamMatch.groupValues[2].takeIf { it.isNotBlank() }
                        paramsList.add(ParamItem(name, type, ""))
                        idx++
                        continue
                    } else {
                        flushSection()
                    }
                } else if (trimmed.isEmpty()) {
                    idx++
                    continue
                }
            } else if (currentSection == "numpy_returns") {
                val isIndented = line.startsWith(" ") || line.startsWith("\t")
                if (isIndented && trimmed.isNotEmpty() && returnsList.isNotEmpty()) {
                    val last = returnsList.last()
                    returnsList[returnsList.lastIndex] = if (last.matches(Regex("^\\*\\([^)]+\\)\\*$"))) {
                        "$last: $trimmed"
                    } else {
                        (last + " " + trimmed).trim()
                    }
                    idx++
                    continue
                } else if (!isIndented && trimmed.isNotEmpty()) {
                    val formatted = if (trimmed.contains(":")) {
                        val parts = trimmed.split(":", limit = 2)
                        "*(${parts[0].trim()})*: ${parts[1].trim()}"
                    } else {
                        "*($trimmed)*"
                    }
                    returnsList.add(formatted)
                    idx++
                    continue
                } else if (trimmed.isEmpty()) {
                    idx++
                    continue
                }
            } else if (currentSection == "numpy_raises") {
                val isIndented = line.startsWith(" ") || line.startsWith("\t")
                if (isIndented && trimmed.isNotEmpty() && raisesList.isNotEmpty()) {
                    raisesList[raisesList.lastIndex] = (raisesList.last() + " " + trimmed).trim()
                    idx++
                    continue
                } else if (!isIndented && trimmed.isNotEmpty()) {
                    val parts = trimmed.split(":", limit = 2)
                    val exc = parts[0].trim()
                    val desc = if (parts.size > 1) ": ${parts[1].trim()}" else ""
                    raisesList.add("`$exc`$desc")
                    idx++
                    continue
                } else if (trimmed.isEmpty()) {
                    idx++
                    continue
                }
            }

            // 1. Sphinx / reST tags
            val sphinxParamMatch = sphinxParamRegex.matchEntire(trimmed)
            if (sphinxParamMatch != null) {
                if (currentSection != "params") flushSection()
                currentSection = "params"
                val prefixType = sphinxParamMatch.groupValues[1].takeIf { it.isNotBlank() }
                val name = sphinxParamMatch.groupValues[2]
                val parenType = sphinxParamMatch.groupValues[3].takeIf { it.isNotBlank() }
                var desc = sphinxParamMatch.groupValues[4]
                var type = prefixType ?: parenType
                if (type == null) {
                    val inlineTypeMatch = Regex("^\\(([^)]+)\\)\\s*:?\\s*(.*)$").matchEntire(desc)
                    if (inlineTypeMatch != null) {
                        type = inlineTypeMatch.groupValues[1]
                        desc = inlineTypeMatch.groupValues[2]
                    } else {
                        val typeDashMatch = Regex("^([a-zA-Z0-9_\\[\\], *]+)\\s+-\\s+(.*)$").matchEntire(desc)
                        if (typeDashMatch != null) {
                            type = typeDashMatch.groupValues[1]
                            desc = typeDashMatch.groupValues[2]
                        }
                    }
                }
                paramsList.add(ParamItem(name, type, desc))
                idx++
                continue
            }

            val sphinxTypeMatch = sphinxTypeRegex.matchEntire(trimmed)
            if (sphinxTypeMatch != null) {
                val name = sphinxTypeMatch.groupValues[1]
                val type = sphinxTypeMatch.groupValues[2]
                val item = paramsList.find { it.name == name }
                if (item != null) {
                    item.type = type
                }
                idx++
                continue
            }

            val sphinxReturnMatch = sphinxReturnRegex.matchEntire(trimmed)
            if (sphinxReturnMatch != null) {
                if (currentSection != "returns") flushSection()
                currentSection = "returns"
                val retType = sphinxReturnMatch.groupValues[1].takeIf { it.isNotBlank() }
                val desc = sphinxReturnMatch.groupValues[2]
                val formatted = if (retType != null) {
                    "*($retType)*: $desc"
                } else {
                    val inlineType = Regex("^\\(([^)]+)\\)\\s*:?\\s*(.*)$").matchEntire(desc)
                    if (inlineType != null) {
                        "*(${inlineType.groupValues[1]})*: ${inlineType.groupValues[2]}"
                    } else {
                        desc
                    }
                }
                returnsList.add(formatted)
                idx++
                continue
            }

            val sphinxRtypeMatch = sphinxRtypeRegex.matchEntire(trimmed)
            if (sphinxRtypeMatch != null) {
                val type = sphinxRtypeMatch.groupValues[1]
                if (returnsList.isNotEmpty()) {
                    val existing = returnsList.last()
                    if (!existing.startsWith("*(")) {
                        returnsList[returnsList.lastIndex] = "*(${type})*: $existing"
                    }
                } else {
                    returnsList.add("*(${type})*")
                }
                idx++
                continue
            }

            val sphinxRaisesMatch = sphinxRaisesRegex.matchEntire(trimmed)
            if (sphinxRaisesMatch != null) {
                if (currentSection != "raises") flushSection()
                currentSection = "raises"
                val exc = sphinxRaisesMatch.groupValues[1]
                val desc = sphinxRaisesMatch.groupValues[2]
                val descStr = if (desc.isNotBlank()) ": $desc" else ""
                raisesList.add("`$exc`$descStr")
                idx++
                continue
            }

            // 2. Javadoc / KDoc / Doxygen tags
            val javadocParamMatch = javadocParamRegex.matchEntire(trimmed)
            if (javadocParamMatch != null) {
                if (currentSection != "params") flushSection()
                currentSection = "params"
                val name = javadocParamMatch.groupValues[1].takeIf { it.isNotBlank() }
                    ?: ("<" + javadocParamMatch.groupValues[2] + ">")
                var desc = javadocParamMatch.groupValues[3].removePrefix("-").trim()
                var type: String? = null
                val inlineType = Regex("^\\(([^)]+)\\)\\s*:?\\s*(.*)$").matchEntire(desc)
                if (inlineType != null) {
                    type = inlineType.groupValues[1]
                    desc = inlineType.groupValues[2]
                }
                paramsList.add(ParamItem(name, type, desc))
                idx++
                continue
            }

            val javadocReturnMatch = javadocReturnRegex.matchEntire(trimmed)
            if (javadocReturnMatch != null) {
                if (currentSection != "returns") flushSection()
                currentSection = "returns"
                returnsList.add(javadocReturnMatch.groupValues[1])
                idx++
                continue
            }

            val javadocThrowsMatch = javadocThrowsRegex.matchEntire(trimmed)
            if (javadocThrowsMatch != null) {
                if (currentSection != "raises") flushSection()
                currentSection = "raises"
                val exc = javadocThrowsMatch.groupValues[1]
                val desc = javadocThrowsMatch.groupValues[2].removePrefix("-").trim()
                val descStr = if (desc.isNotBlank()) ": $desc" else ""
                raisesList.add("`$exc`$descStr")
                idx++
                continue
            }

            // 3. Google-style section headers
            if (googleArgsHeader.matches(trimmed)) {
                flushSection()
                currentSection = "params"
                idx++
                continue
            }
            if (googleReturnsHeader.matches(trimmed)) {
                flushSection()
                currentSection = "returns"
                idx++
                continue
            }
            if (googleRaisesHeader.matches(trimmed)) {
                flushSection()
                currentSection = "raises"
                idx++
                continue
            }

            // 4. Content lines under Google-style sections
            val isIndented = line.startsWith(" ") || line.startsWith("\t")
            if (currentSection == "params" && isIndented) {
                val itemMatch = googleParamItem.matchEntire(line)
                if (itemMatch != null) {
                    val name = itemMatch.groupValues[1]
                    val type = itemMatch.groupValues[2].takeIf { it.isNotBlank() }
                    val desc = itemMatch.groupValues[3]
                    paramsList.add(ParamItem(name, type, desc))
                } else if (paramsList.isNotEmpty()) {
                    paramsList.last().desc = (paramsList.last().desc + " " + trimmed).trim()
                }
                idx++
                continue
            }

            if (currentSection == "returns" && isIndented) {
                val retMatch = googleReturnItem.matchEntire(line)
                if (retMatch != null) {
                    val type = retMatch.groupValues[1].takeIf { it.isNotBlank() }
                    val desc = retMatch.groupValues[2]
                    val formatted = if (type != null) "*($type)*: $desc" else desc
                    returnsList.add(formatted)
                } else if (returnsList.isNotEmpty()) {
                    returnsList[returnsList.lastIndex] = (returnsList.last() + " " + trimmed).trim()
                }
                idx++
                continue
            }

            if (currentSection == "raises" && isIndented) {
                val excMatch = googleRaisesItem.matchEntire(line)
                if (excMatch != null) {
                    val exc = excMatch.groupValues[1]
                    val desc = excMatch.groupValues[2]
                    val descStr = if (desc.isNotBlank()) ": $desc" else ""
                    raisesList.add("`$exc`$descStr")
                } else if (raisesList.isNotEmpty()) {
                    raisesList[raisesList.lastIndex] = (raisesList.last() + " " + trimmed).trim()
                }
                idx++
                continue
            }

            // 5. Continuation lines for sphinx/javadoc lists
            if (currentSection != null && isIndented && trimmed.isNotEmpty()) {
                if (currentSection == "params" && paramsList.isNotEmpty()) {
                    paramsList.last().desc = (paramsList.last().desc + " " + trimmed).trim()
                    idx++
                    continue
                }
                if (currentSection == "returns" && returnsList.isNotEmpty()) {
                    returnsList[returnsList.lastIndex] = (returnsList.last() + " " + trimmed).trim()
                    idx++
                    continue
                }
                if (currentSection == "raises" && raisesList.isNotEmpty()) {
                    raisesList[raisesList.lastIndex] = (raisesList.last() + " " + trimmed).trim()
                    idx++
                    continue
                }
            }

            // Not part of parameter/return section
            if (trimmed.isNotEmpty()) {
                flushSection()
            }
            result.add(line)
            idx++
        }

        flushSection()
        return result.joinToString("\n").trim()
    }

    private fun decodeHtmlEntities(text: String): String {
        return text.replace("&nbsp;", " ")
            .replace("&#160;", " ")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }

    fun looksLikeDocLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return false
        val words = trimmed.split(Regex("\\s+"))
        val firstWord = words.firstOrNull().orEmpty()

        if (firstWord.startsWith("@")) return true
        if (firstWord.startsWith(":")) return true

        if (firstWord.equals("args:", ignoreCase = true) ||
            firstWord.equals("parameters:", ignoreCase = true) ||
            firstWord.equals("returns:", ignoreCase = true) ||
            firstWord.equals("throws:", ignoreCase = true) ||
            firstWord.equals("deprecated:", ignoreCase = true) ||
            firstWord.equals("since:", ignoreCase = true) ||
            firstWord.equals("see:", ignoreCase = true)
        ) return true

        val docStarters = setOf(
            "this", "the", "a", "an", "returns", "return", "represents", "creates", "indicates",
            "provides", "specifies", "determines", "performs", "executes", "computes", "contains",
            "gets", "sets", "checks", "tests", "converts", "throws", "constructs", "initializes",
            "overrides", "implements", "deprecated", "note:", "warning:", "caution:"
        )
        if (firstWord.lowercase() in docStarters && words.size >= 2) {
            return true
        }

        if (trimmed.endsWith(".") && words.size >= 4 && !trimmed.contains(";") && !trimmed.contains("->") && !trimmed.contains("{")) {
            return true
        }

        return false
    }

    /**
     * Extracts documentation specifically for [paramName] from a docstring.
     */
    fun extractParameterDescription(text: String, paramName: String): String? {
        val lines = text.lines()
        val cleanParam = paramName.trim().removePrefix("*")
        if (cleanParam.isEmpty()) return null

        // 1. Search for Sphinx :param [type] <name>: <desc>
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            val match = sphinxParamRegex.matchEntire(trimmed)
            if (match != null) {
                val name = match.groupValues[2].removePrefix("*")
                if (name.equals(cleanParam, ignoreCase = true)) {
                    val prefixType = match.groupValues[1].takeIf { it.isNotBlank() }
                    val parenType = match.groupValues[3].takeIf { it.isNotBlank() }
                    var desc = match.groupValues[4].trim()
                    var type = prefixType ?: parenType

                    if (type == null) {
                        for (j in lines.indices) {
                            val typeMatch = sphinxTypeRegex.matchEntire(lines[j].trim())
                            if (typeMatch != null && typeMatch.groupValues[1].removePrefix("*").equals(cleanParam, ignoreCase = true)) {
                                type = typeMatch.groupValues[2].trim()
                                break
                            }
                        }
                    }

                    var k = i + 1
                    while (k < lines.size) {
                        val nextLine = lines[k]
                        if ((nextLine.startsWith(" ") || nextLine.startsWith("\t")) && nextLine.isNotBlank()) {
                            desc = (desc + " " + nextLine.trim()).trim()
                            k++
                        } else {
                            break
                        }
                    }

                    val typeStr = if (!type.isNullOrBlank()) "*(${type.trim()})*: " else ""
                    return "$typeStr$desc".trim().takeIf { it.isNotBlank() }
                }
            }
        }

        // 2. Search for Google-style:
        var inGoogleArgs = false
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (googleArgsHeader.matches(trimmed)) {
                inGoogleArgs = true
                continue
            }
            if (inGoogleArgs) {
                if (googleReturnsHeader.matches(trimmed) || googleRaisesHeader.matches(trimmed) ||
                    (!lines[i].startsWith(" ") && !lines[i].startsWith("\t") && trimmed.isNotEmpty())) {
                    inGoogleArgs = false
                    continue
                }
                val match = googleParamItem.matchEntire(lines[i])
                if (match != null) {
                    val name = match.groupValues[1].removePrefix("*")
                    if (name.equals(cleanParam, ignoreCase = true)) {
                        val type = match.groupValues[2].takeIf { it.isNotBlank() }
                        var desc = match.groupValues[3].trim()
                        var k = i + 1
                        while (k < lines.size) {
                            val nextLine = lines[k]
                            if ((nextLine.startsWith(" ") || nextLine.startsWith("\t")) &&
                                googleParamItem.matchEntire(nextLine) == null && nextLine.isNotBlank()) {
                                desc = (desc + " " + nextLine.trim()).trim()
                                k++
                            } else {
                                break
                            }
                        }
                        val typeStr = if (!type.isNullOrBlank()) "*(${type.trim()})*: " else ""
                        return "$typeStr$desc".trim().takeIf { it.isNotBlank() }
                    }
                }
            }
        }

        // 3. Search for Javadoc @param <name> <desc>
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            val match = javadocParamRegex.matchEntire(trimmed)
            if (match != null) {
                val name = match.groupValues[1].takeIf { it.isNotBlank() } ?: match.groupValues[2]
                if (name.equals(cleanParam, ignoreCase = true)) {
                    var desc = match.groupValues[3].removePrefix("-").trim()
                    var k = i + 1
                    while (k < lines.size) {
                        val nextLine = lines[k]
                        if ((nextLine.startsWith(" ") || nextLine.startsWith("\t")) && nextLine.isNotBlank()) {
                            desc = (desc + " " + nextLine.trim()).trim()
                            k++
                        } else {
                            break
                        }
                    }
                    return desc.takeIf { it.isNotBlank() }
                }
            }
        }

        return null
    }

    private fun looksLikeCode(text: String): Boolean {
        val firstLine = text.lineSequence().firstOrNull()?.trim().orEmpty()
        return firstLine.startsWith("fun ") ||
                firstLine.startsWith("val ") ||
                firstLine.startsWith("var ") ||
                firstLine.startsWith("class ") ||
                firstLine.startsWith("interface ") ||
                firstLine.startsWith("object ") ||
                firstLine.startsWith("public ") ||
                firstLine.startsWith("private ") ||
                firstLine.startsWith("protected ") ||
                firstLine.startsWith("package ") ||
                firstLine.startsWith("import ") ||
                firstLine.startsWith("def ") ||
                firstLine.startsWith("fn ") ||
                firstLine.contains("(") ||
                firstLine.contains("->") ||
                firstLine.contains(":")
    }
}
