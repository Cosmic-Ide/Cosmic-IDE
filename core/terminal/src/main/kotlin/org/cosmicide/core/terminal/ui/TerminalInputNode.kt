/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.ui

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.PlatformTextInputModifierNode
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.establishTextInputSession
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class TerminalImeRequester {
    internal var onRequestShow: ((SoftwareKeyboardController?) -> Unit)? = null

    fun requestShow(keyboardController: SoftwareKeyboardController? = null) {
        onRequestShow?.invoke(keyboardController)
    }
}

/**
 * Pure Compose modifier node connecting a terminal surface directly to Android's IME
 * (`PlatformTextInputModifierNode`) and hardware keyboard events without wrapping an Android `View`.
 */
internal fun Modifier.terminalInput(
    state: TerminalState,
    hostView: View,
    imeRequester: TerminalImeRequester,
    onFocusChanged: (Boolean) -> Unit
): Modifier = this.then(TerminalInputElement(state, hostView, imeRequester, onFocusChanged))

private data class TerminalInputElement(
    val state: TerminalState,
    val hostView: View,
    val imeRequester: TerminalImeRequester,
    val onFocusChanged: (Boolean) -> Unit
) : ModifierNodeElement<TerminalInputNode>() {

    override fun create(): TerminalInputNode =
        TerminalInputNode(state, hostView, imeRequester, onFocusChanged)

    override fun update(node: TerminalInputNode) {
        node.state = state
        node.hostView = hostView
        node.bindRequester(imeRequester)
        node.onFocusChanged = onFocusChanged
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "terminalInput"
    }
}

internal class TerminalInputNode(
    var state: TerminalState,
    var hostView: View,
    private var imeRequester: TerminalImeRequester,
    var onFocusChanged: (Boolean) -> Unit
) : Modifier.Node(),
    PlatformTextInputModifierNode,
    FocusEventModifierNode,
    KeyInputModifierNode {

    private var imeJob: Job? = null
    private var connectionCreatedInSession: Boolean = false

    override fun onAttach() {
        bindRequester(imeRequester)
    }

    fun bindRequester(requester: TerminalImeRequester) {
        if (imeRequester !== requester) {
            imeRequester.onRequestShow = null
            imeRequester = requester
        }
        requester.onRequestShow = { keyboardController ->
            requestShowKeyboard(keyboardController)
        }
    }

    fun openImeSession() {
        if (!isAttached) return
        imeJob?.cancel()
        connectionCreatedInSession = false
        imeJob = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            establishTextInputSession {
                startInputMethod { outAttrs ->
                    connectionCreatedInSession = true
                    configureEditorInfo(outAttrs)
                    TerminalInputConnection(hostView, state)
                }
            }
        }
    }

    private fun requestShowKeyboard(keyboardController: SoftwareKeyboardController?) {
        if (!isAttached) return
        val imm = hostView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val sessionReusable = imeJob?.isActive == true &&
            (!connectionCreatedInSession || imm?.isActive(hostView) != false)

        if (!sessionReusable) {
            openImeSession()
        }
        keyboardController?.show()
    }

    fun closeImeSession() {
        imeJob?.cancel()
        imeJob = null
        connectionCreatedInSession = false
    }

    override fun onDetach() {
        imeRequester.onRequestShow = null
        closeImeSession()
        if (state.isFocused) {
            state.isFocused = false
            onFocusChanged(false)
        }
    }

    override fun onFocusEvent(focusState: FocusState) {
        val focused = focusState.isFocused || focusState.hasFocus
        val changed = state.isFocused != focused
        state.isFocused = focused
        if (changed) {
            onFocusChanged(focused)
            state.sendFocusEvent(focused)
        }
        if (focused) {
            if (imeJob?.isActive != true) {
                openImeSession()
            }
        } else {
            closeImeSession()
        }
    }

    override fun onPreKeyEvent(event: ComposeKeyEvent): Boolean = false

    override fun onKeyEvent(event: ComposeKeyEvent): Boolean {
        val nativeEvent = event.nativeKeyEvent
        if (nativeEvent.action == KeyEvent.ACTION_DOWN) {
            if (nativeEvent.keyCode == KeyEvent.KEYCODE_BACK) {
                return false
            }
            if (state.handleHardwareKeyEvent(nativeEvent)) {
                return true
            }
        }
        return false
    }

    private fun configureEditorInfo(outAttrs: EditorInfo) {
        outAttrs.inputType = InputType.TYPE_NULL
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN
    }
}

private class TerminalInputConnection(
    targetView: View,
    private val state: TerminalState
) : BaseInputConnection(targetView, false) {

    private var composingText: String = ""

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        val str = text?.toString().orEmpty()
        applyComposingReplacement(str)
        composingText = ""
        return true
    }

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
        val str = text?.toString().orEmpty()
        applyComposingReplacement(str)
        composingText = str
        return true
    }

    override fun finishComposingText(): Boolean {
        composingText = ""
        return true
    }

    override fun setComposingRegion(start: Int, end: Int): Boolean = true

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (composingText.isNotEmpty()) {
            val drop = minOf(beforeLength, composingText.length)
            if (drop > 0) {
                repeat(drop) { state.sendKeyCode(KeyEvent.KEYCODE_DEL) }
                composingText = composingText.dropLast(drop)
            }
            val remaining = beforeLength - drop
            if (remaining > 0) {
                repeat(remaining) { state.sendKeyCode(KeyEvent.KEYCODE_DEL) }
            }
            return true
        }
        if (beforeLength > 0) {
            repeat(beforeLength) { state.sendKeyCode(KeyEvent.KEYCODE_DEL) }
        }
        return true
    }

    override fun sendKeyEvent(event: KeyEvent?): Boolean {
        val ev = event ?: return false
        if (ev.action == KeyEvent.ACTION_DOWN) {
            composingText = ""
            return state.handleHardwareKeyEvent(ev)
        }
        return super.sendKeyEvent(ev)
    }

    override fun performEditorAction(actionCode: Int): Boolean {
        if (actionCode == EditorInfo.IME_ACTION_UNSPECIFIED ||
            actionCode == EditorInfo.IME_ACTION_DONE ||
            actionCode == EditorInfo.IME_ACTION_GO ||
            actionCode == EditorInfo.IME_ACTION_SEND
        ) {
            composingText = ""
            state.sendKeyCode(KeyEvent.KEYCODE_ENTER)
            return true
        }
        return super.performEditorAction(actionCode)
    }

    private fun applyComposingReplacement(newText: String) {
        val old = composingText
        if (old.isEmpty()) {
            if (newText.isNotEmpty()) state.sendText(newText)
            return
        }

        var prefixLen = 0
        val minLen = minOf(old.length, newText.length)
        while (prefixLen < minLen && old[prefixLen] == newText[prefixLen]) {
            prefixLen++
        }
        if (prefixLen > 0 && Character.isHighSurrogate(old[prefixLen - 1])) {
            prefixLen--
        }

        val backspaces = old.codePointCount(prefixLen, old.length)
        repeat(backspaces) {
            state.sendKeyCode(KeyEvent.KEYCODE_DEL)
        }
        if (prefixLen < newText.length) {
            state.sendText(newText.substring(prefixLen))
        }
    }
}
