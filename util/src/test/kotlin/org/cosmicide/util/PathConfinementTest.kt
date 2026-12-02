/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PathConfinementTest {

    @Test
    fun `resolves normal nested paths inside root`() = withTempDirectory { temp ->
        val root = temp.resolve("root").apply { mkdirs() }
        val resolved = resolveConfined(root, "src/main/Main.kt")

        assertNotNull(resolved)
        assertEquals(root.canonicalFile.resolve("src/main/Main.kt"), resolved)
        assertTrue(isInsideCanonicalRoot(root, resolved!!))
    }

    @Test
    fun `handles base directory allowBaseDir flag`() = withTempDirectory { temp ->
        val root = temp.resolve("root").apply { mkdirs() }

        assertEquals(root.canonicalFile, resolveConfined(root, "", allowBaseDir = true))
        assertEquals(root.canonicalFile, resolveConfined(root, ".", allowBaseDir = true))
        assertNull(resolveConfined(root, "", allowBaseDir = false))
        assertNull(resolveConfined(root, ".", allowBaseDir = false))
        assertTrue(isInsideCanonicalRoot(root, root, allowRoot = true))
        assertFalse(isInsideCanonicalRoot(root, root, allowRoot = false))
    }

    @Test
    fun `rejects dot-dot traversal, backslash traversal, absolute paths, and NUL bytes`() =
        withTempDirectory { temp ->
            val root = temp.resolve("root").apply { mkdirs() }

            val attacks = listOf(
                "..",
                "../outside.txt",
                "sub/../../outside.txt",
                "..\\outside.txt",
                "sub\\..\\..\\outside.txt",
                "/etc/passwd",
                "\\etc\\passwd",
                "C:/Windows/System32",
                "safe\u0000../escape"
            )

            attacks.forEach { attack ->
                assertNull("Expected rejection for: $attack", resolveConfined(root, attack))
            }
        }

    @Test
    fun `resists sibling prefix trap`() = withTempDirectory { temp ->
        val root = temp.resolve("bar").apply { mkdirs() }
        val sibling = temp.resolve("bar2").apply { mkdirs() }
        val siblingFile = sibling.resolve("secret.txt").apply { writeText("secret") }

        assertFalse(isInsideCanonicalRoot(root, sibling))
        assertFalse(isInsideCanonicalRoot(root, siblingFile))
        assertNull(resolveConfined(root, "../bar2/secret.txt"))
    }

    @Test
    fun `rejects existing and dangling symlink escapes while allowing internal symlinks`() =
        withTempDirectory { temp ->
            val root = temp.resolve("root").apply { mkdirs() }
            val outside = temp.resolve("outside").apply { mkdirs() }
            val outsideFile = outside.resolve("secret.txt").apply { writeText("secret") }
            val insideDir = root.resolve("real").apply { mkdirs() }
            val insideFile = insideDir.resolve("ok.txt").apply { writeText("ok") }

            val escapingFileLink = root.resolve("escape-file").toPath()
            Files.createSymbolicLink(escapingFileLink, outsideFile.toPath())

            val escapingDirLink = root.resolve("escape-dir").toPath()
            Files.createSymbolicLink(escapingDirLink, outside.toPath())

            val danglingEscapeLink = root.resolve("dangling-escape").toPath()
            Files.createSymbolicLink(danglingEscapeLink, outside.resolve("not-yet-created.txt").toPath())

            val danglingDirLink = root.resolve("dangling-dir").toPath()
            Files.createSymbolicLink(danglingDirLink, outside.resolve("missing-dir").toPath())

            val internalLink = root.resolve("internal-link").toPath()
            Files.createSymbolicLink(internalLink, insideFile.toPath())

            assertNull(resolveConfined(root, "escape-file"))
            assertFalse(isInsideCanonicalRoot(root, escapingFileLink.toFile()))

            assertNull(resolveConfined(root, "escape-dir/secret.txt"))
            assertNull(resolveConfined(root, "escape-dir/new.txt"))
            assertFalse(isInsideCanonicalRoot(root, escapingDirLink.resolve("new.txt").toFile()))

            // POSIX resolves symlink BEFORE collapsing `..`, so `escape-dir/../secret.txt`
            // resolves to `outside/../secret.txt` (outside root), NOT `root/secret.txt`.
            assertFalse(isInsideCanonicalRoot(root, File(root, "escape-dir/../secret.txt")))
            assertNull(resolveConfined(root, "escape-dir/../secret.txt"))

            assertNull(resolveConfined(root, "dangling-escape"))
            assertFalse(isInsideCanonicalRoot(root, danglingEscapeLink.toFile()))

            assertNull(resolveConfined(root, "dangling-dir/child.txt"))
            assertFalse(isInsideCanonicalRoot(root, danglingDirLink.resolve("child.txt").toFile()))

            // Symlink pointing inside root is allowed
            assertEquals(insideFile.canonicalFile, resolveConfined(root, "internal-link"))
            assertTrue(isInsideCanonicalRoot(root, internalLink.toFile()))
        }

    @Test
    fun `rejects symlink cycles without hanging`() = withTempDirectory { temp ->
        val root = temp.resolve("root").apply { mkdirs() }
        val linkA = root.resolve("a").toPath()
        val linkB = root.resolve("b").toPath()
        Files.createSymbolicLink(linkA, linkB)
        Files.createSymbolicLink(linkB, linkA)

        assertNull(resolveConfined(root, "a"))
        assertNull(resolveConfined(root, "a/child.txt"))
        assertFalse(isInsideCanonicalRoot(root, linkA.toFile()))
    }

    @Test
    fun `resolveConfinedChild rejects separators, special segments, and symlink escapes`() =
        withTempDirectory { temp ->
            val root = temp.resolve("root").apply { mkdirs() }
            val outside = temp.resolve("outside").apply { mkdirs() }
            Files.createSymbolicLink(root.resolve("badlink").toPath(), outside.toPath())

            assertNull(resolveConfinedChild(root, ""))
            assertNull(resolveConfinedChild(root, "."))
            assertNull(resolveConfinedChild(root, ".."))
            assertNull(resolveConfinedChild(root, "a/b"))
            assertNull(resolveConfinedChild(root, "a\\b"))
            assertNull(resolveConfinedChild(root, "a\u0000b"))
            assertNull(resolveConfinedChild(root, "badlink"))

            assertEquals(
                root.canonicalFile.resolve("valid.kt"),
                resolveConfinedChild(root, "valid.kt")
            )
        }

    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("cosmic-path-confinement").toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }
}
