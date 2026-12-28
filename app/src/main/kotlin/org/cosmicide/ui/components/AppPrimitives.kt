/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.delay
import org.cosmicide.ui.theme.CodeTypography
import org.cosmicide.ui.theme.LocalReducedMotion
import kotlin.time.Duration.Companion.milliseconds

/**
 * Expressive Material 3 loading indicator that honors [LocalReducedMotion]
 * and exposes proper progress-bar accessibility semantics.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppLoadingIndicator(
    modifier: Modifier = Modifier,
    contained: Boolean = true,
    size: Dp = 48.dp,
    contentDescription: String = "Loading",
) {
    val reducedMotion = LocalReducedMotion.current
    val semanticsModifier = modifier.semantics {
        this.contentDescription = contentDescription
        this.progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
    }

    if (reducedMotion) {
        if (contained) {
            Surface(
                modifier = semanticsModifier.size(size),
                shape = MaterialTheme.shapes.extraExtraLarge,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { 0.72f },
                        modifier = Modifier.size(size * 0.56f),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        strokeWidth = 3.dp,
                    )
                }
            }
        } else {
            CircularProgressIndicator(
                progress = { 0.72f },
                modifier = semanticsModifier.size(size),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
            )
        }
    } else if (contained) {
        ContainedLoadingIndicator(
            modifier = semanticsModifier.size(size),
        )
    } else {
        LoadingIndicator(
            modifier = semanticsModifier.size(size),
        )
    }
}

/**
 * Centered full-pane expressive loading state with a concise label.
 */
@Composable
fun LoadingStateView(
    message: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AppLoadingIndicator(
                contained = true,
                size = 56.dp,
                contentDescription = message,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Material 3 Expressive wavy linear progress bar with reduced-motion fallback.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WavyProgressBar(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
) {
    val reducedMotion = LocalReducedMotion.current
    if (reducedMotion) {
        if (progress != null) {
            LinearProgressIndicator(progress = progress, modifier = modifier)
        } else {
            LinearProgressIndicator(modifier = modifier)
        }
    } else {
        if (progress != null) {
            LinearWavyProgressIndicator(progress = progress, modifier = modifier)
        } else {
            LinearWavyProgressIndicator(modifier = modifier)
        }
    }
}

/**
 * Standardized Material 3 dialog using natural [AlertDialogDefaults] corner rounding and surface
 * colors, clean action buttons, and destructive CTA styling.
 */
@Composable
fun AppDialog(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    confirmLabel: String? = null,
    onConfirm: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    dismissLabel: String? = "Cancel",
    onDismissClick: (() -> Unit)? = onDismissRequest,
    dismissible: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val hasActions = (confirmLabel != null && onConfirm != null) ||
        (dismissLabel != null && onDismissClick != null)
    val dialogModifier = if (hasActions) {
        Modifier.fillMaxWidth(0.8f).then(modifier)
    } else {
        modifier
    }
    AlertDialog(
        onDismissRequest = {
            if (dismissible) onDismissRequest()
        },
        modifier = dialogModifier,
        properties = if (hasActions) {
            DialogProperties(usePlatformDefaultWidth = false)
        } else {
            DialogProperties()
        },
        icon = icon?.let { vector ->
            {
                Icon(
                    imageVector = vector,
                    contentDescription = null,
                    tint = if (destructive) MaterialTheme.colorScheme.error else iconTint,
                    modifier = Modifier.size(24.dp),
                )
            }
        },
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                content = content,
            )
        },
        confirmButton = {
            if (confirmLabel != null && onConfirm != null) {
                if (destructive) {
                    Button(
                        onClick = onConfirm,
                        enabled = confirmEnabled,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Text(confirmLabel)
                    }
                } else {
                    Button(
                        onClick = onConfirm,
                        enabled = confirmEnabled,
                    ) {
                        Text(confirmLabel)
                    }
                }
            }
        },
        dismissButton = {
            if (dismissLabel != null && onDismissClick != null) {
                TextButton(onClick = onDismissClick) {
                    Text(dismissLabel)
                }
            }
        },
    )
}

