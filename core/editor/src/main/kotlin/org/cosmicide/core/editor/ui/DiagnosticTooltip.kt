package org.cosmicide.core.editor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.diagnostic.DiagnosticItem
import org.cosmicide.core.editor.diagnostic.DiagnosticSeverity
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme

/**
 * Native Compose diagnostic tooltip displaying the active diagnostic at the cursor,
 * styled as a Material 3 Expressive floating surface matching [CompletionPopup].
 */
@Composable
fun DiagnosticTooltip(
    state: EditorState,
    theme: EditorTheme,
    modifier: Modifier = Modifier
) {
    val activeDiagnostic = state.diagnosticManager.activeDiagnostic
    var dismissedItem by remember { mutableStateOf<DiagnosticItem?>(null) }
    var isExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(activeDiagnostic) {
        if (activeDiagnostic == null || activeDiagnostic != dismissedItem) {
            dismissedItem = null
        }
        isExpanded = false
    }

    val isVisible = activeDiagnostic != null &&
        activeDiagnostic != dismissedItem &&
        !state.completionManager.isVisible &&
        !state.hasSelection

    AnimatedVisibility(
        visible = isVisible,
        enter = slideInVertically { it / 2 } + fadeIn(),
        exit = slideOutVertically { it / 2 } + fadeOut(),
        modifier = modifier
    ) {
        if (activeDiagnostic != null) {
            val colorScheme = MaterialTheme.colorScheme
            val isDark = colorScheme.surface.luminance() < 0.5f
            val style = diagnosticBadgeStyle(activeDiagnostic.severity, colorScheme, isDark)
            val metadata = listOfNotNull(
                activeDiagnostic.source?.takeIf { it.isNotBlank() },
                activeDiagnostic.code?.takeIf { it.isNotBlank() }
            ).joinToString(" · ")

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colorScheme.surfaceContainerHigh,
                contentColor = colorScheme.onSurface,
                border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.55f)),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .padding(8.dp)
                    .widthIn(min = 220.dp, max = 360.dp)
            ) {
                Column(
                    modifier = Modifier
                        .clickable { isExpanded = !isExpanded }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = style.containerColor,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            ) {
                                when (activeDiagnostic.severity) {
                                    DiagnosticSeverity.Warning -> Icon(
                                        imageVector = Icons.Rounded.Warning,
                                        contentDescription = null,
                                        tint = style.contentColor,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    DiagnosticSeverity.Information -> Icon(
                                        imageVector = Icons.Rounded.Info,
                                        contentDescription = null,
                                        tint = style.contentColor,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    DiagnosticSeverity.Error -> Text(
                                        text = "!",
                                        color = style.contentColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    DiagnosticSeverity.Hint -> Text(
                                        text = "*",
                                        color = style.contentColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Text(
                                    text = style.label,
                                    color = style.contentColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        if (metadata.isNotEmpty()) {
                            Text(
                                text = metadata,
                                color = colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }

                        Surface(
                            color = colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
                            shape = CircleShape,
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .clickable { dismissedItem = activeDiagnostic }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss",
                                    tint = colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = activeDiagnostic.message,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        maxLines = if (isExpanded) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis,
                        color = colorScheme.onSurface
                    )

                    if (activeDiagnostic.actions.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            activeDiagnostic.actions.take(2).forEach { action ->
                                val bg = if (action.isPreferred) {
                                    colorScheme.primaryContainer
                                } else {
                                    colorScheme.secondaryContainer
                                }
                                val fg = if (action.isPreferred) {
                                    colorScheme.onPrimaryContainer
                                } else {
                                    colorScheme.onSecondaryContainer
                                }
                                Surface(
                                    color = bg,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { action.apply(state) }
                                ) {
                                    Text(
                                        text = action.title,
                                        color = fg,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class DiagnosticBadgeStyle(
    val label: String,
    val containerColor: Color,
    val contentColor: Color
)

private fun diagnosticBadgeStyle(
    severity: DiagnosticSeverity,
    colorScheme: ColorScheme,
    isDark: Boolean
): DiagnosticBadgeStyle {
    return when (severity) {
        DiagnosticSeverity.Error -> DiagnosticBadgeStyle(
            label = "Error",
            containerColor = colorScheme.errorContainer.copy(alpha = if (isDark) 0.7f else 0.9f),
            contentColor = colorScheme.onErrorContainer
        )
        DiagnosticSeverity.Warning -> {
            val accent = if (isDark) Color(0xFFFAB387) else Color(0xFFB45309)
            DiagnosticBadgeStyle(
                label = "Warning",
                containerColor = accent.copy(alpha = 0.16f),
                contentColor = accent
            )
        }
        DiagnosticSeverity.Information -> DiagnosticBadgeStyle(
            label = "Info",
            containerColor = colorScheme.primaryContainer.copy(alpha = if (isDark) 0.65f else 0.85f),
            contentColor = colorScheme.onPrimaryContainer
        )
        DiagnosticSeverity.Hint -> DiagnosticBadgeStyle(
            label = "Hint",
            containerColor = colorScheme.secondaryContainer.copy(alpha = if (isDark) 0.65f else 0.85f),
            contentColor = colorScheme.onSecondaryContainer
        )
    }
}
