/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.completion.CompletionItem
import org.cosmicide.core.editor.completion.CompletionItemKind
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme
import kotlin.math.roundToInt

/**
 * Finds character indices in [label] that match [prefix].
 * Prefers a contiguous case-insensitive substring match; falls back to an ordered
 * case-insensitive subsequence match (for camelCase/acronym filtering).
 */
internal fun findMatchIndices(label: String, prefix: String): Set<Int> {
    if (prefix.isEmpty() || label.isEmpty()) return emptySet()
    val contiguousIdx = label.indexOf(prefix, ignoreCase = true)
    if (contiguousIdx >= 0) {
        return (contiguousIdx until contiguousIdx + prefix.length).toSet()
    }
    val matched = LinkedHashSet<Int>(prefix.length)
    var pIdx = 0
    for (i in label.indices) {
        if (label[i].equals(prefix[pIdx], ignoreCase = true)) {
            matched.add(i)
            pIdx++
            if (pIdx == prefix.length) return matched
        }
    }
    return emptySet()
}

private data class KindBadgeStyle(
    val letter: String,
    val tint: Color,
)

/**
 * Desktop-grade IDE code completion popup anchored near the cursor in [CodeEditor].
 * Uses the active editor font for all code symbols/signatures, centered circular kind badges,
 * edge-to-edge rows without outer layout padding, and Markdown-rendered documentation.
 */
