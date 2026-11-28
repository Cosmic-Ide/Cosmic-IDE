/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

import org.cosmicide.core.editor.model.TextBuffer
import java.io.InputStream
import java.io.Reader
import java.util.concurrent.ConcurrentHashMap

/**
 * Central registry for TextMate grammars.
 *
 * Pre-populated with built-in grammars for major languages, and supports dynamic
 * registration from plugins via JSON or programmatic definitions.
 */
object TextMateGrammarRegistry {

    private val grammarsByScope = ConcurrentHashMap<String, CompiledGrammar>()
    private val scopeByExtension = ConcurrentHashMap<String, String>()
    private val scopeByLanguageId = ConcurrentHashMap<String, String>()

    init {
        // Register all built-in grammars
        for (builtin in BuiltinGrammars.ALL) {
            registerGrammar(builtin)
        }
    }

    /**
     * Registers a [TextMateGrammar] in the registry and associates it with its file types.
     */
    fun registerGrammar(grammar: TextMateGrammar): CompiledGrammar {
        val compiled = CompiledGrammar(grammar)
        grammarsByScope[grammar.scopeName] = compiled

        for (ext in grammar.fileTypes) {
            val normalizedExt = ext.lowercase().removePrefix(".")
            scopeByExtension[normalizedExt] = grammar.scopeName
            scopeByLanguageId[normalizedExt] = grammar.scopeName
        }

        val langId = extractLanguageIdFromScope(grammar.scopeName)
        scopeByLanguageId[langId] = grammar.scopeName

        return compiled
    }

    /**
     * Registers a grammar from a JSON string.
     */
    fun registerGrammarJson(json: String): CompiledGrammar {
        val grammar = TextMateGrammarParser.parse(json)
        return registerGrammar(grammar)
    }

    /**
     * Registers a grammar from an [InputStream].
     */
    fun registerGrammar(inputStream: InputStream): CompiledGrammar {
        val grammar = TextMateGrammarParser.parse(inputStream)
        return registerGrammar(grammar)
    }

    /**
     * Registers a grammar from a [Reader].
     */
    fun registerGrammar(reader: Reader): CompiledGrammar {
        val grammar = TextMateGrammarParser.parse(reader)
        return registerGrammar(grammar)
    }

    /**
     * Finds the compiled grammar for a file extension (e.g. "py", "rs", "kt").
     */
    fun getGrammarForExtension(extension: String): CompiledGrammar? {
        val clean = extension.lowercase().removePrefix(".")
        val scope = scopeByExtension[clean] ?: return null
        return grammarsByScope[scope]
    }

    /**
     * Finds the compiled grammar for a language ID (e.g. "python", "rust", "kotlin").
     */
    fun getGrammarForLanguage(languageId: String): CompiledGrammar? {
        val clean = languageId.lowercase().trim()
        val scope = scopeByLanguageId[clean] ?: scopeByExtension[clean] ?: return null
        return grammarsByScope[scope]
    }

    /**
     * Finds the compiled grammar by scope name (e.g. "source.python").
     */
    fun getGrammarForScope(scopeName: String): CompiledGrammar? {
        return grammarsByScope[scopeName]
    }

    private data class RawToken(
        val line: Int,
        val startCol: Int,
        val length: Int,
        val tokenType: String
    )

    /**
     * Generates standards-compliant LSP 3.16+ 5-tuple delta encoded semantic tokens
     * for a given [TextBuffer] and language identifier / extension using the registered TextMate grammars.
     */
    fun generateSemanticTokenData(
        buffer: TextBuffer,
        languageOrExt: String,
        tokenTypes: List<String>
    ): List<Int> {
        val grammar = getGrammarForLanguage(languageOrExt)
            ?: getGrammarForExtension(languageOrExt)

        val typeIndexMap = HashMap<String, Int>(tokenTypes.size)
        tokenTypes.forEachIndexed { index, name ->
            typeIndexMap[name] = index
        }

        val rawTokens = ArrayList<RawToken>()

        var state: StackFrame? = null
        for (line in 0 until buffer.lineCount) {
            val text = buffer.getLine(line)
            if (grammar != null) {
                val result = grammar.tokenizeLine(text, state)
                state = result.endState
                for (t in result.tokens) {
                    val lspType = TextMateScopeMapper.scopeToTokenType(t.scope)
                    rawTokens.add(RawToken(line, t.startCol, t.length, lspType))
                }
            } else {
                // Generic fallback word tokenizer if no grammar is available
                tokenizeGenericLine(line, text, rawTokens)
            }
        }

        // Encode rawTokens into LSP 5-tuple delta format
        val data = ArrayList<Int>(rawTokens.size * 5)
        var prevLine = 0
        var prevCol = 0

        for (token in rawTokens) {
            val deltaLine = token.line - prevLine
            val deltaStartChar = if (deltaLine == 0) {
                token.startCol - prevCol
            } else {
                token.startCol
            }

            val typeIdx = typeIndexMap[token.tokenType]
                ?: typeIndexMap["variable"]
                ?: 0

            data.add(deltaLine)
            data.add(deltaStartChar)
            data.add(token.length)
            data.add(typeIdx)
            data.add(0) // Token modifiers bitmask

            prevLine = token.line
            prevCol = token.startCol
        }

        return data
    }

    private fun tokenizeGenericLine(
        line: Int,
        text: String,
        out: MutableList<RawToken>
    ) {
        var i = 0
        val len = text.length
        while (i < len) {
            val c = text[i]
            if (c.isLetter() || c == '_') {
                val start = i
                while (i < len && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                out.add(RawToken(line, start, i - start, "variable"))
            } else {
                i++
            }
        }
    }

    private fun extractLanguageIdFromScope(scope: String): String {
        return scope.substringAfterLast('.').lowercase()
    }
}
