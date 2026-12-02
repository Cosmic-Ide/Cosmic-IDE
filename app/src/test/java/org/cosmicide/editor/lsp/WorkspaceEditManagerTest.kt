package org.cosmicide.editor.lsp

import org.cosmicide.model.EditorViewModel
import org.eclipse.lsp4j.CreateFile
import org.eclipse.lsp4j.DeleteFile
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.RenameFile
import org.eclipse.lsp4j.ResourceOperation
import org.eclipse.lsp4j.TextDocumentEdit
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.ref.WeakReference

class WorkspaceEditManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `applyWorkspaceEdit applies edits to unopened file on disk`() {
        val testFile = tempFolder.newFile("Sample.kt").apply {
            writeText("fun test() {\n    println(\"hello\")\n}\n")
        }

        val edit = WorkspaceEdit(
            mapOf(
                testFile.toURI().toString() to listOf(
                    TextEdit(Range(Position(1, 12), Position(1, 19)), "\"world\"")
                )
            )
        )

        val success = WorkspaceEditManager.applyWorkspaceEdit(edit)
        assertTrue(success)
        assertEquals("fun test() {\n    println(\"world\")\n}\n", testFile.readText())
    }

    @Test
    fun `applyWorkspaceEdit updates active EditorViewModel buffer in memory`() {
        val testFile = tempFolder.newFile("Active.kt").apply {
            writeText("val a = 1\nval b = 2\n")
        }

        val vm = EditorViewModel(
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            autoSaveDelayMs = 0L,
            isAutoSaveEnabled = { false }
        )
        val state = vm.getOrCreateState(testFile, testFile.readText())
        vm.openFile(testFile)
        WorkspaceEditManager.activeViewModel = WeakReference(vm)

        try {
            val docEdit = TextDocumentEdit(
                VersionedTextDocumentIdentifier(testFile.toURI().toString(), 1),
                listOf(
                    Either.forLeft(TextEdit(Range(Position(0, 8), Position(0, 9)), "100")),
                    Either.forLeft(TextEdit(Range(Position(1, 8), Position(1, 9)), "200"))
                )
            )
            val edit = WorkspaceEdit().apply {
                documentChanges = listOf(Either.forLeft(docEdit))
            }

            val success = WorkspaceEditManager.applyWorkspaceEdit(edit)
            assertTrue(success)
            assertEquals("val a = 100\nval b = 200\n", state.buffer.getText())
            assertEquals("val a = 100\nval b = 200\n", vm.cachedContent(testFile))
        } finally {
            WorkspaceEditManager.activeViewModel = null
        }
    }

    @Test
    fun `applyWorkspaceEdit handles file creation, rename, and deletion`() {
        val rootDir = tempFolder.newFolder("project")
        val fileToCreate = File(rootDir, "Created.kt")
        val fileToRename = File(rootDir, "Old.kt").apply { writeText("// old") }
        val fileRenamed = File(rootDir, "New.kt")
        val fileToDelete = File(rootDir, "DeleteMe.kt").apply { writeText("// bye") }

        val edit = WorkspaceEdit().apply {
            documentChanges = listOf(
                Either.forRight(CreateFile(fileToCreate.toURI().toString()) as ResourceOperation),
                Either.forRight(RenameFile(fileToRename.toURI().toString(), fileRenamed.toURI().toString()) as ResourceOperation),
                Either.forRight(DeleteFile(fileToDelete.toURI().toString()) as ResourceOperation)
            )
        }

        val success = WorkspaceEditManager.applyWorkspaceEdit(edit)
        assertTrue(success)
        assertTrue(fileToCreate.exists())
        assertFalse(fileToRename.exists())
        assertTrue(fileRenamed.exists())
        assertEquals("// old", fileRenamed.readText())
        assertFalse(fileToDelete.exists())
    }

    @Test
    fun `coordinator with WorkspaceEditManager applies active document edit exactly once`() {
        val testFile = tempFolder.newFile("SingleApply.kt").apply {
            writeText("val foo = 1\n")
        }
        val vm = EditorViewModel(
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            autoSaveDelayMs = 0L,
            isAutoSaveEnabled = { false }
        )
        val state = vm.getOrCreateState(testFile, testFile.readText())
        vm.openFile(testFile)
        WorkspaceEditManager.activeViewModel = WeakReference(vm)

        try {
            val coordinator = org.cosmicide.core.editor.lsp.LspEditorCoordinator(
                state = state,
                uri = testFile.toURI(),
                client = object : org.cosmicide.core.editor.lsp.LspServerClient {},
                scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
                callbacks = org.cosmicide.core.editor.lsp.LspEditorCallbacks(
                    onApplyWorkspaceEdit = { WorkspaceEditManager.applyWorkspaceEdit(it) }
                ),
                ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                mainDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            )
            val edit = WorkspaceEdit(
                mapOf(
                    testFile.toURI().toString() to listOf(
                        TextEdit(Range(Position(0, 4), Position(0, 7)), "barBaz")
                    )
                )
            )
            kotlinx.coroutines.runBlocking {
                coordinator.applyWorkspaceEdit(edit)
            }
            assertEquals("val barBaz = 1\n", state.buffer.getText())
            assertEquals("val barBaz = 1\n", testFile.readText())
        } finally {
            WorkspaceEditManager.activeViewModel = null
        }
    }
}
