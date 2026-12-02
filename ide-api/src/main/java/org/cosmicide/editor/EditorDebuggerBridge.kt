/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.cosmicide.core.editor.gutter.GutterBreakpointListener
import org.cosmicide.core.editor.gutter.GutterBreakpointsShiftedListener
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.project.Project
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Typealias preserving binary/source compatibility after moving [EditorToolWindowProvider] to `org.cosmicide.ui`.
 */
typealias EditorToolWindowProvider = org.cosmicide.ui.EditorToolWindowProvider

/**
 * Typealias preserving binary/source compatibility after moving [EditorOverlayProvider] to `org.cosmicide.ui`.
 */
typealias EditorOverlayProvider = org.cosmicide.ui.EditorOverlayProvider

/**
 * Service contract abstracting debugger-editor coordination so plugins can consume debugger
 * integration via `IdeServices.DEBUGGER` instead of mutating a global singleton directly.
 */
interface EditorDebuggerService {
    val breakpointsFlow: StateFlow<Map<String, List<EditorBreakpointInfo>>>
    val executionPosition: StateFlow<EditorExecutionPosition?>
    val isDebugSessionActive: Boolean
    val isDebugSessionPaused: Boolean

    fun getBreakpoints(file: File): List<EditorBreakpointInfo>
    fun getAllBreakpoints(project: Project? = null): List<EditorBreakpointInfo>
    fun toggleBreakpoint(file: File, line: Int): Boolean
    fun setBreakpoint(
        file: File,
        line: Int,
        enabled: Boolean,
        condition: String? = null,
        hitCondition: String? = null,
        logMessage: String? = null,
        verified: Boolean = true
    )
    fun clearAllBreakpoints(project: Project? = null)
    fun addBreakpointListener(listener: EditorBreakpointListener): Disposable
    fun setExecutionPosition(position: EditorExecutionPosition?, navigateToLine: Boolean = true)
    fun clearExecutionPosition()
    fun navigateTo(file: File, line: Int, column: Int = 0)
    fun openToolWindowTab(tabId: String)
}

/**
 * Metadata for an editor line breakpoint (0-based [line] in editor, 1-based [dapLine] in DAP).
 */
data class EditorBreakpointInfo(
    val file: File,
    val line: Int,
    val condition: String? = null,
    val hitCondition: String? = null,
    val logMessage: String? = null,
    val verified: Boolean = true
) {
    val dapLine: Int
        get() = line + 1

    val isConditional: Boolean
        get() = !condition.isNullOrBlank() || !hitCondition.isNullOrBlank() || !logMessage.isNullOrBlank()
}

/**
 * Represents the current stopped execution position during a debug session.
 * [line] and [inlineValues] keys are 0-based editor line numbers.
 */
data class EditorExecutionPosition(
    val projectRoot: File? = null,
    val file: File,
    val line: Int,
    val column: Int = 0,
    val threadId: Int? = null,
    val frameName: String? = null,
    val inlineValues: Map<Int, String> = emptyMap()
) {
    val dapLine: Int
        get() = line + 1
}

fun interface EditorBreakpointListener {
    fun onBreakpointsChanged(file: File, breakpoints: List<EditorBreakpointInfo>)
}

/**
 * Central coordinator bridging Cosmic IDE's Compose CodeEditor with visual debugger plugins (DAP).
 * Synchronizes gutter breakpoints, stopped execution line highlighting, inline debug variable values,
 * code navigation, and bottom tool window debugger tabs.
 */
object EditorDebuggerBridge : EditorDebuggerService {

    private val editorStates = ConcurrentHashMap<String, WeakReference<EditorState>>()
    private val breakpointsByPath =
        ConcurrentHashMap<String, ConcurrentHashMap<Int, EditorBreakpointInfo>>()
    private val breakpointListeners = CopyOnWriteArrayList<EditorBreakpointListener>()

    private val _breakpointsFlow =
        MutableStateFlow<Map<String, List<EditorBreakpointInfo>>>(emptyMap())
    override val breakpointsFlow: StateFlow<Map<String, List<EditorBreakpointInfo>>> =
        _breakpointsFlow.asStateFlow()

    private val _breakpointsVersion = MutableStateFlow(0)
    val breakpointsVersion: StateFlow<Int> = _breakpointsVersion.asStateFlow()

    private val _executionPosition = MutableStateFlow<EditorExecutionPosition?>(null)
    override val executionPosition: StateFlow<EditorExecutionPosition?> = _executionPosition.asStateFlow()

    var activeProject by mutableStateOf<Project?>(null)
    var activeFile by mutableStateOf<File?>(null)

    override var isDebugSessionActive by mutableStateOf(false)
    override var isDebugSessionPaused by mutableStateOf(false)
    var debugStatusText by mutableStateOf<String?>(null)

