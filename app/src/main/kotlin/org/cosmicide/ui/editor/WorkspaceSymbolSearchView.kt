/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.IntegrationInstructions
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.cosmicide.editor.lsp.LspNavTarget
import org.cosmicide.editor.lsp.LspNavigationService
import org.cosmicide.editor.lsp.LspSessionManager
import org.cosmicide.editor.lsp.LspWorkspaceSymbolItem
import org.cosmicide.project.Project
import org.cosmicide.ui.components.EmptyStateView
import org.cosmicide.ui.components.LoadingStateView
import org.cosmicide.ui.components.SearchInputBar
import org.cosmicide.ui.theme.CodeTypography
import org.eclipse.lsp4j.SymbolKind
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun WorkspaceSymbolSearchView(
    project: Project,
    activeFile: File?,
    onNavigate: (LspNavTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<LspWorkspaceSymbolItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }

    LaunchedEffect(query, activeFile, project.root.absolutePath) {
        val session = activeFile?.let { LspSessionManager.getSessionAsync(project, it) }
        if (session == null) {
            results = emptyList()
            isLoading = false
            return@LaunchedEffect
        }
        val trimmed = query.trim()
        delay(if (trimmed.isEmpty()) 100.milliseconds else 250.milliseconds)
        isLoading = true
        try {
            results = LspNavigationService.queryWorkspaceSymbols(session, trimmed)
        } catch (_: Throwable) {
            results = emptyList()
        } finally {
            isLoading = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
    ) {
        SearchInputBar(
            query = query,
            onQueryChange = { query = it },
            placeholder = "Search workspace symbols…",
            modifier = Modifier.padding(vertical = 8.dp),
        )

        when {
            isLoading -> {
                LoadingStateView(message = "Searching workspace symbols…")
            }

            results.isEmpty() -> {
                EmptyStateView(
                    icon = Icons.Rounded.Code,
                    title = if (query.trim().isEmpty()) "No workspace symbols" else "No matching symbols",
                    message = if (query.trim().isEmpty()) {
                        "Open a file with an active language server to browse workspace symbols."
                    } else {
                        "No symbols found matching \"$query\"."
                    },
                    actionLabel = if (query.isNotEmpty()) "Clear search" else null,
                    onAction = if (query.isNotEmpty()) {
                        { query = "" }
                    } else {
                        null
                    },
                )
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(
                        items = results,
                        key = { "${it.target.locationKey}#${it.name}" },
                        contentType = { it.kind.name },
                    ) { item ->
                        WorkspaceSymbolRow(
                            item = item,
                            onClick = { onNavigate(item.target) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun WorkspaceSymbolRow(
    item: LspWorkspaceSymbolItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
        color = Color.Transparent,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SymbolKindBadge(kind = item.kind)
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val locationDesc = remember(item.containerName, item.target.fileName, item.target.lineNumber) {
                    buildString {
                        if (!item.containerName.isNullOrBlank()) {
                            append(item.containerName)
                            append(" • ")
                        }
                        append(item.target.fileName)
                        append(":")
                        append(item.target.lineNumber)
                    }
                }
                Text(
                    text = locationDesc,
                    style = CodeTypography.tabularLabelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun symbolKindColor(kind: SymbolKind): Color {
    return when (kind) {
        SymbolKind.Class, SymbolKind.Struct, SymbolKind.Interface -> MaterialTheme.colorScheme.onPrimaryContainer
        SymbolKind.Function, SymbolKind.Method, SymbolKind.Constructor,
        SymbolKind.Enum, SymbolKind.EnumMember,
        -> MaterialTheme.colorScheme.onTertiaryContainer
        SymbolKind.Variable, SymbolKind.Field, SymbolKind.Property -> MaterialTheme.colorScheme.onSecondaryContainer
        SymbolKind.Constant -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

@Composable
fun SymbolKindIcon(
    kind: SymbolKind,
    modifier: Modifier = Modifier,
    tint: Color = symbolKindColor(kind),
) {
    val icon = when (kind) {
        SymbolKind.Function, SymbolKind.Method, SymbolKind.Constructor -> Icons.Rounded.Functions
        SymbolKind.Class, SymbolKind.Struct -> Icons.Rounded.Code
        SymbolKind.Interface -> Icons.Rounded.IntegrationInstructions
        SymbolKind.Variable, SymbolKind.Field, SymbolKind.Property -> Icons.Rounded.DataObject
        SymbolKind.Constant -> Icons.Rounded.Key
        SymbolKind.Enum, SymbolKind.EnumMember -> Icons.AutoMirrored.Rounded.FormatListBulleted
        SymbolKind.Package, SymbolKind.Namespace, SymbolKind.Module -> Icons.Default.Folder
        else -> Icons.Rounded.Category
    }
    Icon(
        imageVector = icon,
        contentDescription = kind.name,
        modifier = modifier,
        tint = tint,
    )
}

@Composable
fun SymbolKindBadge(
    kind: SymbolKind,
    modifier: Modifier = Modifier,
) {
    val containerColor = when (kind) {
        SymbolKind.Class, SymbolKind.Struct, SymbolKind.Interface -> MaterialTheme.colorScheme.primaryContainer
        SymbolKind.Function, SymbolKind.Method, SymbolKind.Constructor,
        SymbolKind.Enum, SymbolKind.EnumMember,
        -> MaterialTheme.colorScheme.tertiaryContainer
        SymbolKind.Variable, SymbolKind.Field, SymbolKind.Property -> MaterialTheme.colorScheme.secondaryContainer
        SymbolKind.Constant -> MaterialTheme.colorScheme.errorContainer
        SymbolKind.Package, SymbolKind.Namespace, SymbolKind.Module -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = symbolKindColor(kind)

    Surface(
        modifier = modifier.size(28.dp),
        shape = MaterialTheme.shapes.small,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Box(contentAlignment = Alignment.Center) {
            SymbolKindIcon(
                kind = kind,
                modifier = Modifier.size(16.dp),
                tint = contentColor,
            )
        }
    }
}
