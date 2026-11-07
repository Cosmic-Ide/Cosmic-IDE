/*
 * Cosmic IDE - An Android-based extensible modern IDE
 * Copyright (C) 2026 Cosmic IDE Open Source Project
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import io.github.rosemoe.sora.event.ClickEvent
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.EditorMotionEvent
import io.github.rosemoe.sora.event.SideIconClickEvent
import io.github.rosemoe.sora.event.SubscriptionReceipt
import io.github.rosemoe.sora.lang.styling.ExtraStylesProvider
import io.github.rosemoe.sora.lang.styling.line.LineSideIcon
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.text.batchEdit
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.lsp4j.FoldingRange
import org.eclipse.lsp4j.FoldingRangeKind
import kotlin.time.Duration.Companion.milliseconds

/**
 * Coordinates semantic and syntactic code folding in the Sora [CodeEditor].
 *
 * Provides:
 * 1. Gutter line info panel folding chevrons (expand [▼] and collapse [▶]) for foldable blocks.
 * 2. Tap-to-toggle folding on gutter chevrons, line numbers, or folded badges in the editor text.
 * 3. Robust syntactic detection of imports, comments, docstrings, and code blocks as a zero-latency
 *    layer that complements language server folding ranges.
 * 4. Document-saving protection so folded placeholders never contaminate disk files or build tools.
 */
