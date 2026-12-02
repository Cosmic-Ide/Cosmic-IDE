/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.cosmicide.ui.components.EmptyStateView
import org.cosmicide.ui.theme.CodeTypography
import org.cosmicide.ui.theme.LocalCosmicSemanticColors

/**
 * Dedicated Problems / Diagnostics tool-window tab showing project-wide LSP diagnostics
 * grouped by file with severity filter chips and tap-to-navigate.
 */
@Composable
internal fun ProblemsToolWindowTab(
    summary: ProblemsSummary,
    selectedFilter: ProblemSeverityFilter,
    onFilterChange: (ProblemSeverityFilter) -> Unit,
    onNavigateToProblem: (ProblemEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val semanticColors = LocalCosmicSemanticColors.current
    val collapsedFiles = remember { mutableStateMapOf<String, Boolean>() }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = selectedFilter == ProblemSeverityFilter.ALL,
                onClick = { onFilterChange(ProblemSeverityFilter.ALL) },
                label = { Text("All (${summary.totalCount})") }
            )
            FilterChip(
                selected = selectedFilter == ProblemSeverityFilter.ERRORS,
                onClick = { onFilterChange(ProblemSeverityFilter.ERRORS) },
                label = { Text("Errors (${summary.errorCount})") }
            )
            FilterChip(
                selected = selectedFilter == ProblemSeverityFilter.WARNINGS,
                onClick = { onFilterChange(ProblemSeverityFilter.WARNINGS) },
                label = { Text("Warnings (${summary.warningCount})") }
            )
            if (summary.infoCount > 0 || selectedFilter == ProblemSeverityFilter.INFO) {
                FilterChip(
                    selected = selectedFilter == ProblemSeverityFilter.INFO,
                    onClick = { onFilterChange(ProblemSeverityFilter.INFO) },
                    label = { Text("Info (${summary.infoCount})") }
                )
            }
        }

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )

        if (summary.groups.isEmpty()) {
            EmptyStateView(
                icon = Icons.Rounded.CheckCircle,
                title = "No problems detected",
                message = if (selectedFilter == ProblemSeverityFilter.ALL) {
                    "Diagnostics reported by active language servers will appear here."
                } else {
                    "No ${selectedFilter.label.lowercase()} in the current workspace."
                },
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                summary.groups.forEach { group ->
                    val isCollapsed = collapsedFiles[group.uri] == true
                    item(key = "hdr:${group.uri}") {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { collapsedFiles[group.uri] = !isCollapsed }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Description,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = group.fileName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (group.relativePath != group.fileName) {
                                        Text(
                                            text = group.relativePath,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = if (group.errorCount > 0) {
                                        MaterialTheme.colorScheme.errorContainer
                                    } else {
                                        semanticColors.warningContainer
                                    }
                                ) {
                                    Text(
                                        text = group.entries.size.toString(),
                                        style = CodeTypography.tabularLabelSmall,
                                        color = if (group.errorCount > 0) {
                                            MaterialTheme.colorScheme.onErrorContainer
                                        } else {
                                            semanticColors.onWarningContainer
                                        },
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = if (isCollapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                                    contentDescription = if (isCollapsed) "Expand" else "Collapse",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    if (!isCollapsed) {
                        itemsIndexed(
                            items = group.entries,
                            key = { idx, item -> "p:${group.uri}:$idx:${item.line}:${item.column}" }
                        ) { _, entry ->
                            ProblemItemRow(
                                entry = entry,
                                onClick = { onNavigateToProblem(entry) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProblemItemRow(
    entry: ProblemEntry,
    onClick: () -> Unit,
) {
    val semanticColors = LocalCosmicSemanticColors.current
    val (icon, tint) = when (entry.severity) {
        ProblemSeverity.ERROR -> Icons.Rounded.Error to MaterialTheme.colorScheme.error
        ProblemSeverity.WARNING -> Icons.Rounded.Warning to semanticColors.warning
        ProblemSeverity.INFO, ProblemSeverity.HINT -> Icons.Rounded.Info to MaterialTheme.colorScheme.primary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = entry.severity.name,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val meta = buildString {
                if (!entry.source.isNullOrBlank()) append(entry.source)
                if (!entry.code.isNullOrBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(entry.code)
                }
            }
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "${entry.line + 1}:${entry.column + 1}",
            style = CodeTypography.tabularLabelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )
}
