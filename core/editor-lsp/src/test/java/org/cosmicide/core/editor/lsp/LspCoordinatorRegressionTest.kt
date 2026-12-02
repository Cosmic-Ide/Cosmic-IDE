/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.lsp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.state.EditorState
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.CodeActionTriggerKind
import org.eclipse.lsp4j.DocumentFormattingParams
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.ReferenceParams
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.URI

class LspCoordinatorRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `queryCodeActions sets triggerKind without polluting only kind filter`() = runBlocking {
        var capturedParams: CodeActionParams? = null
        val client = object : LspServerClient {
            override suspend fun codeAction(params: CodeActionParams): List<Either<org.eclipse.lsp4j.Command, CodeAction>> {
                capturedParams = params
                return emptyList()
            }
        }
        val state = EditorState(TextBuffer("val x = 1"))
        val coordinator = LspEditorCoordinator(
            state = state,
            uri = URI("file:///Test.kt"),
            client = client,
            scope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        coordinator.queryCodeActions(triggerKind = CodeActionTriggerKind.Invoked)

        val ctx = capturedParams!!.context
        assertNull("CodeActionContext.only must not be set to triggerKind", ctx.only)
        assertEquals(CodeActionTriggerKind.Invoked, ctx.triggerKind)
    }

    @Test
    fun `applyWorkspaceEdit delegates exclusively to host callback without double applying`() = runBlocking {
        val fileUri = URI("file:///Active.kt")
        val state = EditorState(TextBuffer("val oldName = 1"))
        var hostApplyCalls = 0
        val coordinator = LspEditorCoordinator(
            state = state,
            uri = fileUri,
            client = object : LspServerClient {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = LspEditorCallbacks(
                onApplyWorkspaceEdit = { edit ->
                    hostApplyCalls++
                    val edits = edit.changes[fileUri.toString()].orEmpty()
                    state.buffer.replace(
                        org.cosmicide.core.editor.model.TextRange(
                            org.cosmicide.core.editor.model.TextPosition(0, 4),
                            org.cosmicide.core.editor.model.TextPosition(0, 11)
                        ),
                        edits.first().newText
                    )
                    true
                }
            ),
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        val edit = WorkspaceEdit(
            mapOf(
                fileUri.toString() to listOf(
                    TextEdit(Range(Position(0, 4), Position(0, 11)), "newName")
                )
            )
        )
        coordinator.applyWorkspaceEdit(edit)

        assertEquals(1, hostApplyCalls)
        assertEquals("val newName = 1", state.buffer.getText())
    }

    @OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
    @Test
    fun `formatting handler dispatches onShowMessage on mainDispatcher`() = runBlocking {
        val mainThread = newSingleThreadContext("FakeMain")
        val ioThread = newSingleThreadContext("FakeIO")
        try {
            var messageThreadName: String? = null
            val state = EditorState(TextBuffer("val a=1"))
            val coordinator = LspEditorCoordinator(
                state = state,
                uri = URI("file:///Fmt.kt"),
                client = object : LspServerClient {
                    override suspend fun formatting(params: DocumentFormattingParams): List<TextEdit> {
                        return listOf(TextEdit(Range(Position(0, 5), Position(0, 6)), " = "))
                    }
                },
                scope = CoroutineScope(mainThread),
                callbacks = LspEditorCallbacks(
                    onShowMessage = { _, _ ->
                        messageThreadName = Thread.currentThread().name
                    }
                ),
                ioDispatcher = ioThread,
                mainDispatcher = mainThread
            )

            coordinator.formatDocument()
            assertTrue(
                "Expected onShowMessage on FakeMain, got $messageThreadName",
                messageThreadName?.startsWith("FakeMain") == true
            )
            assertEquals("val a = 1", state.buffer.getText())
        } finally {
            mainThread.close()
            ioThread.close()
        }
    }

    @Test
    fun `findReferences invokes onLocationsFound when multiple references are returned`() = runBlocking {
        var receivedTitle: String? = null
        var receivedLocations: List<Location> = emptyList()
        val state = EditorState(TextBuffer("val x = 1\nval y = x"))
        val fileUri = URI("file:///Refs.kt")
        val coordinator = LspEditorCoordinator(
            state = state,
            uri = fileUri,
            client = object : LspServerClient {
                override suspend fun references(params: ReferenceParams): List<Location> = listOf(
                    Location(fileUri.toString(), Range(Position(0, 4), Position(0, 5))),
                    Location(fileUri.toString(), Range(Position(1, 8), Position(1, 9)))
                )
            },
            scope = CoroutineScope(Dispatchers.Unconfined),
            callbacks = LspEditorCallbacks(
                onLocationsFound = { title, locs ->
                    receivedTitle = title
                    receivedLocations = locs
                }
            ),
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        val result = coordinator.findReferences(0, 4)
        assertEquals(2, result.size)
        assertEquals("References (2)", receivedTitle)
        assertEquals(2, receivedLocations.size)
    }

    @Test
    fun `syncDocument does not directly overwrite file on disk`() = runBlocking {
        val file = tempFolder.newFile("NoWrite.kt").apply { writeText("original") }
        val state = EditorState(TextBuffer("original"))
        val coordinator = LspEditorCoordinator(
            state = state,
            uri = file.toURI(),
            client = object : LspServerClient {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined
        )

        state.buffer.setText("modified in memory")
        coordinator.syncDocument()

        assertEquals("original", file.readText())
    }
}
