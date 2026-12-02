/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import java.io.File

enum class PaletteMode {
    FILES,
    COMMANDS,
    DOCUMENT_SYMBOLS,
    WORKSPACE_SYMBOLS,
    GO_TO_LINE
}

data class ParsedPaletteInput(
    val mode: PaletteMode,
    val query: String,
    val lineNumber: Int? = null,
    val columnNumber: Int? = null
)

data class FuzzyMatchResult(
    val score: Int,
    val matchedIndices: List<Int>
)

data class PaletteCandidate<T>(
    val item: T,
    val title: String,
    val subtitle: String = "",
    val boost: Int = 0
)

data class RankedPaletteCandidate<T>(
    val item: T,
    val title: String,
    val subtitle: String,
    val score: Int,
    val matchedTitleIndices: List<Int>
)

/**
 * Pure, testable engine for Command Palette (`>`), Quick Open (default),
 * Document Symbols (`@`), Workspace Symbols (`#`), and Go To Line:Col (`:`).
 */
object CommandPaletteEngine {

    private val IGNORED_DIRS = setOf(
        ".git", ".gradle", ".idea", ".cxx", "build", "bin", "out", "target", "node_modules"
    )

    fun parseInput(rawInput: String): ParsedPaletteInput {
        val trimmedStart = rawInput.trimStart()
        return when {
            trimmedStart.startsWith(">") -> ParsedPaletteInput(
                mode = PaletteMode.COMMANDS,
                query = trimmedStart.drop(1).trimStart()
            )
            trimmedStart.startsWith("@") -> ParsedPaletteInput(
                mode = PaletteMode.DOCUMENT_SYMBOLS,
                query = trimmedStart.drop(1).trimStart()
            )
            trimmedStart.startsWith("#") -> ParsedPaletteInput(
                mode = PaletteMode.WORKSPACE_SYMBOLS,
                query = trimmedStart.drop(1).trimStart()
            )
            trimmedStart.startsWith(":") -> {
                val body = trimmedStart.drop(1).trim()
                val parts = body.split(':')
                val line = parts.getOrNull(0)?.trim()?.toIntOrNull()
                val col = parts.getOrNull(1)?.trim()?.toIntOrNull()
                ParsedPaletteInput(
                    mode = PaletteMode.GO_TO_LINE,
                    query = body,
                    lineNumber = line,
                    columnNumber = col
                )
            }
            else -> ParsedPaletteInput(
                mode = PaletteMode.FILES,
                query = trimmedStart
            )
        }
    }

    /**
     * Parses a `line` or `line:column` specification (1-based) into 0-based (line, column).
     */
    fun parseLineColumn(input: String, maxLines: Int): Pair<Int, Int>? {
        val trimmed = input.trim().removePrefix(":")
        if (trimmed.isEmpty() || maxLines <= 0) return null
        val parts = trimmed.split(':')
        val line1Based = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
        if (line1Based !in 1..maxLines) return null
        val col1Based = parts.getOrNull(1)?.trim()?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        return (line1Based - 1) to (col1Based - 1)
    }

    /**
     * VSCode-style fuzzy subsequence scorer rewarding consecutive runs, word/path boundary starts,
     * camelCase transitions, and prefix matches. Returns null if [query] is not a subsequence of [target].
     */
    fun fuzzyMatch(query: String, target: String): FuzzyMatchResult? {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return FuzzyMatchResult(score = 0, matchedIndices = emptyList())
        if (target.isEmpty()) return null

        val qLower = cleanQuery.lowercase()
        val tLower = target.lowercase()

        var qi = 0
        var ti = 0
        val indices = ArrayList<Int>(qLower.length)
        var score = 0
        var consecutive = 0

        while (qi < qLower.length && ti < tLower.length) {
            if (qLower[qi] == tLower[ti]) {
                indices.add(ti)
                var charScore = 10
                if (ti == 0) {
                    charScore += 25
                } else {
                    val prev = target[ti - 1]
                    val cur = target[ti]
                    val isBoundary = prev == '/' || prev == '\\' || prev == '.' || prev == '_' || prev == '-' || prev == ' '
                    val isCamel = cur.isUpperCase() && prev.isLowerCase()
                    if (isBoundary) charScore += 20
                    else if (isCamel) charScore += 15
                }
                if (consecutive > 0) {
                    charScore += 12 * consecutive.coerceAtMost(5)
                }
                if (cleanQuery[qi] == target[ti]) {
                    charScore += 2
                }
                score += charScore
                consecutive++
                qi++
            } else {
                consecutive = 0
                score -= 1
            }
            ti++
        }

        if (qi < qLower.length) return null

        // Prefer shorter, tighter matches
        score -= (target.length - cleanQuery.length).coerceAtLeast(0) / 3
        if (tLower == qLower) score += 100
        else if (tLower.startsWith(qLower)) score += 40

        return FuzzyMatchResult(score = score, matchedIndices = indices)
    }

    fun <T> rankCandidates(
        query: String,
        candidates: List<PaletteCandidate<T>>,
        maxResults: Int = 60
    ): List<RankedPaletteCandidate<T>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return candidates
                .sortedByDescending { it.boost }
                .take(maxResults)
                .map {
                    RankedPaletteCandidate(
                        item = it.item,
                        title = it.title,
                        subtitle = it.subtitle,
                        score = it.boost,
                        matchedTitleIndices = emptyList()
                    )
                }
        }

        val ranked = ArrayList<RankedPaletteCandidate<T>>()
        for (candidate in candidates) {
            val titleMatch = fuzzyMatch(trimmed, candidate.title)
            val combinedMatch = if (titleMatch == null && candidate.subtitle.isNotBlank()) {
                fuzzyMatch(trimmed, "${candidate.subtitle}/${candidate.title}")
            } else null

            if (titleMatch != null) {
                ranked.add(
                    RankedPaletteCandidate(
                        item = candidate.item,
                        title = candidate.title,
                        subtitle = candidate.subtitle,
                        score = titleMatch.score + candidate.boost + 30,
                        matchedTitleIndices = titleMatch.matchedIndices
                    )
                )
            } else if (combinedMatch != null) {
                ranked.add(
                    RankedPaletteCandidate(
                        item = candidate.item,
                        title = candidate.title,
                        subtitle = candidate.subtitle,
                        score = combinedMatch.score + candidate.boost,
                        matchedTitleIndices = emptyList()
                    )
                )
            }
        }

        return ranked
            .sortedWith(compareByDescending<RankedPaletteCandidate<T>> { it.score }.thenBy { it.title.length })
            .take(maxResults)
    }

    /**
     * Collects indexable project files (skipping build/VCS artifacts) for Quick Open.
     */
    fun collectProjectFiles(projectRoot: File, maxFiles: Int = 2000): List<File> {
        val result = ArrayList<File>()
        fun walk(dir: File) {
            if (result.size >= maxFiles) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (result.size >= maxFiles) break
                val name = child.name
                if (name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (name !in IGNORED_DIRS) walk(child)
                } else if (child.isFile) {
                    result.add(child)
                }
            }
        }
        walk(projectRoot)
        return result
    }
}
