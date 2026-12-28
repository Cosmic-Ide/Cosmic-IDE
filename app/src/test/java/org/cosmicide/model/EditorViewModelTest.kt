package org.cosmicide.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class EditorViewModelTest {

    @Test
    fun `saving active document does not overwrite previously opened file`() {
        withTempDir { dir ->
            val first = dir.resolve("First.kt").apply { writeText("first") }
            val second = dir.resolve("Second.kt").apply { writeText("second") }
            val viewModel = EditorViewModel(
                ioDispatcher = Dispatchers.Unconfined,
                autoSaveDelayMs = 0L,
                isAutoSaveEnabled = { true }
            )

            viewModel.openFile(first)
            viewModel.ensureDocument(first, first.readText())
            viewModel.onActiveContentChanged("first edited")

            viewModel.openFile(second, "first edited")
            viewModel.ensureDocument(second, second.readText())
            viewModel.onActiveContentChanged("second edited")

            assertEquals("first edited", first.readText())
            assertEquals("second edited", second.readText())
        }
    }

    @Test
    fun `dirty tracking works when auto-save is disabled and clears on explicit save`() {
        withTempDir { dir ->
            val file = dir.resolve("Dirty.kt").apply { writeText("initial") }
            val viewModel = EditorViewModel(
                ioDispatcher = Dispatchers.Unconfined,
                autoSaveDelayMs = 5000L,
                isAutoSaveEnabled = { false }
            )

            viewModel.openFile(file)
            viewModel.ensureDocument(file, file.readText())
            assertFalse(viewModel.isFileDirty(file))

            viewModel.onActiveContentChanged("modified")
            assertTrue(viewModel.isFileDirty(file))
            assertTrue(viewModel.hasDirtyFiles)
            assertEquals("initial", file.readText())

            assertTrue(viewModel.saveFile(file))
            assertFalse(viewModel.isFileDirty(file))
            assertFalse(viewModel.hasDirtyFiles)
            assertEquals("modified", file.readText())
        }
    }

    @Test
    fun `switching tabs restores cached document content`() {
        withTempDir { dir ->
            val first = dir.resolve("First.kt").apply { writeText("first") }
            val second = dir.resolve("Second.kt").apply { writeText("second") }
            val viewModel = EditorViewModel(
                ioDispatcher = Dispatchers.Unconfined,
                autoSaveDelayMs = 0L,
                isAutoSaveEnabled = { true }
            )

            viewModel.openFile(first)
            viewModel.ensureDocument(first, first.readText())
            viewModel.onActiveContentChanged("first edited")
            assertFalse(viewModel.documentFor(first)?.isDirty ?: true)

            viewModel.openFile(second, "first edited")
            viewModel.ensureDocument(second, second.readText())
            viewModel.onActiveContentChanged("second edited")

            viewModel.openFile(first, "second edited")

            assertEquals("first edited", viewModel.cachedContent(first))
            assertEquals(first, viewModel.activeFile)
            assertTrue(first in viewModel.openFiles)
            assertTrue(second in viewModel.openFiles)
        }
    }

    @Test
    fun `tab operations close others, right, all, and reopen last closed`() {
        withTempDir { dir ->
            val f1 = dir.resolve("A.kt").apply { writeText("a") }
            val f2 = dir.resolve("B.kt").apply { writeText("b") }
            val f3 = dir.resolve("C.kt").apply { writeText("c") }
            val viewModel = EditorViewModel(
                ioDispatcher = Dispatchers.Unconfined,
                autoSaveDelayMs = 0L,
                isAutoSaveEnabled = { false }
            )

            viewModel.openFile(f1)
            viewModel.openFile(f2)
            viewModel.openFile(f3)

            viewModel.closeTabsToRight(f2)
            assertEquals(listOf(f1, f2), viewModel.openFiles)
            assertEquals(f2, viewModel.activeFile)

            val reopened = viewModel.reopenLastClosedTab()
            assertEquals(f3, reopened)
            assertEquals(listOf(f1, f2, f3), viewModel.openFiles)

            viewModel.closeOtherTabs(f2)
            assertEquals(listOf(f2), viewModel.openFiles)
            assertEquals(f2, viewModel.activeFile)

            viewModel.closeAllTabs()
            assertTrue(viewModel.openFiles.isEmpty())
            assertNull(viewModel.activeFile)
        }
    }

    @Test
    fun `rename and delete synchronize open tabs including directory trees`() {
        withTempDir { dir ->
            val sub = dir.resolve("pkg").apply { mkdirs() }
            val file = sub.resolve("Main.kt").apply { writeText("fun main() {}") }
            val viewModel = EditorViewModel(
                ioDispatcher = Dispatchers.Unconfined,
                autoSaveDelayMs = 0L,
                isAutoSaveEnabled = { false }
            )

            viewModel.openFile(file)
            viewModel.getOrCreateState(file, file.readText())

            val renamedSub = dir.resolve("pkg2")
            sub.renameTo(renamedSub)
            val renamedFile = renamedSub.resolve("Main.kt")
            viewModel.onFileRenamed(sub, renamedSub)

            assertEquals(listOf(renamedFile), viewModel.openFiles)
            assertEquals(renamedFile, viewModel.activeFile)
            assertEquals("fun main() {}", viewModel.cachedContent(renamedFile))

            renamedSub.deleteRecursively()
            viewModel.onFileDeleted(renamedSub)
            assertTrue(viewModel.openFiles.isEmpty())
            assertNull(viewModel.activeFile)
        }
    }

    @Test
    fun `restoreSession restores valid project files and rejects traversal escapes`() {
        withTempDir { dir ->
            val projectRoot = dir.resolve("proj").apply { mkdirs() }
            val outside = dir.resolve("secret.txt").apply { writeText("nope") }
            val inside = projectRoot.resolve("src/App.kt").apply {
                parentFile?.mkdirs()
                writeText("class App")
            }
            val viewModel = EditorViewModel(
                ioDispatcher = Dispatchers.Unconfined,
                autoSaveDelayMs = 0L,
                isAutoSaveEnabled = { false }
            )

            viewModel.restoreSession(
                projectRoot = projectRoot,
                relativeOpenPaths = listOf("src/App.kt", "../secret.txt", "missing.kt"),
                activeRelativePath = "src/App.kt"
            )

            assertEquals(listOf(inside.canonicalFile), viewModel.openFiles)
            assertEquals(inside.canonicalFile, viewModel.activeFile)
            assertFalse(outside.canonicalFile in viewModel.openFiles)

            val (exportedOpen, exportedActive) = viewModel.exportSession(projectRoot)
            assertEquals(listOf("src/App.kt"), exportedOpen)
            assertEquals("src/App.kt", exportedActive)
        }
    }

    @Test
    fun `preview images are never overwritten with editor text`() {
        withTempDir { dir ->
            val image = dir.resolve("preview.PNG").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
            val text = dir.resolve("notes.md").apply { writeText("# Notes") }
            val viewModel = EditorViewModel(
                ioDispatcher = Dispatchers.Unconfined,
                autoSaveDelayMs = 0L,
                isAutoSaveEnabled = { true }
            )

            viewModel.openFile(image)
            viewModel.openFile(text, currentEditorContent = null)

            assertEquals(listOf<Byte>(1, 2, 3, 4), image.readBytes().toList())
        }
    }

    @Test
    fun `saveFileAsync persists modified content and clears dirty state`() {
        withTempDir { dir ->
            val file = dir.resolve("Async.kt").apply { writeText("initial") }
            val viewModel = EditorViewModel(
                ioDispatcher = Dispatchers.Unconfined,
                autoSaveDelayMs = 50L,
                isAutoSaveEnabled = { false }
            )

            viewModel.openFile(file)
            viewModel.ensureDocument(file, "initial")
            viewModel.onActiveContentChanged("updated async")
            assertTrue(viewModel.isFileDirty(file))

            val saved = runBlocking { viewModel.saveFileAsync(file) }
            assertTrue(saved)
            assertFalse(viewModel.isFileDirty(file))
            assertEquals("updated async", file.readText())
        }
    }

    @Test
    fun `trimTrailingWhitespace and insertFinalNewline transform content on save`() {
        withTempDir { dir ->
            val file = dir.resolve("Formatted.kt").apply { writeText("val x = 1") }
            val viewModel = EditorViewModel(
                ioDispatcher = Dispatchers.Unconfined,
                autoSaveDelayMs = 0L,
                isAutoSaveEnabled = { false },
                trimTrailingWhitespace = { true },
                insertFinalNewline = { true }
            )

            viewModel.openFile(file)
            viewModel.ensureDocument(file, "val x = 1")
            viewModel.onActiveContentChanged("fun main() {   \n    println(1)\t \n}")

            assertTrue(viewModel.saveFile(file))
            assertEquals("fun main() {\n    println(1)\n}\n", file.readText())
            assertFalse(viewModel.isFileDirty(file))
        }
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = createTempDirectory("cosmic-editor-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }
}
