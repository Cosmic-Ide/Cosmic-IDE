package org.cosmicide.core.editor.gutter

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Represents an item displayed in the editor's line gutter.
 *
 * Supports breakpoint dots, bookmarks, git diff strips, warnings,
 * or custom interactive indicators.
 */
data class GutterItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val line: Int,
    val icon: ImageVector? = null,
    val iconColor: Color = Color.Unspecified,
    val backgroundColor: Color = Color.Transparent,
    val badgeText: String? = null,
    val tooltip: String? = null,
    val onClick: (() -> Unit)? = null,
    val customDraw: (DrawScope.(bounds: Rect) -> Unit)? = null
)
