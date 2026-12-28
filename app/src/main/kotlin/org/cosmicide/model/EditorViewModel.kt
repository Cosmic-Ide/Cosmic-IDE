/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.common.Prefs
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.state.EditorState
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class EditorDocument(
    val file: File,
    val content: String,
    val savedContentHash: Int = content.editorContentHash()
) {
    val isDirty: Boolean
        get() = content.editorContentHash() != savedContentHash

    fun withContent(newContent: String): EditorDocument {
        return if (newContent == content) this else copy(content = newContent)
    }

    fun markSaved(): EditorDocument {
        return copy(savedContentHash = content.editorContentHash())
    }
}

class EditorViewModel(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val autoSaveDelayMs: Long = DEFAULT_AUTO_SAVE_DELAY_MS,
    private val isAutoSaveEnabled: () -> Boolean = {
        runCatching { Prefs.autoSaveEnabled }.getOrDefault(true)
    },
    private val autoSaveDelayMsProvider: () -> Long = { autoSaveDelayMs },
    private val trimTrailingWhitespace: () -> Boolean = {
        runCatching { Prefs.trimTrailingWhitespaceOnSave }.getOrDefault(false)
    },
    private val insertFinalNewline: () -> Boolean = {
        runCatching { Prefs.insertFinalNewlineOnSave }.getOrDefault(false)
    }
) : ViewModel() {

    @Suppress("unused")
    constructor() : this(
        ioDispatcher = Dispatchers.IO,
        autoSaveDelayMs = DEFAULT_AUTO_SAVE_DELAY_MS,
        isAutoSaveEnabled = { runCatching { Prefs.autoSaveEnabled }.getOrDefault(true) },
        autoSaveDelayMsProvider = {
            runCatching { Prefs.autoSaveDelayMs }.getOrDefault(DEFAULT_AUTO_SAVE_DELAY_MS)
        },
        trimTrailingWhitespace = {
            runCatching { Prefs.trimTrailingWhitespaceOnSave }.getOrDefault(false)
        },
        insertFinalNewline = {
            runCatching { Prefs.insertFinalNewlineOnSave }.getOrDefault(false)
        }
    )

    var openFiles by mutableStateOf(emptyList<File>())
        private set

    var activeFile by mutableStateOf<File?>(null)
        private set

    var recentlyClosedFiles by mutableStateOf(emptyList<File>())
        private set

    var recentFiles by mutableStateOf(emptyList<File>())
        private set

    var onDocumentSaved: ((File, String) -> Unit)? = null
    var onDocumentClosed: ((File) -> Unit)? = null
    var onSessionChanged: ((openFiles: List<File>, activeFile: File?) -> Unit)? = null

    private val documents = mutableStateMapOf<File, EditorDocument>()
    private val editorStates = mutableStateMapOf<File, EditorState>()
    private val pendingAutoSaveJobs = ConcurrentHashMap<File, Job>()
    private val savingFiles = ConcurrentHashMap.newKeySet<File>()

    val dirtyFiles: Set<File>
        get() = documents.values.filter { it.isDirty }.mapTo(LinkedHashSet()) { it.file }

    val hasDirtyFiles: Boolean
        get() = documents.values.any { it.isDirty }

    fun isFileDirty(file: File): Boolean = documents[file]?.isDirty == true

    fun getOrCreateState(
        file: File,
        initialContent: String? = null
    ): EditorState {
        return editorStates.getOrPut(file) {
            val content = initialContent ?: cachedContent(file)
                ?: runCatching { file.readText() }.getOrDefault("")
            ensureDocument(file, content)
            EditorState(TextBuffer(content)).also { state ->
                state.buffer.addListener {
                    onDocumentContentChanged(file, state.buffer.getText())
                }
            }
        }
    }

    fun stateFor(file: File): EditorState? = editorStates[file]

    fun documentFor(file: File): EditorDocument? = documents[file]

    fun cachedContent(file: File): String? = documents[file]?.content

    fun openBufferContents(): Map<File, String> {
        val result = LinkedHashMap<File, String>()
        documents.forEach { (file, doc) -> result[file] = doc.content }
        return result
    }

    fun ensureDocument(file: File, initialContent: String): EditorDocument {
        documents[file]?.let { return it }
        return EditorDocument(file = file, content = initialContent).also { document ->
            documents[file] = document
        }
    }

    fun openFile(file: File, currentEditorContent: String? = null) {
        val previousActive = activeFile
        if (previousActive != null && currentEditorContent != null) {
            updateDocumentContent(previousActive, currentEditorContent)
            if (isAutoSaveEnabled()) {
                saveDocumentSync(previousActive)
            }
        }

        if (!openFiles.contains(file)) {
            openFiles = openFiles + file
        }
        activeFile = file
        recordRecentFile(file)
        notifySessionChanged()
    }

    fun closeTab(file: File, currentEditorContent: String? = null) {
        if (activeFile == file && currentEditorContent != null) {
            updateDocumentContent(file, currentEditorContent)
        }
        if (isAutoSaveEnabled() && isFileDirty(file)) {
            saveDocumentSync(file)
        }
        pendingAutoSaveJobs.remove(file)?.cancel()

        val index = openFiles.indexOf(file)
        val newList = openFiles - file
        openFiles = newList
        if (activeFile == file) {
            activeFile = when {
                newList.isEmpty() -> null
                index in newList.indices -> newList[index]
                else -> newList.lastOrNull()
            }
        }
        documents.remove(file)
        editorStates.remove(file)
        pushRecentlyClosed(file)
        onDocumentClosed?.invoke(file)
        notifySessionChanged()
    }

    fun closeOtherTabs(keepFile: File) {
        val toClose = openFiles.filter { it != keepFile }
        toClose.forEach { closeTabInternal(it) }
        activeFile = if (keepFile in openFiles) keepFile else openFiles.lastOrNull()
        notifySessionChanged()
    }

    fun closeTabsToRight(anchorFile: File) {
        val anchorIdx = openFiles.indexOf(anchorFile)
        if (anchorIdx < 0 || anchorIdx >= openFiles.lastIndex) return
        val toClose = openFiles.subList(anchorIdx + 1, openFiles.size).toList()
        toClose.forEach { closeTabInternal(it) }
        if (activeFile != null && activeFile !in openFiles) {
            activeFile = anchorFile
        }
        notifySessionChanged()
    }

    fun closeAllTabs() {
        val toClose = openFiles.toList()
        toClose.forEach { closeTabInternal(it) }
        activeFile = null
        notifySessionChanged()
    }

    fun reopenLastClosedTab(): File? {
        val list = recentlyClosedFiles
        val target = list.firstOrNull { it.exists() && it.isFile } ?: return null
        recentlyClosedFiles = list.filterNot { it == target }
        openFile(target)
        return target
    }

    fun moveTab(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in openFiles.indices || toIndex !in openFiles.indices || fromIndex == toIndex) return
        val mutable = openFiles.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        openFiles = mutable
        notifySessionChanged()
    }

    fun onActiveContentChanged(content: String) {
        val file = activeFile ?: return
        onDocumentContentChanged(file, content)
    }

    fun onDocumentContentChanged(file: File, content: String) {
        if (file in savingFiles) return
        val existing = documents[file]
        if (existing != null && existing.content == content) return

        updateDocumentContent(file, content)
        if (isAutoSaveEnabled()) {
            scheduleAutoSave(file)
        }
    }

    fun saveFile(file: File): Boolean {
        pendingAutoSaveJobs.remove(file)?.cancel()
        return saveDocumentSync(file)
    }

    suspend fun saveFileAsync(file: File): Boolean {
        val currentJob = kotlin.coroutines.coroutineContext[Job]
        val pending = pendingAutoSaveJobs.remove(file)
        if (pending != null && pending != currentJob) {
            pending.cancel()
        }
        val doc = documents[file] ?: return false
        if (!doc.isDirty) return true
        val rawContent = doc.content
        val contentToWrite = applySaveFormatting(rawContent)
        val wrote = withContext(ioDispatcher) {
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(contentToWrite)
                true
            }.getOrDefault(false)
        }
        if (wrote) {
            val latest = documents[file]
            if (latest != null && latest.content == rawContent) {
                documents[file] = latest.withContent(contentToWrite).markSaved()
                if (contentToWrite != rawContent) {
                    syncFormattedBufferIfUnchanged(file, rawContent, contentToWrite)
                }
            }
            onDocumentSaved?.invoke(file, contentToWrite)
        }
        return wrote
    }

    fun saveAll(): Int {
        var savedCount = 0
        for (file in dirtyFiles) {
            if (saveFile(file)) savedCount++
        }
        return savedCount
    }

    suspend fun saveAllAsync(): Int {
        var savedCount = 0
        for (file in dirtyFiles) {
            if (saveFileAsync(file)) savedCount++
        }
        return savedCount
    }

    fun saveActiveDocument(currentEditorContent: String? = null) {
        val file = activeFile ?: return
        if (currentEditorContent != null) {
            updateDocumentContent(file, currentEditorContent)
        }
        saveFile(file)
    }

    /**
     * Synchronizes open tabs, cached documents, and editor states when a file or directory is renamed.
     */
    fun onFileRenamed(oldFile: File, newFile: File) {
        val oldPath = oldFile.absolutePath.trimEnd(File.separatorChar)
        val newPath = newFile.absolutePath.trimEnd(File.separatorChar)
        fun remap(candidate: File): File {
            val path = candidate.absolutePath
            return when {
                path == oldPath -> newFile
                path.startsWith(oldPath + File.separatorChar) -> {
                    File(newPath + path.removePrefix(oldPath))
                }
                else -> candidate
            }
        }

        val updatedOpenFiles = openFiles.map(::remap).distinct()
        val updatedActive = activeFile?.let(::remap)

        val entries = documents.entries.toList()
        entries.forEach { (key, doc) ->
            val remapped = remap(key)
            if (remapped != key) {
                documents.remove(key)
                documents[remapped] = doc.copy(file = remapped)
                pendingAutoSaveJobs.remove(key)?.cancel()
            }
        }

        val stateEntries = editorStates.entries.toList()
        stateEntries.forEach { (key, state) ->
            val remapped = remap(key)
            if (remapped != key) {
                editorStates.remove(key)
                editorStates[remapped] = state
            }
        }

        openFiles = updatedOpenFiles
        activeFile = updatedActive
        recentFiles = recentFiles.map(::remap).distinct()
        notifySessionChanged()
    }

    /**
     * Closes any open tabs matching [deletedFile] (or located beneath it if it is a directory).
     */
    fun onFileDeleted(deletedFile: File) {
        val deletedPath = deletedFile.absolutePath.trimEnd(File.separatorChar)
        fun matches(candidate: File): Boolean {
            val path = candidate.absolutePath
            return path == deletedPath || path.startsWith(deletedPath + File.separatorChar)
        }

        val affected = openFiles.filter(::matches)
        if (affected.isEmpty()) return

        affected.forEach { file ->
            pendingAutoSaveJobs.remove(file)?.cancel()
            documents.remove(file)
            editorStates.remove(file)
            onDocumentClosed?.invoke(file)
        }
        val remaining = openFiles.filterNot(::matches)
        openFiles = remaining
        if (activeFile != null && matches(activeFile!!)) {
            activeFile = remaining.lastOrNull()
        }
        recentFiles = recentFiles.filterNot(::matches)
        recentlyClosedFiles = recentlyClosedFiles.filterNot(::matches)
        notifySessionChanged()
    }

    /**
     * Restores persisted relative file paths for a project session (ignoring missing or escaped paths).
     */
    fun restoreSession(projectRoot: File, relativeOpenPaths: List<String>, activeRelativePath: String?) {
        val canonicalRoot = projectRoot.canonicalFile
        fun resolveSafe(rel: String): File? {
            if (rel.isBlank()) return null
            val candidate = runCatching { canonicalRoot.resolve(rel).canonicalFile }.getOrNull() ?: return null
            val inside = candidate.toPath().startsWith(canonicalRoot.toPath())
            return if (inside && candidate.exists() && candidate.isFile) candidate else null
        }

        val restored = relativeOpenPaths.mapNotNull(::resolveSafe).distinct()
        if (restored.isEmpty()) return
        openFiles = restored
        val restoredActive = activeRelativePath?.let(::resolveSafe)?.takeIf { it in restored }
            ?: restored.lastOrNull()
        activeFile = restoredActive
        restored.forEach(::recordRecentFile)
    }

    /**
     * Exports open tabs and active file as project-relative paths for persistence.
     */
    fun exportSession(projectRoot: File): Pair<List<String>, String?> {
        val canonicalRoot = projectRoot.canonicalFile
        fun toRelative(file: File): String? {
            val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return null
            return canonical.relativeToOrNull(canonicalRoot)?.path?.replace('\\', '/')
        }
        val openRel = openFiles.mapNotNull(::toRelative)
        val activeRel = activeFile?.let(::toRelative)
        return openRel to activeRel
    }

    private fun closeTabInternal(file: File) {
        if (isAutoSaveEnabled() && isFileDirty(file)) {
            saveDocumentSync(file)
        }
        pendingAutoSaveJobs.remove(file)?.cancel()
        openFiles = openFiles - file
        documents.remove(file)
        editorStates.remove(file)
        pushRecentlyClosed(file)
        onDocumentClosed?.invoke(file)
    }

    private fun scheduleAutoSave(file: File) {
        pendingAutoSaveJobs.remove(file)?.cancel()
        val delayMs = autoSaveDelayMsProvider().coerceAtLeast(0L)
        if (delayMs == 0L) {
            saveDocumentSync(file)
            return
        }
        val job = viewModelScope.launch {
            delay(delayMs)
            saveFileAsync(file)
            pendingAutoSaveJobs.remove(file)
        }
        pendingAutoSaveJobs[file] = job
    }

    private fun updateDocumentContent(file: File, content: String) {
        val document = documents[file]
        documents[file] = document?.withContent(content)
            ?: EditorDocument(
                file = file,
                content = content,
                savedContentHash = runCatching {
                    if (file.exists() && file.isFile) file.readText().editorContentHash() else content.editorContentHash()
                }.getOrDefault(content.editorContentHash())
            )
    }

    private fun saveDocumentSync(file: File): Boolean {
        val document = documents[file] ?: return false
        val rawContent = document.content
        val contentToWrite = applySaveFormatting(rawContent)
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeText(contentToWrite)
            documents[file] = document.withContent(contentToWrite).markSaved()
            if (contentToWrite != rawContent) {
                syncFormattedBufferIfUnchanged(file, rawContent, contentToWrite)
            }
            onDocumentSaved?.invoke(file, contentToWrite)
            true
        }.getOrDefault(false)
    }

    internal fun applySaveFormatting(content: String): String {
        var result = content
        if (trimTrailingWhitespace()) {
            result = result.split('\n').joinToString("\n") { it.trimEnd(' ', '\t') }
        }
        if (insertFinalNewline() && result.isNotEmpty() && !result.endsWith('\n')) {
            result += '\n'
        }
        return result
    }

    private fun syncFormattedBufferIfUnchanged(file: File, expectedRaw: String, formatted: String) {
        val state = editorStates[file] ?: return
        if (state.buffer.getText() != expectedRaw) return
        val cursor = state.cursorPosition
        savingFiles.add(file)
        try {
            state.buffer.setText(formatted)
            state.setCursor(state.buffer.clampPosition(cursor))
        } finally {
            savingFiles.remove(file)
        }
    }

    private fun pushRecentlyClosed(file: File) {
        recentlyClosedFiles = (listOf(file) + recentlyClosedFiles.filterNot { it == file })
            .take(MAX_RECENT_HISTORY)
    }

    private fun recordRecentFile(file: File) {
        recentFiles = (listOf(file) + recentFiles.filterNot { it == file })
            .take(MAX_RECENT_HISTORY)
    }

    private fun notifySessionChanged() {
        onSessionChanged?.invoke(openFiles, activeFile)
    }

    override fun onCleared() {
        pendingAutoSaveJobs.values.forEach { it.cancel() }
        pendingAutoSaveJobs.clear()
        if (isAutoSaveEnabled()) {
            saveAll()
        }
        super.onCleared()
    }

    companion object {
        const val DEFAULT_AUTO_SAVE_DELAY_MS = 1000L
        private const val MAX_RECENT_HISTORY = 25
    }
}

private fun String.editorContentHash(): Int {
    return toByteArray(Charsets.UTF_8).contentHashCode()
}
