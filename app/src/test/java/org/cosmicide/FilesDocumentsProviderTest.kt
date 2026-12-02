/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files

class FilesDocumentsProviderTest {

    @Test
    fun `resolves root and normal child document IDs with clean round-trip`() =
        withTempDirectory { temp ->
            val dataDir = temp.resolve("data").apply { mkdirs() }
            val nested = dataDir.resolve("files/projects/demo/Main.kt").apply {
                parentFile?.mkdirs()
                writeText("fun main() = Unit")
            }

            val resolver = DocumentsProviderPathResolver(dataDir)

            assertEquals(dataDir.canonicalFile, resolver.resolveDocumentId(FilesDocumentsProvider.ROOT_ID))
            assertEquals(dataDir.canonicalFile, resolver.resolveDocumentId(null))
            assertEquals(nested.canonicalFile, resolver.resolveDocumentId("files/projects/demo/Main.kt"))
            assertEquals("files/projects/demo/Main.kt", resolver.documentIdForFile(nested))
            assertEquals(FilesDocumentsProvider.ROOT_ID, resolver.documentIdForFile(dataDir))
        }

    @Test
    fun `rejects traversal, absolute paths, NUL bytes, prefix traps, and symlink escapes`() =
        withTempDirectory { temp ->
            val dataDir = temp.resolve("app").apply { mkdirs() }
            val sibling = temp.resolve("app2").apply { mkdirs() }
            val siblingSecret = sibling.resolve("secret.txt").apply { writeText("secret") }

            val escapingFileLink = dataDir.resolve("escape-file").toPath()
            Files.createSymbolicLink(escapingFileLink, siblingSecret.toPath())

            val escapingDirLink = dataDir.resolve("escape-dir").toPath()
            Files.createSymbolicLink(escapingDirLink, sibling.toPath())

            val danglingLink = dataDir.resolve("dangling").toPath()
            Files.createSymbolicLink(danglingLink, sibling.resolve("new-secret.txt").toPath())

            val resolver = DocumentsProviderPathResolver(dataDir)

            val forbiddenIds = listOf(
                "../app2/secret.txt",
                "files/../../app2/secret.txt",
                "..\\app2\\secret.txt",
                "/etc/passwd",
                "files\u0000/secret",
                "escape-file",
                "escape-dir/secret.txt",
                "escape-dir/new.txt",
                "dangling"
            )

            forbiddenIds.forEach { badId ->
                assertThrowsFileNotFound("Expected FileNotFoundException for $badId") {
                    resolver.resolveDocumentId(badId)
                }
            }

            assertNull(resolver.documentIdForFile(sibling))
            assertNull(resolver.documentIdForFile(siblingSecret))
            assertNull(resolver.documentIdForFile(escapingFileLink.toFile()))
            assertNull(resolver.documentIdForFile(danglingLink.toFile()))
        }

    @Test
    fun `rejects mutating root directory and invalid child display names`() =
        withTempDirectory { temp ->
            val dataDir = temp.resolve("data").apply { mkdirs() }
            val subDir = dataDir.resolve("projects").apply { mkdirs() }
            val resolver = DocumentsProviderPathResolver(dataDir)

            assertThrowsFileNotFound("Root ID must not be mutable") {
                resolver.resolveMutableDocument(FilesDocumentsProvider.ROOT_ID)
            }
            assertThrowsFileNotFound("Empty ID resolves to root and must not be mutable") {
                resolver.resolveMutableDocument("")
            }
            assertEquals(subDir.canonicalFile, resolver.resolveMutableDocument("projects"))

            assertNull(resolver.resolveChild(subDir, ".."))
            assertNull(resolver.resolveChild(subDir, "."))
            assertNull(resolver.resolveChild(subDir, "../escape.txt"))
            assertNull(resolver.resolveChild(subDir, "nested/file.txt"))
            assertNull(resolver.resolveChild(subDir, "nested\\file.txt"))
            assertNotNull(resolver.resolveChild(subDir, "ValidFile.kt"))
        }

    @Test
    fun `transfer destination rejects self-overwrite and directory self-containment`() =
        withTempDirectory { temp ->
            val dataDir = temp.resolve("data").apply { mkdirs() }
            val dirA = dataDir.resolve("a").apply { mkdirs() }
            val dirAChild = dirA.resolve("nested").apply { mkdirs() }
            val dirB = dataDir.resolve("b").apply { mkdirs() }
            val fileInA = dirA.resolve("file.txt").apply { writeText("hi") }

            val resolver = DocumentsProviderPathResolver(dataDir)

            // Moving/copying a file into its own parent would self-overwrite
            assertNull(resolver.resolveTransferDestination(fileInA, dirA))
            // Moving/copying a directory into itself or its descendant
            assertNull(resolver.resolveTransferDestination(dirA, dirA))
            assertNull(resolver.resolveTransferDestination(dirA, dirAChild))
            // Moving/copying into sibling directory is allowed
            assertEquals(
                dirB.canonicalFile.resolve("file.txt"),
                resolver.resolveTransferDestination(fileInA, dirB)
            )
        }

    @Test
    fun `isChildDocument prevents prefix traps and traversal escapes`() =
        withTempDirectory { temp ->
            val dataDir = temp.resolve("data").apply { mkdirs() }
            val dir = dataDir.resolve("dir").apply { mkdirs() }
            val dir2 = dataDir.resolve("dir2").apply { mkdirs() }
            dir.resolve("child.txt").writeText("inside")
            dir2.resolve("other.txt").writeText("sibling")

            val resolver = DocumentsProviderPathResolver(dataDir)

            assertTrue(resolver.isChildDocument(FilesDocumentsProvider.ROOT_ID, "dir/child.txt"))
            assertTrue(resolver.isChildDocument("dir", "dir/child.txt"))
            assertFalse(resolver.isChildDocument("dir", "dir2"))
            assertFalse(resolver.isChildDocument("dir", "dir2/other.txt"))
            assertFalse(resolver.isChildDocument("dir", "../outside.txt"))
        }

    private fun assertThrowsFileNotFound(message: String, block: () -> Unit) {
        try {
            block()
        } catch (_: FileNotFoundException) {
            return
        }
        throw AssertionError(message)
    }

    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("cosmic-docs-provider-test").toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }
}
