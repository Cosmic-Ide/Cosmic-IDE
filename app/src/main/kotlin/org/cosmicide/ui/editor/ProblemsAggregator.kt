/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.runtime.Immutable
import org.cosmicide.editor.lsp.LspNavigationService
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.PublishDiagnosticsParams
import java.io.File

enum class ProblemSeverity {
    ERROR,
    WARNING,
    INFO,
    HINT
}

enum class ProblemSeverityFilter(val label: String) {
    ALL("All"),
    ERRORS("Errors"),
    WARNINGS("Warnings"),
    INFO("Info")
}

@Immutable
data class ProblemEntry(
    val file: File?,
    val uri: String,
    val relativePath: String,
    val line: Int,
    val column: Int,
    val endLine: Int,
    val endColumn: Int,
    val severity: ProblemSeverity,
    val message: String,
    val source: String?,
    val code: String?
)

@Immutable
data class FileProblemsGroup(
    val file: File?,
    val uri: String,
    val fileName: String,
    val relativePath: String,
    val entries: List<ProblemEntry>,
    val errorCount: Int,
    val warningCount: Int
)

@Immutable
data class ProblemsSummary(
    val groups: List<FileProblemsGroup>,
    val errorCount: Int,
    val warningCount: Int,
    val infoCount: Int
) {
    val totalCount: Int
        get() = errorCount + warningCount + infoCount

    companion object {
        val Empty = ProblemsSummary(emptyList(), 0, 0, 0)
    }
}

/**
 * Pure aggregator that normalizes, groups, counts, and filters LSP diagnostics across a project
 * for the Problems tool window and IDE Status Bar.
 */
object ProblemsAggregator {

    fun aggregate(
        diagnosticsByKey: Map<String, PublishDiagnosticsParams>,
        projectRoot: File?,
        filter: ProblemSeverityFilter = ProblemSeverityFilter.ALL,
        query: String = ""
    ): ProblemsSummary {
        if (diagnosticsByKey.isEmpty()) return ProblemsSummary.Empty

        val canonicalRoot = projectRoot?.let { runCatching { it.canonicalFile }.getOrDefault(it) }
        val normalizedQuery = query.trim()

        var totalErrors = 0
        var totalWarnings = 0
        var totalInfo = 0
        val groups = ArrayList<FileProblemsGroup>()

        for (params in diagnosticsByKey.values) {
            val rawDiags = params.diagnostics.orEmpty()
            if (rawDiags.isEmpty()) continue

            val file = LspNavigationService.uriToFile(params.uri)
            val relPath = if (file != null && canonicalRoot != null) {
                val canonicalFile = runCatching { file.canonicalFile }.getOrDefault(file)
                canonicalFile.relativeToOrNull(canonicalRoot)?.path?.replace('\\', '/') ?: file.name
            } else {
                file?.name ?: params.uri.substringAfterLast('/')
            }

            // Skip diagnostics belonging to a different project root if projectRoot is specified
            if (file != null && canonicalRoot != null) {
                val canonicalFile = runCatching { file.canonicalFile }.getOrDefault(file)
                if (!canonicalFile.toPath().startsWith(canonicalRoot.toPath())) {
                    continue
                }
            }

            var fileErrors = 0
            var fileWarnings = 0
            val entries = ArrayList<ProblemEntry>()

            for (diag in rawDiags) {
                val sev = mapSeverity(diag.severity)
                when (sev) {
                    ProblemSeverity.ERROR -> {
                        totalErrors++
                        fileErrors++
                    }
                    ProblemSeverity.WARNING -> {
                        totalWarnings++
                        fileWarnings++
                    }
                    ProblemSeverity.INFO, ProblemSeverity.HINT -> {
                        totalInfo++
                    }
                }

                if (!matchesFilter(sev, filter)) continue
                val msg = extractMessage(diag)
                if (normalizedQuery.isNotEmpty() &&
                    !msg.contains(normalizedQuery, ignoreCase = true) &&
                    !relPath.contains(normalizedQuery, ignoreCase = true) &&
                    !(diag.source?.contains(normalizedQuery, ignoreCase = true) == true)
                ) {
                    continue
                }

                val range = diag.range
                val codeStr = diag.code?.let { if (it.isLeft) it.left else it.right?.toString() }
                entries.add(
                    ProblemEntry(
                        file = file,
                        uri = params.uri,
                        relativePath = relPath,
                        line = range?.start?.line ?: 0,
                        column = range?.start?.character ?: 0,
                        endLine = range?.end?.line ?: (range?.start?.line ?: 0),
                        endColumn = range?.end?.character ?: (range?.start?.character ?: 0),
                        severity = sev,
                        message = msg,
                        source = diag.source,
                        code = codeStr
                    )
                )
            }

            if (entries.isNotEmpty()) {
                entries.sortWith(compareBy<ProblemEntry> { it.severity.ordinal }.thenBy { it.line }.thenBy { it.column })
                groups.add(
                    FileProblemsGroup(
                        file = file,
                        uri = params.uri,
                        fileName = file?.name ?: params.uri.substringAfterLast('/'),
                        relativePath = relPath,
                        entries = entries,
                        errorCount = fileErrors,
                        warningCount = fileWarnings
                    )
                )
            }
        }

        groups.sortWith(compareByDescending<FileProblemsGroup> { it.errorCount }.thenByDescending { it.warningCount }.thenBy { it.relativePath })

        return ProblemsSummary(
            groups = groups,
            errorCount = totalErrors,
            warningCount = totalWarnings,
            infoCount = totalInfo
        )
    }

    private fun mapSeverity(severity: DiagnosticSeverity?): ProblemSeverity = when (severity) {
        DiagnosticSeverity.Error -> ProblemSeverity.ERROR
        DiagnosticSeverity.Warning -> ProblemSeverity.WARNING
        DiagnosticSeverity.Information -> ProblemSeverity.INFO
        DiagnosticSeverity.Hint -> ProblemSeverity.HINT
        null -> ProblemSeverity.ERROR
    }

    private fun matchesFilter(severity: ProblemSeverity, filter: ProblemSeverityFilter): Boolean = when (filter) {
        ProblemSeverityFilter.ALL -> true
        ProblemSeverityFilter.ERRORS -> severity == ProblemSeverity.ERROR
        ProblemSeverityFilter.WARNINGS -> severity == ProblemSeverity.WARNING
        ProblemSeverityFilter.INFO -> severity == ProblemSeverity.INFO || severity == ProblemSeverity.HINT
    }

    private fun extractMessage(diag: Diagnostic): String {
        val m: Any? = diag.message
        return when (m) {
            is String -> m
            is org.eclipse.lsp4j.jsonrpc.messages.Either<*, *> -> (m.left ?: m.right)?.toString().orEmpty()
            else -> m?.toString().orEmpty()
        }
    }
}
