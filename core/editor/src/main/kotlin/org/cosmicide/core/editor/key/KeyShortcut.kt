package org.cosmicide.core.editor.key

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key

/**
 * Represents a key shortcut combination (key code + modifier flags).
 */
data class KeyShortcut(
    val key: Key,
    val isCtrl: Boolean = false,
    val isShift: Boolean = false,
    val isAlt: Boolean = false,
    val isMeta: Boolean = false
) {
    /**
     * Checks whether this shortcut matches the given key and modifier combination.
     */
    fun matches(
        key: Key,
        isCtrl: Boolean = false,
        isShift: Boolean = false,
        isAlt: Boolean = false,
        isMeta: Boolean = false
    ): Boolean {
        if (this.key != key) return false
        val ctrlOrMeta = isCtrl || isMeta
        val expectedCtrlOrMeta = this.isCtrl || this.isMeta
        if (ctrlOrMeta != expectedCtrlOrMeta) return false
        if (isShift != this.isShift) return false
        if (isAlt != this.isAlt) return false
        return true
    }

    /**
     * Checks whether this shortcut matches the given Compose [KeyEvent].
     */
    fun matches(event: KeyEvent): Boolean {
        return runCatching {
            matches(
                key = event.key,
                isCtrl = event.isCtrlPressed,
                isShift = event.isShiftPressed,
                isAlt = event.isAltPressed,
                isMeta = event.isMetaPressed
            )
        }.getOrDefault(false)
    }

    companion object {
        fun ctrl(key: Key) = KeyShortcut(key, isCtrl = true)
        fun ctrlShift(key: Key) = KeyShortcut(key, isCtrl = true, isShift = true)
        fun alt(key: Key) = KeyShortcut(key, isAlt = true)
        fun altShift(key: Key) = KeyShortcut(key, isAlt = true, isShift = true)
        fun shift(key: Key) = KeyShortcut(key, isShift = true)
        fun plain(key: Key) = KeyShortcut(key)
    }
}
