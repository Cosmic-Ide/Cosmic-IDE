package org.cosmicide.core.editor.ui

import androidx.compose.ui.geometry.CornerRadius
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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle as ComposeSpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.inlay.InlayHintKind
import org.cosmicide.core.editor.inlay.InlayHintSpan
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
    var useLigatures: Boolean = true
    val lineInlayMaps = HashMap<Int, LineInlayMap>()
    val lineLayoutCache: MutableMap<Int, androidx.compose.ui.text.TextLayoutResult> =
        object : LinkedHashMap<Int, androidx.compose.ui.text.TextLayoutResult>(256, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Int, androidx.compose.ui.text.TextLayoutResult>?,
            ): Boolean {
                val shouldEvict = size > MAX_LINE_LAYOUT_CACHE_SIZE
                if (shouldEvict && eldest != null) {
                    lineInlayMaps.remove(eldest.key)
                }
                return shouldEvict
            }
        }
    private val lineNumberLayoutCache =
        object : LinkedHashMap<Int, androidx.compose.ui.text.TextLayoutResult>(256, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Int, androidx.compose.ui.text.TextLayoutResult>?,
            ): Boolean = size > MAX_LINE_NUMBER_CACHE_SIZE
        }
    private var cachedGutterNormalStyle: androidx.compose.ui.text.TextStyle? = null
    private var cachedGutterActiveStyle: androidx.compose.ui.text.TextStyle? = null

    private var lastContentVersion = -1
    private var lastSpanVersion = -1
    private var lastFoldingVersion = -1
    private var lastFontSize: androidx.compose.ui.unit.TextUnit = 0.sp
    private var lastFontFamily: androidx.compose.ui.text.font.FontFamily? = null
    private var lastUseLigatures = true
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
            fontFeatureSettings = if (useLigatures) null else "liga 0, calt 0",
        )
    }

    fun getOrCreateLineLayout(
        pLine: Int,
        state: EditorState,
        activeTextStyle: androidx.compose.ui.text.TextStyle = getActiveTextStyle(state),
    ): androidx.compose.ui.text.TextLayoutResult? {
        if (lastInlayHintsVersion != state.inlayHintManager.version) {
            lineLayoutCache.clear()
            lineInlayMaps.clear()
            lastInlayHintsVersion = state.inlayHintManager.version
        } else {
            lineLayoutCache[pLine]?.let { return it }
        }

        if (state.buffer.getLineLength(pLine) == 0) return null
        val lineText = state.buffer.getLine(pLine)
        val hints = state.inlayHintManager.getHintsForLine(pLine).sortedBy { it.position.column }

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
                val hintSpans = ArrayList<InlayHintSpan>(hints.size)
                val innerPadStyle = ComposeSpanStyle(fontSize = (activeTextStyle.fontSize.value * 0.55f).sp)
                val outerGapStyle = ComposeSpanStyle(fontSize = (activeTextStyle.fontSize.value * 0.35f).sp)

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

                    val trimmedLabel = hint.label.trim()
                    if (trimmedLabel.isEmpty()) continue

                    val needsOuterLeft = hint.paddingLeft || hint.label.startsWith(" ") ||
                        (targetCol > 0 && !lineText[targetCol - 1].isWhitespace() && lineText[targetCol - 1] !in "([{")
                    val needsOuterRight = hint.paddingRight || hint.label.endsWith(" ") ||
                        (targetCol < lineText.length && !lineText[targetCol].isWhitespace() && lineText[targetCol] !in ")]},;:")

                    if (needsOuterLeft) {
                        val gapStart = length
                        append(" ")
                        addStyle(outerGapStyle, gapStart, length)
                        annToBuf.add(targetCol)
                    }

                    val pillStart = length
                    val padLStart = length
                    append(" ")
                    addStyle(innerPadStyle, padLStart, length)
                    annToBuf.add(targetCol)

                    val textStart = length
                    append(trimmedLabel)
                    val textEnd = length
                    for (i in textStart until textEnd) {
                        annToBuf.add(targetCol)
                    }
                    addStyle(
                        style = ComposeSpanStyle(
                            color = theme.text.copy(alpha = 0.88f),
                            fontSize = (activeTextStyle.fontSize.value * 0.86f).sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                            baselineShift = androidx.compose.ui.text.style.BaselineShift(0.04f)
                        ),
                        start = textStart,
                        end = textEnd
                    )

                    val padRStart = length
                    append(" ")
                    addStyle(innerPadStyle, padRStart, length)
                    annToBuf.add(targetCol)
                    val pillEnd = length

                    hintSpans.add(InlayHintSpan(start = pillStart, end = pillEnd, kind = hint.kind))

                    if (needsOuterRight) {
                        val gapStart = length
                        append(" ")
                        addStyle(outerGapStyle, gapStart, length)
                        annToBuf.add(targetCol)
                    }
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

                lineInlayMaps[pLine] = LineInlayMap(bufToAnn, annToBuf.toIntArray(), hintSpans)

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
            val itemAreaWidth = if (showLineNumbers || hasGutterItems) 12.dp.toPx() else 0f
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
        tabSize: Int = 4,
        showBracketMatching: Boolean = true,
        showScrollbar: Boolean = true,
        showNonPrintable: Boolean = false,
        showCursor: Boolean = true,
        highlightCurrentLine: Boolean = true,
        relativeLineNumbers: Boolean = false,
        printMarginColumn: Int = 0,
        zoomScale: Float = 1f,
    ) {
        val safeScale = zoomScale.coerceAtLeast(0.01f)
        if (safeScale != 1f) {
            drawScope.scale(scale = safeScale, pivot = Offset.Zero) {
                drawContent(
                    drawScope = this,
                    width = drawScope.size.width / safeScale,
                    height = drawScope.size.height / safeScale,
                    state = state,
                    metrics = metrics,
                    gutterWidth = gutterWidth,
                    showLineNumbers = showLineNumbers,
                    showFoldingGutter = showFoldingGutter,
                    showIndentGuides = showIndentGuides,
                    tabSize = tabSize,
                    showBracketMatching = showBracketMatching,
                    showScrollbar = showScrollbar,
                    showNonPrintable = showNonPrintable,
                    showCursor = showCursor,
                    highlightCurrentLine = highlightCurrentLine,
                    relativeLineNumbers = relativeLineNumbers,
                    printMarginColumn = printMarginColumn
                )
            }
        } else {
            drawContent(
                drawScope = drawScope,
                width = drawScope.size.width,
                height = drawScope.size.height,
                state = state,
                metrics = metrics,
                gutterWidth = gutterWidth,
                showLineNumbers = showLineNumbers,
                showFoldingGutter = showFoldingGutter,
                showIndentGuides = showIndentGuides,
                tabSize = tabSize,
                showBracketMatching = showBracketMatching,
                showScrollbar = showScrollbar,
                showNonPrintable = showNonPrintable,
                showCursor = showCursor,
                highlightCurrentLine = highlightCurrentLine,
                relativeLineNumbers = relativeLineNumbers,
                printMarginColumn = printMarginColumn
            )
        }
    }

    private fun drawContent(
        drawScope: DrawScope,
        width: Float,
        height: Float,
        state: EditorState,
        metrics: LineMetrics,
        gutterWidth: Float,
        showLineNumbers: Boolean,
        showFoldingGutter: Boolean,
        showIndentGuides: Boolean,
        tabSize: Int,
        showBracketMatching: Boolean,
        showScrollbar: Boolean,
        showNonPrintable: Boolean,
        showCursor: Boolean,
        highlightCurrentLine: Boolean,
        relativeLineNumbers: Boolean,
        printMarginColumn: Int,
    ) {

        val lineHeight = metrics.lineHeight
        val charWidth = metrics.charWidth
        val scrollY = state.scrollY
        val scrollX = state.scrollX

        // Invalidate layout cache whenever document content, spans, folding, font, theme, or hints change
        val typographyOrThemeChanged = lastFontSize != state.fontSize ||
            lastFontFamily != state.fontFamily ||
            lastUseLigatures != useLigatures ||
            lastTheme != theme
        if (typographyOrThemeChanged) {
            lineNumberLayoutCache.clear()
            cachedGutterNormalStyle = null
            cachedGutterActiveStyle = null
        }
        if (typographyOrThemeChanged ||
            lastContentVersion != state.contentVersion ||
            lastSpanVersion != state.spanManager.version ||
            lastFoldingVersion != state.foldingModel.version ||
            lastInlayHintsVersion != state.inlayHintManager.version
        ) {
            lineLayoutCache.clear()
            lineInlayMaps.clear()
            lastContentVersion = state.contentVersion
            lastSpanVersion = state.spanManager.version
            lastFoldingVersion = state.foldingModel.version
            lastFontSize = state.fontSize
            lastFontFamily = state.fontFamily
            lastUseLigatures = useLigatures
            lastInlayHintsVersion = state.inlayHintManager.version
            lastTheme = theme
        }

        // 1. Fill entire editor background
        drawScope.drawRect(
            color = theme.background,
            topLeft = Offset.Zero,
            size = Size(width, height)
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
            if (highlightCurrentLine) {
                val cursorVLine = state.foldingModel.physicalToVisual(state.cursorPosition.line)
                val cursorY = (cursorVLine * lineHeight) - scrollY
                if (cursorY + lineHeight >= 0 && cursorY <= height) {
                    drawRect(
                        color = theme.currentLineBackground,
                        topLeft = Offset(gutterWidth, cursorY),
                        size = Size(width - gutterWidth, lineHeight)
                    )
                }
            }

            if (printMarginColumn > 0) {
                val marginX = textStartX + printMarginColumn * charWidth - scrollX
                if (marginX in gutterWidth..width) {
                    drawLine(
                        color = theme.gutterText.copy(alpha = 0.22f),
                        start = Offset(marginX, 0f),
                        end = Offset(marginX, height),
                        strokeWidth = 1f
                    )
                }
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

            // 2b. Draw visible lines (selection, bracket matches, text, spans, squiggles)
            val sel = state.selection.normalized
            val hasSelection = !sel.isCollapsed
            val matchedBrackets = if (showBracketMatching && !hasSelection) {
                org.cosmicide.core.editor.model.BracketMatcher.findMatchingPair(state.buffer, state.cursorPosition)
            } else null

            for (vLine in firstVisibleVLine..lastVisibleVLine) {
                val pLine = state.foldingModel.visualToPhysical(vLine)
                val lineY = vLine * lineHeight - scrollY
                val lineText = state.buffer.getLine(pLine)

                // 1. Measure and cache line layout
                val textLayout = getOrCreateLineLayout(pLine, state, activeTextStyle)

                // 1b. Bracket matching highlights
                val textLayoutLen = textLayout?.layoutInput?.text?.length ?: -1
                if (matchedBrackets != null) {
                    val (b1, b2) = matchedBrackets
                    for (bPos in arrayOf(b1, b2)) {
                        if (bPos.line == pLine && bPos.column in lineText.indices) {
                            val bAnn = bufferToAnnotatedCol(pLine, bPos.column)
                            val bEndAnn = bufferToAnnotatedCol(pLine, bPos.column + 1)
                            val bx1 = if (textLayout != null && bAnn in 0..textLayoutLen) {
                                textLayout.getHorizontalPosition(bAnn, usePrimaryDirection = true)
                            } else bPos.column * charWidth
                            val bx2 = if (textLayout != null && bEndAnn in 0..textLayoutLen) {
                                textLayout.getHorizontalPosition(bEndAnn, usePrimaryDirection = true)
                            } else (bPos.column + 1) * charWidth
                            val rectLeft = textStartX + bx1 - scrollX
                            val rectWidth = max(charWidth, bx2 - bx1)
                            drawRect(
                                color = theme.bracketMatchColor.copy(alpha = 0.45f),
                                topLeft = Offset(rectLeft, lineY),
                                size = Size(rectWidth, lineHeight)
                            )
                            drawRect(
                                color = theme.foldChevronColor.copy(alpha = 0.7f),
                                topLeft = Offset(rectLeft, lineY),
                                size = Size(rectWidth, lineHeight),
                                style = Stroke(width = with(drawScope) { 1.dp.toPx() })
                            )
                        }
                    }
                }

                // 2. Indent guides (consistent across tabs, spaces, and blank lines)
                if (showIndentGuides && tabSize > 0) {
                    val spaces = getLineIndentSpaces(state.buffer, pLine, tabSize)
                    val indentLevel = spaces / tabSize
                    val indentStepPx = tabSize * metrics.spaceWidth
                    for (level in 1 until indentLevel) {
                        val guideX = textStartX + (level * indentStepPx) - scrollX
                        if (guideX > gutterWidth && guideX < width) {
                            drawLine(
                                color = theme.indentGuideColor,
                                start = Offset(guideX, lineY),
                                end = Offset(guideX, lineY + lineHeight),
                                strokeWidth = with(drawScope) { 1.dp.toPx() }
                            )
                        }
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

                // 2b. Inlay hint rounded container badges
                val inlayMap = lineInlayMaps[pLine]
                if (textLayout != null && inlayMap != null && inlayMap.hintSpans.isNotEmpty()) {
                    val vInset = max(
                        1f,
                        ((lineHeight - textLayout.size.height.toFloat()) / 2f) + with(drawScope) { 0.5.dp.toPx() }
                    ).coerceAtMost(lineHeight * 0.16f)
                    val pillTop = lineY + vInset
                    val pillHeight = max(1f, lineHeight - (vInset * 2f))
                    val cornerRadiusPx = with(drawScope) { 4.dp.toPx() }.coerceAtMost(pillHeight * 0.45f)
                    val borderWidth = with(drawScope) { 0.75.dp.toPx() }

                    for (hintSpan in inlayMap.hintSpans) {
                        if (hintSpan.start in 0..textLayoutLen && hintSpan.end in (hintSpan.start + 1)..textLayoutLen) {
                            val hx1 = textLayout.getHorizontalPosition(hintSpan.start, usePrimaryDirection = true)
                            val hx2 = textLayout.getHorizontalPosition(hintSpan.end, usePrimaryDirection = true)
                            val pillLeft = textStartX + hx1 - scrollX
                            val pillWidth = max(0f, hx2 - hx1)
                            if (pillWidth > 0f && pillLeft + pillWidth >= gutterWidth && pillLeft <= width) {
                                val (fillColor, borderColor) = when (hintSpan.kind) {
                                    InlayHintKind.Type -> theme.foldChevronColor.copy(alpha = 0.16f) to
                                        theme.foldChevronColor.copy(alpha = 0.40f)
                                    InlayHintKind.Parameter, InlayHintKind.Other -> theme.gutterText.copy(alpha = 0.24f) to
                                        theme.gutterText.copy(alpha = 0.45f)
                                }
                                drawRoundRect(
                                    color = fillColor,
                                    topLeft = Offset(pillLeft, pillTop),
                                    size = Size(pillWidth, pillHeight),
                                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                                )
                                drawRoundRect(
                                    color = borderColor,
                                    topLeft = Offset(pillLeft, pillTop),
                                    size = Size(pillWidth, pillHeight),
                                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                                    style = Stroke(width = borderWidth)
                                )
                            }
                        }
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

                // 3a. Non-printable whitespace markers (space dots & tab arrows)
                if (showNonPrintable && lineText.isNotEmpty()) {
                    val markerColor = theme.gutterText.copy(alpha = 0.45f)
                    val dotRadius = with(drawScope) { 1.1.dp.toPx() }
                    val midY = lineY + lineHeight / 2f
                    for (col in lineText.indices) {
                        val ch = lineText[col]
                        if (ch == ' ' || ch == '\t') {
                            val ann = bufferToAnnotatedCol(pLine, col)
                            val cx = textStartX + (if (textLayout != null && ann in 0..textLayoutLen) {
                                textLayout.getHorizontalPosition(ann, usePrimaryDirection = true)
                            } else {
                                col * charWidth
                            }) - scrollX
                            if (cx + charWidth < gutterWidth || cx > width) continue
                            if (ch == ' ') {
                                drawCircle(
                                    color = markerColor,
                                    radius = dotRadius,
                                    center = Offset(cx + charWidth * 0.5f, midY)
                                )
                            } else {
                                val arrowEnd = cx + charWidth * 0.8f
                                drawLine(
                                    color = markerColor,
                                    start = Offset(cx + 2f, midY),
                                    end = Offset(arrowEnd, midY),
                                    strokeWidth = with(drawScope) { 1.dp.toPx() }
                                )
                            }
                        }
                    }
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
            if (showCursor && state.isCursorBlinkingOn) {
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
                val itemAreaWidth = with(drawScope) { if (showLineNumbers || hasItems) 12.dp.toPx() else 0f }
                val foldIconAreaWidth = with(drawScope) { if (showFoldingGutter) 12.dp.toPx() else 0f }
                val normalGutterStyle = cachedGutterNormalStyle ?: activeTextStyle.copy(
                    color = theme.gutterText
                ).also { cachedGutterNormalStyle = it }
                val activeGutterStyle = cachedGutterActiveStyle ?: activeTextStyle.copy(
                    color = theme.gutterActiveText
                ).also { cachedGutterActiveStyle = it }
                val numberRightMarginPx = with(drawScope) { 3.dp.toPx() }

                for (vLine in firstVisibleVLine..lastVisibleVLine) {
                    val pLine = state.foldingModel.visualToPhysical(vLine)
                    val lineY = vLine * lineHeight - scrollY
                    val isCurrent = highlightCurrentLine && (pLine == state.cursorPosition.line)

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
                        val displayNumber = if (relativeLineNumbers && pLine != state.cursorPosition.line) {
                            kotlin.math.abs(pLine - state.cursorPosition.line)
                        } else {
                            pLine + 1
                        }
                        val numLayout = if (isCurrent) {
                            textMeasurer.measure(
                                text = AnnotatedString(displayNumber.toString()),
                                style = activeGutterStyle
                            )
                        } else {
                            lineNumberLayoutCache.getOrPut(displayNumber) {
                                textMeasurer.measure(
                                    text = AnnotatedString(displayNumber.toString()),
                                    style = normalGutterStyle
                                )
                            }
                        }
                        val numX = gutterWidth - foldIconAreaWidth - numLayout.size.width - numberRightMarginPx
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

        // 4. Vertical Scrollbar Thumb
        if (showScrollbar) {
            val totalHeight = totalVisualLines * lineHeight
            if (totalHeight > height && height > 0f) {
                val trackPadding = with(drawScope) { 3.dp.toPx() }
                val thumbWidth = with(drawScope) { 4.dp.toPx() }
                val minThumbHeight = with(drawScope) { 28.dp.toPx() }
                val visibleRatio = (height / totalHeight).coerceIn(0.05f, 1f)
                val thumbHeight = max(minThumbHeight, height * visibleRatio)
                val maxScroll = max(1f, totalHeight - height)
                val scrollFraction = (scrollY / maxScroll).coerceIn(0f, 1f)
                val thumbTop = scrollFraction * (height - thumbHeight)
                drawScope.drawRoundRect(
                    color = theme.gutterText.copy(alpha = 0.45f),
                    topLeft = Offset(width - thumbWidth - trackPadding, thumbTop),
                    size = Size(thumbWidth, thumbHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(thumbWidth / 2f, thumbWidth / 2f)
                )
            }
        }
    }

    companion object {
        private const val MAX_LINE_LAYOUT_CACHE_SIZE = 320
        private const val MAX_LINE_NUMBER_CACHE_SIZE = 512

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
        var prevClosesBlock = false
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
                prevClosesBlock = trimmed.endsWith('}')
                break
            }
        }

        var nextSpaces = -1
        var nextClosesBlock = false
        for (n in (line + 1) until buffer.lineCount) {
            val nextText = buffer.getLine(n)
            val trimmed = nextText.trim()
            if (trimmed.isNotEmpty()) {
                var s = 0
                for (ch in nextText) {
                    if (ch == ' ') s++
                    else if (ch == '\t') s += tabSize
                    else break
                }
                nextSpaces = s
                nextClosesBlock = trimmed.startsWith('}')
                break
            }
        }

        return when {
            prevSpaces >= 0 && nextSpaces >= 0 -> {
                val base = if (prevClosesBlock && !nextClosesBlock) {
                    minOf(prevSpaces, nextSpaces)
                } else {
                    max(prevSpaces, nextSpaces)
                }
                if (prevOpensBlock && prevSpaces == nextSpaces) {
                    prevSpaces + tabSize
                } else {
                    base
                }
            }
            prevSpaces >= 0 -> if (prevOpensBlock) prevSpaces + tabSize else if (prevClosesBlock) (prevSpaces - tabSize).coerceAtLeast(0) else prevSpaces
            nextSpaces >= 0 -> nextSpaces
            else -> 0
        }
    }
    }
}