    var onOpenToolWindowTab: ((String) -> Unit)? = null
    var onNavigateToLocation: ((File, Int, Int) -> Unit)? = null
    var onStartDebugging: ((Project, File?) -> Unit)? = null

    private fun canonicalKey(file: File): String =
        runCatching { file.canonicalFile.absolutePath }.getOrElse { file.absolutePath }

    fun attachEditor(file: File, state: EditorState, project: Project? = null): Disposable {
        val key = canonicalKey(file)
        editorStates[key] = WeakReference(state)
        if (project != null) {
            activeProject = project
        }

        // Sync existing breakpoints for this file into the editor gutter
        syncGutterForFile(file, state)

        // Sync execution line highlight & inline values if paused in this file
        val currentExec = _executionPosition.value
        if (currentExec != null && canonicalKey(currentExec.file) == key) {
            state.setDebugExecutionState(currentExec.line, currentExec.inlineValues)
        } else {
            state.setDebugExecutionState(null, emptyMap())
        }

        val bpListener = GutterBreakpointListener { line, enabled ->
            val fileMap = breakpointsByPath.getOrPut(key) { ConcurrentHashMap() }
            if (enabled) {
                val existing = fileMap[line]
                fileMap[line] = existing ?: EditorBreakpointInfo(file = file, line = line)
            } else {
                fileMap.remove(line)
            }
            if (fileMap.isEmpty()) {
                breakpointsByPath.remove(key)
            }
            publishBreakpointChanges(file)
        }

        val shiftedListener = GutterBreakpointsShiftedListener { activeLines ->
            val oldMap = breakpointsByPath[key]
            val newMap = ConcurrentHashMap<Int, EditorBreakpointInfo>()
            for (line in activeLines) {
                val existing = oldMap?.get(line)
                newMap[line] =
                    existing?.copy(line = line) ?: EditorBreakpointInfo(file = file, line = line)
            }
            if (newMap.isEmpty()) {
                breakpointsByPath.remove(key)
            } else {
                breakpointsByPath[key] = newMap
            }
            publishBreakpointChanges(file)
        }

        state.gutterManager.addBreakpointListener(bpListener)
        state.gutterManager.addBreakpointsShiftedListener(shiftedListener)

        return Disposable {
            state.gutterManager.removeBreakpointListener(bpListener)
            state.gutterManager.removeBreakpointsShiftedListener(shiftedListener)
            val currentRef = editorStates[key]
            if (currentRef?.get() === state) {
                editorStates.remove(key)
            }
        }
    }

    override fun getBreakpoints(file: File): List<EditorBreakpointInfo> {
        val key = canonicalKey(file)
        return breakpointsByPath[key]?.values?.sortedBy { it.line } ?: emptyList()
    }

    override fun getAllBreakpoints(project: Project?): List<EditorBreakpointInfo> {
        val rootPath = project?.root?.let { canonicalKey(it) }
        return breakpointsByPath.values
            .flatMap { it.values }
            .filter { bp ->
                rootPath == null || canonicalKey(bp.file).startsWith(rootPath)
            }
            .sortedWith(compareBy({ it.file.absolutePath }, { it.line }))
    }

    override fun toggleBreakpoint(file: File, line: Int): Boolean {
        val key = canonicalKey(file)
        val fileMap = breakpointsByPath.getOrPut(key) { ConcurrentHashMap() }
        val added = if (fileMap.containsKey(line)) {
            fileMap.remove(line)
            if (fileMap.isEmpty()) breakpointsByPath.remove(key)
            false
        } else {
            fileMap[line] = EditorBreakpointInfo(file = file, line = line)
            true
        }
        syncGutterForFile(file)
        publishBreakpointChanges(file)
        return added
    }

    override fun setBreakpoint(
        file: File,
        line: Int,
        enabled: Boolean,
        condition: String?,
        hitCondition: String?,
        logMessage: String?,
        verified: Boolean
    ) {
        val key = canonicalKey(file)
        val fileMap = breakpointsByPath.getOrPut(key) { ConcurrentHashMap() }
        if (enabled) {
            fileMap[line] = EditorBreakpointInfo(
                file = file,
                line = line,
                condition = condition?.takeIf { it.isNotBlank() },
                hitCondition = hitCondition?.takeIf { it.isNotBlank() },
                logMessage = logMessage?.takeIf { it.isNotBlank() },
                verified = verified
            )
        } else {
            fileMap.remove(line)
            if (fileMap.isEmpty()) breakpointsByPath.remove(key)
        }
        syncGutterForFile(file)
        publishBreakpointChanges(file)
    }

