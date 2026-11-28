package org.cosmicide.core.editor.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle as ComposeSpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.inlay.LineInlayMap
import org.cosmicide.core.editor.layout.LineMetrics
import org.cosmicide.core.editor.span.SquiggleStyle
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Handles virtualized drawing of the code editor canvas and line gutter.
 */
class CodeEditorRenderer(
    private val textMeasurer: TextMeasurer,
    val theme: EditorTheme,
) {
    var spaceWidthMultiplier: Float = 1.0f
    val lineLayoutCache = HashMap<Int, androidx.compose.ui.text.TextLayoutResult>()
    val lineInlayMaps = HashMap<Int, LineInlayMap>()

    private var lastContentVersion = -1
    private var lastFontSize: androidx.compose.ui.unit.TextUnit = 0.sp
    private var lastFontFamily: androidx.compose.ui.text.font.FontFamily? = null
    private var lastInlayHintsVersion = -1
    private var lastTheme = theme

    fun bufferToAnnotatedCol(pLine: Int, bufferCol: Int): Int {
        val map = lineInlayMaps[pLine] ?: return bufferCol
        return map.toAnnotated(bufferCol)
    }

    fun annotatedToBufferCol(pLine: Int, annotatedCol: Int): Int {
        val map = lineInlayMaps[pLine] ?: return annotatedCol
        return map.toBuffer(annotatedCol)
    }

    fun getLineLayout(physicalLine: Int): androidx.compose.ui.text.TextLayoutResult? = lineLayoutCache[physicalLine]

    fun getActiveTextStyle(state: EditorState): androidx.compose.ui.text.TextStyle {
        return theme.textStyle.copy(
            color = theme.text,
            fontSize = state.fontSize,
            fontFamily = state.fontFamily,
        )
    }

    fun getOrCreateLineLayout(
        pLine: Int,
        state: EditorState,
        activeTextStyle: androidx.compose.ui.text.TextStyle = getActiveTextStyle(state),
    ): androidx.compose.ui.text.TextLayoutResult? {
        val lineText = state.buffer.getLine(pLine)
        if (lineText.isEmpty()) return null

        val hints = state.inlayHintManager.getHintsForLine(pLine).sortedBy { it.position.column }
        val hasInlayMap = lineInlayMaps[pLine] != null

        if (lastInlayHintsVersion != state.inlayHintManager.version) {
            lineLayoutCache.clear()
            lineInlayMaps.clear()
            lastInlayHintsVersion = state.inlayHintManager.version
        } else {
            lineLayoutCache[pLine]?.let { cached ->
                val cachedHasHints = hasInlayMap
                val currentHasHints = hints.isNotEmpty()
                if (cachedHasHints == currentHasHints && cached.layoutInput.text.text.startsWith(lineText)) {
                    return cached
                }
            }
        }

        val spans = state.spanManager.getSpansForLine(pLine)
        val isRegionCollapsed = state.foldingModel.isLineFolded(pLine)

        val spaceSpanStyle = if (spaceWidthMultiplier != 1.0f) {
            ComposeSpanStyle(
                textGeometricTransform = TextGeometricTransform(scaleX = spaceWidthMultiplier),
            )
        } else null

        val annotated = buildAnnotatedString {
            if (hints.isEmpty()) {
                lineInlayMaps.remove(pLine)
                append(lineText)

                if (spaceSpanStyle != null) {
                    var spaceStart = -1
                    for ((i, ch) in lineText.withIndex()) {
                        if ((ch == ' ') || (ch == '\t')) {
                            if (spaceStart == -1) spaceStart = i
                        } else {
                            if (spaceStart != -1) {
                                addStyle(spaceSpanStyle, spaceStart, i)
                                spaceStart = -1
                            }
                        }
                    }
                    if (spaceStart != -1) {
                        addStyle(spaceSpanStyle, spaceStart, lineText.length)
                    }
                }
                for (span in spans) {
                    val start = span.startColumn.coerceIn(0, lineText.length)
                    val end = span.endColumn.coerceIn(start, lineText.length)
                    if (start < end) {
                        addStyle(
                            style = ComposeSpanStyle(
                                color = if (span.style.color != Color.Unspecified) span.style.color else Color.Unspecified,
                                background = if (span.style.backgroundColor != Color.Transparent && span.style.backgroundColor != Color.Unspecified) span.style.backgroundColor else Color.Unspecified,
                                fontWeight = span.style.fontWeight,
                                fontStyle = span.style.fontStyle,
                                textDecoration = span.style.textDecoration,
                            ),
                            start = start,
                            end = end
                        )
                    }
                }
            } else {
                val bufToAnn = IntArray(lineText.length + 1)
                val annToBuf = ArrayList<Int>(lineText.length + 16)

                var lastCol = 0
                for (hint in hints) {
                    val targetCol = hint.position.column.coerceIn(0, lineText.length)
                    if (targetCol > lastCol) {
                        for (c in lastCol until targetCol) {
                            bufToAnn[c] = annToBuf.size
                            annToBuf.add(c)
                            append(lineText[c])
                        }
                        lastCol = targetCol
                    }
                    bufToAnn[targetCol] = annToBuf.size

                    val hintLabel = if (hint.paddingLeft && !hint.label.startsWith(" ")) " " + hint.label else hint.label
                    val finalHintText = if (hint.paddingRight && !hintLabel.endsWith(" ")) hintLabel + " " else hintLabel
                    val hintStart = length
                    append(finalHintText)
                    val hintEnd = length
                    for (i in hintStart until hintEnd) {
                        annToBuf.add(targetCol)
                    }
                    addStyle(
                        style = ComposeSpanStyle(
                            color = Color(0xFFA6ADC8),
                            background = theme.currentLineBackground.copy(alpha = 0.9f),
                            fontSize = (activeTextStyle.fontSize.value * 0.82f).sp
                        ),
                        start = hintStart,
                        end = hintEnd
                    )
                }

                if (lastCol < lineText.length) {
                    for (c in lastCol until lineText.length) {
                        bufToAnn[c] = annToBuf.size
                        annToBuf.add(c)
                        append(lineText[c])
                    }
                }
                bufToAnn[lineText.length] = annToBuf.size
                annToBuf.add(lineText.length)

                lineInlayMaps[pLine] = LineInlayMap(bufToAnn, annToBuf.toIntArray())

                for (span in spans) {
                    val sCol = span.startColumn.coerceIn(0, lineText.length)
                    val eCol = span.endColumn.coerceIn(sCol, lineText.length)
                    val sAnn = bufToAnn[sCol]
                    val eAnn = bufToAnn[eCol]
                    if (sAnn < eAnn) {
                        addStyle(
                            style = ComposeSpanStyle(
                                color = if (span.style.color != Color.Unspecified) span.style.color else Color.Unspecified,
                                background = if (span.style.backgroundColor != Color.Transparent && span.style.backgroundColor != Color.Unspecified) span.style.backgroundColor else Color.Unspecified,
                                fontWeight = span.style.fontWeight,
                                fontStyle = span.style.fontStyle,
                                textDecoration = span.style.textDecoration,
                            ),
                            start = sAnn,
                            end = eAnn
                        )
                    }
                }
            }

            if (isRegionCollapsed) {
                pushStyle(
                    ComposeSpanStyle(
                        color = theme.foldChevronColor,
                        background = theme.bracketMatchColor
                    )
                )
                append(" [...]")
                pop()
            }
        }

        val layout = textMeasurer.measure(
            text = annotated,
            style = activeTextStyle
        )
        lineLayoutCache[pLine] = layout
        return layout
    }

    fun calculateGutterWidth(
        lineCount: Int,
        metrics: LineMetrics,
        density: Density = Density(1f),
        showLineNumbers: Boolean = true,
        showFoldingGutter: Boolean = true,
        hasGutterItems: Boolean = false,
    ): Float {
        if (!showLineNumbers && !showFoldingGutter && !hasGutterItems) return 0f
        val digits = max(1, lineCount.toString().length)
        val textWidth = if (showLineNumbers) digits * metrics.charWidth else 0f
        return with(density) {
            val itemAreaWidth = if (hasGutterItems) 12.dp.toPx() else 6.dp.toPx()
            val foldIconWidth = if (showFoldingGutter) 12.dp.toPx() else 0f
            val padding = 6.dp.toPx()
            itemAreaWidth + textWidth + foldIconWidth + padding
        }
    }

    fun draw(
        drawScope: DrawScope,
        state: EditorState,
        metrics: LineMetrics,
        gutterWidth: Float,
        showLineNumbers: Boolean = true,
        showFoldingGutter: Boolean = true,
        showIndentGuides: Boolean = true,
        tabSize: Int = 4
    ) {
        val width = drawScope.size.width
        val height = drawScope.size.height

        val lineHeight = metrics.lineHeight
        val charWidth = metrics.charWidth
        val scrollY = state.scrollY
        val scrollX = state.scrollX

        // Invalidate layout cache only when document content, font, theme, or hints change
        if (lastContentVersion != state.contentVersion ||
            lastFontSize != state.fontSize ||
            lastFontFamily != state.fontFamily ||
            lastInlayHintsVersion != state.inlayHintManager.version ||
            lastTheme != theme
        ) {
            lineLayoutCache.clear()
            lineInlayMaps.clear()
            lastContentVersion = state.contentVersion
            lastFontSize = state.fontSize
            lastFontFamily = state.fontFamily
            lastInlayHintsVersion = state.inlayHintManager.version
            lastTheme = theme
        }

        // 1. Fill entire editor background
        drawScope.drawRect(
            color = theme.background,
            topLeft = Offset.Zero,
            size = drawScope.size
        )

        val totalVisualLines = state.foldingModel.visualLineCount
        if (totalVisualLines == 0) return

        val firstVisibleVLine = max(0, floor(scrollY / lineHeight).toInt())
        val lastVisibleVLine = min(totalVisualLines - 1, ceil((scrollY + height) / lineHeight).toInt())

        val textStartX = gutterWidth + with(drawScope) { 8.dp.toPx() }
        val activeTextStyle = getActiveTextStyle(state)

        // 2. Code Area (clipped to right of gutter)
        drawScope.clipRect(left = gutterWidth, top = 0f, right = width, bottom = height) {
            // 2a. Current Line Highlight & Active Debugger Execution Line Highlight
            val cursorVLine = state.foldingModel.physicalToVisual(state.cursorPosition.line)
            val cursorY = (cursorVLine * lineHeight) - scrollY
            if (cursorY + lineHeight >= 0 && cursorY <= height) {
                drawRect(
                    color = theme.currentLineBackground,
                    topLeft = Offset(gutterWidth, cursorY),
                    size = Size(width - gutterWidth, lineHeight)
                )
            }

            val execLine = state.activeExecutionLine
            if (execLine != null && execLine in 0 until state.buffer.lineCount) {
                val execVLine = state.foldingModel.physicalToVisual(execLine)
                val execY = (execVLine * lineHeight) - scrollY
                if (execY + lineHeight >= 0 && execY <= height) {
                    drawRect(
                        color = state.activeExecutionLineColor,
                        topLeft = Offset(gutterWidth, execY),
                        size = Size(width - gutterWidth, lineHeight)
                    )
                    drawRect(
                        color = Color(0xFFF9E2AF),
                        topLeft = Offset(gutterWidth, execY),
                        size = Size(with(drawScope) { 3.dp.toPx() }, lineHeight)
                    )
                }
            }

            // 2b. Draw visible lines (selection, text, spans, squiggles)
            val sel = state.selection.normalized
            val hasSelection = !sel.isCollapsed

            for (vLine in firstVisibleVLine..lastVisibleVLine) {
                val pLine = state.foldingModel.visualToPhysical(vLine)
                val lineY = vLine * lineHeight - scrollY
                val lineText = state.buffer.getLine(pLine)

                // 1. Measure and cache line layout
                val textLayout = getOrCreateLineLayout(pLine, state, activeTextStyle)

                // 2. Indent guides (indicate parent scope levels: 0 until indentLevel)
                val textLayoutLen = textLayout?.layoutInput?.text?.length ?: -1
                if (showIndentGuides) {
                    val spaces = getLineIndentSpaces(state.buffer, pLine, tabSize)
                    val indentLevel = spaces / tabSize
                    for (level in 0 until indentLevel) {
                        val guideCol = level * tabSize
                        val guideAnn = bufferToAnnotatedCol(pLine, guideCol)
                        val colX = if (textLayout != null && guideAnn in 0..textLayoutLen) {
                            textLayout.getHorizontalPosition(guideAnn, usePrimaryDirection = true)
                        } else {
                            guideCol * charWidth
                        }
                        val guideX = textStartX + colX - scrollX
                        drawLine(
                            color = theme.indentGuideColor,
                            start = Offset(guideX, lineY),
                            end = Offset(guideX, lineY + lineHeight),
                            strokeWidth = with(drawScope) { 1.dp.toPx() }
                        )
                    }
                }

                // 2. Selection highlight (drawn beneath text using exact layout glyph metrics)
                if (hasSelection && pLine >= sel.start.line && pLine <= sel.end.line) {
                    val sCol = if (pLine == sel.start.line) sel.start.column.coerceIn(0, lineText.length) else 0
                    val isEndLine = (pLine == sel.end.line)
                    val eCol = if (isEndLine) sel.end.column.coerceIn(0, lineText.length) else lineText.length
                    val sAnn = bufferToAnnotatedCol(pLine, sCol)
                    val eAnn = bufferToAnnotatedCol(pLine, eCol)

                    val startX = if (textLayout != null && sAnn in 0..textLayoutLen) {
                        textLayout.getHorizontalPosition(sAnn, usePrimaryDirection = true)
                    } else {
                        sCol * charWidth
                    }

                    val endX = if (textLayout != null) {
                        if (isEndLine && eAnn in 0..textLayoutLen) {
                            textLayout.getHorizontalPosition(eAnn, usePrimaryDirection = true)
                        } else if (textLayoutLen >= 0) {
                            textLayout.getHorizontalPosition(textLayoutLen, usePrimaryDirection = true) + (charWidth * 0.6f)
                        } else {
                            (eCol * charWidth) + (if (!isEndLine) charWidth * 0.6f else 0f)
                        }
                    } else {
                        (eCol * charWidth) + (if (!isEndLine) charWidth * 0.6f else 0f)
                    }

                    val selX = textStartX + startX - scrollX
                    val selW = max(charWidth * 0.5f, endX - startX)

                    if (selW > 0f) {
                        drawRect(
                            color = theme.selectionColor,
                            topLeft = Offset(selX, lineY),
                            size = Size(selW, lineHeight)
                        )
                    }
                }

                // 3. Draw styled text (vertically centered in line slot)
                if (textLayout != null) {
                    val textY = lineY + (lineHeight - textLayout.size.height.toFloat()) / 2f
                    drawText(
                        textLayoutResult = textLayout,
                        topLeft = Offset(textStartX - scrollX, textY)
                    )
                }

                // 3b. Draw inline debugger variable values at the end of the line
                val debugInline = state.debugInlineValues[pLine]
                if (!debugInline.isNullOrBlank()) {
                    val lineEndX = if (textLayout != null && textLayoutLen >= 0) {
                        textLayout.getHorizontalPosition(textLayoutLen, usePrimaryDirection = true)
                    } else {
                        lineText.length * charWidth
                    }
                    val inlineText = "   // $debugInline"
                    val inlineLayout = textMeasurer.measure(
                        text = AnnotatedString(inlineText),
                        style = activeTextStyle.copy(
                            color = Color(0xFFFAB387),
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            fontSize = (state.fontSize.value * 0.88f).sp
                        )
                    )
                    val inlineY = lineY + (lineHeight - inlineLayout.size.height.toFloat()) / 2f
                    val inlineX = textStartX + lineEndX - scrollX
                    if (inlineX < width) {
                        drawText(
                            textLayoutResult = inlineLayout,
                            topLeft = Offset(inlineX, inlineY)
                        )
                    }
                }

                // 4. Diagnostic squiggles (positioned accurately under words)
                val spans = state.spanManager.getSpansForLine(pLine)
                for (span in spans) {
                    if (span.style.squiggleStyle != SquiggleStyle.None) {
                        val sCol = span.startColumn.coerceIn(0, lineText.length)
                        val eCol = span.endColumn.coerceIn(sCol, lineText.length)
                        val sAnn = bufferToAnnotatedCol(pLine, sCol)
                        val eAnn = bufferToAnnotatedCol(pLine, eCol)

                        val sx = textStartX + (if (textLayout != null && sAnn in 0..textLayoutLen) {
                            textLayout.getHorizontalPosition(sAnn, usePrimaryDirection = true)
                        } else {
                            sCol * charWidth
                        }) - scrollX
                        var ex = textStartX + (if (textLayout != null && eAnn in 0..textLayoutLen) {
                            textLayout.getHorizontalPosition(eAnn, usePrimaryDirection = true)
                        } else {
                            eCol * charWidth
                        }) - scrollX
                        if (ex <= sx) {
                            ex = sx + max(charWidth, with(drawScope) { 8.dp.toPx() })
                        }
                        val sqColor = if (span.style.squiggleColor != Color.Unspecified) span.style.squiggleColor else Color.Red

                        val lineTextY = lineY + (lineHeight - (textLayout?.size?.height?.toFloat() ?: (lineHeight * 0.85f))) / 2f
                        val baselineY = if (textLayout != null) lineTextY + textLayout.firstBaseline else (lineY + lineHeight * 0.8f)
                        val textBottomY = if (textLayout != null) {
                            lineTextY + textLayout.size.height.toFloat()
                        } else {
                            baselineY + with(drawScope) { 4.5.dp.toPx() }
                        }
                        // Position squiggly line cleanly below text and descenders (g, p, y)
                        val waveY = (textBottomY + with(drawScope) { 1.5.dp.toPx() })
                            .coerceAtMost(lineY + lineHeight - with(drawScope) { 1.5.dp.toPx() })

                        when (span.style.squiggleStyle) {
                            SquiggleStyle.Wave -> {
                                val waveStep = with(drawScope) { 3.dp.toPx() }
                                val amplitude = with(drawScope) { 1.5.dp.toPx() }
                                val path = Path()
                                path.moveTo(sx, waveY)
                                var currX = sx
                                var direction = -1f
                                while (currX < ex) {
                                    val nextX = (currX + waveStep).coerceAtMost(ex)
                                    val midX = (currX + nextX) / 2f
                                    val targetY = waveY + (direction * amplitude)
                                    path.quadraticTo(midX, targetY, nextX, waveY)
                                    currX = nextX
                                    direction = -direction
                                }
                                drawPath(
                                    path = path,
                                    color = sqColor,
                                    style = Stroke(
                                        width = with(drawScope) { 1.5.dp.toPx() },
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                )
                            }
                            SquiggleStyle.Dotted -> {
                                drawLine(
                                    color = sqColor,
                                    start = Offset(sx, waveY),
                                    end = Offset(ex, waveY),
                                    strokeWidth = with(drawScope) { 1.5.dp.toPx() },
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                                )
                            }
                            SquiggleStyle.Solid, SquiggleStyle.None -> {
                                drawLine(
                                    color = sqColor,
                                    start = Offset(sx, waveY),
                                    end = Offset(ex, waveY),
                                    strokeWidth = with(drawScope) { 1.5.dp.toPx() }
                                )
                            }
                        }
                    }
                }
            }

            // 2c. Caret / Cursor
            if (state.isCursorBlinkingOn) {
                val curPLine = state.cursorPosition.line
                val curVLine = state.foldingModel.physicalToVisual(curPLine)
                val curY = curVLine * lineHeight - scrollY
                val lineText = state.buffer.getLine(curPLine)
                val clampedCol = state.cursorPosition.column.coerceIn(0, lineText.length)
                val curAnn = bufferToAnnotatedCol(curPLine, clampedCol)

                val layout = getOrCreateLineLayout(curPLine, state, activeTextStyle)
                val curLayoutLen = layout?.layoutInput?.text?.length ?: -1
                val charX = if (layout != null && curAnn in 0..curLayoutLen) {
                    layout.getHorizontalPosition(curAnn, usePrimaryDirection = true)
                } else {
                    clampedCol * charWidth
                }
                val curX = textStartX + charX - scrollX
                val caretHeight = layout?.size?.height?.toFloat() ?: (lineHeight * 0.85f)
                val caretTop = curY + (lineHeight - caretHeight) / 2f

                drawLine(
                    color = theme.cursorColor,
                    start = Offset(curX, caretTop),
                    end = Offset(curX, caretTop + caretHeight),
                    strokeWidth = with(drawScope) { 2.dp.toPx() }
                )
            }
        }

        // 3. Line Number, Gutter Items & Folding (pinned to left, drawn over scrolling content)
        if (gutterWidth > 0f) {
            drawScope.clipRect(left = 0f, top = 0f, right = gutterWidth, bottom = height) {
                // Background
                drawRect(
                    color = theme.gutterBackground,
                    topLeft = Offset.Zero,
                    size = Size(gutterWidth, height)
                )

                // Divider line
                drawLine(
                    color = theme.gutterText.copy(alpha = 0.25f),
                    start = Offset(gutterWidth - 1f, 0f),
                    end = Offset(gutterWidth - 1f, height),
                    strokeWidth = 1f
                )

                val hasItems = state.gutterManager.items.isNotEmpty()
                val itemAreaWidth = with(drawScope) { if (hasItems) 12.dp.toPx() else 6.dp.toPx() }
                val foldIconAreaWidth = with(drawScope) { if (showFoldingGutter) 12.dp.toPx() else 0f }

                for (vLine in firstVisibleVLine..lastVisibleVLine) {
                    val pLine = state.foldingModel.visualToPhysical(vLine)
                    val lineY = vLine * lineHeight - scrollY
                    val isCurrent = (pLine == state.cursorPosition.line)

                    // 3a. Gutter Items (breakpoints, bookmarks, custom indicators)
                    val items = state.gutterManager.getItemsForLine(pLine)
                    val itemBounds = Rect(
                        left = with(drawScope) { 2.dp.toPx() },
                        top = lineY,
                        right = itemAreaWidth,
                        bottom = lineY + lineHeight
                    )
                    for (item in items) {
                        if (item.backgroundColor != Color.Transparent) {
                            drawRect(
                                color = item.backgroundColor,
                                topLeft = Offset(0f, lineY),
                                size = Size(gutterWidth, lineHeight)
                            )
                        }
                        item.customDraw?.invoke(this, itemBounds)
                    }

                    // 3b. Line Number
                    if (showLineNumbers) {
                        val lineNumStr = (pLine + 1).toString()
                        val numLayout = textMeasurer.measure(
                            text = AnnotatedString(lineNumStr),
                            style = activeTextStyle.copy(
                                color = if (isCurrent) theme.gutterActiveText else theme.gutterText
                            )
                        )
                        val numX = gutterWidth - foldIconAreaWidth - numLayout.size.width - with(drawScope) { 3.dp.toPx() }
                        val numY = lineY + (lineHeight - numLayout.size.height.toFloat()) / 2f
                        drawText(
                            textLayoutResult = numLayout,
                            topLeft = Offset(numX, numY)
                        )
                    }

                    // 3c. Fold Chevron (downward chevron when expanded, right-facing chevron when collapsed)
                    if (showFoldingGutter) {
                        val foldRegion = state.foldingModel.getRegionStartingAt(pLine)
                        if (foldRegion != null) {
                            val iconCenterX = gutterWidth - (foldIconAreaWidth / 2f)
                            val iconCenterY = lineY + (lineHeight / 2f)
                            val chevronSize = with(drawScope) { 3.5.dp.toPx() }
                            val strokeWidth = with(drawScope) { 1.5.dp.toPx() }

                            val path = Path()
                            if (foldRegion.isCollapsed) {
                                // Right-facing chevron (>)
                                val armX = chevronSize * 0.7f
                                val armY = chevronSize
                                path.moveTo(iconCenterX - armX, iconCenterY - armY)
                                path.lineTo(iconCenterX + armX, iconCenterY)
                                path.lineTo(iconCenterX - armX, iconCenterY + armY)
                            } else {
                                // Downward chevron (v)
                                val armX = chevronSize
                                val armY = chevronSize * 0.7f
                                path.moveTo(iconCenterX - armX, iconCenterY - armY)
                                path.lineTo(iconCenterX, iconCenterY + armY)
                                path.lineTo(iconCenterX + armX, iconCenterY - armY)
                            }

                            drawPath(
                                path = path,
                                color = theme.foldChevronColor,
                                style = Stroke(
                                    width = strokeWidth,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    companion object {
        /**
         * Calculates leading indent spaces for a line, including empty/blank lines by
         * inferring the enclosing indentation level from surrounding non-blank lines.
         */
        internal fun getLineIndentSpaces(
            buffer: org.cosmicide.core.editor.model.TextBuffer,
            line: Int,
            tabSize: Int
        ): Int {
        val text = buffer.getLine(line)
        var spaces = 0
        var hasNonWhitespace = false
        for (ch in text) {
            if (ch == ' ') spaces++
            else if (ch == '\t') spaces += tabSize
            else {
                hasNonWhitespace = true
                break
            }
        }
        if (hasNonWhitespace) {
            return spaces
        }

        // Empty or purely whitespace line: infer indent from surrounding non-blank lines
        var prevSpaces = -1
        var prevOpensBlock = false
        for (p in (line - 1) downTo 0) {
            val prevText = buffer.getLine(p)
            val trimmed = prevText.trim()
            if (trimmed.isNotEmpty()) {
                var s = 0
                for (ch in prevText) {
                    if (ch == ' ') s++
                    else if (ch == '\t') s += tabSize
                    else break
                }
                prevSpaces = s
                prevOpensBlock = trimmed.endsWith('{') || trimmed.endsWith(':') ||
                        trimmed.endsWith('(') || trimmed.endsWith('[')
                break
            }
        }

        var nextSpaces = -1
        for (n in (line + 1) until buffer.lineCount) {
            val nextText = buffer.getLine(n)
            if (nextText.isNotBlank()) {
                var s = 0
                for (ch in nextText) {
                    if (ch == ' ') s++
                    else if (ch == '\t') s += tabSize
                    else break
                }
                nextSpaces = s
                break
            }
        }

        return when {
            prevSpaces >= 0 && nextSpaces >= 0 -> {
                val base = max(prevSpaces, nextSpaces)
                if (prevOpensBlock && prevSpaces == nextSpaces) {
                    prevSpaces + tabSize
                } else {
                    base
                }
            }
            prevSpaces >= 0 -> if (prevOpensBlock) prevSpaces + tabSize else prevSpaces
            nextSpaces >= 0 -> nextSpaces
            else -> 0
        }
    }
    }
}
