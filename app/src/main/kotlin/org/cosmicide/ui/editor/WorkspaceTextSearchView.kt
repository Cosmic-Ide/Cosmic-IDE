package org.cosmicide.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.cosmicide.project.Project
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

@Immutable
data class TextSearchMatch(
    val line: Int,              // 0-indexed line number in source file
    val column: Int,            // 0-indexed column in source file (for editor navigation)
    val snippetText: String,    // Max ~100 characters snippet for fast UI layout
    val snippetMatchCol: Int,   // Match start index within snippetText
    val matchLength: Int
)

@Immutable
data class FileSearchResult(
    val file: File,
    val relativePath: String,
    val matches: List<TextSearchMatch>
)

@Composable
fun WorkspaceTextSearchView(
    project: Project,
    onNavigate: (file: File, line: Int, column: Int, length: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var caseSensitive by remember { mutableStateOf(false) }
    var wholeWord by remember { mutableStateOf(false) }
    var isRegex by remember { mutableStateOf(false) }

    var results by remember { mutableStateOf<List<FileSearchResult>>(emptyList()) }
    var totalMatchesCount by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }

    // Map of file path to collapsed state
    val collapsedFiles = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(query, caseSensitive, wholeWord, isRegex, project.root.absolutePath) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            results = emptyList()
            totalMatchesCount = 0
            isLoading = false
            searchError = null
            return@LaunchedEffect
        }

        // Debounce input to prevent churning file IO and recompositions on every keystroke
        delay(300.milliseconds)
        isLoading = true
        searchError = null
        results = emptyList()
        totalMatchesCount = 0

        try {
            searchProjectStreaming(
                projectRoot = project.root,
                query = query,
                caseSensitive = caseSensitive,
                wholeWord = wholeWord,
                isRegex = isRegex
            ).collect { batch ->
                results = batch
                totalMatchesCount = batch.sumOf { it.matches.size }
            }
        } catch (e: Exception) {
            searchError = e.message
        } finally {
            isLoading = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
    ) {
        TextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            placeholder = {
                Text(
                    text = "Find in all files...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "Search",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = "Clear",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            },
            singleLine = true,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = MaterialTheme.colorScheme.primary
            ),
            shape = RoundedCornerShape(16.dp)
        )

        // Filter chips row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = caseSensitive,
                onClick = { caseSensitive = !caseSensitive },
                label = { Text("Aa", fontWeight = FontWeight.Bold, fontSize = 11.sp) },
                shape = RoundedCornerShape(8.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                modifier = Modifier.height(28.dp)
            )
            FilterChip(
                selected = wholeWord,
                onClick = { wholeWord = !wholeWord },
                label = { Text("Word", fontWeight = FontWeight.SemiBold, fontSize = 11.sp) },
                shape = RoundedCornerShape(8.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                modifier = Modifier.height(28.dp)
            )
            FilterChip(
                selected = isRegex,
                onClick = { isRegex = !isRegex },
                label = { Text("Regex", fontWeight = FontWeight.SemiBold, fontSize = 11.sp) },
                shape = RoundedCornerShape(8.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                modifier = Modifier.height(28.dp)
            )
        }

        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            Spacer(modifier = Modifier.height(4.dp))
        }

        if (searchError != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Text(
                    text = "Invalid regex: $searchError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(8.dp)
                )
            }
        }

        if (query.isNotEmpty() && searchError == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (totalMatchesCount > 0) {
                        "$totalMatchesCount match${if (totalMatchesCount == 1) "" else "es"} in ${results.size} file${if (results.size == 1) "" else "s"}"
                    } else if (isLoading) {
                        "Searching..."
                    } else {
                        "No matches found"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (query.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Search across project files",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
            }
        } else {
            // Flattened list so Compose virtualizes both file headers and line match items
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                results.forEach { fileResult ->
                    val isCollapsed = collapsedFiles[fileResult.file.absolutePath] == true
                    item(key = "file:${fileResult.file.absolutePath}") {
                        FileResultHeader(
                            fileResult = fileResult,
                            isCollapsed = isCollapsed,
                            onToggleCollapse = {
                                collapsedFiles[fileResult.file.absolutePath] = !isCollapsed
                            }
                        )
                    }

                    if (!isCollapsed) {
                        items(
                            items = fileResult.matches,
                            key = { "match:${fileResult.file.absolutePath}:${it.line}:${it.column}" }
                        ) { match ->
                            LineMatchItem(
                                match = match,
                                onClick = {
                                    onNavigate(fileResult.file, match.line, match.column, match.matchLength)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileResultHeader(
    fileResult: FileSearchResult,
    isCollapsed: Boolean,
    onToggleCollapse: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clickable { onToggleCollapse() },
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = fileResult.file.name,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = fileResult.relativePath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                Text(
                    text = "${fileResult.matches.size}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
            Icon(
                imageVector = if (isCollapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                contentDescription = if (isCollapsed) "Expand" else "Collapse",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun LineMatchItem(
    match: TextSearchMatch,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(6.dp),
        color = Color.Transparent
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            ) {
                Text(
                    text = "${match.line + 1}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            val annotatedLine = remember(match.snippetText, match.snippetMatchCol, match.matchLength) {
                buildAnnotatedString {
                    val text = match.snippetText
                    val matchStart = match.snippetMatchCol.coerceIn(0, text.length)
                    val matchEnd = (matchStart + match.matchLength).coerceIn(matchStart, text.length)

                    if (matchStart > 0) {
                        append(text.substring(0, matchStart))
                    }
                    withStyle(
                        SpanStyle(
                            color = Color.Unspecified,
                            background = Color(0x66FFC107),
                            fontWeight = FontWeight.Bold
                        )
                    ) {
                        append(text.substring(matchStart, matchEnd))
                    }
                    if (matchEnd < text.length) {
                        append(text.substring(matchEnd))
                    }
                }
            }
            Text(
                text = annotatedLine,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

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

private const val MAX_MATCHES_TOTAL = 400
private const val MAX_MATCHES_PER_FILE = 40
private const val MAX_FILE_SIZE_BYTES = 2 * 1024 * 1024L // 2MB
private const val SNIPPET_MAX_CHARS = 100
private const val SNIPPET_PREFIX_CHARS = 25

/**
 * Extracts a compact ~100 characters preview snippet centered around the match position.
 * Returns Pair(snippetText, displayMatchColumn).
 */
private fun extractSnippet(rawLine: String, matchIdx: Int): Pair<String, Int> {
    if (rawLine.length <= SNIPPET_MAX_CHARS) {
        val trimmed = rawLine.trimStart()
        val leadingSpaces = rawLine.length - trimmed.length
        val newCol = (matchIdx - leadingSpaces).coerceAtLeast(0)
        return Pair(trimmed, newCol)
    }

    val start = (matchIdx - SNIPPET_PREFIX_CHARS).coerceAtLeast(0)
    val end = (start + SNIPPET_MAX_CHARS).coerceAtMost(rawLine.length)
    val adjustedStart = (end - SNIPPET_MAX_CHARS).coerceAtLeast(0)

    val prefix = if (adjustedStart > 0) "…" else ""
    val suffix = if (end < rawLine.length) "…" else ""
    val snippetText = prefix + rawLine.substring(adjustedStart, end).trim() + suffix
    val displayColumn = prefix.length + (matchIdx - adjustedStart)

    return Pair(snippetText, displayColumn)
}

private fun searchProjectStreaming(
    projectRoot: File,
    query: String,
    caseSensitive: Boolean,
    wholeWord: Boolean,
    isRegex: Boolean
): Flow<List<FileSearchResult>> = flow {
    val results = mutableListOf<FileSearchResult>()
    var totalMatches = 0
    var lastEmitTime = System.currentTimeMillis()

    // Pre-build matcher for fast execution
    val compiledRegex: Regex? = try {
        when {
            isRegex -> {
                val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                Regex(query, options)
            }
            wholeWord -> {
                val pattern = "\\b${Regex.escape(query)}\\b"
                val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                Regex(pattern, options)
            }
            else -> null
        }
    } catch (e: Exception) {
        throw IllegalArgumentException(e.message ?: "Invalid regex")
    }

    suspend fun scanDirectory(dir: File) {
        currentCoroutineContext().ensureActive()
        if (totalMatches >= MAX_MATCHES_TOTAL) return

        val children = dir.listFiles() ?: return

        for (child in children) {
            currentCoroutineContext().ensureActive()
            if (totalMatches >= MAX_MATCHES_TOTAL) break

            val name = child.name
            if (name.startsWith(".")) continue

            if (child.isDirectory) {
                if (name !in IGNORED_DIRECTORY_NAMES) {
                    scanDirectory(child)
                }
            } else if (child.isFile) {
                val ext = child.extension.lowercase()
                if (ext in BINARY_EXTENSIONS || child.length() > MAX_FILE_SIZE_BYTES) {
                    continue
                }

                val matchesInFile = mutableListOf<TextSearchMatch>()
                try {
                    child.useLines { lines ->
                        var lineIndex = 0
                        for (rawLine in lines) {
                            if (matchesInFile.size >= MAX_MATCHES_PER_FILE || (totalMatches + matchesInFile.size) >= MAX_MATCHES_TOTAL) {
                                break
                            }

                            // High-speed literal check: if line doesn't contain query, skip immediately without allocation
                            if (!rawLine.contains(query, ignoreCase = !caseSensitive)) {
                                lineIndex++
                                continue
                            }

                            if (compiledRegex == null) {
                                // Fast literal indexOf matching
                                var startIdx = 0
                                while (startIdx < rawLine.length) {
                                    val matchIdx = rawLine.indexOf(query, startIdx, ignoreCase = !caseSensitive)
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
                                    if (matchesInFile.size >= MAX_MATCHES_PER_FILE) break
                                }
                            } else {
                                // Whole word or regex matching
                                val matches = compiledRegex.findAll(rawLine)
                                for (m in matches) {
                                    val matchIdx = m.range.first
                                    val (snippetText, snippetCol) = extractSnippet(rawLine, matchIdx)
                                    matchesInFile.add(
                                        TextSearchMatch(
                                            line = lineIndex,
                                            column = matchIdx,
                                            snippetText = snippetText,
                                            snippetMatchCol = snippetCol,
                                            matchLength = m.range.last - m.range.first + 1
                                        )
                                    )
                                    if (matchesInFile.size >= MAX_MATCHES_PER_FILE) break
                                }
                            }
                            lineIndex++
                        }
                    }
                } catch (_: Exception) {
                    // Skip unreadable files
                }

                if (matchesInFile.isNotEmpty()) {
                    val relPath = child.relativeToOrNull(projectRoot)?.path ?: child.name
                    results.add(FileSearchResult(file = child, relativePath = relPath, matches = matchesInFile))
                    totalMatches += matchesInFile.size

                    // Throttle streaming emissions to reduce recomposition lag
                    val now = System.currentTimeMillis()
                    if (results.size <= 2 || now - lastEmitTime >= 300) {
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
