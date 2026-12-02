/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File

data class ProjectSearchOptions(
    val caseSensitive: Boolean = false,
    val wholeWord: Boolean = false,
    val isRegex: Boolean = false,
    val includeGlob: String = "",
    val excludeGlob: String = "",
    val includeHidden: Boolean = false,
    val maxMatchesTotal: Int = 500,
    val maxMatchesPerFile: Int = 50,
    val maxFileSizeBytes: Long = 2 * 1024 * 1024L
)

data class ProjectReplaceSummary(
    val filesModified: Int,
    val replacementsCount: Int,
    val modifiedFiles: List<File>
)

/**
 * Pure, testable project-wide text search & replace engine.
 * Fixes regex matching (no erroneous literal pre-filter in regex mode),
 * supports include/exclude glob patterns, and respects open in-memory editor buffers.
 */
object ProjectSearchEngine {

    private val IGNORED_DIRECTORY_NAMES = setOf(
        ".git", ".gradle", ".idea", ".cxx", ".externalNativeBuild",
        "build", "bin", "out", "target", "node_modules", ".svn", ".hg",
        "intermediates", "generated", "outputs", "reports", "tmp", "cache", "caches"
    )

    private val BINARY_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "gif", "ico", "webp", "bmp",
        "jar", "aar", "class", "dex", "so", "apk", "aab",
        "zip", "tar", "gz", "7z", "rar",
        "pdf", "mp3", "mp4", "wav", "ogg", "flac", "avi", "mkv",
        "bin", "exe", "dll", "dylib", "obj", "o", "pyc",
        "keystore", "jks", "flat", "pb"
    )

    private const val SNIPPET_MAX_CHARS = 100
    private const val SNIPPET_PREFIX_CHARS = 25

    fun compilePattern(query: String, options: ProjectSearchOptions): Regex? {
        return when {
            options.isRegex -> {
                val regexOptions = if (options.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                Regex(query, regexOptions)
            }
            options.wholeWord -> {
                val regexOptions = if (options.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                Regex("\\b${Regex.escape(query)}\\b", regexOptions)
            }
            else -> null
        }
    }

    fun parseGlobMatchers(globExpression: String): List<Regex> {
        if (globExpression.isBlank()) return emptyList()
        return globExpression
            .split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { globToRegex(it) }
    }

    internal fun globToRegex(glob: String): Regex {
        val normalized = glob.replace('\\', '/')
        val sb = StringBuilder("^")
        val hasPathSep = '/' in normalized
        if (!hasPathSep) {
            sb.append("(?:.*/)?")
        }
        var i = 0
        while (i < normalized.length) {
            when (val c = normalized[i]) {
                '*' -> {
                    if (i + 1 < normalized.length && normalized[i + 1] == '*') {
                        sb.append(".*")
                        i++
                    } else {
                        sb.append("[^/]*")
                    }
                }
                '?' -> sb.append("[^/]")
                '.', '(', ')', '+', '|', '^', '$', '@', '%', '[', ']', '{', '}', '\\' -> {
                    sb.append('\\').append(c)
                }
                else -> sb.append(c)
            }
            i++
        }
        sb.append('$')
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    fun matchesPathFilters(
        relativePath: String,
        includeMatchers: List<Regex>,
        excludeMatchers: List<Regex>
    ): Boolean {
        val normalized = relativePath.replace('\\', '/')
        if (includeMatchers.isNotEmpty() && includeMatchers.none { it.matches(normalized) }) {
            return false
        }
        if (excludeMatchers.any { it.matches(normalized) }) {
            return false
        }
        return true
    }

    fun searchStreaming(
        projectRoot: File,
        query: String,
        options: ProjectSearchOptions = ProjectSearchOptions(),
        openBuffers: Map<File, String> = emptyMap()
    ): Flow<List<FileSearchResult>> = flow {
        if (query.isEmpty()) {
            emit(emptyList())
            return@flow
        }

        val compiledRegex = compilePattern(query, options)
        val includeMatchers = parseGlobMatchers(options.includeGlob)
        val excludeMatchers = parseGlobMatchers(options.excludeGlob)
        val canonicalRoot = runCatching { projectRoot.canonicalFile }.getOrDefault(projectRoot)
        val bufferByCanonical = openBuffers.entries.associate { (f, text) ->
            (runCatching { f.canonicalPath }.getOrElse { f.absolutePath }) to text
        }

        val results = mutableListOf<FileSearchResult>()
        var totalMatches = 0
        var lastEmitTime = System.currentTimeMillis()

        suspend fun scanDirectory(dir: File) {
            currentCoroutineContext().ensureActive()
            if (totalMatches >= options.maxMatchesTotal) return

            val children = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name })) ?: return
            for (child in children) {
                currentCoroutineContext().ensureActive()
                if (totalMatches >= options.maxMatchesTotal) break

                val name = child.name
                if (!options.includeHidden && name.startsWith(".")) continue

                if (child.isDirectory) {
                    if (name !in IGNORED_DIRECTORY_NAMES) {
                        scanDirectory(child)
                    }
                } else if (child.isFile) {
                    val ext = child.extension.lowercase()
                    if (ext in BINARY_EXTENSIONS || child.length() > options.maxFileSizeBytes) continue

                    val relPath = child.relativeToOrNull(canonicalRoot)?.path?.replace('\\', '/')
                        ?: child.relativeToOrNull(projectRoot)?.path?.replace('\\', '/')
                        ?: child.name
                    if (!matchesPathFilters(relPath, includeMatchers, excludeMatchers)) continue

                    val canonicalPath = runCatching { child.canonicalPath }.getOrElse { child.absolutePath }
                    val inMemory = bufferByCanonical[canonicalPath]
                    val matchesInFile = if (inMemory != null) {
                        searchLines(
                            lines = inMemory.lineSequence(),
                            query = query,
                            compiledRegex = compiledRegex,
                            options = options,
                            remainingBudget = options.maxMatchesTotal - totalMatches
                        )
                    } else {
                        runCatching {
                            child.useLines { seq ->
                                searchLines(
                                    lines = seq,
                                    query = query,
                                    compiledRegex = compiledRegex,
                                    options = options,
                                    remainingBudget = options.maxMatchesTotal - totalMatches
                                )
                            }
                        }.getOrDefault(emptyList())
                    }

                    if (matchesInFile.isNotEmpty()) {
                        results.add(FileSearchResult(file = child, relativePath = relPath, matches = matchesInFile))
                        totalMatches += matchesInFile.size

                        val now = System.currentTimeMillis()
                        if (results.size <= 2 || now - lastEmitTime >= 250L) {
                            emit(results.toList())
                            lastEmitTime = now
                        }
                    }
                }
            }
        }

        scanDirectory(projectRoot)
        emit(results.toList())
    }.flowOn(Dispatchers.IO)

    suspend fun searchAll(
        projectRoot: File,
        query: String,
        options: ProjectSearchOptions = ProjectSearchOptions(),
        openBuffers: Map<File, String> = emptyMap()
    ): List<FileSearchResult> {
        var finalResults = emptyList<FileSearchResult>()
        searchStreaming(projectRoot, query, options, openBuffers).collect { finalResults = it }
        return finalResults
    }

    /**
     * Replaces matches across all [targetFiles] (or all matching files in [projectRoot]).
     * For open files, calls [onReplaceOpenBuffer] instead of writing directly behind the editor's back.
     */
    suspend fun replaceInFiles(
        targetFiles: List<File>,
        query: String,
        replacement: String,
        options: ProjectSearchOptions = ProjectSearchOptions(),
        openBuffers: Map<File, String> = emptyMap(),
        onReplaceOpenBuffer: ((File, String) -> Unit)? = null
    ): ProjectReplaceSummary = withContext(Dispatchers.IO) {
        if (query.isEmpty() || targetFiles.isEmpty()) {
            return@withContext ProjectReplaceSummary(0, 0, emptyList())
        }
        val regex = compilePattern(query, options)
            ?: Regex(
                Regex.escape(query),
                if (options.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            )
        val bufferByCanonical = openBuffers.entries.associate { (f, text) ->
            (runCatching { f.canonicalPath }.getOrElse { f.absolutePath }) to text
        }

        var filesModified = 0
        var totalReplacements = 0
        val modifiedFiles = mutableListOf<File>()

        for (file in targetFiles) {
            currentCoroutineContext().ensureActive()
            val canonicalPath = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
            val original = bufferByCanonical[canonicalPath]
                ?: runCatching { if (file.exists() && file.isFile) file.readText() else null }.getOrNull()
                ?: continue

            var countInFile = 0
            val updated = if (options.isRegex) {
                regex.replace(original) { matchResult ->
                    countInFile++
                    expandRegexReplacement(matchResult, replacement)
                }
            } else {
                regex.replace(original) {
                    countInFile++
                    Regex.escapeReplacement(replacement)
                }
            }

            if (countInFile > 0 && updated != original) {
                if (canonicalPath in bufferByCanonical && onReplaceOpenBuffer != null) {
                    onReplaceOpenBuffer(file, updated)
                } else {
                    file.writeText(updated)
                }
                filesModified++
                totalReplacements += countInFile
                modifiedFiles.add(file)
            }
        }

        ProjectReplaceSummary(
            filesModified = filesModified,
            replacementsCount = totalReplacements,
            modifiedFiles = modifiedFiles
        )
    }

    private fun expandRegexReplacement(match: MatchResult, replacement: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < replacement.length) {
            val ch = replacement[i]
            if (ch == '$' && i + 1 < replacement.length && replacement[i + 1].isDigit()) {
                val groupIdx = replacement[i + 1] - '0'
                sb.append(match.groupValues.getOrNull(groupIdx) ?: "")
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun searchLines(
        lines: Sequence<String>,
        query: String,
        compiledRegex: Regex?,
        options: ProjectSearchOptions,
        remainingBudget: Int
    ): List<TextSearchMatch> {
        val matchesInFile = mutableListOf<TextSearchMatch>()
        val limit = minOf(options.maxMatchesPerFile, remainingBudget)
        if (limit <= 0) return emptyList()

        var lineIndex = 0
        for (rawLine in lines) {
            if (matchesInFile.size >= limit) break

            if (compiledRegex == null) {
                // Fast literal path: only safe to pre-check contains() when NOT regex!
                if (!rawLine.contains(query, ignoreCase = !options.caseSensitive)) {
                    lineIndex++
                    continue
                }
                var startIdx = 0
                while (startIdx < rawLine.length) {
                    val matchIdx = rawLine.indexOf(query, startIdx, ignoreCase = !options.caseSensitive)
                    if (matchIdx == -1) break
                    val (snippetText, snippetCol) = extractSnippet(rawLine, matchIdx)
                    matchesInFile.add(
                        TextSearchMatch(
                            line = lineIndex,
                            column = matchIdx,
                            snippetText = snippetText,
                            snippetMatchCol = snippetCol,
                            matchLength = query.length
                        )
                    )
                    startIdx = matchIdx + query.length.coerceAtLeast(1)
                    if (matchesInFile.size >= limit) break
                }
            } else {
                // Regex or whole-word path: never pre-filter with literal contains()!
                for (m in compiledRegex.findAll(rawLine)) {
                    val matchIdx = m.range.first
                    val length = (m.range.last - m.range.first + 1).coerceAtLeast(0)
                    val (snippetText, snippetCol) = extractSnippet(rawLine, matchIdx)
                    matchesInFile.add(
                        TextSearchMatch(
                            line = lineIndex,
                            column = matchIdx,
                            snippetText = snippetText,
                            snippetMatchCol = snippetCol,
                            matchLength = length
                        )
                    )
                    if (matchesInFile.size >= limit) break
                }
            }
            lineIndex++
        }
        return matchesInFile
    }

    internal fun extractSnippet(rawLine: String, matchIdx: Int): Pair<String, Int> {
        if (rawLine.length <= SNIPPET_MAX_CHARS) {
            val trimmed = rawLine.trimStart()
            val leadingSpaces = rawLine.length - trimmed.length
            val newCol = (matchIdx - leadingSpaces).coerceAtLeast(0)
            return trimmed to newCol
        }

        val start = (matchIdx - SNIPPET_PREFIX_CHARS).coerceAtLeast(0)
        val end = (start + SNIPPET_MAX_CHARS).coerceAtMost(rawLine.length)
        val adjustedStart = (end - SNIPPET_MAX_CHARS).coerceAtLeast(0)

        val prefix = if (adjustedStart > 0) "…" else ""
        val suffix = if (end < rawLine.length) "…" else ""
        val slice = rawLine.substring(adjustedStart, end)
        val trimmedLeft = slice.trimStart()
        val leftTrimmedCount = slice.length - trimmedLeft.length
        val snippetText = prefix + trimmedLeft.trimEnd() + suffix
        val displayColumn = (prefix.length + (matchIdx - adjustedStart) - leftTrimmedCount).coerceAtLeast(0)

        return snippetText to displayColumn
    }
}
