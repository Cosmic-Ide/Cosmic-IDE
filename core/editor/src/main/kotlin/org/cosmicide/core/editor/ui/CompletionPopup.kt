/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.completion.CompletionItem
import org.cosmicide.core.editor.completion.CompletionItemKind
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme
import kotlin.math.roundToInt

/**
 * Mobile-optimized Compose completion suggestion popup anchored near the cursor in [CodeEditor],
 * displaying parameters, full signatures, deprecation badges, documentation, and touch stepping controls.
 */
@Composable
fun CompletionPopup(
    state: EditorState,
    theme: EditorTheme,
    gutterWidth: Float,
    modifier: Modifier = Modifier
) {
    val manager = state.completionManager
    if (!manager.isVisible || manager.filteredItems.isEmpty() || state.hasSelection) return

    val metrics = state.lineMetrics ?: return
    val density = LocalDensity.current

    val viewportWidthDp = with(density) { state.viewportWidth.toDp() }
    val popupWidthDp = if (viewportWidthDp > 420.dp) 380.dp else (viewportWidthDp - 20.dp).coerceAtLeast(240.dp)
    val popupMaxWPx = with(density) { popupWidthDp.toPx() }

    val textStartX = gutterWidth + with(density) { 8.dp.toPx() }
    val visualLine = state.foldingModel.physicalToVisual(state.cursorPosition.line)
    val cursorTopY = visualLine * metrics.lineHeight - state.scrollY
    val cursorBottomY = cursorTopY + metrics.lineHeight
    val cursorX = textStartX + (state.cursorPosition.column * metrics.charWidth) - state.scrollX

    // Mobile layout: clamp horizontally to avoid screen edges
    val clampedX = cursorX.coerceIn(10f, (state.viewportWidth - popupMaxWPx - 10f).coerceAtLeast(10f))

    val marginPx = with(density) { 8.dp.toPx() }
    val gapPx = with(density) { 4.dp.toPx() }
    val spaceBelow = (state.viewportHeight - cursorBottomY - marginPx - gapPx).coerceAtLeast(0f)
    val spaceAbove = (cursorTopY - marginPx - gapPx).coerceAtLeast(0f)
    val minComfortBelowPx = with(density) { 140.dp.toPx() }
    val placeBelow = spaceBelow >= minComfortBelowPx || spaceBelow >= spaceAbove

    val maxAllowedHeightPx = (if (placeBelow) spaceBelow else spaceAbove)
        .coerceAtMost(with(density) { 240.dp.toPx() })
        .coerceAtLeast(with(density) { 72.dp.toPx() })
    val maxAllowedHeightDp = with(density) { maxAllowedHeightPx.toDp() }

    var measuredHeightPx by remember { mutableIntStateOf(0) }
    val clampedY = if (placeBelow) {
        (cursorBottomY + gapPx).coerceAtLeast(marginPx)
    } else {
        val effectiveHeightPx = if (measuredHeightPx > 0) measuredHeightPx.toFloat() else maxAllowedHeightPx
        (cursorTopY - gapPx - effectiveHeightPx).coerceAtLeast(marginPx)
    }

    val listState = rememberLazyListState()
    LaunchedEffect(manager.selectedIndex) {
        if (manager.selectedIndex in manager.filteredItems.indices) {
            listState.animateScrollToItem(manager.selectedIndex)
        }
    }

    val selectedItem = manager.filteredItems.getOrNull(manager.selectedIndex)

    Box(
        modifier = modifier.offset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) }
    ) {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = theme.gutterBackground,
                contentColor = theme.text
            ),
            border = BorderStroke(1.dp, theme.gutterText.copy(alpha = 0.22f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
            modifier = Modifier
                .width(popupWidthDp)
                .heightIn(max = maxAllowedHeightDp)
                .onSizeChanged { measuredHeightPx = it.height }
        ) {
            Column {
                // Mobile-friendly header bar with touchscreen stepping controls
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                ) {
                    Text(
                        text = "Suggestions (${manager.selectedIndex + 1}/${manager.filteredItems.size})",
                        color = theme.gutterText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    // Previous item touch button (▲)
                    IconButton(
                        onClick = { manager.selectPrevious() },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = "Previous suggestion",
                            tint = theme.gutterText,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Next item touch button (▼)
                    IconButton(
                        onClick = { manager.selectNext() },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Next suggestion",
                            tint = theme.gutterText,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Dismiss popup (✕)
                    IconButton(
                        onClick = { manager.dismiss() },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss completions",
                            tint = theme.gutterText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                HorizontalDivider(
                    thickness = 0.8.dp,
                    color = theme.gutterText.copy(alpha = 0.15f)
                )

                // Scrollable completion suggestions
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                ) {
                    itemsIndexed(manager.filteredItems) { index, item ->
                        val isSelected = index == manager.selectedIndex
                        CompletionItemRow(
                            item = item,
                            prefix = manager.prefix,
                            isSelected = isSelected,
                            theme = theme,
                            onSelect = { manager.selectIndex(index) },
                            onApply = { manager.applyItem(item) }
                        )
                    }
                }

                // Selected item rich details footer (parameters, signature, origin, deprecation, docs)
                if (selectedItem != null) {
                    HorizontalDivider(
                        thickness = 0.8.dp,
                        color = theme.gutterText.copy(alpha = 0.15f)
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(theme.background.copy(alpha = 0.5f))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        if (selectedItem.isDeprecated) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(bottom = 2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Warning,
                                    contentDescription = null,
                                    tint = Color(0xFFF38BA8),
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Deprecated symbol",
                                    color = Color(0xFFF38BA8),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val fullSignature = buildString {
                                append(selectedItem.label)
                                if (!selectedItem.signature.isNullOrBlank()) {
                                    append(selectedItem.signature)
                                }
                                if (!selectedItem.returnType.isNullOrBlank()) {
                                    append(": ")
                                    append(selectedItem.returnType)
                                }
                            }

                            Text(
                                text = fullSignature,
                                color = theme.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )

                            // Direct Insert Button in the footer
                            Surface(
                                color = theme.gutterActiveText.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { manager.applyItem(selectedItem) }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardReturn,
                                        contentDescription = "Insert",
                                        tint = theme.gutterActiveText,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "Insert",
                                        color = theme.gutterActiveText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        val secondary = selectedItem.originModule ?: selectedItem.detail
                        if (!secondary.isNullOrBlank() && secondary != selectedItem.signature && secondary != selectedItem.returnType) {
                            Text(
                                text = secondary.trim(),
                                color = theme.gutterText.copy(alpha = 0.8f),
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }

                        if (!selectedItem.documentation.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(3.dp))
                            val scrollState = rememberScrollState()
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 70.dp)
                                    .verticalScroll(scrollState)
                            ) {
                                Text(
                                    text = selectedItem.documentation.trim(),
                                    color = theme.gutterText,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp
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
private fun CompletionItemRow(
    item: CompletionItem,
    prefix: String,
    isSelected: Boolean,
    theme: EditorTheme,
    onSelect: () -> Unit,
    onApply: () -> Unit
) {
    val (badgeText, badgeColor) = getKindBadge(item.kind)

    val labelText = buildAnnotatedString {
        val label = item.label
        if (prefix.isNotEmpty()) {
            val idx = label.indexOf(prefix, ignoreCase = true)
            if (idx >= 0) {
                append(label.substring(0, idx))
                withStyle(
                    SpanStyle(
                        fontWeight = FontWeight.Bold,
                        color = if (item.isDeprecated) theme.cursorColor.copy(alpha = 0.6f) else theme.cursorColor
                    )
                ) {
                    append(label.substring(idx, idx + prefix.length))
                }
                append(label.substring(idx + prefix.length))
            } else {
                append(label)
            }
        } else {
            append(label)
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 42.dp)
            .clickable {
                if (isSelected) {
                    onApply()
                } else {
                    onSelect()
                }
            }
            .background(if (isSelected) theme.selectionColor.copy(alpha = 0.45f) else Color.Transparent)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        // Selection indicator bar
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(24.dp)
                .clip(RoundedCornerShape(1.5.dp))
                .background(if (isSelected) badgeColor else Color.Transparent)
        )

        Spacer(modifier = Modifier.width(6.dp))

        // Kind badge pill
        Surface(
            color = badgeColor.copy(alpha = 0.18f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.size(width = 30.dp, height = 20.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = badgeText,
                    color = badgeColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Label name
        Text(
            text = labelText,
            color = if (item.isDeprecated) theme.text.copy(alpha = 0.55f) else theme.text,
            fontSize = 13.5.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            fontFamily = FontFamily.Monospace,
            textDecoration = if (item.isDeprecated) TextDecoration.LineThrough else TextDecoration.None,
            maxLines = 1
        )

        // Parameter signature inline
        if (!item.signature.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(2.dp))
            Text(
                text = item.signature,
                color = theme.gutterText,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
        } else {
            Spacer(modifier = Modifier.weight(1f, fill = false))
        }

        // Snippet indicator tag
        if (item.isSnippet) {
            Spacer(modifier = Modifier.width(4.dp))
            Surface(
                color = Color(0x22A6E3A1),
                shape = RoundedCornerShape(4.dp)
            ) {
                Text(
                    text = "~",
                    color = Color(0xFFA6E3A1),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
                )
            }
        }

        // Deprecated tag
        if (item.isDeprecated) {
            Spacer(modifier = Modifier.width(4.dp))
            Surface(
                color = Color(0x33F38BA8),
                shape = RoundedCornerShape(4.dp)
            ) {
                Text(
                    text = "dep",
                    color = Color(0xFFF38BA8),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
                )
            }
        }

        // Return type or origin module tag
        val rightInfo = item.returnType ?: item.originModule ?: item.detail
        if (!rightInfo.isNullOrBlank() && rightInfo != item.signature) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = rightInfo,
                color = theme.gutterText,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        // Direct 1-tap insert button for touch
        IconButton(
            onClick = onApply,
            modifier = Modifier.size(28.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardReturn,
                contentDescription = "Insert ${item.label}",
                tint = if (isSelected) theme.cursorColor else theme.gutterText.copy(alpha = 0.5f),
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

private fun getKindBadge(kind: CompletionItemKind): Pair<String, Color> {
    return when (kind) {
        CompletionItemKind.Method, CompletionItemKind.Function -> "fn" to Color(0xFF89B4FA)
        CompletionItemKind.Variable, CompletionItemKind.Field, CompletionItemKind.Property -> "var" to Color(0xFFCBA6F7)
        CompletionItemKind.Class, CompletionItemKind.Struct, CompletionItemKind.Interface -> "cls" to Color(0xFFF9E2AF)
        CompletionItemKind.Keyword -> "kw" to Color(0xFFF38BA8)
        CompletionItemKind.Snippet -> "snp" to Color(0xFFA6E3A1)
        CompletionItemKind.Constant, CompletionItemKind.EnumMember -> "cst" to Color(0xFFFAB387)
        CompletionItemKind.Module -> "mod" to Color(0xFF94E2D5)
        else -> "txt" to Color(0xFFBAC2DE)
    }
}
