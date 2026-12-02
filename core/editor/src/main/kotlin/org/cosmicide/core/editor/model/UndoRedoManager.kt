package org.cosmicide.core.editor.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.ArrayDeque

/**
 * Manages undo and redo stacks with smart edit batching for continuous typing.
 */
class UndoRedoManager(
    private val buffer: TextBuffer,
    val maxHistory: Int = 200
) : TextBufferListener {

    private val undoStack = ArrayDeque<EditBatch>()
    private val redoStack = ArrayDeque<EditBatch>()

    private var currentBatch: EditBatch? = null
    private var isApplyingUndoRedo = false

    var canUndo by mutableStateOf(false)
        private set

    var canRedo by mutableStateOf(false)
        private set

    init {
        buffer.addListener(this)
    }

    private fun updateFlags() {
        canUndo = currentBatch != null || undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }

    override fun onContentChanged(event: TextChangeEvent) {
        if (isApplyingUndoRedo) return

        val now = System.currentTimeMillis()
        val batch = currentBatch

        // Check if we can append to current typing batch
        if (batch != null && batch.canMerge(event, now)) {
            batch.add(event)
        } else {
            flushBatch()
            val newBatch = EditBatch(event.oldRange.start, now)
            newBatch.add(event)
            currentBatch = newBatch
        }

        redoStack.clear()
        updateFlags()
    }

    fun flushBatch() {
        val batch = currentBatch ?: return
        if (batch.events.isNotEmpty()) {
            undoStack.addLast(batch)
            if (undoStack.size > maxHistory) {
                undoStack.removeFirst()
            }
        }
        currentBatch = null
        updateFlags()
    }

    /**
     * Reverts the most recent edit batch. Returns the target cursor [TextPosition].
     */
    fun undo(): TextPosition? {
        flushBatch()
        if (undoStack.isEmpty()) return null

        val batch = undoStack.removeLast()
        isApplyingUndoRedo = true
        var targetPos: TextPosition? = null

        try {
            // Revert events in reverse order
            for (i in batch.events.indices.reversed()) {
                val event = batch.events[i]
                targetPos = buffer.replace(event.newRange, event.oldText)
            }
            redoStack.addLast(batch)
        } finally {
            isApplyingUndoRedo = false
            updateFlags()
        }

        return batch.cursorBefore
    }

    /**
     * Re-applies the most recent undone batch. Returns the target cursor [TextPosition].
     */
    fun redo(): TextPosition? {
        if (redoStack.isEmpty()) return null

        val batch = redoStack.removeLast()
        isApplyingUndoRedo = true
        var targetPos: TextPosition? = null

        try {
            for (event in batch.events) {
                targetPos = buffer.replace(event.oldRange, event.newText)
            }
            undoStack.addLast(batch)
        } finally {
            isApplyingUndoRedo = false
            updateFlags()
        }

        return targetPos
    }

    fun clear() {
        currentBatch = null
        undoStack.clear()
        redoStack.clear()
        updateFlags()
    }

    private class EditBatch(
        val cursorBefore: TextPosition,
        var lastEditTime: Long
    ) {
        val events = ArrayList<TextChangeEvent>()

        fun add(event: TextChangeEvent) {
            events.add(event)
            lastEditTime = System.currentTimeMillis()
        }

        fun canMerge(event: TextChangeEvent, time: Long): Boolean {
            if (time - lastEditTime > 600L) return false
            if (events.isEmpty()) return true

            val last = events.last()
            // If single character insert following the previous insert
            val isContinuousTyping = last.newText.length == 1 &&
                    event.newText.length == 1 &&
                    !last.newText.contains('\n') &&
                    !event.newText.contains('\n') &&
                    event.oldRange.isCollapsed &&
                    last.newRange.end == event.oldRange.start

            // Or single character backspace/delete
            val isContinuousDelete = last.newText.isEmpty() &&
                    event.newText.isEmpty() &&
                    last.oldText.length == 1 &&
                    event.oldText.length == 1

            return isContinuousTyping || isContinuousDelete
        }
    }
}
