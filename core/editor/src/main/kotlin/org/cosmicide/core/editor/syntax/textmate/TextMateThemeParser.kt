/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import org.cosmicide.core.editor.span.SpanStyle
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringReader
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

private const val MAX_NAME_LENGTH = 120

/** Parsed representation of a user-supplied TextMate or VS Code color theme. */
data class TextMateTheme(
    val name: String,
    val globalSettings: Map<String, String>,
    val scopeStyles: Map<String, SpanStyle>,
)

/**
 * Reads TextMate themes (JSON or XML plist) and VS Code Color Theme JSON.
 *
 * VS Code themes use `colors`, `tokenColors`, and `semanticTokenColors` instead of the TextMate
 * `settings` array; JSON comments and trailing commas are accepted. Input is bounded before
 * parsing so an arbitrarily large picked file cannot exhaust editor memory.
 */
object TextMateThemeParser {

    const val MAX_THEME_BYTES = 2 * 1024 * 1024

    fun parse(inputStream: InputStream, fallbackName: String = "Custom Theme"): TextMateTheme =
        parse(readBytes(inputStream), fallbackName)

    fun parse(bytes: ByteArray, fallbackName: String = "Custom Theme"): TextMateTheme =
        parse(String(bytes, Charsets.UTF_8), fallbackName)