    fun updateVerifiedLines(file: File, verifiedLines: Set<Int>) {
        val key = canonicalKey(file)
        val fileMap = breakpointsByPath[key] ?: return
        for ((line, info) in ArrayList(fileMap.entries)) {
            fileMap[line] = info.copy(verified = line in verifiedLines)
        }
        syncGutterForFile(file)
        updateFlowsOnly()
    }

    override fun clearAllBreakpoints(project: Project?) {
        val rootPath = project?.root?.let { canonicalKey(it) }
        val affectedFiles = mutableListOf<File>()
        for ((key, map) in ArrayList(breakpointsByPath.entries)) {
            if (rootPath == null || key.startsWith(rootPath)) {
                val sampleFile = map.values.firstOrNull()?.file ?: File(key)
                affectedFiles.add(sampleFile)
                breakpointsByPath.remove(key)
            }
        }
        for (file in affectedFiles) {
            syncGutterForFile(file)
            for (listener in breakpointListeners) {
                listener.onBreakpointsChanged(file, emptyList())
            }
        }
        updateFlowsOnly()
    }

    override fun addBreakpointListener(listener: EditorBreakpointListener): Disposable {
        if (!breakpointListeners.contains(listener)) {
            breakpointListeners.add(listener)
        }
        return Disposable {
            breakpointListeners.remove(listener)
        }
    }

    override fun setExecutionPosition(position: EditorExecutionPosition?, navigateToLine: Boolean) {
        val previous = _executionPosition.value
        _executionPosition.value = position
        isDebugSessionPaused = position != null

        runOnMainThread {
            if (previous != null) {
                val prevKey = canonicalKey(previous.file)
                val newKey = position?.let { canonicalKey(it.file) }
                if (prevKey != newKey) {
                    editorStates[prevKey]?.get()?.setDebugExecutionState(null, emptyMap())
                }
            }
            if (position != null) {
                val key = canonicalKey(position.file)
                editorStates[key]?.get()?.let { state ->
                    state.setDebugExecutionState(position.line, position.inlineValues)
                    if (navigateToLine) {
                        state.scrollToPosition(
                            TextPosition(
                                position.line.coerceAtLeast(0),
                                position.column.coerceAtLeast(0)
                            ),
                            center = true
                        )
                    }
                }
                if (navigateToLine && position.file.exists()) {
                    navigateTo(position.file, position.line, position.column)
                }
            }
        }
    }

    override fun clearExecutionPosition() {
        setExecutionPosition(null, navigateToLine = false)
    }

    override fun navigateTo(file: File, line: Int, column: Int) {
        runOnMainThread {
            onNavigateToLocation?.invoke(file, line.coerceAtLeast(0), column.coerceAtLeast(0))
        }
    }

    override fun openToolWindowTab(tabId: String) {
        runOnMainThread {
            onOpenToolWindowTab?.invoke(tabId)
        }
    }

    fun getCursorLine(file: File? = activeFile): Int? {
        val target = file ?: return null
        return editorStates[canonicalKey(target)]?.get()?.cursorPosition?.line
    }

    fun getSelectedText(file: File? = activeFile): String? {
        val target = file ?: return null
        return editorStates[canonicalKey(target)]?.get()?.selectedText?.takeIf { it.isNotBlank() }
    }

    fun getFileLines(file: File): List<String> {
        val state = editorStates[canonicalKey(file)]?.get()
        if (state != null) {
            return (0 until state.buffer.lineCount).map { state.buffer.getLine(it) }
        }
        return runCatching { file.readLines() }.getOrDefault(emptyList())
    }

    private fun syncGutterForFile(file: File, explicitState: EditorState? = null) {
        val key = canonicalKey(file)
        val state = explicitState ?: editorStates[key]?.get() ?: return
        val bps = breakpointsByPath[key]?.values?.toList() ?: emptyList()
        val lines = bps.map { it.line }.toSet()
        val verified = bps.filter { it.verified }.map { it.line }.toSet()
        val conditional = bps.filter { it.isConditional }.map { it.line }.toSet()
        runOnMainThread {
            state.gutterManager.setBreakpointLines(
                lines = lines,
                verifiedLines = verified,
                conditionalLines = conditional
            )
        }
    }

    private fun publishBreakpointChanges(file: File) {
        updateFlowsOnly()
        val list = getBreakpoints(file)
        for (listener in breakpointListeners) {
            listener.onBreakpointsChanged(file, list)
        }
    }

    private fun updateFlowsOnly() {
        val snapshot = breakpointsByPath.entries.associate { (k, v) ->
            k to v.values.sortedBy { it.line }
        }
        _breakpointsFlow.value = snapshot
        _breakpointsVersion.value = _breakpointsVersion.value + 1
    }

    private fun runOnMainThread(action: () -> Unit) {
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
        if (mainLooper != null && Looper.myLooper() != mainLooper) {
            Handler(mainLooper).post(action)
        } else {
            action()
        }
    }
}
