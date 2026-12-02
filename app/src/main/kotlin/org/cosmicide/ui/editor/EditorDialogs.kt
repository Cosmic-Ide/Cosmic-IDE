/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowRight
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectTask
import org.cosmicide.project.ProjectTaskProvider
import org.cosmicide.ui.components.AppDialog
import org.cosmicide.ui.components.AppLoadingIndicator
import org.cosmicide.ui.theme.CodeTypography

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TasksDialog(
    tasks: List<String>,
    isLoading: Boolean,
    loadError: String?,
    onDismiss: () -> Unit,
    onTaskSelected: (String) -> Unit,
) {
    AppDialog(
        title = "Gradle Tasks",
        icon = Icons.Rounded.Build,
        onDismissRequest = onDismiss,
        dismissLabel = "Close",
        onDismissClick = onDismiss,
    ) {
        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AppLoadingIndicator(
                        contained = true,
                        size = 48.dp,
                        contentDescription = "Loading Gradle tasks",
                    )
                }
            }

            loadError != null -> {
                Text(
                    text = "Failed to fetch tasks: $loadError",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            tasks.isEmpty() -> {
                Text(
                    text = "No Gradle tasks found.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    itemsIndexed(tasks, key = { _, task -> task }) { index, task ->
                        SegmentedListItem(
                            onClick = {
                                onTaskSelected(task)
                                onDismiss()
                            },
                            shapes = ListItemDefaults.segmentedShapes(index, tasks.size),
                            colors = ListItemDefaults.segmentedColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                        ) {
                            Text(task, style = CodeTypography.codeMedium)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ProjectTasksDialog(
    provider: ProjectTaskProvider,
    project: Project,
    onDismiss: () -> Unit,
    onTaskSelected: (ProjectTask) -> Unit,
) {
    var tasks by remember(provider.id, project.root.absolutePath) {
        mutableStateOf(emptyList<ProjectTask>())
    }
    var isLoading by remember(provider.id, project.root.absolutePath) {
        mutableStateOf(true)
    }
    var loadError by remember(provider.id, project.root.absolutePath) {
        mutableStateOf<String?>(null)
    }
    var query by remember(provider.id, project.root.absolutePath) {
        mutableStateOf("")
    }
    var refreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(provider.id, project.root.absolutePath, refreshKey) {
        isLoading = true
        loadError = null
        runCatching {
            withContext(Dispatchers.IO) { provider.tasks(project) }
        }.onSuccess {
            tasks = it.distinctBy(ProjectTask::id)
        }.onFailure {
            tasks = emptyList()
            loadError = it.message ?: "Unknown task discovery error"
        }
        isLoading = false
    }

    val filteredTasks = remember(tasks, query) {
        tasks.filter { task ->
            query.isBlank() ||
                task.label.contains(query, ignoreCase = true) ||
                task.description.contains(query, ignoreCase = true) ||
                task.group.contains(query, ignoreCase = true) ||
                task.command.contains(query, ignoreCase = true)
        }
    }
    val groupedTasks = remember(filteredTasks) {
        filteredTasks.groupBy { it.group.ifBlank { "Other" } }
    }

    AppDialog(
        title = provider.displayName,
        icon = Icons.Rounded.Build,
        onDismissRequest = onDismiss,
        confirmLabel = "Refresh",
        confirmEnabled = !isLoading,
        onConfirm = { refreshKey += 1 },
        dismissLabel = "Close",
        onDismissClick = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (provider.description.isNotBlank()) {
                Text(
                    text = provider.description,
                    modifier = Modifier.padding(bottom = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                label = { Text("Filter tasks") },
                shape = MaterialTheme.shapes.medium,
                singleLine = true,
            )
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        AppLoadingIndicator(
                            contained = true,
                            size = 48.dp,
                            contentDescription = "Loading project tasks",
                        )
                    }
                }

                loadError != null -> {
                    Text(
                        text = "Failed to load tasks: $loadError",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                filteredTasks.isEmpty() -> {
                    Text(
                        text = if (query.isBlank()) "No tasks found." else "No matching tasks.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        groupedTasks.forEach { (group, groupTasks) ->
                            item(key = "group:$group", contentType = "header") {
                                Text(
                                    text = group,
                                    modifier = Modifier.padding(
                                        horizontal = 8.dp,
                                        vertical = 8.dp,
                                    ),
                                    style = MaterialTheme.typography.labelLargeEmphasized,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            itemsIndexed(
                                items = groupTasks,
                                key = { _, task -> task.id },
                                contentType = { _, _ -> "task" },
                            ) { index, task ->
                                SegmentedListItem(
                                    onClick = {
                                        onTaskSelected(task)
                                        onDismiss()
                                    },
                                    shapes = ListItemDefaults.segmentedShapes(index, groupTasks.size),
                                    colors = ListItemDefaults.segmentedColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    ),
                                    supportingContent = if (task.description.isNotBlank()) {
                                        {
                                            Text(
                                                text = task.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                ) {
                                    Text(task.label, style = MaterialTheme.typography.titleSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal data class ParsedLineColumn(
    val line: Int,
    val column: Int,
)

internal fun parseGoToLineInput(input: String, maxLine: Int): Result<ParsedLineColumn> {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) {
        return Result.failure(IllegalArgumentException("Enter a line number (1–$maxLine)"))
    }
    val parts = trimmed.split(':')
    if (parts.size > 2) {
        return Result.failure(IllegalArgumentException("Use format line or line:column"))
    }
    val line = parts[0].trim().toIntOrNull()
        ?: return Result.failure(IllegalArgumentException("Line must be a number"))
    val safeMax = maxLine.coerceAtLeast(1)
    if (line !in 1..safeMax) {
        return Result.failure(IllegalArgumentException("Line must be between 1 and $safeMax"))
    }
    val col = if (parts.size == 2 && parts[1].isNotBlank()) {
        parts[1].trim().toIntOrNull()?.takeIf { it >= 1 }
            ?: return Result.failure(IllegalArgumentException("Column must be 1 or greater"))
    } else {
        1
    }
    return Result.success(ParsedLineColumn(line = line, column = col))
}

@Composable
internal fun GoToLineDialog(
    lineCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
    onConfirmPosition: ((line: Int, column: Int) -> Unit)? = null,
) {
    var text by remember { mutableStateOf("") }
    val parsed = remember(text, lineCount) {
        if (text.isBlank()) null else parseGoToLineInput(text, lineCount)
    }
    val validationError = parsed?.exceptionOrNull()?.message
    val validTarget = parsed?.getOrNull()

    fun submit() {
        val target = validTarget ?: return
        if (onConfirmPosition != null) {
            onConfirmPosition(target.line, target.column)
        } else {
            onConfirm(target.line)
        }
    }

    AppDialog(
        title = "Go to Line",
        icon = Icons.Rounded.KeyboardDoubleArrowRight,
        onDismissRequest = onDismiss,
        confirmLabel = "Jump",
        confirmEnabled = validTarget != null,
        onConfirm = ::submit,
        dismissLabel = "Cancel",
        onDismissClick = onDismiss,
    ) {
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = text,
            onValueChange = { input ->
                text = input.filter { it.isDigit() || it == ':' }
            },
            label = { Text("Line or line:column (1–${lineCount.coerceAtLeast(1)})") },
            placeholder = { Text("e.g. 42 or 42:12") },
            isError = validationError != null,
            supportingText = {
                Text(validationError ?: "Jump to a line, or include :column")
            },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            textStyle = CodeTypography.codeMedium,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { submit() }),
        )
    }
}
