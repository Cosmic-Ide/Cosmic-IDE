/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.ui

import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.cosmicide.core.terminal.emulator.TerminalKeyEncoder
import kotlin.time.Duration.Companion.milliseconds

@Immutable
data class TerminalExtraKey(
    val label: String,
    val keyCode: Int? = null,
    val codePoint: Int? = null,
    val output: String? = null,
    val repeatOnHold: Boolean = false,
)

object TerminalDefaults {
    const val MIN_TEXT_SIZE_DP = 4
    const val MAX_TEXT_SIZE_DP = 40
    const val DEFAULT_SCROLLBACK_ROWS = 4000

    val DEFAULT_EXTRA_KEYS: List<TerminalExtraKey> = listOf(
        TerminalExtraKey("TAB", keyCode = KeyEvent.KEYCODE_TAB),
        TerminalExtraKey("/", codePoint = '/'.code),
        TerminalExtraKey("-", codePoint = '-'.code),
        TerminalExtraKey("|", codePoint = '|'.code),
        TerminalExtraKey("~", codePoint = '~'.code),
        TerminalExtraKey("HOME", keyCode = KeyEvent.KEYCODE_MOVE_HOME),
        TerminalExtraKey("END", keyCode = KeyEvent.KEYCODE_MOVE_END),
        TerminalExtraKey("PGUP", keyCode = KeyEvent.KEYCODE_PAGE_UP),
        TerminalExtraKey("PGDN", keyCode = KeyEvent.KEYCODE_PAGE_DOWN),
        TerminalExtraKey("INS", keyCode = KeyEvent.KEYCODE_INSERT),
        TerminalExtraKey("DEL", keyCode = KeyEvent.KEYCODE_FORWARD_DEL, repeatOnHold = true),
        TerminalExtraKey("BKSP", keyCode = KeyEvent.KEYCODE_DEL, repeatOnHold = true),
        TerminalExtraKey("UP", keyCode = KeyEvent.KEYCODE_DPAD_UP, repeatOnHold = true),
        TerminalExtraKey("DOWN", keyCode = KeyEvent.KEYCODE_DPAD_DOWN, repeatOnHold = true),
        TerminalExtraKey("LEFT", keyCode = KeyEvent.KEYCODE_DPAD_LEFT, repeatOnHold = true),
        TerminalExtraKey("RIGHT", keyCode = KeyEvent.KEYCODE_DPAD_RIGHT, repeatOnHold = true),
        TerminalExtraKey("ENTER", keyCode = KeyEvent.KEYCODE_ENTER),
        TerminalExtraKey("F1", keyCode = KeyEvent.KEYCODE_F1),
        TerminalExtraKey("F2", keyCode = KeyEvent.KEYCODE_F2),
        TerminalExtraKey("F3", keyCode = KeyEvent.KEYCODE_F3),
        TerminalExtraKey("F4", keyCode = KeyEvent.KEYCODE_F4),
    )
}

/**
 * Scrollable Material 3 accessory key bar bound directly to [TerminalState] with
 * sticky CTRL/ALT latches, hold-to-repeat navigation/delete keys, clipboard paste, and ^C interrupt.
 */
