/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import android.graphics.Typeface
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.BottomSheetDefaults.DragHandle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.cosmicide.R
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectCommand
import org.cosmicide.ui.compile.CommandTerminal
import org.cosmicide.ui.compile.TerminalSessionHandle
import org.cosmicide.ui.terminal.LocalTerminalFocusObserver
import org.cosmicide.ui.theme.CodeTypography
import org.cosmicide.ui.theme.LocalCosmicSemanticColors
import org.cosmicide.ui.theme.LocalReducedMotion
import java.io.File

internal const val SyncToolWindowTabId = "sync"
internal const val ProblemsToolWindowTabId = "problems"
internal const val LspLogsToolWindowTabId = "lsp-logs"
internal const val CollapsedEditorToolWindowHeightDp = 64f
internal const val DefaultEditorToolWindowHeightDp = 280f

internal data class EditorBuildSession(
    val id: Int,
    val task: String,
    val command: String,
    val arguments: List<String>? = null,
    val workingDirectory: File? = null,
    val environment: Map<String, String> = emptyMap(),
    val runId: Int = 0,
    val status: String = "Running",
) {
    val tabId: String
        get() = "build:$id"
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun EditorToolWindowLayout(
    project: Project,
    projectSyncCommand: ProjectCommand?,
    state: EditorToolWindowSessionState,
    heightDp: Float,
    onStateChange: (EditorToolWindowSessionState) -> Unit,
    onHeightChange: (Float) -> Unit,
    activeFile: File? = null,
    pluginTabs: List<org.cosmicide.editor.EditorToolWindowProvider> = emptyList(),
    problemsContent: (@Composable () -> Unit)? = null,
    problemsBadgeCount: Int = 0,
    editorContent: @Composable (additionalBottomPadding: Float) -> Unit,
) {
    var isTerminalFocused by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    val reducedMotion = LocalReducedMotion.current

    CompositionLocalProvider(LocalTerminalFocusObserver provides { isTerminalFocused = it }) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isTerminalFocused) Modifier.imePadding() else Modifier),
        ) {
            val density = LocalDensity.current
            val maxToolWindowHeight =
                maxHeight.value.coerceAtLeast(CollapsedEditorToolWindowHeightDp)
            val targetHeightDp = heightDp.coerceIn(
                CollapsedEditorToolWindowHeightDp,
                maxToolWindowHeight,
            )
            val animatedHeight by animateDpAsState(
                targetValue = targetHeightDp.dp,
                animationSpec = if (isDragging || reducedMotion) {
                    snap()
                } else {
                    MaterialTheme.motionScheme.defaultSpatialSpec()
                },
                label = "toolWindowHeight",
            )
            val imeBottom = WindowInsets.ime.getBottom(density)
            val imeBottomDp = with(density) { imeBottom.toDp().value }
            val additionalEditorPadding = if (!isTerminalFocused && imeBottomDp > animatedHeight.value) {
                imeBottomDp - animatedHeight.value
            } else {
                0f
            }

            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = animatedHeight),
                ) {
                    editorContent(additionalEditorPadding)
                }

                EditorToolWindow(
                    project = project,
                    projectSyncCommand = projectSyncCommand,
                    state = state,
                    heightDp = animatedHeight.value,
                    activeFile = activeFile,
                    pluginTabs = pluginTabs,
                    problemsContent = problemsContent,
                    problemsBadgeCount = problemsBadgeCount,
                    onStateChange = onStateChange,
                    onToggleExpand = {
                        if (targetHeightDp > CollapsedEditorToolWindowHeightDp + 1f) {
                            onHeightChange(CollapsedEditorToolWindowHeightDp)
                        } else {
                            onHeightChange(DefaultEditorToolWindowHeightDp.coerceAtMost(maxToolWindowHeight))
                        }
                    },
                    onSelectTab = { tabId ->
                        if (state.selectedTabId == tabId && targetHeightDp > CollapsedEditorToolWindowHeightDp + 1f) {
                            onHeightChange(CollapsedEditorToolWindowHeightDp)
                        } else {
                            onStateChange(state.selectTab(tabId))
                            if (targetHeightDp <= CollapsedEditorToolWindowHeightDp + 1f) {
                                onHeightChange(DefaultEditorToolWindowHeightDp.coerceAtMost(maxToolWindowHeight))
                            }
                        }
                    },
                    onResizeStarted = { isDragging = true },
                    onResize = { dragAmountPx ->
                        val dragAmountDp = with(density) { dragAmountPx.toDp().value }
                        onHeightChange(
                            (targetHeightDp - dragAmountDp).coerceIn(
                                CollapsedEditorToolWindowHeightDp,
                                maxToolWindowHeight,
                            ),
                        )
                    },
                    onResizeFinished = {
                        isDragging = false
                        if (targetHeightDp < CollapseSnapThresholdDp) {
                            onHeightChange(CollapsedEditorToolWindowHeightDp)
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(animatedHeight),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EditorToolWindow(
    project: Project,
    projectSyncCommand: ProjectCommand?,
    state: EditorToolWindowSessionState,
    heightDp: Float,
    activeFile: File?,
    pluginTabs: List<org.cosmicide.editor.EditorToolWindowProvider>,
    problemsContent: (@Composable () -> Unit)?,
    problemsBadgeCount: Int,
    onStateChange: (EditorToolWindowSessionState) -> Unit,
    onToggleExpand: () -> Unit,
    onSelectTab: (String) -> Unit,
    onResizeStarted: () -> Unit,
    onResize: (Float) -> Unit,
    onResizeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedTabId = state.selectedTabId
    val buildSessions = state.buildSessions
    val orderedPluginTabs = remember(pluginTabs) { pluginTabs.sortedBy { it.order } }
    val hasProblemsTab = problemsContent != null
    val isExpanded = heightDp > CollapsedEditorToolWindowHeightDp + 1f

    val currentOnResizeStarted by rememberUpdatedState(onResizeStarted)
    val currentOnResize by rememberUpdatedState(onResize)
    val currentOnResizeFinished by rememberUpdatedState(onResizeFinished)

    val resizeGestureModifier = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragStart = { currentOnResizeStarted() },
            onDragEnd = { currentOnResizeFinished() },
            onDragCancel = { currentOnResizeFinished() },
            onVerticalDrag = { change, dragAmount ->
                change.consume()
                currentOnResize(dragAmount)
            },
        )
    }

    val tabOrder = remember(hasProblemsTab, buildSessions, orderedPluginTabs) {
        buildList {
            add(SyncToolWindowTabId)
            if (hasProblemsTab) add(ProblemsToolWindowTabId)
            buildSessions.forEach { add(it.tabId) }
            orderedPluginTabs.forEach { add(it.tabId) }
            add(LspLogsToolWindowTabId)
        }
    }
    val selectedTabIndex = tabOrder.indexOf(selectedTabId).coerceIn(0, (tabOrder.size - 1).coerceAtLeast(0))

    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 4.dp,
        shadowElevation = if (isExpanded) 8.dp else 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ResizeHandleHeightDp.dp)
                    .then(resizeGestureModifier)
                    .clickable(onClick = onToggleExpand)
                    .padding(vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                DragHandle(
                    modifier = Modifier
                        .widthIn(min = 48.dp, max = 72.dp)
                        .height(3.dp)
                        .background(
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                            MaterialTheme.shapes.extraSmall,
                        )
                        .padding(vertical = 2.dp),
                )
            }

            PrimaryScrollableTabRow(
                selectedTabIndex = selectedTabIndex,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(TabsHeightDp.dp)
                    .then(resizeGestureModifier),
                edgePadding = 0.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                divider = {},
            ) {
                Tab(
                    selected = selectedTabId == SyncToolWindowTabId,
                    onClick = { onSelectTab(SyncToolWindowTabId) },
                    text = { Text("Sync") },
                )

                if (hasProblemsTab) {
                    Tab(
                        selected = selectedTabId == ProblemsToolWindowTabId,
                        onClick = { onSelectTab(ProblemsToolWindowTabId) },
                        text = {
                            Text(
                                text = if (problemsBadgeCount > 0) "Problems ($problemsBadgeCount)" else "Problems",
                                maxLines = 1,
                            )
                        },
                    )
                }

                buildSessions.forEach { session ->
                    Tab(
                        selected = selectedTabId == session.tabId,
                        onClick = { onSelectTab(session.tabId) },
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = session.task,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 140.dp),
                                )
                                IconButton(
                                    onClick = { onStateChange(state.closeBuild(session.id)) },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Close ${session.task}",
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                        },
                    )
                }

                orderedPluginTabs.forEach { pluginTab ->
                    val badgeCount by remember(pluginTab, project.root.absolutePath) {
                        runCatching { pluginTab.observeBadgeCount(project) }
                            .getOrElse { kotlinx.coroutines.flow.flowOf(0) }
                    }.collectAsStateWithLifecycle(initialValue = 0)

                    Tab(
                        selected = selectedTabId == pluginTab.tabId,
                        onClick = { onSelectTab(pluginTab.tabId) },
                        text = {
                            Text(
                                text = if (badgeCount > 0) "${pluginTab.title} ($badgeCount)" else pluginTab.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }

                Tab(
                    selected = selectedTabId == LspLogsToolWindowTabId,
                    onClick = { onSelectTab(LspLogsToolWindowTabId) },
                    text = { Text("LSP Logs") },
                )
            }

            if (isExpanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
            ) {
                if (projectSyncCommand != null) {
                    ProjectSyncTab(
                        project = project,
                        command = projectSyncCommand,
                        runId = state.projectSyncRunId,
                        status = state.projectSyncStatus,
                        onRerun = { onStateChange(state.rerunProjectSync()) },
                        onStop = { onStateChange(state.stopProjectSync()) },
                        onStatusChange = { status ->
                            onStateChange(state.updateProjectSyncStatus(status))
                        },
                        modifier = Modifier.visibleToolWindowTab(selectedTabId == SyncToolWindowTabId),
                    )
                } else if (selectedTabId == SyncToolWindowTabId) {
                    SyncTab(
                        output = "No project sync command is configured.",
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                if (hasProblemsTab && selectedTabId == ProblemsToolWindowTabId) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        problemsContent.invoke()
                    }
                }

                buildSessions.forEach { session ->
                    key(session.id) {
                        BuildTab(
                            project = project,
                            session = session,
                            onRerun = { onStateChange(state.rerunBuild(session.id)) },
                            onStop = { onStateChange(state.stopBuild(session.id)) },
                            onStatusChange = { status ->
                                onStateChange(state.updateBuildStatus(session.id, status))
                            },
                            modifier = Modifier.visibleToolWindowTab(selectedTabId == session.tabId),
                        )
                    }
                }

                orderedPluginTabs.forEach { pluginTab ->
                    if (selectedTabId == pluginTab.tabId) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            pluginTab.Content(project = project, activeFile = activeFile)
                        }
                    }
                }

                if (selectedTabId == LspLogsToolWindowTabId) {
                    LspLogsTab(modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun ToolWindowTabLabel(
    title: String,
    icon: ImageVector?,
    badgeCount: Int = 0,
    badgeIsError: Boolean = false,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (badgeCount > 0) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = if (badgeIsError) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                contentColor = if (badgeIsError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
            ) {
                Text(
                    text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                    style = CodeTypography.tabularLabelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
    }
}

private fun resolveToolWindowIcon(iconName: String?): ImageVector = when (iconName?.trim()?.lowercase()) {
    "bug", "debug", "debugger" -> Icons.Rounded.BugReport
    "terminal", "console", "shell" -> Icons.Rounded.Terminal
    "git", "vcs", "branch" -> Icons.Rounded.Hub
    "build", "gradle", "task" -> Icons.Rounded.Build
    "search", "find" -> Icons.Rounded.Search
    "code", "lsp" -> Icons.Rounded.Code
    "problems", "warning", "error", "diagnostics" -> Icons.Rounded.WarningAmber
    else -> Icons.Rounded.Extension
}

private fun Modifier.visibleToolWindowTab(selected: Boolean): Modifier {
    return fillMaxSize()
        .requiredHeightIn(min = 160.dp)
        .alpha(if (selected) 1f else 0f)
        .zIndex(if (selected) 1f else 0f)
}

@Composable
private fun SyncTab(
    output: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(12.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        SelectionContainer {
            Text(
                text = output,
                style = CodeTypography.codeMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LspLogsTab(
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val rawLogs by org.cosmicide.editor.lsp.LspLogStore.entries.collectAsStateWithLifecycle()
    val output = remember(rawLogs) {
        rawLogs.joinToString("\n") { it.displayText() }
    }

    LaunchedEffect(output, scrollState.maxValue) {
        scrollState.scrollTo(scrollState.maxValue)
    }

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .verticalScroll(scrollState)
            .padding(12.dp),
    ) {
        SelectionContainer {
            Text(
                text = output.ifEmpty { "No LSP logs yet." },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = CodeTypography.codeSmall,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProjectSyncTab(
    project: Project,
    command: ProjectCommand,
    runId: Int,
    status: String,
    onRerun: () -> Unit,
    onStop: () -> Unit,
    onStatusChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sessionHandle = remember(runId) { TerminalSessionHandle() }

    Column(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = command.label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "  ·  $status",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.weight(1f))
            SyncActionButton(
                isRunning = status == "Running",
                isStopping = status == "Stopping",
                label = command.label,
                onRerun = onRerun,
                onStop = {
                    onStop()
                    sessionHandle.terminate()
                },
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        key(runId) {
            EmbeddedCommand(
                project = project,
                command = "bash",
                arguments = projectCommandShellArguments(command.command),
                onExit = { exitCode ->
                    onStatusChange(if (exitCode == 0) "Finished" else "Exited ($exitCode)")
                },
                onError = onStatusChange,
                sessionHandle = sessionHandle,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SyncActionButton(
    isRunning: Boolean,
    isStopping: Boolean,
    label: String,
    onRerun: () -> Unit,
    onStop: () -> Unit,
) {
    val showStop = isRunning || isStopping
    IconButton(
        onClick = if (showStop) onStop else onRerun,
        enabled = !isStopping,
        shapes = IconButtonDefaults.shapes(),
    ) {
        if (showStop) {
            Icon(
                imageVector = Icons.Default.Stop,
                contentDescription = "Stop $label",
                tint = if (isStopping) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        } else {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Rerun $label",
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BuildTab(
    project: Project,
    session: EditorBuildSession,
    onRerun: () -> Unit,
    onStop: () -> Unit,
    onStatusChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sessionHandle = remember(session.runId) { TerminalSessionHandle() }
    val isRunning = session.status == "Running"

    Column(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = session.task,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "  ·  ${session.status}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.weight(1f))
            IconButton(
                onClick = {
                    onStop()
                    sessionHandle.terminate()
                },
                enabled = isRunning,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.Default.Stop,
                    contentDescription = "Stop ${session.task}",
                    tint = if (isRunning) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    },
                )
            }
            IconButton(
                onClick = onRerun,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Rerun ${session.task}",
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        key(session.runId) {
            EmbeddedCommand(
                project = project,
                command = session.command,
                arguments = session.arguments,
                workingDirectory = session.workingDirectory ?: project.root,
                environmentOverrides = session.environment,
                onExit = { exitCode ->
                    onStatusChange(if (exitCode == 0) "Finished" else "Exited ($exitCode)")
                },
                onError = onStatusChange,
                sessionHandle = sessionHandle,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
            )
        }
    }
}

@Composable
private fun ProcessStatusPill(status: String) {
    val semanticColors = LocalCosmicSemanticColors.current
    val (container, content) = when {
        status == "Finished" -> semanticColors.successContainer to semanticColors.onSuccessContainer
        status == "Running" -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        status.startsWith("Exited") || status.contains("fail", ignoreCase = true) -> {
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        }
        else -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = container,
        contentColor = content,
    ) {
        Text(
            text = status,
            style = CodeTypography.tabularLabelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun EmbeddedCommand(
    project: Project,
    command: String,
    arguments: List<String>?,
    onExit: (Int) -> Unit,
    onError: (String) -> Unit,
    sessionHandle: TerminalSessionHandle,
    modifier: Modifier = Modifier,
    workingDirectory: File = project.root,
    environmentOverrides: Map<String, String> = emptyMap(),
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val typeface = remember(context) {
        ResourcesCompat.getFont(context, R.font.firacode_medium) ?: Typeface.MONOSPACE
    }
    var textSizeDp by rememberSaveable { mutableIntStateOf(12) }

    CommandTerminal(
        modifier = modifier,
        context = context,
        workingDirectory = workingDirectory,
        commandLine = command,
        commandArguments = arguments,
        colorScheme = colorScheme,
        currentTextSizeDp = textSizeDp,
        terminalTypeface = typeface,
        onTextSizeChange = { textSizeDp = it },
        onProcessExit = onExit,
        onFailure = onError,
        environmentOverrides = environmentOverrides,
        sessionHandle = sessionHandle,
    )
}

private const val ResizeHandleHeightDp = 16f
private const val TabsHeightDp = 48f
private const val CollapseSnapThresholdDp = 124f