class LspFoldingRangeCoordinator(
    private val codeEditor: CodeEditor,
    private val lspEditor: LspEditor? = null
) {

    data class FoldedRegionRecord(
        val startLine: Int,
        val startColumn: Int,
        val endLine: Int,
        val endColumn: Int,
        val originalText: String,
        val placeholder: String,
        val kind: String?
    )

    var isFoldingInternalUpdate: Boolean = false
        private set

    private var contentReceipt: SubscriptionReceipt<*>? = null
    private var clickReceipt: SubscriptionReceipt<*>? = null
    private var sideIconReceipt: SubscriptionReceipt<*>? = null
    private var queryJob: Job? = null
    private var cachedFoldingRanges: List<FoldingRange> = emptyList()
    private val activeFoldedRegions = mutableMapOf<Int, FoldedRegionRecord>()

    private val extraStylesProvider = ExtraStylesProvider { line, styles ->
        val record = activeFoldedRegions[line]
        val chevronColor = getChevronColor()
        val dp = codeEditor.dpUnit.coerceAtLeast(1f)

        if (record != null) {
            // Currently folded block -> show right-pointing collapsed chevron ▶
            styles.add(
                LineSideIcon(
                    line,
                    FoldingChevronDrawable(isFolded = true, color = chevronColor, dpUnit = dp)
                )
            )
        } else {
            // Check if line is the start of an available foldable range
            val hasFoldableRange =
                cachedFoldingRanges.any { it.startLine == line && it.startLine < it.endLine }
            if (hasFoldableRange) {
                // Foldable block -> show down-pointing expanded chevron ▼
                styles.add(
                    LineSideIcon(
                        line,
                        FoldingChevronDrawable(isFolded = false, color = chevronColor, dpUnit = dp)
                    )
                )
            }
        }
    }

    fun start() {
        codeEditor.extraStylesProviders.add(extraStylesProvider)

        contentReceipt = codeEditor.subscribeAlways<ContentChangeEvent> { event ->
            if (!isFoldingInternalUpdate && event.action != ContentChangeEvent.ACTION_SET_NEW_TEXT && !event.isCausedByUndoManager) {
                scheduleQuery()
            }
        }

        // Tap on gutter chevron icon
        sideIconReceipt = codeEditor.subscribeAlways<SideIconClickEvent> { event ->
            val line = event.clickedIcon.line
            if (canToggleFoldAt(line)) {
                toggleFold(line)
                event.intercept()
            }
        }

        // Tap on line number in gutter or on folded placeholder in text
        clickReceipt = codeEditor.subscribeAlways<ClickEvent> { event ->
            val line = event.line
            if (event.motionRegion == EditorMotionEvent.REGION_SIDE_ICON || event.motionRegion == EditorMotionEvent.REGION_LINE_NUMBER) {
                if (canToggleFoldAt(line)) {
                    toggleFold(line)
                    event.intercept()
                    return@subscribeAlways
                }
            }

            // Clicked inside folded line placeholder -> expand it immediately
            if (isLineFolded(line)) {
                unfoldRange(line)
                event.intercept()
            }
        }

        scheduleQuery()
    }

    private fun scheduleQuery() {
        queryJob?.cancel()
        val scope =
            lspEditor?.coroutineScope ?: kotlinx.coroutines.CoroutineScope(Dispatchers.Default)
        queryJob = scope.launch(Dispatchers.IO) {
            delay(300.milliseconds)
            val lspRanges = if (lspEditor != null) {
                runCatching { LspNavigationService.queryFoldingRanges(lspEditor) }.getOrDefault(
                    emptyList()
                )
            } else emptyList()

            val syntacticRanges = withContext(Dispatchers.Main) {
                SyntacticFoldingProvider.computeFoldingRanges(codeEditor.text)
            }

            val merged = mergeFoldingRanges(lspRanges, syntacticRanges)
            withContext(Dispatchers.Main) {
                cachedFoldingRanges = merged
                codeEditor.postInLifecycle { codeEditor.invalidate() }
            }
        }
    }

    private fun mergeFoldingRanges(
        lspRanges: List<FoldingRange>,
        syntacticRanges: List<FoldingRange>
    ): List<FoldingRange> {
        val result = mutableListOf<FoldingRange>()

        // Add LSP ranges with fallback kind inference from syntactic ranges
        for (lspRange in lspRanges) {
            val matchingSyn = syntacticRanges.firstOrNull {
                it.startLine == lspRange.startLine && it.endLine == lspRange.endLine
            }
            if (lspRange.kind.isNullOrBlank() && matchingSyn?.kind != null) {
                lspRange.kind = matchingSyn.kind
            }
            result.add(lspRange)
        }

        // Add syntactic ranges not covered by LSP ranges (e.g. imports, docstrings, comments)
        for (synRange in syntacticRanges) {
            val alreadyPresent =
                result.any { it.startLine == synRange.startLine && it.endLine == synRange.endLine }
            if (!alreadyPresent) {
                result.add(synRange)
            }
        }

        return result.distinctBy { Pair(it.startLine, it.endLine) }
            .sortedWith(compareBy({ it.startLine }, { it.endLine }))
    }

    fun getFoldingRanges(): List<FoldingRange> = cachedFoldingRanges

    fun getFoldedRegions(): Map<Int, FoldedRegionRecord> = activeFoldedRegions.toMap()

    fun isLineFolded(line: Int): Boolean = activeFoldedRegions.containsKey(line)

    fun hasActiveFolds(): Boolean = activeFoldedRegions.isNotEmpty()

    fun canToggleFoldAt(line: Int): Boolean {
        return isLineFolded(line) || cachedFoldingRanges.any { it.startLine == line && it.startLine < it.endLine }
    }

    fun getFoldingRangeAt(line: Int): FoldingRange? {
        return cachedFoldingRanges.firstOrNull { it.startLine == line }
            ?: cachedFoldingRanges.firstOrNull { line in it.startLine..it.endLine }
    }

    fun foldRange(range: FoldingRange): Boolean {
        if (range.startLine >= range.endLine) return false
        if (activeFoldedRegions.containsKey(range.startLine)) return false

        val content = codeEditor.text
        if (range.startLine < 0 || range.endLine >= content.lineCount) return false

        val startLine = range.startLine
        val endLine = range.endLine

        val (startIndex, endIndex, placeholder) = calculateFoldIndicesAndPlaceholder(content, range)
        if (startIndex >= endIndex) return false

        val originalText = content.subSequence(startIndex, endIndex).toString()

        isFoldingInternalUpdate = true
        try {
            content.batchEdit {
                content.replace(startIndex, endIndex, placeholder)
            }
        } finally {
            isFoldingInternalUpdate = false
        }

        activeFoldedRegions[startLine] = FoldedRegionRecord(
            startLine = startLine,
            startColumn = 0,
            endLine = endLine,
            endColumn = 0,
            originalText = originalText,
            placeholder = placeholder,
            kind = range.kind
        )

        codeEditor.postInLifecycle { codeEditor.invalidate() }
        return true
    }

    private fun calculateFoldIndicesAndPlaceholder(
        content: io.github.rosemoe.sora.text.Content,
        range: FoldingRange
    ): Triple<Int, Int, String> {
        val startLine = range.startLine
        val endLine = range.endLine
        val lineSpan = endLine - startLine + 1
        val firstLineText = content.getLine(startLine).toString()

        val placeholder: String
        val startIndex: Int
        val endIndex: Int

        when (range.kind) {
            FoldingRangeKind.Imports -> {
                // Keep the first import statement intact and fold subsequent import lines
                placeholder = " ⋯ ($lineSpan imports) ⋯"
                val startCol = content.getColumnCount(startLine)
                startIndex = content.getCharIndex(startLine, startCol)
                val endCol = content.getColumnCount(endLine)
                endIndex = content.getCharIndex(endLine, endCol)
            }

            FoldingRangeKind.Comment -> {
                val trimmed = firstLineText.trim()
                if (trimmed.startsWith("\"\"\"") || trimmed.startsWith("'''")) {
                    val quote = if (trimmed.startsWith("\"\"\"")) "\"\"\"" else "'''"
                    placeholder = " ⋯ ($lineSpan comment lines) ⋯ $quote"
                    val quoteIdx = firstLineText.indexOf(quote) + 3
                    startIndex = content.getCharIndex(startLine, quoteIdx)
                    val endCol = content.getColumnCount(endLine)
                    endIndex = content.getCharIndex(endLine, endCol)
                } else if (trimmed.startsWith("/*")) {
                    placeholder = " ⋯ ($lineSpan comment lines) ⋯ */"
                    val slashIdx = firstLineText.indexOf("/*") + 2
                    startIndex = content.getCharIndex(startLine, slashIdx)
                    val endCol = content.getColumnCount(endLine)
                    endIndex = content.getCharIndex(endLine, endCol)
                } else {
                    placeholder = " ⋯ ($lineSpan comment lines) ⋯"
                    val startCol = content.getColumnCount(startLine)
                    startIndex = content.getCharIndex(startLine, startCol)
                    val endCol = content.getColumnCount(endLine)
                    endIndex = content.getCharIndex(endLine, endCol)
                }
            }

            else -> {
                // Code block (function, class, brace) -> collapse lines after header line
                val trimmed = firstLineText.trim()
                placeholder = if (trimmed.endsWith("{")) {
                    " ⋯ ($lineSpan lines) ⋯ }"
                } else {
                    " ⋯ ($lineSpan lines) ⋯"
                }
                val startCol = content.getColumnCount(startLine)
                startIndex = content.getCharIndex(startLine, startCol)
                val endCol = content.getColumnCount(endLine)
                endIndex = content.getCharIndex(endLine, endCol)
            }
        }

        return Triple(startIndex, endIndex, placeholder)
    }

    fun unfoldRange(startLine: Int): Boolean {
        val record = activeFoldedRegions.remove(startLine) ?: return false
        val content = codeEditor.text
        if (record.startLine < 0 || record.startLine >= content.lineCount) return false

        val fullText = content.toString()
        val placeholderIdx = fullText.indexOf(record.placeholder)
        if (placeholderIdx < 0) return false

        isFoldingInternalUpdate = true
        try {
            content.batchEdit {
                content.replace(
                    placeholderIdx,
                    placeholderIdx + record.placeholder.length,
                    record.originalText
                )
            }
        } finally {
            isFoldingInternalUpdate = false
        }

        codeEditor.postInLifecycle { codeEditor.invalidate() }
        return true
    }

    fun toggleFold(line: Int): Boolean {
        return if (isLineFolded(line)) {
            unfoldRange(line)
        } else {
            val range = cachedFoldingRanges.firstOrNull { it.startLine == line }
                ?: getFoldingRangeAt(line)
                ?: return false
            foldRange(range)
        }
    }

    fun foldImports(): Int {
        var count = 0
        val importRanges =
            cachedFoldingRanges.filter { it.kind == FoldingRangeKind.Imports }.reversed()
        for (range in importRanges) {
            if (foldRange(range)) count++
        }
        return count
    }

    fun foldComments(): Int {
        var count = 0
        val commentRanges =
            cachedFoldingRanges.filter { it.kind == FoldingRangeKind.Comment }.reversed()
        for (range in commentRanges) {
            if (foldRange(range)) count++
        }
        return count
    }

    fun foldAll(): Int {
        var count = 0
        val allRanges = cachedFoldingRanges.reversed()
        for (range in allRanges) {
            if (foldRange(range)) count++
        }
        return count
    }

    fun unfoldAll(): Int {
        val keys = activeFoldedRegions.keys.toList().sortedDescending()
        var count = 0
        for (k in keys) {
            if (unfoldRange(k)) count++
        }
        return count
    }

    /**
     * Reconstructs the complete, clean source code with all folded placeholders substituted
     * back to their original text. Safe to use for compilation, LSP indexing, and saving to disk.
     */
    fun getCleanText(): String {
        var currentText = codeEditor.text.toString()
        if (activeFoldedRegions.isEmpty()) return currentText

        for (record in activeFoldedRegions.values) {
            currentText = currentText.replace(record.placeholder, record.originalText)
        }
        return currentText
    }

    private fun getChevronColor(): Int {
        val scheme = codeEditor.colorScheme
        val color = scheme.getColor(EditorColorScheme.LINE_NUMBER_CURRENT)
        return if (color != 0) color else Color.GRAY
    }

    fun dispose() {
        unfoldAll()
        codeEditor.extraStylesProviders.remove(extraStylesProvider)
        queryJob?.cancel()
        contentReceipt?.unsubscribe()
        contentReceipt = null
        clickReceipt?.unsubscribe()
        clickReceipt = null
        sideIconReceipt?.unsubscribe()
        sideIconReceipt = null
        cachedFoldingRanges = emptyList()
        activeFoldedRegions.clear()
    }
}

/**
 * Custom vector drawable for gutter folding chevrons.
 *
 * Renders:
 * - [isFolded] = true  -> [▶] (Right-pointing chevron indicating collapsed content)
 * - [isFolded] = false -> [▼] (Down-pointing chevron indicating expandable content)
 */
class FoldingChevronDrawable(
    var isFolded: Boolean,
    var color: Int,
    private val dpUnit: Float = 2f
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * dpUnit
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0 || h <= 0) return

        val cx = b.left + w / 2f
        val cy = b.top + h / 2f
        val size = minOf(w, h) * 0.38f

        path.reset()
        if (isFolded) {
            // Right-pointing chevron ▶
            val left = cx - size * 0.35f
            val right = cx + size * 0.45f
            val top = cy - size * 0.55f
            val bottom = cy + size * 0.55f
            path.moveTo(left, top)
            path.lineTo(right, cy)
            path.lineTo(left, bottom)
        } else {
            // Down-pointing chevron ▼
            val left = cx - size * 0.55f
            val right = cx + size * 0.55f
            val top = cy - size * 0.35f
            val bottom = cy + size * 0.45f
            path.moveTo(left, top)
            path.lineTo(cx, bottom)
            path.lineTo(right, top)
        }

        paint.color = color
        canvas.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
