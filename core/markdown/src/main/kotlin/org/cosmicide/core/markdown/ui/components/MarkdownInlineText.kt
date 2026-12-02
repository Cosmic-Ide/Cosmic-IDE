/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.cosmicide.core.markdown.model.*
import org.cosmicide.core.markdown.ui.LocalMarkdownTheme
import org.cosmicide.core.markdown.ui.MarkdownTheme
import kotlin.math.roundToInt

private const val CODE_BG_TAG = "CODE_BG"

internal fun openMarkdownUrl(
    url: String,
    onUrlClick: ((String) -> Unit)?,
    uriHandler: UriHandler,
) {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return
    if (onUrlClick != null) {
        onUrlClick(trimmed)
        return
    }
    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("mailto:", ignoreCase = true)
    ) {
        runCatching { uriHandler.openUri(trimmed) }
    }
}

private data class LinkTooltipTarget(
    val url: String,
    val anchorX: Int,
    val anchorTopY: Int,
    val anchorBottomY: Int,
)

private data class RenderedImageItem(
    val image: ImageInline,
    val linkUrl: String? = null,
)

private sealed interface RichSegment {
    data class TextSegment(val inlines: List<MarkdownInline>) : RichSegment
    data class ImageSegment(val images: List<RenderedImageItem>) : RichSegment
}