/**
 * Reusable Material 3 Expressive empty-state layout with a single hero icon badge
 * and at most one primary CTA.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun EmptyStateView(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    actionIcon: ImageVector? = null,
    onAction: (() -> Unit)? = null,
    usePrimaryButton: Boolean = false,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(4.dp))
                if (usePrimaryButton) {
                    Button(
                        onClick = onAction,
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        if (actionIcon != null) {
                            Icon(
                                imageVector = actionIcon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(actionLabel)
                    }
                } else {
                    FilledTonalButton(
                        onClick = onAction,
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        if (actionIcon != null) {
                            Icon(
                                imageVector = actionIcon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(actionLabel)
                    }
                }
            }
        }
    }
}

/**
 * Reusable Material 3 Expressive error-state layout with `errorContainer` hero badge and retry CTA.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ErrorStateView(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Rounded.ErrorOutline,
    retryLabel: String? = "Try Again",
    onRetry: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 400.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.size(64.dp),
                shape = MaterialTheme.shapes.largeIncreased,
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLargeEmphasized,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (retryLabel != null && onRetry != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = onRetry,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(retryLabel)
                }
            }
        }
    }
}

/**
 * Reusable Material 3 Expressive pill search bar with 48dp minimum touch targets.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchInputBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    imeAction: ImeAction = ImeAction.Search,
    onSearch: (() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = imeAction),
                    keyboardActions = KeyboardActions(
                        onSearch = { onSearch?.invoke() },
                        onGo = { onSearch?.invoke() },
                        onDone = { onSearch?.invoke() },
                    ),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (trailingContent != null) {
                trailingContent()
            }
        }
    }
}

@Immutable
data class ToggleOption<T>(
    val value: T,
    val label: String,
    val icon: ImageVector? = null,
    val contentDescription: String = label,
)

/**
 * Connected Material 3 Expressive toggle button group replacing deprecated segmented buttons
 * and custom hand-rolled toggle boxes. Uses shape morphing on press/selection and 2dp spacing.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> ConnectedToggleGroup(
    options: List<ToggleOption<T>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    expandToFillWidth: Boolean = false,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            val checked = option.value == selectedValue
            val shapes = when {
                options.size == 1 -> ToggleButtonShapes(
                    shape = ToggleButtonDefaults.shape,
                    pressedShape = ToggleButtonDefaults.pressedShape,
                    checkedShape = ToggleButtonDefaults.checkedShape,
                )
                index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                index == options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            FilledTonalToggleButton(
                checked = checked,
                onCheckedChange = { isChecked ->
                    if (isChecked || option.value != selectedValue) {
                        onSelect(option.value)
                    }
                },
                shapes = shapes,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .then(if (expandToFillWidth) Modifier.weight(1f) else Modifier),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                if (option.icon != null) {
                    Icon(
                        imageVector = option.icon,
                        contentDescription = if (option.label.isBlank()) option.contentDescription else null,
                        modifier = Modifier.size(18.dp),
                    )
                    if (option.label.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                }
                if (option.label.isNotBlank()) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Adaptive two-pane container using Jetpack `currentWindowAdaptiveInfo()` breakpoints.
 * Shows [listPane] alongside [detailPane] on Medium/Expanded screens (>= 600dp width),
 * and collapses to a single-pane flow on Compact screens.
 */
@Composable
fun AdaptiveTwoPaneLayout(
    showDetailInCompact: Boolean,
    listPane: @Composable () -> Unit,
    detailPane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    listWeight: Float = 0.38f,
    minWidthBreakpointDp: Int = WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND,
) {
    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val isTwoPane = windowSizeClass.isWidthAtLeastBreakpoint(minWidthBreakpointDp)

    if (isTwoPane) {
        Row(modifier = modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(listWeight)
                    .fillMaxHeight(),
            ) {
                listPane()
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(
                modifier = Modifier
                    .weight(1f - listWeight)
                    .fillMaxHeight(),
            ) {
                detailPane()
            }
        }
    } else {
        Box(modifier = modifier.fillMaxSize()) {
            if (showDetailInCompact) {
                detailPane()
            } else {
                listPane()
            }
        }
    }
}

