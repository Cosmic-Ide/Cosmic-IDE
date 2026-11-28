/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.lang.reflect.Type

/**
 * Parser for standard TextMate `.tmLanguage.json` definitions.
 *
 * Supports flexible formats for captures (both `{ "1": { "name": "..." } }` and `{ "1": "..." }`),
 * repository definitions, nested patterns, and includes (`#repositoryRule`, `$self`, `$base`).
 */
object TextMateGrammarParser {

    private val gson: Gson = GsonBuilder()
        .registerTypeAdapter(GrammarRule::class.java, GrammarRuleDeserializer())
        .registerTypeAdapter(TextMateGrammar::class.java, TextMateGrammarDeserializer())
        .create()

    fun parse(json: String): TextMateGrammar {
        return gson.fromJson(json, TextMateGrammar::class.java)
    }

    fun parse(reader: Reader): TextMateGrammar {
        return gson.fromJson(reader, TextMateGrammar::class.java)
    }

    fun parse(inputStream: InputStream): TextMateGrammar {
        return InputStreamReader(inputStream, Charsets.UTF_8).use { parse(it) }
    }

    private class TextMateGrammarDeserializer : JsonDeserializer<TextMateGrammar> {
        override fun deserialize(
            json: JsonElement,
            typeOfT: Type,
            context: JsonDeserializationContext
        ): TextMateGrammar {
            val obj = json.asJsonObject
            val scopeName = obj.get("scopeName")?.asString ?: "source.generic"

            val fileTypes = mutableListOf<String>()
            obj.getAsJsonArray("fileTypes")?.forEach { elem ->
                fileTypes.add(elem.asString.removePrefix("."))
            }

            val patterns = mutableListOf<GrammarRule>()
            obj.getAsJsonArray("patterns")?.forEach { elem ->
                val rule = context.deserialize<GrammarRule>(elem, GrammarRule::class.java)
                if (rule != null) patterns.add(rule)
            }

            val repository = mutableMapOf<String, GrammarRule>()
            obj.getAsJsonObject("repository")?.entrySet()?.forEach { (key, elem) ->
                val rule = context.deserialize<GrammarRule>(elem, GrammarRule::class.java)
                if (rule != null) repository[key] = rule
            }

            return TextMateGrammar(
                scopeName = scopeName,
                fileTypes = fileTypes,
                patterns = patterns,
                repository = repository
            )
        }
    }

    private class GrammarRuleDeserializer : JsonDeserializer<GrammarRule> {
        override fun deserialize(
            json: JsonElement,
            typeOfT: Type,
            context: JsonDeserializationContext
        ): GrammarRule {
            val obj = json.asJsonObject

            val name = obj.get("name")?.asString
            val match = obj.get("match")?.asString
            val begin = obj.get("begin")?.asString
            val end = obj.get("end")?.asString
            val contentName = obj.get("contentName")?.asString
            val include = obj.get("include")?.asString

            val captures = parseCaptures(obj.get("captures"))
            val beginCaptures = parseCaptures(obj.get("beginCaptures"))
            val endCaptures = parseCaptures(obj.get("endCaptures"))

            val patterns = mutableListOf<GrammarRule>()
            obj.getAsJsonArray("patterns")?.forEach { elem ->
                val rule = context.deserialize<GrammarRule>(elem, GrammarRule::class.java)
                if (rule != null) patterns.add(rule)
            }

            return GrammarRule(
                name = name,
                match = match,
                captures = captures,
                begin = begin,
                beginCaptures = beginCaptures,
                end = end,
                endCaptures = endCaptures,
                patterns = patterns,
                include = include,
                contentName = contentName
            )
        }

        private fun parseCaptures(element: JsonElement?): Map<Int, String> {
            if (element == null || !element.isJsonObject) return emptyMap()
            val result = mutableMapOf<Int, String>()
            val obj = element.asJsonObject
            for ((key, value) in obj.entrySet()) {
                val group = key.toIntOrNull() ?: continue
                when {
                    value.isJsonPrimitive && value.asJsonPrimitive.isString -> {
                        result[group] = value.asString
                    }
                    value.isJsonObject -> {
                        val name = value.asJsonObject.get("name")?.asString
                        if (name != null) {
                            result[group] = name
                        }
                    }
                }
            }
            return result
        }
    }
}
