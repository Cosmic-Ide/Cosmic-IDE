/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.syntax.textmate

import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextBufferListener
import org.cosmicide.core.editor.model.TextChangeEvent
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException
import kotlin.math.max

/**
 * Compiled representation of a TextMate grammar rule with compiled regex patterns.
 */
class CompiledRule(
    val id: Int,
    val name: String?,
    val matchPattern: Pattern?,
    val captures: Map<Int, String>,
    val beginPattern: Pattern?,
    val beginCaptures: Map<Int, String>,
    val endRegexString: String?,
    val endPattern: Pattern?,
    val endCaptures: Map<Int, String>,
    val contentName: String?,
    patternsSupplier: () -> List<CompiledRule>
) {
    val patterns: List<CompiledRule> by lazy(patternsSupplier)
    val isBeginEnd: Boolean get() = beginPattern != null
    val isMatch: Boolean get() = matchPattern != null

    override fun toString(): String {
        return "CompiledRule(id=$id, name=$name, begin=$beginPattern, match=$matchPattern)"
    }
}

/**
 * Represents the rule stack frame at a line boundary during tokenization.
 */
data class StackFrame(
    val rule: CompiledRule,
    val parent: StackFrame?,
    val dynamicEndPattern: Pattern? = null
) {
    val endPattern: Pattern? get() = dynamicEndPattern ?: rule.endPattern

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StackFrame) return false
        if (rule.id != other.rule.id) return false
        if (dynamicEndPattern?.pattern() != other.dynamicEndPattern?.pattern()) return false
        return parent == other.parent
    }

    override fun hashCode(): Int {
        var result = rule.id
        result = 31 * result + (dynamicEndPattern?.pattern()?.hashCode() ?: 0)
        result = 31 * result + (parent?.hashCode() ?: 0)
        return result
    }
}

/**
 * Result of tokenizing a single line.
 */
data class TokenizeResult(
    val tokens: List<TextMateToken>,
    val endState: StackFrame?
)

/**
 * High-performance compiled TextMate grammar engine.
 */
