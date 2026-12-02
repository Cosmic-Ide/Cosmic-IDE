package org.cosmicide.core.editor.folding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextBufferListener
import org.cosmicide.core.editor.model.TextChangeEvent
import java.util.Collections
import kotlin.math.max

/**
 * High-performance folding model that manages code fold regions and maintains
 * an efficient physical-to-visual line coordinate mapper.
 */
class FoldingModel(
    private val buffer: TextBuffer
) : TextBufferListener {

    private val allRegions = ArrayList<FoldRegion>()
    private val listeners = mutableListOf<FoldingModelListener>()

    /** Compose-observable version counter incremented whenever regions or fold states change. */
    var version by mutableIntStateOf(0)
        private set

    // Top-level active collapsed intervals [startLine, endLine], sorted by startLine
    private val activeCollapsedIntervals = ArrayList<CollapsedInterval>()

    init {
        buffer.addListener(this)
    }

    val regions: List<FoldRegion>
        get() = allRegions

    val visualLineCount: Int
        get() {
            val physicalCount = buffer.lineCount
            if (activeCollapsedIntervals.isEmpty()) return physicalCount
            var hidden = 0
            for (interval in activeCollapsedIntervals) {
                hidden += (interval.endLine - interval.startLine)
            }
            return max(1, physicalCount - hidden)
        }

    fun addListener(listener: FoldingModelListener) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: FoldingModelListener) {
        listeners.remove(listener)
    }

    fun setRegions(newRegions: List<FoldRegion>) {
        allRegions.clear()
        allRegions.addAll(newRegions.sorted())
        rebuildCollapsedIntervals()
        notifyChanged()
    }

    fun addRegion(region: FoldRegion) {
        allRegions.add(region)
        allRegions.sort()
        if (region.isCollapsed) {
            rebuildCollapsedIntervals()
        }
        notifyChanged()
    }

    fun toggleFold(startLine: Int): Boolean {
        val idx = allRegions.indexOfFirst { it.startLine == startLine }
        if (idx < 0) return false

        val old = allRegions[idx]
        allRegions[idx] = old.copy(isCollapsed = !old.isCollapsed)
        rebuildCollapsedIntervals()
        notifyChanged()
        return true
    }

    fun setFolded(startLine: Int, collapsed: Boolean): Boolean {
        val idx = allRegions.indexOfFirst { it.startLine == startLine }
        if (idx < 0) return false

        val old = allRegions[idx]
        if (old.isCollapsed == collapsed) return false

        allRegions[idx] = old.copy(isCollapsed = collapsed)
        rebuildCollapsedIntervals()
        notifyChanged()
        return true
    }

    fun collapseAll() {
        for (i in allRegions.indices) {
            allRegions[i] = allRegions[i].copy(isCollapsed = true)
        }
        rebuildCollapsedIntervals()
        notifyChanged()
    }

    fun expandAll() {
        for (i in allRegions.indices) {
            allRegions[i] = allRegions[i].copy(isCollapsed = false)
        }
        rebuildCollapsedIntervals()
        notifyChanged()
    }

    fun getRegionStartingAt(line: Int): FoldRegion? {
        return allRegions.firstOrNull { it.startLine == line }
    }

    fun isLineFolded(startLine: Int): Boolean {
        return allRegions.any { it.startLine == startLine && it.isCollapsed }
    }

    fun isPhysicalLineHidden(physicalLine: Int): Boolean {
        if (activeCollapsedIntervals.isEmpty()) return false
        val idx = findIntervalIndex(physicalLine)
        if (idx >= 0) {
            val interval = activeCollapsedIntervals[idx]
            return physicalLine in (interval.startLine + 1)..interval.endLine
        }
        return false
    }

    /**
     * Converts a 0-based visual line index to its corresponding physical line index.
     */
    fun visualToPhysical(visualLine: Int): Int {
        if (activeCollapsedIntervals.isEmpty()) {
            return visualLine.coerceIn(0, (buffer.lineCount - 1).coerceAtLeast(0))
        }

        var low = 0
        var high = buffer.lineCount - 1
        var result = visualLine

        while (low <= high) {
            val mid = (low + high) ushr 1
            val v = physicalToVisual(mid)
            if (v == visualLine) {
                // If mid is in hidden portion of a collapsed interval, move up to startLine
                val intervalIdx = findIntervalIndex(mid)
                if (intervalIdx >= 0) {
                    val interval = activeCollapsedIntervals[intervalIdx]
                    if (mid in (interval.startLine + 1)..interval.endLine) {
                        result = interval.startLine
                        high = mid - 1
                        continue
                    }
                }
                result = mid
                high = mid - 1 // find first occurrence
            } else if (v < visualLine) {
                low = mid + 1
            } else {
                high = mid - 1
            }
        }

        return result.coerceIn(0, (buffer.lineCount - 1).coerceAtLeast(0))
    }

    /**
     * Converts a 0-based physical line index to its visual line index.
     * If [physicalLine] is hidden inside a collapsed region, returns the visual line
     * of that region's startLine.
     */
    fun physicalToVisual(physicalLine: Int): Int {
        if (activeCollapsedIntervals.isEmpty()) {
            return physicalLine.coerceIn(0, (buffer.lineCount - 1).coerceAtLeast(0))
        }

        val clampedLine = physicalLine.coerceIn(0, (buffer.lineCount - 1).coerceAtLeast(0))
        var hiddenBefore = 0

        for (interval in activeCollapsedIntervals) {
            if (clampedLine <= interval.startLine) {
                break
            } else if (clampedLine <= interval.endLine) {
                // Inside hidden range: map to visual line of startLine
                return interval.startLine - hiddenBefore
            } else {
                hiddenBefore += (interval.endLine - interval.startLine)
            }
        }

        return clampedLine - hiddenBefore
    }

    private fun rebuildCollapsedIntervals() {
        activeCollapsedIntervals.clear()

        // Extract non-overlapping top-level collapsed intervals
        var currentEnd = -1
        for (region in allRegions) {
            if (!region.isCollapsed) continue

            if (region.startLine > currentEnd) {
                activeCollapsedIntervals.add(CollapsedInterval(region.startLine, region.endLine))
                currentEnd = region.endLine
            } else if (region.endLine > currentEnd) {
                // Merged/extended
                val last = activeCollapsedIntervals.last()
                activeCollapsedIntervals[activeCollapsedIntervals.lastIndex] = last.copy(endLine = region.endLine)
                currentEnd = region.endLine
            }
        }
    }

    private fun findIntervalIndex(physicalLine: Int): Int {
        var low = 0
        var high = activeCollapsedIntervals.lastIndex

        while (low <= high) {
            val mid = (low + high) ushr 1
            val interval = activeCollapsedIntervals[mid]
            if (physicalLine < interval.startLine) {
                high = mid - 1
            } else if (physicalLine > interval.endLine) {
                low = mid + 1
            } else {
                return mid
            }
        }
        return -1
    }

    override fun onContentChanged(event: TextChangeEvent) {
        val lineDelta = event.lineDelta
        if (lineDelta == 0) return

        val editLine = event.oldRange.start.line
        val updated = ArrayList<FoldRegion>()

        for (region in allRegions) {
            when {
                region.endLine < editLine -> updated.add(region)
                region.startLine >= editLine -> {
                    val newStart = (region.startLine + lineDelta).coerceAtLeast(0)
                    val newEnd = (region.endLine + lineDelta).coerceAtLeast(newStart + 1)
                    updated.add(region.copy(startLine = newStart, endLine = newEnd))
                }
                else -> {
                    // Edit spans inside the fold region
                    val newEnd = (region.endLine + lineDelta).coerceAtLeast(region.startLine + 1)
                    updated.add(region.copy(endLine = newEnd))
                }
            }
        }

        allRegions.clear()
        allRegions.addAll(updated)
        rebuildCollapsedIntervals()
        notifyChanged()
    }

    private fun notifyChanged() {
        version++
        for (listener in listeners) {
            listener.onFoldingChanged()
        }
    }

    private data class CollapsedInterval(
        val startLine: Int,
        val endLine: Int
    )
}

fun interface FoldingModelListener {
    fun onFoldingChanged()
}