    fun parse(text: String, fallbackName: String = "Custom Theme"): TextMateTheme {
        val trimmed = text.trim().removePrefix("\uFEFF").trim()
        require(trimmed.isNotEmpty()) { "Theme file is empty" }

        val root = if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            parseJson(stripJsonc(trimmed))
        } else {
            parseXmlPlist(trimmed)
        }
        return fromRoot(root, fallbackName)
    }

    /** Parses a TextMate `#RRGGBB` or `#AARRGGBB` color. */
    fun parseColor(value: String?): Color? {
        if (value.isNullOrBlank()) return null
        return runCatching {
            val hex = value.trim().removePrefix("#")
            val color = hex.toLong(16)
            when (hex.length) {
                6 -> Color(color or 0xFF000000L)
                8 -> Color(color)
                else -> null
            }
        }.getOrNull()
    }

    /**
     * Parses VS Code color notation, which puts alpha last: `#RGB`, `#RGBA`, `#RRGGBB`, or
     * `#RRGGBBAA`. The result is returned as Compose ARGB.
     */
    fun parseVsCodeColor(value: String?): Color? {
        if (value.isNullOrBlank()) return null
        return runCatching {
            val hex = value.trim().removePrefix("#")
            val expanded = when (hex.length) {
                3, 4 -> hex.map { "$it$it" }.joinToString("")
                6, 8 -> hex
                else -> null
            } ?: return@runCatching null
            val argb = when (expanded.length) {
                3 -> "FF$expanded"
                4 -> "${expanded[3]}${expanded[3]}${expanded[0]}${expanded[1]}${expanded[2]}"
                6 -> "FF$expanded"
                8 -> "${expanded.substring(6, 8)}${expanded.substring(0, 6)}"
                else -> null
            } ?: return@runCatching null
            parseColor("#$argb")
        }.getOrNull()
    }

    fun readBytes(inputStream: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = inputStream.read(buffer, 0, minOf(buffer.size, MAX_THEME_BYTES - total + 1))
            if (count < 0) break
            output.write(buffer, 0, count)
            total += count
            check(total <= MAX_THEME_BYTES) { "Theme file is too large (max 2 MB)" }
        }
        return output.toByteArray()
    }

    private fun parseJson(text: String): Map<String, Any?> {
        val element = runCatching { JsonParser.parseString(text) }
            .getOrElse { throw IllegalArgumentException("Invalid color theme JSON", it) }
        require(element.isJsonObject) { "Color theme must be a JSON object" }
        return element.asJsonObject.entrySet().associate { (key, value) ->
            key to value.toPlainValue()
        }
    }

    private fun JsonElement.toPlainValue(): Any? = when {
        isJsonObject -> asJsonObject.entrySet().associate { it.key to it.value.toPlainValue() }
        isJsonArray -> asJsonArray.map { it.toPlainValue() }
        isJsonPrimitive -> asJsonPrimitive.asString
        isJsonNull -> null
        else -> null
    }

    /** Removes `//` and `/* */` comments plus trailing commas without touching string contents. */
    private fun stripJsonc(text: String): String {
        val withoutComments = StringBuilder()
        var inString = false
        var escaped = false
        var lineComment = false
        var blockComment = false
        var index = 0

        while (index < text.length) {
            val char = text[index]
            when {
                lineComment -> {
                    if (char == '\n' || char == '\r') {
                        lineComment = false
                        withoutComments.append(char)
                    }
                    index++
                }

                blockComment -> {
                    if (char == '*' && index + 1 < text.length && text[index + 1] == '/') {
                        blockComment = false
                        index += 2
                    } else {
                        if (char == '\n' || char == '\r') withoutComments.append(char)
                        index++
                    }
                }

                inString -> {
                    withoutComments.append(char)
                    when {
                        escaped -> escaped = false
                        char == '\\' -> escaped = true
                        char == '"' -> inString = false
                    }
                    index++
                }

                char == '"' -> {
                    inString = true
                    withoutComments.append(char)
                    index++
                }

                char == '/' && index + 1 < text.length && text[index + 1] == '/' -> {
                    lineComment = true
                    index += 2
                }

                char == '/' && index + 1 < text.length && text[index + 1] == '*' -> {
                    blockComment = true
                    index += 2
                }

                else -> {
                    withoutComments.append(char)
                    index++
                }
            }
        }

        val cleaned = withoutComments.toString()
        val result = StringBuilder()
        inString = false
        escaped = false
        for (i in cleaned.indices) {
            val char = cleaned[i]
            if (inString) {
                result.append(char)
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            if (char == '"') {
                inString = true
                result.append(char)
                continue
            }
            if (char == ',') {
                var next = i + 1
                while (next < cleaned.length && cleaned[next].isWhitespace()) next++
                if (next < cleaned.length && (cleaned[next] == '}' || cleaned[next] == ']')) continue
            }
            result.append(char)
        }
        return result.toString()
    }

    private fun parseXmlPlist(text: String): Map<String, Any?> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            // Standard .tmTheme files declare a plist DTD. Never resolve it or any entity.
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
            runCatching { isXIncludeAware = false }
            runCatching { isExpandEntityReferences = false }
        }
        val builder = runCatching { factory.newDocumentBuilder() }
            .getOrElse { throw IllegalArgumentException("Unsupported TextMate theme format", it) }
        builder.setErrorHandler(object : DefaultHandler() {
            override fun warning(e: SAXParseException) = Unit
            override fun error(e: SAXParseException) { throw e }
            override fun fatalError(e: SAXParseException) { throw e }
        })
        val document = runCatching {
            builder.parse(InputSource(StringReader(text)))
        }.getOrElse { throw IllegalArgumentException("Invalid TextMate theme plist", it) }

        val root = document.documentElement
        require(root.tagName.equals("plist", ignoreCase = true)) {
            "TextMate theme must be a JSON object or an XML plist"
        }
        val dict = root.childElements().firstOrNull { it.nodeName.equals("dict", ignoreCase = true) }
            ?: throw IllegalArgumentException("TextMate theme plist has no dictionary")
        return dict.toPlistMap()
    }

    private fun Node.childElements(): List<Node> {
        val children = childNodes
        return (0 until children.length).mapNotNull { index ->
            children.item(index).takeIf { it.nodeType == Node.ELEMENT_NODE }
        }
    }

    private fun Node.toPlistMap(): Map<String, Any?> {
        val result = LinkedHashMap<String, Any?>()
        val children = childElements()
        var index = 0
        while (index + 1 < children.size) {
            val key = children[index]
            require(key.nodeName.equals("key", ignoreCase = true)) {
                "Malformed TextMate theme plist"
            }
            result[key.textContent.trim()] = children[index + 1].toPlistValue()
            index += 2
        }
        return result
    }

    private fun Node.toPlistValue(): Any? = when (nodeName.lowercase(Locale.ROOT)) {
        "dict" -> toPlistMap()
        "array" -> childElements().map { it.toPlistValue() }
        "true" -> "true"
        "false" -> "false"
        else -> textContent.trim().ifEmpty { null }
    }

    private fun fromRoot(root: Map<String, Any?>, fallbackName: String): TextMateTheme {
        val settingsList = root["settings"] as? List<*> ?: emptyList<Any?>()
        val globalSettings = LinkedHashMap<String, String>()
        val scopeStyles = LinkedHashMap<String, SpanStyle>()

        // Legacy TextMate JSON keeps global editor colors in the first settings entry.
        @Suppress("UNCHECKED_CAST")
        (settingsList.firstOrNull() as? Map<*, *>)?.let { firstEntry ->
            (firstEntry["settings"] as? Map<*, *>)?.forEach { (key, value) ->
                val text = value?.toString()?.trim().orEmpty()
                if (key is String && text.isNotEmpty()) {
                    globalSettings[key.lowercase(Locale.ROOT)] = text
                }
            }
        }

        // VS Code Color Theme JSON keeps editor colors in a flat "colors" object.
        @Suppress("UNCHECKED_CAST")
        (root["colors"] as? Map<*, *>)?.forEach { (key, value) ->
            if (key is String) {
                val text = parseVsCodeColor(value?.toString())?.let(::toArgbHex)
                    ?: value?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) globalSettings[key.lowercase(Locale.ROOT)] = text
            }
        }

        (root["type"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            globalSettings["type"] = it.lowercase(Locale.ROOT)
        }

        GLOBAL_COLOR_ALIASES.forEach { (key, aliases) ->
            var value = globalSettings[key]
            for (alias in aliases) {
                if (value.isNullOrBlank()) value = globalSettings[alias]
            }
            if (!value.isNullOrBlank()) globalSettings[key] = value
        }

        for (entry in settingsList.drop(1)) {
            val rule = entry as? Map<*, *> ?: continue
            @Suppress("UNCHECKED_CAST")
            val settings = rule["settings"] as? Map<*, *> ?: continue
            addScopeRule(rule["scope"], settings, ::parseColor, scopeStyles)
        }

        when (val tokenColors = root["tokenColors"]) {
            is List<*> -> {
                for (entry in tokenColors) {
                    val rule = entry as? Map<*, *> ?: continue
                    @Suppress("UNCHECKED_CAST")
                    val settings = rule["settings"] as? Map<*, *> ?: continue
                    addScopeRule(rule["scope"], settings, ::parseVsCodeColor, scopeStyles)
                }
            }

            is String -> if (tokenColors.isNotBlank()) {
                throw IllegalArgumentException("VS Code tokenColors file references are not supported")
            }
        }

        @Suppress("UNCHECKED_CAST")
        (root["semanticTokenColors"] as? Map<*, *>)?.forEach { (key, value) ->
            addSemanticColor(key as? String, value, scopeStyles)
        }

        require(globalSettings.isNotEmpty() || scopeStyles.isNotEmpty()) {
            "Color theme has no colors or token rules"
        }

        val rawName = (root["name"] as? String?) ?: (root["displayName"] as? String?)
        val name = rawName?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackName.trim().takeIf { it.isNotEmpty() }
            ?: "Custom Theme"
        return TextMateTheme(name.take(MAX_NAME_LENGTH), globalSettings.toMap(), scopeStyles.toMap())
    }

    private fun addScopeRule(
        scopes: Any?,
        settings: Map<*, *>,
        colorParser: (String?) -> Color?,
        destination: MutableMap<String, SpanStyle>,
    ) {
        val style = spanStyle(
            foreground = colorParser(settings["foreground"] as? String),
            background = colorParser(settings["background"] as? String),
            fontStyle = settings["fontStyle"] as? String,
        )
        if (style == SpanStyle.Default) return
        scopeNames(scopes).forEach { destination[it] = style }
    }

    private fun addSemanticColor(
        key: String?,
        value: Any?,
        destination: MutableMap<String, SpanStyle>,
    ) {
        if (key.isNullOrBlank()) return
        val style = when (value) {
            is String -> spanStyle(foreground = parseVsCodeColor(value))
            is Map<*, *> -> spanStyle(
                foreground = (value["foreground"] as? String)?.let(::parseVsCodeColor),
                background = (value["background"] as? String)?.let(::parseVsCodeColor),
                fontStyle = value["fontStyle"] as? String,
                bold = (value["bold"] as? Boolean) == true,
                italic = (value["italic"] as? Boolean) == true,
                underline = (value["underline"] as? Boolean) == true,
                strikethrough = (value["strikethrough"] as? Boolean) == true,
            )

            else -> SpanStyle.Default
        }
        if (style == SpanStyle.Default) return

        val scope = key.trim().lowercase(Locale.ROOT).removePrefix("*.")
        destination[scope] = style
        if ('.' in scope) destination[scope.substringAfterLast('.')] = style
    }

    private fun scopeNames(value: Any?): List<String> {
        val raw = when (value) {
            is String -> listOf(value)
            is List<*> -> value.flatMap(::scopeNames)
            else -> emptyList()
        }
        return raw.flatMap { it.split(',') }
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    private fun spanStyle(
        foreground: Color? = null,
        background: Color? = null,
        fontStyle: String? = null,
        bold: Boolean = false,
        italic: Boolean = false,
        underline: Boolean = false,
        strikethrough: Boolean = false,
    ): SpanStyle {
        val flags = fontStyle.orEmpty().lowercase(Locale.ROOT)
        return SpanStyle(
            color = foreground ?: Color.Unspecified,
            backgroundColor = background ?: Color.Transparent,
            fontWeight = if (bold || "bold" in flags) FontWeight.Bold else null,
            fontStyle = if (italic || "italic" in flags) FontStyle.Italic else null,
            textDecoration = when {
                strikethrough || "strikethrough" in flags -> TextDecoration.LineThrough
                underline || "underline" in flags -> TextDecoration.Underline
                else -> null
            },
        )
    }

    private fun toArgbHex(color: Color): String =
        "#" + Integer.toHexString(color.toArgb()).uppercase(Locale.ROOT).padStart(8, '0')

    private val GLOBAL_COLOR_ALIASES = mapOf(
        "background" to listOf("editor.background"),
        "foreground" to listOf("editor.foreground"),
        "caret" to listOf("editorcursor.foreground"),
        "selection" to listOf("editor.selectionbackground"),
        "linehighlight" to listOf("editor.linehighlightbackground"),
        "invisibles" to listOf("editorwhitespace.foreground"),
        "gutter.background" to listOf("editorgutter.background"),
        "gutter.foreground" to listOf("editorlinenumber.foreground", "editorgutter.foreground"),
        "indentguide" to listOf("editorindentguide.background1", "editorindentguide.background"),
        "bracketmatch" to listOf("editorbracketmatch.background"),
        "foldchevron" to listOf("editorgutter.foldingcontrolforeground"),
    )
}