class CompiledGrammar(
    val rawGrammar: TextMateGrammar
) {
    private val ruleIdCounter = AtomicInteger(1)
    private val repositoryRules = HashMap<String, CompiledRule>()
    val rootRules: List<CompiledRule>

    init {
        // First pass: register placeholder / stub rules for repository entries
        for ((key, ruleDef) in rawGrammar.repository) {
            compileRuleStub(ruleDef, key)
        }

        // Second pass: compile root patterns
        rootRules = rawGrammar.patterns.flatMap { compileRule(it) }
    }

    private fun compileRuleStub(ruleDef: GrammarRule, repoKey: String): CompiledRule {
        val id = ruleIdCounter.getAndIncrement()
        val matchPat = safeCompile(ruleDef.match)
        val beginPat = safeCompile(ruleDef.begin)
        val endPat = safeCompile(ruleDef.end)

        val compiled = CompiledRule(
            id = id,
            name = ruleDef.name,
            matchPattern = matchPat,
            captures = ruleDef.captures,
            beginPattern = beginPat,
            beginCaptures = ruleDef.beginCaptures,
            endRegexString = ruleDef.end,
            endPattern = endPat,
            endCaptures = ruleDef.endCaptures,
            contentName = ruleDef.contentName,
            patternsSupplier = {
                val expanded = mutableListOf<CompiledRule>()
                for (p in ruleDef.patterns) {
                    expanded.addAll(compileRule(p))
                }
                expanded
            }
        )
        repositoryRules[repoKey] = compiled
        return compiled
    }

    private fun compileRule(ruleDef: GrammarRule): List<CompiledRule> {
        val inc = ruleDef.include
        if (inc != null) {
            when {
                inc == "\$self" || inc == "\$base" -> {
                    return rootRules
                }
                inc.startsWith("#") -> {
                    val key = inc.substring(1)
                    val existing = repositoryRules[key]
                    if (existing != null) return listOf(existing)
                    val rawRepo = rawGrammar.repository[key]
                    if (rawRepo != null) {
                        return listOf(compileRuleStub(rawRepo, key))
                    }
                    return emptyList()
                }
            }
        }

        val id = ruleIdCounter.getAndIncrement()
        val matchPat = safeCompile(ruleDef.match)
        val beginPat = safeCompile(ruleDef.begin)
        val endPat = safeCompile(ruleDef.end)

        val compiled = CompiledRule(
            id = id,
            name = ruleDef.name,
            matchPattern = matchPat,
            captures = ruleDef.captures,
            beginPattern = beginPat,
            beginCaptures = ruleDef.beginCaptures,
            endRegexString = ruleDef.end,
            endPattern = endPat,
            endCaptures = ruleDef.endCaptures,
            contentName = ruleDef.contentName,
            patternsSupplier = {
                val expanded = mutableListOf<CompiledRule>()
                for (p in ruleDef.patterns) {
                    expanded.addAll(compileRule(p))
                }
                expanded
            }
        )
        return listOf(compiled)
    }

    private fun safeCompile(regex: String?): Pattern? {
        if (regex.isNullOrEmpty()) return null
        return try {
            Pattern.compile(regex)
        } catch (_: PatternSyntaxException) {
            try {
                // Strip unsupported Oniguruma named captures or constructs
                val sanitized = regex
                    .replace(Regex("""\(\?<\w+>"""), "(?:")
                    .replace(Regex("""\(\?>"""), "(?:")
                Pattern.compile(sanitized)
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * Tokenizes a single line given the stack state from the previous line.
     */
    fun tokenizeLine(lineText: String, initialState: StackFrame?): TokenizeResult {
        val tokens = ArrayList<TextMateToken>()
        var state = initialState
        var col = 0
        val len = lineText.length

        // Candidate match descriptor
        data class CandidateMatch(
            val start: Int,
            val end: Int,
            val rule: CompiledRule,
            val isEnd: Boolean,
            val matcher: Matcher
        )

        while (col < len) {
            var bestMatch: CandidateMatch? = null

            // 1. Check if the active frame's endPattern matches
            val activeFrame = state
            if (activeFrame != null) {
                val endPat = activeFrame.endPattern
                if (endPat != null) {
                    val m = endPat.matcher(lineText)
                    if (m.find(col)) {
                        bestMatch = CandidateMatch(m.start(), m.end(), activeFrame.rule, true, m)
                    }
                }
            }

            // 2. Check child patterns (or root patterns if state is null)
            val candidates = if (state != null) state.rule.patterns else rootRules

            for (rule in candidates) {
                val pat = if (rule.isBeginEnd) rule.beginPattern else rule.matchPattern
                if (pat != null) {
                    val m = pat.matcher(lineText)
                    if (m.find(col)) {
                        val mStart = m.start()
                        if (bestMatch == null || mStart < bestMatch.start) {
                            bestMatch = CandidateMatch(mStart, m.end(), rule, false, m)
                        }
                    }
                }
            }

            // If no rule matched anywhere in the rest of the line
            if (bestMatch == null) {
                if (state != null) {
                    val contentScope = state.rule.contentName ?: state.rule.name
                    if (contentScope != null && col < len) {
                        tokens.add(TextMateToken(col, len, contentScope))
                    }
                }
                break
            }

            // If match starts after col, gap text inside block gets contentName/name
            if (bestMatch.start > col) {
                if (state != null) {
                    val contentScope = state.rule.contentName ?: state.rule.name
                    if (contentScope != null) {
                        tokens.add(TextMateToken(col, bestMatch.start, contentScope))
                    }
                }
                col = bestMatch.start
            }

            // Process winning match
            if (bestMatch.isEnd) {
                val frame = state!!
                emitCaptures(tokens, bestMatch.matcher, frame.rule.endCaptures, frame.rule.name)
                state = frame.parent
                col = max(bestMatch.end, col + 1)
            } else {
                val rule = bestMatch.rule
                if (rule.isBeginEnd) {
                    emitCaptures(tokens, bestMatch.matcher, rule.beginCaptures, rule.name)

                    // Dynamic end pattern interpolation if end has backreferences (\1, \2, ...)
                    var dynamicEnd: Pattern? = null
                    val endStr = rule.endRegexString
                    if (endStr != null && endStr.contains('\\')) {
                        var resolvedEnd: String = endStr
                        for (g in 1..bestMatch.matcher.groupCount()) {
                            val matchedGroup = bestMatch.matcher.group(g) ?: ""
                            resolvedEnd = resolvedEnd.replace("\\$g", Pattern.quote(matchedGroup))
                        }
                        dynamicEnd = safeCompile(resolvedEnd)
                    }

                    state = StackFrame(rule, state, dynamicEnd)
                    col = max(bestMatch.end, col + 1)
                } else {
                    emitCaptures(tokens, bestMatch.matcher, rule.captures, rule.name)
                    col = max(bestMatch.end, col + 1)
                }
            }
        }

        return TokenizeResult(tokens, state)
    }

    private fun emitCaptures(
        tokens: MutableList<TextMateToken>,
        matcher: Matcher,
        captures: Map<Int, String>,
        fallbackScope: String?
    ) {
        if (captures.isNotEmpty()) {
            var emittedAny = false
            for ((group, scope) in captures) {
                if (group <= matcher.groupCount()) {
                    val start = matcher.start(group)
                    val end = matcher.end(group)
                    if (start in 0 until end) {
                        tokens.add(TextMateToken(start, end, scope))
                        emittedAny = true
                    }
                }
            }
            if (emittedAny) return
        }

        if (fallbackScope != null) {
            val start = matcher.start()
            val end = matcher.end()
            if (start in 0 until end) {
                tokens.add(TextMateToken(start, end, fallbackScope))
            }
        }
    }
}

/**
 * Line-by-line incremental TextMate token cache attached to a [TextBuffer].
 *
 * Implements fine-grained $O(1)$ retokenization on single-line edits with early
 * bailout when the outgoing [StackFrame] matches the cached state.
 */
class IncrementalTextMateTokenCache(
    val grammar: CompiledGrammar,
    private val buffer: TextBuffer
) : TextBufferListener {

    private val lineStates = ArrayList<StackFrame?>()
    private val lineTokens = ArrayList<List<TextMateToken>>()

    var onLineRetokenized: ((line: Int, tokens: List<TextMateToken>) -> Unit)? = null

    init {
        buffer.addListener(this)
        retokenizeAll()
    }

    val lineCount: Int get() = lineTokens.size

    @Synchronized
    fun getTokensForLine(line: Int): List<TextMateToken> {
        if (line in 0 until lineTokens.size) {
            return lineTokens[line]
        }
        return emptyList()
    }

    @Synchronized
    fun retokenizeAll() {
        lineStates.clear()
        lineTokens.clear()

        var currentState: StackFrame? = null
        for (i in 0 until buffer.lineCount) {
            val lineText = buffer.getLine(i)
            val result = grammar.tokenizeLine(lineText, currentState)
            lineStates.add(result.endState)
            lineTokens.add(result.tokens)
            currentState = result.endState
            onLineRetokenized?.invoke(i, result.tokens)
        }
    }

    @Synchronized
    override fun onContentChanged(event: TextChangeEvent) {
        val startLine = event.oldRange.start.line
        val oldEndLine = event.oldRange.end.line
        val newEndLine = event.newRange.end.line

        val linesRemoved = (oldEndLine - startLine).coerceAtLeast(0)
        val linesInserted = (newEndLine - startLine).coerceAtLeast(0)

        // Adjust lists to match new line count
        if (linesRemoved > 0) {
            val removeCount = linesRemoved.coerceAtMost(max(0, lineStates.size - (startLine + 1)))
            for (i in 0 until removeCount) {
                if (startLine + 1 < lineStates.size) {
                    lineStates.removeAt(startLine + 1)
                    lineTokens.removeAt(startLine + 1)
                }
            }
        }

        for (i in 0 until linesInserted) {
            val insertIdx = (startLine + 1 + i).coerceAtMost(lineStates.size)
            lineStates.add(insertIdx, null)
            lineTokens.add(insertIdx, emptyList())
        }

        // Retokenize starting from startLine with early bailout
        var currentLine = startLine.coerceIn(0, (buffer.lineCount - 1).coerceAtLeast(0))
        if (buffer.lineCount == 0) return

        var prevState: StackFrame? = if (currentLine > 0 && currentLine - 1 < lineStates.size) {
            lineStates[currentLine - 1]
        } else null

        while (currentLine < buffer.lineCount) {
            val lineText = buffer.getLine(currentLine)
            val result = grammar.tokenizeLine(lineText, prevState)

            val oldState = if (currentLine < lineStates.size) lineStates[currentLine] else null

            if (currentLine < lineStates.size) {
                lineStates[currentLine] = result.endState
                lineTokens[currentLine] = result.tokens
            } else {
                lineStates.add(result.endState)
                lineTokens.add(result.tokens)
            }

            onLineRetokenized?.invoke(currentLine, result.tokens)

            prevState = result.endState

            // Early bailout condition:
            // If we have tokenized past the modified region (newEndLine) AND the endState matches the previous cache,
            // subsequent lines are guaranteed to have identical states!
            if (currentLine >= newEndLine && result.endState == oldState) {
                break
            }

            currentLine++
        }
    }

    fun dispose() {
        buffer.removeListener(this)
    }
}
