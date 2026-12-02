package org.cosmicide.core.editor.span

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextBufferListener
import org.cosmicide.core.editor.model.TextChangeEvent
import org.cosmicide.core.editor.model.TextRange

/**
 * High-performance line-bucketed span manager for syntax highlighting, diagnostics,
 * search highlights, and decorations.
 */
class SpanManager(
    private val buffer: TextBuffer
) : TextBufferListener {

    private val lock = Any()

    // Maps physicalLine -> sorted List<Span>
    private val lineMap = HashMap<Int, MutableList<Span>>()
    private val listeners = mutableListOf<SpanManagerListener>()

    /** Compose-observable version counter incremented on every span mutation. */
    var version by mutableIntStateOf(0)
        private set

    init {
        buffer.addListener(this)
    }

    fun addListener(listener: SpanManagerListener) {
        synchronized(lock) {
            if (!listeners.contains(listener)) listeners.add(listener)
        }
    }

    fun removeListener(listener: SpanManagerListener) {
        synchronized(lock) {
            listeners.remove(listener)
        }
    }

    fun getSpansForLine(line: Int): List<Span> {
        synchronized(lock) {
            return lineMap[line]?.toList() ?: emptyList()
        }
    }

    fun setLineSpans(line: Int, spans: List<Span>) {
        synchronized(lock) {
            if (spans.isEmpty()) {
                lineMap.remove(line)
            } else {
                lineMap[line] = ArrayList(spans.sorted())
            }
        }
        notifyChanged()
    }

    /**
     * Atomically updates spans of a specific priority on a single line.
     */
    fun setLinePrioritySpans(line: Int, priority: Int, newSpans: List<Span>) {
        synchronized(lock) {
            val list = lineMap[line]
            if (list != null) {
                list.removeAll { it.priority == priority }
                list.addAll(newSpans)
                list.sort()
                if (list.isEmpty()) {
                    lineMap.remove(line)
                }
            } else if (newSpans.isNotEmpty()) {
                val newList = ArrayList(newSpans)
                newList.sort()
                lineMap[line] = newList
            }
        }
        notifyChanged()
    }

    fun addSpan(line: Int, span: Span) {
        synchronized(lock) {
            val list = lineMap.getOrPut(line) { ArrayList() }
            list.add(span)
            list.sort()
        }
        notifyChanged()
    }

    /**
     * Adds a span across arbitrary lines by splitting it into single-line spans for O(1) line lookups.
     */
    fun addRangeSpan(range: TextRange, style: SpanStyle, priority: Int = 0) {
        val norm = range.normalized
        synchronized(lock) {
            if (norm.start.line == norm.end.line) {
                addSpanLocked(norm.start.line, Span(norm.start.column, norm.end.column, style, priority))
            } else {
                // First line
                val firstLineLen = buffer.getLineLength(norm.start.line)
                addSpanLocked(norm.start.line, Span(norm.start.column, firstLineLen, style, priority))

                // Intermediate lines
                for (line in (norm.start.line + 1) until norm.end.line) {
                    val len = buffer.getLineLength(line)
                    if (len > 0) {
                        addSpanLocked(line, Span(0, len, style, priority))
                    }
                }

                // End line
                if (norm.end.column > 0) {
                    addSpanLocked(norm.end.line, Span(0, norm.end.column, style, priority))
                }
            }
        }
        notifyChanged()
    }

    private fun addSpanLocked(line: Int, span: Span) {
        val list = lineMap.getOrPut(line) { ArrayList() }
        list.add(span)
        list.sort()
    }

    fun clear() {
        synchronized(lock) {
            lineMap.clear()
        }
        notifyChanged()
    }

    fun clearLine(line: Int) {
        synchronized(lock) {
            lineMap.remove(line)
        }
        notifyChanged()
    }

    fun clearSpansWithPriority(priority: Int) {
        var changed = false
        synchronized(lock) {
            val keys = ArrayList(lineMap.keys)
            for (line in keys) {
                val list = lineMap[line] ?: continue
                if (list.removeAll { it.priority == priority }) {
                    changed = true
                    if (list.isEmpty()) {
                        lineMap.remove(line)
                    }
                }
            }
        }
        if (changed) notifyChanged()
    }

    /**
     * Atomically replaces all spans of a specific priority with the given line-to-spans map.
     * Preserves spans of other priorities (e.g. diagnostics, highlights) and emits a single change notification.
     */
    fun setPrioritySpans(priority: Int, spansByLine: Map<Int, List<Span>>) {
        synchronized(lock) {
            val keys = ArrayList(lineMap.keys)
            for (line in keys) {
                val list = lineMap[line] ?: continue
                list.removeAll { it.priority == priority }
                if (list.isEmpty()) {
                    lineMap.remove(line)
                }
            }
            for ((line, spans) in spansByLine) {
                if (spans.isEmpty()) continue
                val list = lineMap.getOrPut(line) { ArrayList() }
                list.addAll(spans)
                list.sort()
            }
        }
        notifyChanged()
    }

    override fun onContentChanged(event: TextChangeEvent) {
        val lineDelta = event.lineDelta
        if (lineDelta == 0) return

        val editLine = event.oldRange.start.line
        val oldEndLine = event.oldRange.end.line
        val newEndLine = event.newRange.end.line

        synchronized(lock) {
            // Collect existing entries
            val oldEntries = ArrayList(lineMap.entries)
            lineMap.clear()

            for (entry in oldEntries) {
                val line = entry.key
                val spans = entry.value

                when {
                    line < editLine -> {
                        lineMap[line] = spans
                    }
                    line in editLine..oldEndLine -> {
                        // Lines replaced/deleted: if multi-line replace, keep only for first line if relevant
                        if (line == editLine && newEndLine >= editLine) {
                            lineMap[line] = spans
                        }
                    }
                    else -> {
                        // Lines after: shift by lineDelta
                        val shiftedLine = line + lineDelta
                        if (shiftedLine >= 0) {
                            lineMap[shiftedLine] = spans
                        }
                    }
                }
            }
        }

        notifyChanged()
    }

    private fun notifyChanged() {
        version++
        val snapshot = synchronized(lock) { listeners.toList() }
        for (listener in snapshot) {
            listener.onSpansChanged()
        }
    }
}

fun interface SpanManagerListener {
    fun onSpansChanged()
}
