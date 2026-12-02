/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.home

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.saket.cascade.CascadeDropdownMenu
import org.cosmicide.R
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectAction
import org.cosmicide.project.ProjectActionProvider
import org.cosmicide.ui.components.AppDialog
import org.cosmicide.ui.components.EmptyStateView
import java.io.File
import java.util.Date

internal data class ProjectActionContribution(
    val provider: ProjectActionProvider,
    val action: ProjectAction,
    val project: Project,
)

internal fun formatRelativeTime(timestamp: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - timestamp
    if (diff < 0) return "Just now"
    val seconds = diff / 1000
    val minutes = seconds / 60
    val hours = minutes / 60
    val days = hours / 24
    val weeks = days / 7
    val months = days / 30

    return when {
        seconds < 60 -> "Just now"
        minutes < 60 -> "${minutes}m ago"
        hours < 24 -> "${hours}h ago"
        days == 1L -> "Yesterday"
        days < 7 -> "${days}d ago"
        weeks < 4 -> "${weeks}w ago"
        months < 12 -> "${months}mo ago"
        else -> {
            val date = Date(timestamp)
            java.text.SimpleDateFormat.getDateInstance(java.text.SimpleDateFormat.SHORT)
                .format(date)
        }
    }
}

private data class ProjectIconState(
    val bitmap: ImageBitmap? = null,
    val hasCustomIcon: Boolean = false,
)

@Composable
internal fun ProjectBadge(
    project: Project,
    customBitmap: ImageBitmap?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
) {
    val initialLetter = remember(project.name) {
        project.name.trimStart('.', '_').firstOrNull()?.uppercaseChar()?.toString() ?: "P"
    }

    val shape = MaterialTheme.shapes.large

    Surface(
        modifier = modifier
            .size(size)
            .clip(shape),
        shape = shape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            if (customBitmap != null) {
                Image(
                    bitmap = customBitmap,
                    contentDescription = "${project.name} icon",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Text(
                    text = initialLetter,
                    style = if (size > 48.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ProjectCard(
    project: Project,
    index: Int,
    totalCount: Int,
    pluginActions: List<ProjectActionContribution> = emptyList(),
    onPluginAction: (ProjectActionContribution) -> Unit = {},
    onChangeIcon: () -> Unit = {},
    onResetIcon: () -> Unit = {},
    iconUpdateTrigger: Int = 0,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }

    val relativeTime by produceState(initialValue = "", key1 = project.root.absolutePath) {
        value = withContext(Dispatchers.IO) {
            formatRelativeTime(project.root.lastModified())
        }
    }

    val iconState by produceState(
        initialValue = ProjectIconState(),
        key1 = project.root.absolutePath,
        key2 = iconUpdateTrigger,
    ) {
        value = withContext(Dispatchers.IO) {
            val iconFile = File(project.root, ".cosmic/icon.png")
            if (iconFile.exists() && iconFile.length() > 0) {
                val decoded = runCatching {
                    BitmapFactory.decodeFile(iconFile.absolutePath)?.asImageBitmap()
                }.getOrNull()
                ProjectIconState(bitmap = decoded, hasCustomIcon = true)
            } else {
                ProjectIconState()
            }
        }
    }

    SegmentedListItem(
        onClick = onClick,
        onLongClick = { showMenu = true },
        modifier = Modifier.fillMaxWidth(),
        shapes = ListItemDefaults.segmentedShapes(index, totalCount),
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        leadingContent = {
            ProjectBadge(
                project = project,
                customBitmap = iconState.bitmap,
                size = 48.dp,
            )
        },
        supportingContent = {
            if (relativeTime.isNotEmpty()) {
                Text(
                    text = relativeTime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        trailingContent = {
            Box {
                IconButton(
                    onClick = { showMenu = true },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "More options for ${project.name}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                CascadeDropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                ) {
                    pluginActions.forEach { contribution ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    contribution.action.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            },
                            onClick = {
                                showMenu = false
                                onPluginAction(contribution)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Change icon", style = MaterialTheme.typography.bodyLarge) },
                        onClick = {
                            showMenu = false
                            onChangeIcon()
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Image,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        },
                    )
                    if (iconState.hasCustomIcon) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Reset icon",
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            },
                            onClick = {
                                showMenu = false
                                onResetIcon()
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.RestartAlt,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                "Delete",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            showMenu = false
                            onDelete()
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                    )
                }
            }
        },
    ) {
        Text(
            text = project.name,
            style = MaterialTheme.typography.titleLargeEmphasized,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun EmptyProjectsState(
    onCreateClick: () -> Unit,
) {
    EmptyStateView(
        icon = Icons.Default.Terminal,
        title = "Welcome to Cosmic IDE",
        message = "Build, run, and debug projects right on Android. Create a project from an installed template generator to begin.",
        actionLabel = "Create New Project",
        actionIcon = Icons.Default.Add,
        onAction = onCreateClick,
        usePrimaryButton = true,
    )
}

@Composable
internal fun AnalyticsDialog(
    onDismiss: () -> Unit,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    AppDialog(
        title = stringResource(R.string.analytics_permission_title),
        icon = Icons.Rounded.Analytics,
        onDismissRequest = onDismiss,
        confirmLabel = stringResource(R.string.accept),
        onConfirm = onAccept,
        dismissLabel = stringResource(R.string.decline),
        onDismissClick = onDecline,
    ) {
        Text(
            text = stringResource(R.string.analytics_permission_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun DeleteProjectDialog(
    project: Project,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AppDialog(
        title = "Delete Project",
        icon = Icons.Rounded.DeleteForever,
        onDismissRequest = onDismiss,
        confirmLabel = "Delete",
        onConfirm = onConfirm,
        destructive = true,
        dismissLabel = "Cancel",
        onDismissClick = onDismiss,
    ) {
        Text(
            text = "Are you sure you want to permanently delete \"${project.name}\"? This cannot be undone.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