/**
 * Item model for [CommandModalDialog], shared across Command Palette, Quick Open,
 * and Document Outline flows.
 */
@Immutable
data class CommandModalItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val category: String? = null,
    val shortcutBadge: String? = null,
    val icon: ImageVector? = null,
    val trailingText: String? = null,
    val indentLevel: Int = 0,
    val enabled: Boolean = true,
)

/**
 * Reusable Material 3 Expressive search-and-pick modal shell for Command Palette,
 * Quick Open file switcher, and Document Outline.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CommandModalDialog(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    items: List<CommandModalItem>,
    onSelect: (CommandModalItem) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    emptyTitle: String = "No matching items",
    emptyMessage: String = "Try a different search query.",
    isLoading: Boolean = false,
    filterBar: (@Composable RowScope.() -> Unit)? = null,
    leadingBadge: (@Composable (CommandModalItem) -> Unit)? = null,
) {
    val focusRequester = remember { FocusRequester() }
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(text = query, selection = TextRange(query.length)))
    }
    if (textFieldValue.text != query) {
        textFieldValue = TextFieldValue(text = query, selection = TextRange(query.length))
    }

    LaunchedEffect(Unit) {
        delay(80.milliseconds)
        runCatching { focusRequester.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = modifier
                .fillMaxWidth(0.9f)
                .widthIn(max = 520.dp)
                .heightIn(min = 180.dp, max = 420.dp)
                .imePadding(),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
            shadowElevation = 6.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (query.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = textFieldValue,
                            onValueChange = { updated ->
                                textFieldValue = updated
                                if (updated.text != query) {
                                    onQueryChange(updated.text)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = { items.firstOrNull { it.enabled }?.let(onSelect) },
                                onSearch = { items.firstOrNull { it.enabled }?.let(onSelect) },
                            ),
                        )
                    }
                    IconButton(
                        onClick = onDismissRequest,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (filterBar != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = filterBar,
                    )
                }

                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                )

                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            AppLoadingIndicator(
                                contained = false,
                                size = 36.dp,
                                contentDescription = "Loading results",
                            )
                        }
                    }

                    items.isEmpty() -> {
                        EmptyStateView(
                            icon = Icons.Rounded.Search,
                            title = emptyTitle,
                            message = emptyMessage,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            items(
                                items = items,
                                key = { it.id },
                            ) { item ->
                                CommandModalRow(
                                    item = item,
                                    query = query,
                                    leadingBadge = leadingBadge,
                                    onClick = {
                                        if (item.enabled) onSelect(item)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommandModalRow(
    item: CommandModalItem,
    query: String,
    leadingBadge: (@Composable (CommandModalItem) -> Unit)?,
    onClick: () -> Unit,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val highlightedTitle = remember(item.title, query, primaryColor) {
        val trimmed = query.trim()
        val matchIndex = if (trimmed.isEmpty()) -1 else item.title.indexOf(trimmed, ignoreCase = true)
        if (matchIndex < 0) {
            buildAnnotatedString { append(item.title) }
        } else {
            buildAnnotatedString {
                if (matchIndex > 0) append(item.title.substring(0, matchIndex))
                withStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Bold)) {
                    append(item.title.substring(matchIndex, matchIndex + trimmed.length))
                }
                if (matchIndex + trimmed.length < item.title.length) {
                    append(item.title.substring(matchIndex + trimmed.length))
                }
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = item.enabled, onClick = onClick)
            .padding(
                start = (10 + item.indentLevel * 12).dp,
                end = 10.dp,
                top = 7.dp,
                bottom = 7.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (leadingBadge != null) {
            leadingBadge(item)
        } else if (item.icon != null) {
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (item.enabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                },
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = highlightedTitle,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (item.enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val secondary = listOfNotNull(item.category, item.subtitle)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            if (secondary.isNotEmpty()) {
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        item.shortcutBadge?.takeIf { it.isNotBlank() }?.let { badge ->
            Text(
                text = badge,
                style = CodeTypography.tabularLabelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item.trailingText?.takeIf { it.isNotBlank() }?.let { trailing ->
            Text(
                text = trailing,
                style = CodeTypography.tabularLabelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