@Composable
fun MarkdownInlineText(
    inlines: List<MarkdownInline>,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalMarkdownTheme.current.typography.body,
    onUrlClick: ((String) -> Unit)? = null
) {
    val theme = LocalMarkdownTheme.current
    val uriHandler = LocalUriHandler.current

    val annotatedString = remember(inlines, theme, onUrlClick, uriHandler) {
        buildInlineAnnotatedString(inlines, theme) { clickedUrl ->
            openMarkdownUrl(clickedUrl, onUrlClick, uriHandler)
        }
    }

    var textLayoutResult by remember(annotatedString) { mutableStateOf<TextLayoutResult?>(null) }
    var tooltipLink by remember(annotatedString) { mutableStateOf<LinkTooltipTarget?>(null) }

    Box(modifier = modifier) {
        Text(
            text = annotatedString,
            onTextLayout = { textLayoutResult = it },
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(annotatedString) {
                    val longPressTimeout = viewConfiguration.longPressTimeoutMillis.coerceIn(300L, 600L)
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial
                        )
                        val layout = textLayoutResult ?: return@awaitEachGesture
                        val charOffset = layout.getOffsetForPosition(down.position)
                        val link = annotatedString
                            .getLinkAnnotations(charOffset, charOffset)
                            .firstOrNull()?.item as? LinkAnnotation.Url
                            ?: return@awaitEachGesture

                        val downTime = System.currentTimeMillis()
                        var triggered = false
                        while (true) {
                            val remaining = (longPressTimeout - (System.currentTimeMillis() - downTime)).coerceAtLeast(0L)
                            if (remaining == 0L) {
                                triggered = true
                                break
                            }
                            val event = withTimeoutOrNull(remaining) {
                                awaitPointerEvent(pass = PointerEventPass.Initial)
                            }
                            if (event == null) {
                                triggered = true
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                break
                            }
                        }

                        if (triggered) {
                            val line = layout.getLineForOffset(charOffset)
                            tooltipLink = LinkTooltipTarget(
                                url = link.url,
                                anchorX = down.position.x.roundToInt(),
                                anchorTopY = layout.getLineTop(line).roundToInt(),
                                anchorBottomY = layout.getLineBottom(line).roundToInt()
                            )
                            // Consume remaining events while held and dismiss as soon as press is released
                            try {
                                while (true) {
                                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                    val active = event.changes.filter { it.pressed }
                                    event.changes.forEach { it.consume() }
                                    if (active.isEmpty()) break
                                }
                            } finally {
                                tooltipLink = null
                            }
                        }
                    }
                }
                .drawBehind {
                    val layout = textLayoutResult ?: return@drawBehind
                    val codeAnnotations = annotatedString.getStringAnnotations(
                        tag = CODE_BG_TAG,
                        start = 0,
                        end = annotatedString.length
                    )
                    if (codeAnnotations.isEmpty()) return@drawBehind

                    val cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                    val borderWidth = 0.6.dp.toPx()
                    val vPad = 1.dp.toPx()

                    for (ann in codeAnnotations) {
                        val startIdx = ann.start.coerceIn(0, annotatedString.length)
                        val endIdx = ann.end.coerceIn(startIdx, annotatedString.length)
                        if (startIdx >= endIdx) continue

                        val startLine = layout.getLineForOffset(startIdx)
                        val endLine = layout.getLineForOffset((endIdx - 1).coerceAtLeast(startIdx))
                        for (line in startLine..endLine) {
                            val lineStartOff = maxOf(startIdx, layout.getLineStart(line))
                            val lineEndOff = minOf(endIdx, layout.getLineEnd(line, visibleEnd = true))
                            if (lineStartOff >= lineEndOff) continue

                            val left = layout.getHorizontalPosition(lineStartOff, usePrimaryDirection = true)
                            val right = layout.getHorizontalPosition(lineEndOff, usePrimaryDirection = true)
                            val rectLeft = minOf(left, right)
                            val rectWidth = kotlin.math.abs(right - left)
                            if (rectWidth <= 0f) continue

                            val top = layout.getLineTop(line) + vPad
                            val bottom = layout.getLineBottom(line) - vPad
                            val rectHeight = (bottom - top).coerceAtLeast(1f)

                            drawRoundRect(
                                color = theme.colors.codeBackground,
                                topLeft = Offset(rectLeft, top),
                                size = Size(rectWidth, rectHeight),
                                cornerRadius = cornerRadius
                            )
                            drawRoundRect(
                                color = theme.colors.tableBorder.copy(alpha = 0.65f),
                                topLeft = Offset(rectLeft, top),
                                size = Size(rectWidth, rectHeight),
                                cornerRadius = cornerRadius,
                                style = Stroke(width = borderWidth)
                            )
                        }
                    }
                },
            style = style
        )

        val activeTooltip = tooltipLink
        if (activeTooltip != null) {
            MarkdownLinkTooltipPopup(
                url = activeTooltip.url,
                anchorX = activeTooltip.anchorX,
                anchorTopY = activeTooltip.anchorTopY,
                anchorBottomY = activeTooltip.anchorBottomY,
                onDismiss = { tooltipLink = null },
                onOpen = {
                    val target = activeTooltip.url
                    tooltipLink = null
                    openMarkdownUrl(target, onUrlClick, uriHandler)
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarkdownRichContent(
    inlines: List<MarkdownInline>,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalMarkdownTheme.current.typography.body,
    onUrlClick: ((String) -> Unit)? = null
) {
    val hasImages = remember(inlines) { inlines.anyHasImages() }
    if (!hasImages) {
        MarkdownInlineText(
            inlines = inlines,
            modifier = modifier,
            style = style,
            onUrlClick = onUrlClick
        )
        return
    }

    val segments = remember(inlines) { splitRichSegments(inlines) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        segments.forEach { segment ->
            when (segment) {
                is RichSegment.TextSegment -> {
                    MarkdownInlineText(
                        inlines = segment.inlines,
                        modifier = Modifier.fillMaxWidth(),
                        style = style,
                        onUrlClick = onUrlClick
                    )
                }
                is RichSegment.ImageSegment -> {
                    if (segment.images.size == 1) {
                        val item = segment.images.first()
                        MarkdownImage(
                            image = item.image,
                            linkUrl = item.linkUrl,
                            onUrlClick = onUrlClick
                        )
                    } else {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            segment.images.forEach { item ->
                                MarkdownImage(
                                    image = item.image,
                                    linkUrl = item.linkUrl,
                                    onUrlClick = onUrlClick
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

fun buildInlineAnnotatedString(
    inlines: List<MarkdownInline>,
    theme: MarkdownTheme,
    onLinkClick: ((String) -> Unit)? = null,
): AnnotatedString {
    return buildAnnotatedString {
        appendInlines(inlines, theme, onLinkClick)
    }
}

private fun AnnotatedString.Builder.appendInlines(
    inlines: List<MarkdownInline>,
    theme: MarkdownTheme,
    onLinkClick: ((String) -> Unit)? = null,
) {
    for (inline in inlines) {
        when (inline) {
            is TextInline -> append(inline.text)
            is BoldInline -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    appendInlines(inline.children, theme, onLinkClick)
                }
            }
            is ItalicInline -> {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    appendInlines(inline.children, theme, onLinkClick)
                }
            }
            is BoldItalicInline -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)) {
                    appendInlines(inline.children, theme, onLinkClick)
                }
            }
            is StrikeThroughInline -> {
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                    appendInlines(inline.children, theme, onLinkClick)
                }
            }
            is CodeInline -> {
                pushStringAnnotation(tag = CODE_BG_TAG, annotation = "1")
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        color = theme.colors.codeText
                    )
                ) {
                    append(" ${inline.code} ")
                }
                pop()
            }
            is LinkInline -> {
                val linkStyles = TextLinkStyles(
                    style = SpanStyle(
                        color = theme.colors.link,
                        textDecoration = TextDecoration.Underline,
                        fontWeight = FontWeight.Medium
                    )
                )
                val linkAnnotation = LinkAnnotation.Url(
                    url = inline.url,
                    styles = linkStyles,
                    linkInteractionListener = if (onLinkClick != null) {
                        { onLinkClick(inline.url) }
                    } else {
                        null
                    }
                )
                withLink(linkAnnotation) {
                    appendInlines(inline.children, theme, onLinkClick)
                }
            }
            is ImageInline -> {
                withStyle(
                    SpanStyle(
                        color = theme.colors.text.copy(alpha = 0.65f),
                        fontStyle = FontStyle.Italic
                    )
                ) {
                    append(inline.altText.ifBlank { "[Image]" })
                }
            }
        }
    }
}

private fun extractStandaloneImage(inline: MarkdownInline): RenderedImageItem? {
    return when (inline) {
        is ImageInline -> RenderedImageItem(inline)
        is LinkInline -> {
            val nonBlankChildren = inline.children.filterNot { it is TextInline && it.text.isBlank() }
            val singleImg = nonBlankChildren.singleOrNull() as? ImageInline
            singleImg?.let { RenderedImageItem(image = it, linkUrl = inline.url) }
        }
        else -> null
    }
}

private fun splitRichSegments(inlines: List<MarkdownInline>): List<RichSegment> {
    val segments = mutableListOf<RichSegment>()
    val textRun = mutableListOf<MarkdownInline>()
    val imageRun = mutableListOf<RenderedImageItem>()

    fun flushText() {
        if (textRun.any { it !is TextInline || it.text.isNotBlank() }) {
            segments.add(RichSegment.TextSegment(textRun.toList()))
        }
        textRun.clear()
    }

    fun flushImages() {
        if (imageRun.isNotEmpty()) {
            segments.add(RichSegment.ImageSegment(imageRun.toList()))
            imageRun.clear()
        }
    }

    for (inline in inlines) {
        val img = extractStandaloneImage(inline)
        if (img != null) {
            flushText()
            imageRun.add(img)
        } else if (imageRun.isNotEmpty() && inline is TextInline && inline.text.isBlank()) {
            continue
        } else {
            flushImages()
            textRun.add(inline)
        }
    }
    flushImages()
    flushText()
    return segments
}

private fun List<MarkdownInline>.anyHasImages(): Boolean {
    return any { inline ->
        when (inline) {
            is ImageInline -> true
            is LinkInline -> inline.children.anyHasImages()
            else -> false
        }
    }
}
