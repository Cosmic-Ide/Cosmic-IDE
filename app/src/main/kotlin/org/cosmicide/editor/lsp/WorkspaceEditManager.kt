/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import android.os.Handler
import android.os.Looper
import android.util.Log
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.model.EditorViewModel
import org.eclipse.lsp4j.CreateFile
import org.eclipse.lsp4j.DeleteFile
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.RenameFile
import org.eclipse.lsp4j.ResourceOperation
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.WorkspaceEdit
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Applies LSP [WorkspaceEdit]s across the project.
 * Supports both standard [WorkspaceEdit.getChanges] and versioned [WorkspaceEdit.getDocumentChanges],
 * including file creation, rename, and deletion.
 *
 * Edits target active in-memory [org.cosmicide.core.editor.state.EditorState] buffers when files are open,
 * or modify files directly on disk if unopened.
 */
object WorkspaceEditManager {

    private const val TAG = "WorkspaceEditManager"

    @Volatile
    var activeViewModel: WeakReference<EditorViewModel>? = null

    /**
     * Applies the given [WorkspaceEdit]. Can be called from any thread (IO or Main).
     * Synchronously returns true if successful.
     */
    fun applyWorkspaceEdit(edit: WorkspaceEdit): Boolean {
        val looper = runCatching { Looper.myLooper() }.getOrNull()
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
        if (looper == null || mainLooper == null || looper == mainLooper) {
            return applyWorkspaceEditInternal(edit)
        } else {
            val latch = CountDownLatch(1)
            var result = false
            Handler(mainLooper).post {
                try {
                    result = applyWorkspaceEditInternal(edit)
                } catch (e: Exception) {
                    runCatching { Log.e(TAG, "Error applying workspace edit", e) }
                } finally {
                    latch.countDown()
                }
            }
            latch.await(5, TimeUnit.SECONDS)
            return result
        }
    }

    private fun applyWorkspaceEditInternal(edit: WorkspaceEdit): Boolean {
        val vm = activeViewModel?.get()
        val textEditsByUri = LinkedHashMap<String, MutableList<TextEdit>>()
        val resourceOps = mutableListOf<ResourceOperation>()

        // 1. Collect from documentChanges (preferred in LSP 3.x)
        edit.documentChanges?.forEach { either ->
            if (either.isLeft) {
                val docEdit = either.left
                val uri = docEdit.textDocument.uri
                val list = textEditsByUri.getOrPut(uri) { mutableListOf() }
                docEdit.edits?.forEach { item ->
                    if (item.isLeft) {
                        list.add(item.left)
                    } else if (item.isRight) {
                        item.right?.let { s ->
                            list.add(TextEdit(s.range, s.snippet.value))
                        }
                    }
                }
            } else if (either.isRight) {
                either.right?.let { resourceOps.add(it) }
            }
        }

        // 2. Collect from changes map if documentChanges is null/empty
        if (textEditsByUri.isEmpty() && edit.changes != null) {
            edit.changes.forEach { (uri, edits) ->
                if (!edits.isNullOrEmpty()) {
                    textEditsByUri.getOrPut(uri) { mutableListOf() }.addAll(edits)
                }
            }
        }

        // 3. Process Resource Operations (Create, Rename, Delete)
        for (op in resourceOps) {
            when (op) {
                is CreateFile -> {
                    val file = LspNavigationService.uriToFile(op.uri) ?: continue
                    if (!file.exists()) {
                        file.parentFile?.mkdirs()
                        file.createNewFile()
                    }
                }
                is RenameFile -> {
                    val oldFile = LspNavigationService.uriToFile(op.oldUri) ?: continue
                    val newFile = LspNavigationService.uriToFile(op.newUri) ?: continue
                    if (oldFile.exists()) {
                        newFile.parentFile?.mkdirs()
                        oldFile.renameTo(newFile)
                        if (vm != null && vm.openFiles.contains(oldFile)) {
                            vm.closeTab(oldFile)
                            vm.openFile(newFile)
                        }
                    }
                }
                is DeleteFile -> {
                    val file = LspNavigationService.uriToFile(op.uri) ?: continue
                    if (file.exists()) {
                        file.deleteRecursively()
                        if (vm != null && vm.openFiles.contains(file)) {
                            vm.closeTab(file)
                        }
                    }
                }
            }
        }

        // 4. Process Text Edits per document
        for ((uri, edits) in textEditsByUri) {
            if (edits.isEmpty()) continue
            val file = LspNavigationService.uriToFile(uri) ?: continue
            val state = vm?.stateFor(file)

            if (state != null) {
                // Apply to active EditorState buffer in memory
                applyEditsToBuffer(state.buffer, edits)
                vm.onDocumentContentChanged(file, state.buffer.getText())
            } else if (file.exists()) {
                // Apply directly to file on disk
                try {
                    val content = file.readText()
                    val buffer = TextBuffer(content)
                    applyEditsToBuffer(buffer, edits)
                    val newContent = buffer.getText()
                    file.writeText(newContent)
                    vm?.ensureDocument(file, newContent)?.let {
                        vm.onDocumentContentChanged(file, newContent)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to apply edits to unopened file: ${file.path}", e)
                    return false
                }
            }
        }

        return true
    }

    private fun applyEditsToBuffer(buffer: TextBuffer, edits: List<TextEdit>) {
        val sorted = edits.withIndex().sortedWith { a, b ->
            val endCmp = comparePositions(b.value.range.end, a.value.range.end)
            if (endCmp != 0) endCmp
            else {
                val startCmp = comparePositions(b.value.range.start, a.value.range.start)
                if (startCmp != 0) startCmp else b.index.compareTo(a.index)
            }
        }
        for (indexedEdit in sorted) {
            val range = indexedEdit.value.range
            val r = TextRange(
                TextPosition(range.start.line, range.start.character),
                TextPosition(range.end.line, range.end.character)
            )
            buffer.replace(r, indexedEdit.value.newText)
        }
    }

    private fun comparePositions(a: Position, b: Position): Int {
        val lineDiff = a.line.compareTo(b.line)
        return if (lineDiff != 0) lineDiff else a.character.compareTo(b.character)
    }
}
