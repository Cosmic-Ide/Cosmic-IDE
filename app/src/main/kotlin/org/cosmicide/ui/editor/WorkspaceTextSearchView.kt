/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.cosmicide.project.Project
import org.cosmicide.ui.components.AppDialog
import org.cosmicide.ui.components.EmptyStateView
import org.cosmicide.ui.components.AppLoadingIndicator
import org.cosmicide.ui.components.SearchInputBar
import org.cosmicide.ui.theme.CodeTypography
import org.cosmicide.ui.theme.LocalCosmicSemanticColors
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
    modifier: Modifier = Modifier,
    openBuffersProvider: () -> Map<File, String> = { emptyMap() },
    onReplaceOpenBuffer: ((File, String) -> Unit)? = null,
    onReplaceCompleted: ((ProjectReplaceSummary) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var showReplace by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var includeGlob by remember { mutableStateOf("") }
    var excludeGlob by remember { mutableStateOf("") }

    var caseSensitive by remember { mutableStateOf(false) }
    var wholeWord by remember { mutableStateOf(false) }
    var isRegex by remember { mutableStateOf(false) }

    var results by remember { mutableStateOf<List<FileSearchResult>>(emptyList()) }
    var totalMatchesCount by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var confirmReplaceAll by remember { mutableStateOf(false) }
    var searchTrigger by remember { mutableIntStateOf(0) }

    val collapsedFiles = remember { mutableStateMapOf<String, Boolean>() }

    val searchOptions = remember(caseSensitive, wholeWord, isRegex, includeGlob, excludeGlob) {
        ProjectSearchOptions(
            caseSensitive = caseSensitive,
            wholeWord = wholeWord,
            isRegex = isRegex,
            includeGlob = includeGlob,
            excludeGlob = excludeGlob
        )
    }

    LaunchedEffect(query, searchOptions, project.root.absolutePath, searchTrigger) {
        if (query.isEmpty()) {
            results = emptyList()
            totalMatchesCount = 0
            isLoading = false
            searchError = null
            return@LaunchedEffect
        }

        delay(250.milliseconds)
        isLoading = true
        searchError = null
        results = emptyList()
        totalMatchesCount = 0

        try {
            ProjectSearchEngine.searchStreaming(
                projectRoot = project.root,
                query = query,
                options = searchOptions,
                openBuffers = openBuffersProvider()
            ).collect { batch ->
                results = batch
                totalMatchesCount = batch.sumOf { it.matches.size }
            }
        } catch (e: Exception) {
            searchError = e.message ?: "Invalid search pattern"
        } finally {
            isLoading = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        SearchInputBar(
            query = query,
            onQueryChange = { query = it },
            placeholder = "Find in all files…",
            trailingContent = {
                IconButton(
                    onClick = { showReplace = !showReplace },
                    shapes = IconButtonDefaults.shapes()
                ) {
                    Icon(
                        imageVector = Icons.Default.FindReplace,
                        contentDescription = "Toggle Replace",
                        tint = if (showReplace) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { showFilters = !showFilters },
                    shapes = IconButtonDefaults.shapes()
                ) {
                    Icon(
                        imageVector = Icons.Default.FilterList,
                        contentDescription = "Toggle file filters",
                        tint = if (showFilters || includeGlob.isNotBlank() || excludeGlob.isNotBlank()) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        )

        AnimatedVisibility(visible = showReplace) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = replaceText,
                    onValueChange = { replaceText = it },
                    placeholder = { Text("Replace with…") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = { confirmReplaceAll = true },
                    enabled = results.isNotEmpty() && !isLoading && searchError == null,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Replace All")
                }
            }
        }

        AnimatedVisibility(visible = showFilters) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = includeGlob,
                    onValueChange = { includeGlob = it },
                    label = { Text("Include files (e.g. *.kt, src/**)") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = excludeGlob,
                    onValueChange = { excludeGlob = it },
                    label = { Text("Exclude files (e.g. *Test.kt)") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = caseSensitive,
                onClick = { caseSensitive = !caseSensitive },
                label = { Text("Aa") }
            )
            FilterChip(
                selected = wholeWord,
                onClick = { wholeWord = !wholeWord },
                label = { Text("Word") }
            )
            FilterChip(
                selected = isRegex,
                onClick = { isRegex = !isRegex },
                label = { Text("Regex") }
            )
        }

        if (isLoading) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AppLoadingIndicator(contained = false, size = 24.dp, contentDescription = "Searching files")
                Text(
                    text = "Searching project…",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (searchError != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Text(
                    text = "Invalid pattern: $searchError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        if (query.isNotEmpty() && searchError == null && !isLoading) {
            Text(
                text = if (totalMatchesCount > 0) {
                    "$totalMatchesCount match${if (totalMatchesCount == 1) "" else "es"} in ${results.size} file${if (results.size == 1) "" else "s"}"
                } else {
                    "No matches found"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
        }

        if (query.isEmpty()) {
            EmptyStateView(
                icon = Icons.Default.Search,
                title = "Find in files",
                message = "Search across project files with literal, whole-word, regex, and glob filters.",
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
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
                        itemsIndexed(
                            items = fileResult.matches,
                            key = { idx, m -> "match:${fileResult.file.absolutePath}:$idx:${m.line}:${m.column}" }
                        ) { _, match ->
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

    if (confirmReplaceAll) {
        AppDialog(
            title = "Replace across project?",
            onDismissRequest = { confirmReplaceAll = false },
            confirmLabel = "Replace All",
            destructive = true,
            onConfirm = {
                confirmReplaceAll = false
                val files = results.map { it.file }
                scope.launch {
                    val summary = ProjectSearchEngine.replaceInFiles(
                        targetFiles = files,
                        query = query,
                        replacement = replaceText,
                        options = searchOptions,
                        openBuffers = openBuffersProvider(),
                        onReplaceOpenBuffer = onReplaceOpenBuffer
                    )
                    onReplaceCompleted?.invoke(summary)
                    searchTrigger++
                }
            }
        ) {
            Text(
                text = "Replace $totalMatchesCount match(es) across ${results.size} file(s) with \"$replaceText\"?",
                style = MaterialTheme.typography.bodyMedium
            )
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
            .clickable(onClick = onToggleCollapse),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = fileResult.file.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = fileResult.relativePath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.padding(horizontal = 6.dp)
            ) {
                Text(
                    text = "${fileResult.matches.size}",
                    style = CodeTypography.tabularLabelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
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
    val semanticColors = LocalCosmicSemanticColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.small,
        color = Color.Transparent
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraSmall,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Text(
                    text = "${match.line + 1}",
                    style = CodeTypography.tabularLabelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            val annotatedLine = remember(match.snippetText, match.snippetMatchCol, match.matchLength, semanticColors) {
                buildAnnotatedString {
                    val text = match.snippetText
                    val matchStart = match.snippetMatchCol.coerceIn(0, text.length)
                    val matchEnd = (matchStart + match.matchLength).coerceIn(matchStart, text.length)
                    if (matchStart > 0) append(text.substring(0, matchStart))
                    withStyle(
                        SpanStyle(
                            color = semanticColors.onSearchMatchContainer,
                            background = semanticColors.searchMatchContainer,
                            fontWeight = FontWeight.Bold
                        )
                    ) {
                        append(text.substring(matchStart, matchEnd))
                    }
                    if (matchEnd < text.length) append(text.substring(matchEnd))
                }
            }
            Text(
                text = annotatedLine,
                style = CodeTypography.codeSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