@Composable
fun CompletionPopup(
    state: EditorState,
    @Suppress("UNUSED_PARAMETER") theme: EditorTheme,
    gutterWidth: Float,
    modifier: Modifier = Modifier,
) {
    val manager = state.completionManager
    if (!manager.isVisible || manager.filteredItems.isEmpty() || state.hasSelection) return

    val metrics = state.lineMetrics ?: return
    val density = LocalDensity.current
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.5f
    val editorFontFamily = state.fontFamily

    val selectedItem = manager.filteredItems.getOrNull(manager.selectedIndex)
    val hasDetails = selectedItem != null && hasItemDetails(selectedItem)

    val viewportWidthDp = with(density) { state.viewportWidth.toDp() }
    val isWideSplit = viewportWidthDp >= 600.dp && hasDetails
    val popupWidthDp = if (isWideSplit) {
        600.dp.coerceAtMost(viewportWidthDp - 16.dp)
    } else {
        (viewportWidthDp - 16.dp).coerceIn(280.dp, 420.dp)
    }
    val popupMaxWPx = with(density) { popupWidthDp.toPx() }

    val textStartX = gutterWidth + with(density) { 8.dp.toPx() }
    val visualLine = state.foldingModel.physicalToVisual(state.cursorPosition.line)
    val cursorTopY = visualLine * metrics.lineHeight - state.scrollY
    val cursorBottomY = cursorTopY + metrics.lineHeight
    val cursorX = textStartX + (state.cursorPosition.column * metrics.charWidth) - state.scrollX

    val clampedX = cursorX.coerceIn(8f, (state.viewportWidth - popupMaxWPx - 8f).coerceAtLeast(8f))

    val marginPx = with(density) { 8.dp.toPx() }
    val gapPx = with(density) { 6.dp.toPx() }
    val spaceBelow = (state.viewportHeight - cursorBottomY - marginPx - gapPx).coerceAtLeast(0f)
    val spaceAbove = (cursorTopY - marginPx - gapPx).coerceAtLeast(0f)
    val minComfortBelowPx = with(density) { 160.dp.toPx() }
    val placeBelow = spaceBelow >= minComfortBelowPx || spaceBelow >= spaceAbove

    val maxDesiredHeightDp = if (isWideSplit) 320.dp else 300.dp
    val maxAllowedHeightPx = (if (placeBelow) spaceBelow else spaceAbove)
        .coerceAtMost(with(density) { maxDesiredHeightDp.toPx() })
        .coerceAtLeast(with(density) { 100.dp.toPx() })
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

    Box(
        modifier = modifier.offset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) },
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colorScheme.surfaceContainerHigh,
            contentColor = colorScheme.onSurface,
            border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.55f)),
            shadowElevation = 10.dp,
            modifier = Modifier
                .width(popupWidthDp)
                .heightIn(max = maxAllowedHeightDp)
                .onSizeChanged { measuredHeightPx = it.height },
        ) {
            if (isWideSplit) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxAllowedHeightDp),
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(max = maxAllowedHeightDp),
                    ) {
                        itemsIndexed(manager.filteredItems) { index, item ->
                            CompletionSuggestionRow(
                                item = item,
                                prefix = manager.prefix,
                                isSelected = index == manager.selectedIndex,
                                isDark = isDark,
                                editorFontFamily = editorFontFamily,
                                colorScheme = colorScheme,
                                onSelect = { manager.selectIndex(index) },
                                onApply = { manager.applyItem(item) },
                            )
                        }
                    }

                    CompletionDocsPanel(
                        item = selectedItem,
                        isDark = isDark,
                        editorFontFamily = editorFontFamily,
                        colorScheme = colorScheme,
                        maxDocsHeight = maxAllowedHeightDp,
                        modifier = Modifier
                            .width(264.dp)
                            .heightIn(max = maxAllowedHeightDp),
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                    ) {
                        itemsIndexed(manager.filteredItems) { index, item ->
                            CompletionSuggestionRow(
                                item = item,
                                prefix = manager.prefix,
                                isSelected = index == manager.selectedIndex,
                                isDark = isDark,
                                editorFontFamily = editorFontFamily,
                                colorScheme = colorScheme,
                                onSelect = { manager.selectIndex(index) },
                                onApply = { manager.applyItem(item) },
                            )
                        }
                    }

                    if (selectedItem != null && hasDetails) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                        CompletionDocsPanel(
                            item = selectedItem,
                            isDark = isDark,
                            editorFontFamily = editorFontFamily,
                            colorScheme = colorScheme,
                            maxDocsHeight = 88.dp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompletionSuggestionRow(
    item: CompletionItem,
    prefix: String,
    isSelected: Boolean,
    isDark: Boolean,
    editorFontFamily: FontFamily,
    colorScheme: ColorScheme,
    onSelect: () -> Unit,
    onApply: () -> Unit,
) {
    val badge = remember(item.kind, isDark) { kindBadgeFor(item.kind, isDark) }
    val matchIndices = remember(item.label, prefix) { findMatchIndices(item.label, prefix) }

    val primaryColor = if (isSelected) colorScheme.onSecondaryContainer else colorScheme.onSurface
    val secondaryColor = if (isSelected) {
        colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
    } else {
        colorScheme.onSurfaceVariant
    }
    val highlightColor = if (isSelected) colorScheme.onSecondaryContainer else colorScheme.primary

    val highlightedLabel = buildAnnotatedString {
        val label = item.label
        for (i in label.indices) {
            if (i in matchIndices) {
                withStyle(
                    SpanStyle(
                        fontWeight = FontWeight.Bold,
                        color = if (item.isDeprecated) highlightColor.copy(alpha = 0.6f) else highlightColor,
                    ),
                ) {
                    append(label[i])
                }
            } else {
                append(label[i])
            }
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected) colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(
                onClick = { if (isSelected) onApply() else onSelect() },
                onLongClick = onSelect,
            )
            .height(36.dp)
            .padding(horizontal = 12.dp),
    ) {
        // Centered soft-tinted kind letter badge
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(badge.tint.copy(alpha = 0.16f)),
        ) {
            Text(
                text = badge.letter,
                style = TextStyle(
                    color = badge.tint,
                    fontSize = 12.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = editorFontFamily,
                    textAlign = TextAlign.Center,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
            )
        }

        // Center: Symbol name + inline signature
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = highlightedLabel,
                color = if (item.isDeprecated) primaryColor.copy(alpha = 0.55f) else primaryColor,
                fontSize = 14.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                fontFamily = editorFontFamily,
                textDecoration = if (item.isDeprecated) TextDecoration.LineThrough else TextDecoration.None,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            val signature = item.signature?.trim()
            if (!signature.isNullOrEmpty()) {
                Text(
                    text = signature,
                    color = secondaryColor,
                    fontSize = 13.sp,
                    fontFamily = editorFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Right: Return type / origin module
        val rightMeta = item.returnType?.trim()?.takeIf { it.isNotEmpty() }
            ?: item.originModule?.trim()?.takeIf { it.isNotEmpty() }
            ?: item.detail?.trim()?.takeIf { it.isNotEmpty() && it != item.signature?.trim() }
        if (rightMeta != null) {
            Text(
                text = rightMeta,
                color = secondaryColor,
                fontSize = 12.sp,
                fontFamily = editorFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 120.dp),
            )
        }

        if (isSelected) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardReturn,
                contentDescription = "Insert ${item.label}",
                tint = colorScheme.onSecondaryContainer.copy(alpha = 0.72f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun CompletionDocsPanel(
    item: CompletionItem,
    isDark: Boolean,
    editorFontFamily: FontFamily,
    colorScheme: ColorScheme,
    maxDocsHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val panelColor = if (isDark) colorScheme.surfaceContainerLowest else colorScheme.surface
    val signature = item.signature?.trim()?.takeIf { it.isNotEmpty() }
    val returnType = item.returnType?.trim()?.takeIf { it.isNotEmpty() }
    val docs = item.documentation?.trim()?.takeIf { it.isNotEmpty() }

    Surface(
        color = panelColor,
        contentColor = colorScheme.onSurface,
        modifier = modifier,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (item.isDeprecated) {
                Surface(
                    color = colorScheme.errorContainer,
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text(
                        text = "Deprecated",
                        color = colorScheme.onErrorContainer,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            if (signature != null || returnType != null) {
                val declaration = buildString {
                    append(item.label)
                    if (signature != null) append(signature)
                    if (returnType != null) {
                        append(": ")
                        append(returnType)
                    }
                }
                Text(
                    text = declaration,
                    color = colorScheme.onSurface,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = editorFontFamily,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (docs != null) {
                val scrollState = rememberScrollState()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxDocsHeight)
                        .verticalScroll(scrollState),
                ) {
                    CompletionMarkdownDocs(
                        markdown = docs,
                        editorFontFamily = editorFontFamily,
                        colorScheme = colorScheme,
                    )
                }
            }
        }
    }
}

private sealed interface DocBlock {
    data class Heading(val text: String) : DocBlock
    data class Paragraph(val text: String) : DocBlock
    data class ListItem(val bullet: String, val text: String) : DocBlock
    data class Quote(val text: String) : DocBlock
    data class CodeBlock(val code: String) : DocBlock
}

private fun parseDocBlocks(markdown: String): List<DocBlock> {
    val lines = markdown.replace("\r\n", "\n").lines()
    val blocks = ArrayList<DocBlock>()
    val paragraphBuf = StringBuilder()
    var i = 0

    fun flushParagraph() {
        if (paragraphBuf.isNotEmpty()) {
            blocks.add(DocBlock.Paragraph(paragraphBuf.toString().trim()))
            paragraphBuf.clear()
        }
    }

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.startsWith("```")) {
            flushParagraph()
            val codeBuf = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                codeBuf.append(lines[i])
                i++
            }
            if (codeBuf.isNotEmpty()) {
                blocks.add(DocBlock.CodeBlock(codeBuf.toString()))
            }
            i++
            continue
        }

        if (trimmed.isEmpty()) {
            flushParagraph()
            i++
            continue
        }

        if (trimmed.startsWith("#")) {
            val hashes = trimmed.takeWhile { it == '#' }.length
            if (hashes in 1..6 && trimmed.length > hashes && trimmed[hashes] == ' ') {
                flushParagraph()
                blocks.add(DocBlock.Heading(trimmed.substring(hashes + 1).trim()))
                i++
                continue
            }
        }

        if (trimmed.startsWith(">")) {
            flushParagraph()
            blocks.add(DocBlock.Quote(trimmed.removePrefix(">").trim()))
            i++
            continue
        }

        val bulletText = when {
            trimmed.startsWith("- ") -> trimmed.substring(2).trim()
            trimmed.startsWith("* ") -> trimmed.substring(2).trim()
            else -> null
        }
        if (bulletText != null) {
            flushParagraph()
            blocks.add(DocBlock.ListItem("•", bulletText))
            i++
            continue
        }

        val orderedMatch = ORDERED_LIST_REGEX.matchEntire(trimmed)
        if (orderedMatch != null) {
            flushParagraph()
            blocks.add(
                DocBlock.ListItem(
                    bullet = "${orderedMatch.groupValues[1]}.",
                    text = orderedMatch.groupValues[2].trim(),
                ),
            )
            i++
            continue
        }

        if (paragraphBuf.isNotEmpty()) paragraphBuf.append(' ')
        paragraphBuf.append(trimmed)
        i++
    }
    flushParagraph()
    return blocks
}

private val ORDERED_LIST_REGEX = Regex("^(\\d+)\\.\\s+(.*)$")

@Composable
private fun CompletionMarkdownDocs(
    markdown: String,
    editorFontFamily: FontFamily,
    colorScheme: ColorScheme,
) {
    val blocks = remember(markdown) { parseDocBlocks(markdown) }

    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        blocks.forEach { block ->
            when (block) {
                is DocBlock.Heading -> {
                    Text(
                        text = renderInlineMarkdown(block.text, editorFontFamily, colorScheme),
                        color = colorScheme.onSurface,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                is DocBlock.Paragraph -> {
                    Text(
                        text = renderInlineMarkdown(block.text, editorFontFamily, colorScheme),
                        color = colorScheme.onSurface,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                    )
                }

                is DocBlock.ListItem -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = block.bullet,
                            color = colorScheme.primary,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = renderInlineMarkdown(block.text, editorFontFamily, colorScheme),
                            color = colorScheme.onSurface,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is DocBlock.Quote -> {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(18.dp)
                                .background(colorScheme.primary.copy(alpha = 0.6f)),
                        )
                        Text(
                            text = renderInlineMarkdown(block.text, editorFontFamily, colorScheme),
                            color = colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }

                is DocBlock.CodeBlock -> {
                    Surface(
                        color = colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = block.code,
                            color = colorScheme.onSurface,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontFamily = editorFontFamily,
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun renderInlineMarkdown(
    text: String,
    editorFontFamily: FontFamily,
    colorScheme: ColorScheme,
): AnnotatedString {
    return buildAnnotatedString {
        var i = 0
        val len = text.length
        while (i < len) {
            when {
                text[i] == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i) {
                        withStyle(
                            SpanStyle(
                                fontFamily = editorFontFamily,
                                fontSize = 12.sp,
                                background = colorScheme.surfaceContainerHighest,
                                color = colorScheme.onSurface,
                            ),
                        ) {
                            append(text.substring(i + 1, end))
                        }
                        i = end + 1
                    } else {
                        append('`')
                        i++
                    }
                }

                text.startsWith("**", i) -> {
                    val end = text.indexOf("**", i + 2)
                    if (end > i + 1) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(text.substring(i + 2, end))
                        }
                        i = end + 2
                    } else {
                        append("**")
                        i += 2
                    }
                }

                text[i] == '*' -> {
                    val end = text.indexOf('*', i + 1)
                    if (end > i + 1) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(text.substring(i + 1, end))
                        }
                        i = end + 1
                    } else {
                        append('*')
                        i++
                    }
                }

                text[i] == '[' -> {
                    val closeBracket = text.indexOf(']', i + 1)
                    val openParen = if (closeBracket > i && closeBracket + 1 < len && text[closeBracket + 1] == '(') {
                        closeBracket + 1
                    } else {
                        -1
                    }
                    val closeParen = if (openParen > 0) text.indexOf(')', openParen + 1) else -1
                    if (closeBracket > i && closeParen > openParen) {
                        withStyle(
                            SpanStyle(
                                color = colorScheme.primary,
                                textDecoration = TextDecoration.Underline,
                            ),
                        ) {
                            append(text.substring(i + 1, closeBracket))
                        }
                        i = closeParen + 1
                    } else {
                        append('[')
                        i++
                    }
                }

                else -> {
                    append(text[i])
                    i++
                }
            }
        }
    }
}

private fun hasItemDetails(item: CompletionItem): Boolean {
    return item.isDeprecated ||
        !item.documentation.isNullOrBlank() ||
        !item.signature.isNullOrBlank() ||
        !item.returnType.isNullOrBlank()
}

private fun kindBadgeFor(kind: CompletionItemKind, isDark: Boolean): KindBadgeStyle {
    return when (kind) {
        CompletionItemKind.Method -> KindBadgeStyle(
            letter = "m",
            tint = if (isDark) Color(0xFF64B5F6) else Color(0xFF1976D2),
        )

        CompletionItemKind.Function -> KindBadgeStyle(
            letter = "f",
            tint = if (isDark) Color(0xFF64B5F6) else Color(0xFF1976D2),
        )

        CompletionItemKind.Constructor,
        CompletionItemKind.Class,
        -> KindBadgeStyle(
            letter = "C",
            tint = if (isDark) Color(0xFFFFB74D) else Color(0xFFC77800),
        )

        CompletionItemKind.Struct -> KindBadgeStyle(
            letter = "S",
            tint = if (isDark) Color(0xFFFFB74D) else Color(0xFFC77800),
        )

        CompletionItemKind.Interface -> KindBadgeStyle(
            letter = "I",
            tint = if (isDark) Color(0xFF4DB6AC) else Color(0xFF00796B),
        )

        CompletionItemKind.Enum -> KindBadgeStyle(
            letter = "E",
            tint = if (isDark) Color(0xFFFF8A65) else Color(0xFFD84315),
        )

        CompletionItemKind.Property,
        CompletionItemKind.Field,
        -> KindBadgeStyle(
            letter = "p",
            tint = if (isDark) Color(0xFFBA68C8) else Color(0xFF7B1FA2),
        )

        CompletionItemKind.Variable -> KindBadgeStyle(
            letter = "v",
            tint = if (isDark) Color(0xFFBA68C8) else Color(0xFF7B1FA2),
        )

        CompletionItemKind.Constant,
        CompletionItemKind.EnumMember,
        -> KindBadgeStyle(
            letter = "K",
            tint = if (isDark) Color(0xFF7986CB) else Color(0xFF3949AB),
        )

        CompletionItemKind.Keyword,
        CompletionItemKind.Operator,
        -> KindBadgeStyle(
            letter = "k",
            tint = if (isDark) Color(0xFFF06292) else Color(0xFFC2185B),
        )

        CompletionItemKind.Snippet -> KindBadgeStyle(
            letter = "s",
            tint = if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32),
        )

        CompletionItemKind.Module,
        CompletionItemKind.File,
        CompletionItemKind.Folder,
        -> KindBadgeStyle(
            letter = "M",
            tint = if (isDark) Color(0xFF4DD0E1) else Color(0xFF00838F),
        )

        CompletionItemKind.TypeParameter -> KindBadgeStyle(
            letter = "T",
            tint = if (isDark) Color(0xFF4DB6AC) else Color(0xFF00695C),
        )

        CompletionItemKind.Event -> KindBadgeStyle(
            letter = "e",
            tint = if (isDark) Color(0xFFFFD54F) else Color(0xFFF57F17),
        )

        else -> KindBadgeStyle(
            letter = "t",
            tint = if (isDark) Color(0xFF90A4AE) else Color(0xFF455A64),
        )
    }
}