@Composable
fun TerminalExtraKeysBar(
    state: TerminalState?,
    modifier: Modifier = Modifier,
    onInterrupt: (() -> Unit)? = null,
    extraKeys: List<TerminalExtraKey> = TerminalDefaults.DEFAULT_EXTRA_KEYS,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val haptic = LocalHapticFeedback.current
    val currentState by rememberUpdatedState(state)
    val currentOnInterrupt by rememberUpdatedState(onInterrupt)

    fun send(extraKey: TerminalExtraKey) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val activeState = currentState ?: return

        when {
            extraKey.codePoint != null -> {
                activeState.sendCodePoint(extraKey.codePoint)
            }

            extraKey.keyCode != null -> {
                activeState.sendKeyCode(extraKey.keyCode)
            }

            extraKey.output != null -> {
                val ctrlDown = activeState.ctrlLatched
                val altDown = activeState.altLatched
                activeState.clearLatchedModifiers()
                activeState.scrollToBottom()
                activeState.markCursorActive()

                val bytes = when {
                    ctrlDown && extraKey.output.length == 1 -> {
                        val cp = extraKey.output.codePointAt(0)
                        TerminalKeyEncoder.encodeCodePoint(cp, ctrlPressed = true, altPressed = altDown)
                    }

                    altDown -> {
                        ("\u001B" + extraKey.output).toByteArray(Charsets.UTF_8)
                    }

                    else -> {
                        extraKey.output.toByteArray(Charsets.UTF_8)
                    }
                }
                activeState.inputSink.sendBytes(bytes)
            }
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = modifier
                .horizontalScroll(scrollState)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingContent != null) {
                leadingContent()
            }

            ExtraKeyButton(
                label = "ESC",
                selected = false,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    currentState?.clearLatchedModifiers()
                    currentState?.scrollToBottom()
                    currentState?.markCursorActive()
                    currentState?.inputSink?.sendText("\u001B")
                }
            )

            ExtraKeyButton(
                label = "CTRL",
                selected = state?.ctrlLatched == true,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val activeState = currentState ?: return@ExtraKeyButton
                    activeState.ctrlLatched = !activeState.ctrlLatched
                    if (activeState.ctrlLatched) activeState.altLatched = false
                }
            )

            ExtraKeyButton(
                label = "ALT",
                selected = state?.altLatched == true,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val activeState = currentState ?: return@ExtraKeyButton
                    activeState.altLatched = !activeState.altLatched
                    if (activeState.altLatched) activeState.ctrlLatched = false
                }
            )

            ExtraKeyButton(
                label = "^C",
                selected = false,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val activeState = currentState
                    activeState?.clearLatchedModifiers()
                    activeState?.scrollToBottom()
                    activeState?.markCursorActive()
                    activeState?.inputSink?.sendBytes(byteArrayOf(3))
                    currentOnInterrupt?.invoke()
                }
            )

            ExtraKeyButton(
                label = "PASTE",
                selected = false,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val activeState = currentState ?: return@ExtraKeyButton
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                    if (!text.isNullOrEmpty()) {
                        activeState.sendPaste(text)
                    }
                    activeState.clearLatchedModifiers()
                }
            )

            extraKeys.forEach { key ->
                ExtraKeyButton(
                    label = key.label,
                    selected = false,
                    repeatOnHold = key.repeatOnHold,
                    onClick = { send(key) }
                )
            }
        }
    }
}

@Composable
private fun ExtraKeyButton(
    label: String,
    selected: Boolean,
    repeatOnHold: Boolean = false,
    onClick: () -> Unit,
) {
    if (repeatOnHold) {
        RepeatableExtraKeyButton(label, selected, onClick)
        return
    }

    TextButton(
        onClick = onClick,
        modifier = Modifier
            .height(38.dp)
            .widthIn(min = 44.dp),
        colors = if (selected) {
            ButtonDefaults.textButtonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        } else {
            ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurface
            )
        },
        shapes = ButtonDefaults.shapes()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge
        )
    }
}

@Composable
private fun RepeatableExtraKeyButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val currentOnClick by rememberUpdatedState(onClick)

    Surface(
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            Color.Transparent
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .height(38.dp)
            .widthIn(min = 44.dp)
            .semantics {
                role = Role.Button
                onClick {
                    currentOnClick()
                    true
                }
            }
            .pointerInput(Unit) {
                coroutineScope repeatScope@{
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var repeated = false
                        val repeatJob = this@repeatScope.launch {
                            delay(400.milliseconds)
                            repeated = true
                            while (true) {
                                currentOnClick()
                                delay(70.milliseconds)
                            }
                        }

                        val released = waitForUpOrCancellation() != null
                        repeatJob.cancel()
                        if (released && !repeated) currentOnClick()
                    }
                }
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text = label, style = MaterialTheme.typography.labelLarge)
        }
    }
}
