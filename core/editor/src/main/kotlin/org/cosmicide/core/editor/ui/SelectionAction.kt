package org.cosmicide.core.editor.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme
import kotlin.math.roundToInt

/**
 * An item in the contextual selection action bar.
 */
@Immutable
data class SelectionAction(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    val isEnabled: (EditorState) -> Boolean = { true },
    val onClick: (EditorState) -> Unit
) {
    companion object {
        fun defaultActions(
            clipboardManager: ClipboardManager?
        ): List<SelectionAction> {
            return listOf(
                SelectionAction(
                    id = "cut",
                    label = "Cut",
                    icon = Icons.Rounded.ContentCut,
                    isEnabled = { it.hasSelection && !it.isReadOnly },
                    onClick = { state ->
                        if (state.hasSelection) {
                            val text = state.selectedText
                            clipboardManager?.setPrimaryClip(ClipData.newPlainText("Cosmic IDE", text))
                            state.deleteSelection()
                        }
                    }
                ),
                SelectionAction(
                    id = "copy",
                    label = "Copy",
                    icon = Icons.Rounded.ContentCopy,
                    isEnabled = { it.hasSelection },
                    onClick = { state ->
                        if (state.hasSelection) {
                            val text = state.selectedText
                            clipboardManager?.setPrimaryClip(ClipData.newPlainText("Cosmic IDE", text))
                        }
                    }
                ),
                SelectionAction(
                    id = "paste",
                    label = "Paste",
                    icon = Icons.Rounded.ContentPaste,
                    isEnabled = { !it.isReadOnly && (clipboardManager?.hasPrimaryClip() == true) },
                    onClick = { state ->
                        val clip = clipboardManager?.primaryClip?.getItemAt(0)?.text?.toString()
                        if (!clip.isNullOrEmpty()) {
                            state.insertText(clip)
                        }
                    }
                ),
                SelectionAction(
                    id = "select_all",
                    label = "Select All",
                    icon = Icons.Rounded.SelectAll,
                    onClick = { state ->
                        state.selectAll()
                    }
                ),
                SelectionAction(
                    id = "expand",
                    label = "Expand",
                    onClick = { state ->
                        state.expandSelection()
                    }
                ),
                SelectionAction(
                    id = "shrink",
                    label = "Shrink",
                    onClick = { state ->
                        state.shrinkSelection()
                    }
                )
            )
        }
    }
}

/**
 * Floating contextual toolbar that appears above or below active selection.
 */
@Composable
fun SelectionActionBar(
    actions: List<SelectionAction>,
    state: EditorState,
    theme: EditorTheme,
    anchorX: Float,
    anchorY: Float,
    lineHeight: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val menuWidthPx = (actions.size * with(density) { 72.dp.toPx() })
        .coerceAtMost((viewportWidth - with(density) { 24.dp.toPx() }).coerceAtLeast(0f))
    val barHeightPx = with(density) { 40.dp.toPx() }
    val gapPx = with(density) { 8.dp.toPx() }

    // Position menu cleanly above anchor if space permits, else below the line
    val targetY = if (anchorY - barHeightPx - gapPx > 0f) {
        anchorY - barHeightPx - gapPx
    } else {
        (anchorY + lineHeight + gapPx).coerceAtMost((viewportHeight - barHeightPx - gapPx).coerceAtLeast(0f))
    }

    val minMarginPx = with(density) { 8.dp.toPx() }
    val targetX = (anchorX - (menuWidthPx / 4f))
        .coerceIn(minMarginPx, maxOf(minMarginPx, viewportWidth - menuWidthPx - minMarginPx))

    AnimatedVisibility(
        visible = state.hasSelection,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut()
    ) {
        Surface(
            modifier = modifier
                .offset { IntOffset(targetX.roundToInt(), targetY.roundToInt()) }
                .wrapContentSize(),
            shape = RoundedCornerShape(12.dp),
            color = theme.gutterBackground,
            border = BorderStroke(1.dp, theme.text.copy(alpha = 0.2f)),
            shadowElevation = 6.dp,
            tonalElevation = 4.dp
        ) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .height(34.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                actions.forEach { action ->
                    val enabled = action.isEnabled(state)
                    TextButton(
                        onClick = { action.onClick(state) },
                        enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp)
                    ) {
                        if (action.icon != null) {
                            Icon(
                                imageVector = action.icon,
                                contentDescription = action.label,
                                tint = if (enabled) theme.text else theme.gutterText,
                                modifier = Modifier
                                    .size(13.dp)
                                    .padding(end = 3.dp)
                            )
                        }
                        Text(
                            text = action.label,
                            fontSize = 11.sp,
                            color = if (enabled) theme.text else theme.gutterText
                        )
                    }
                }
            }
        }
    }
}
