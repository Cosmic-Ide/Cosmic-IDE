/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class DecompressTest {

    @Test
    fun `extracts regular files, directories, and respects filterPrefix`() =
        withTempDirectory { temp ->
            val tarBytes = buildTar(
                TarSpec("root/bin", isDir = true, mode = 0b111_101_101),
                TarSpec("root/bin/tool", content = "#!/bin/sh\necho ok\n", mode = 0b111_101_101),
                TarSpec("other/ignored.txt", content = "ignore")
            )

            val target = temp.resolve("out")
            extractTarStream(ByteArrayInputStream(tarBytes), target, filterPrefix = "root/")

            val tool = target.resolve("bin/tool")
            assertTrue(tool.isFile)
            assertEquals("#!/bin/sh\necho ok\n", tool.readText())
            assertTrue(tool.canExecute())
            assertFalse(target.resolve("other/ignored.txt").exists())
        }

    @Test
    fun `blocks tar slip via dot-dot, absolute paths, and preexisting symlink escapes`() =
        withTempDirectory { temp ->
            val outside = temp.resolve("outside").apply { mkdirs() }
            val target = temp.resolve("target").apply { mkdirs() }
            Files.createSymbolicLink(target.resolve("linked").toPath(), outside.toPath())

            // Traversal and absolute entries are filtered safely without writing outside
            val traversalTar = buildTar(
                TarSpec("../escape.txt", content = "bad"),
                TarSpec("/etc/escape.txt", content = "bad"),
                TarSpec("safe/ok.txt", content = "good")
            )
            extractTarStream(ByteArrayInputStream(traversalTar), target, filterPrefix = null)
            assertFalse(temp.resolve("escape.txt").exists())
            assertEquals("good", target.resolve("safe/ok.txt").readText())

            // Writing through a symlink directory escaping target throws IOException
            val symlinkTar = buildTar(TarSpec("linked/pwned.txt", content = "escape"))
            var blocked = false
            try {
                extractTarStream(ByteArrayInputStream(symlinkTar), target, filterPrefix = null)
            } catch (_: IOException) {
                blocked = true
            }
            assertTrue("Expected Tar Slip IOException for symlink escape", blocked)
            assertFalse(outside.resolve("pwned.txt").exists())
        }

    @Test
    fun `parses PAX records safely including malformed record lengths`() {
        val valid = "21 path=dir/file.txt\n8 a=b=c\n"
        assertEquals(mapOf("path" to "dir/file.txt", "a" to "b=c"), parsePaxRecords(valid))

        // Record length smaller than prefix+space must not throw StringIndexOutOfBoundsException
        assertEquals(emptyMap<String, String>(), parsePaxRecords("1 path=foo\n"))
        assertEquals(emptyMap<String, String>(), parsePaxRecords("9999 path=foo\n"))
    }

    @Test
    fun `cleanTarOutputName rejects traversal, absolute, and NUL paths`() {
        assertNull(cleanTarOutputName("../outside", null))
        assertNull(cleanTarOutputName("/etc/passwd", null))
        assertNull(cleanTarOutputName("a\u0000b", null))
        assertNull(cleanTarOutputName("a/../../b", null))
        assertEquals("lib/libc.so", cleanTarOutputName("./glibc/lib/libc.so", "glibc/"))
    }

    @Test
    fun `validateManifestSymlink blocks escaping paths and targets while allowing confined links`() =
        withTempDirectory { temp ->
            val targetDir = temp.resolve("root").apply { mkdirs() }.canonicalFile
            val outside = temp.resolve("outside").apply { mkdirs() }
            Files.createSymbolicLink(targetDir.resolve("escape-dir").toPath(), outside.toPath())

            val valid = validateManifestSymlink(targetDir, "usr/bin/sh", "bash")
            assertEquals(targetDir.resolve("usr/bin/sh"), valid.linkFile)
            assertEquals("bash", valid.target)

            val attacks = listOf(
                "../evil" to "bash",
                "usr/bin/link" to "/etc/passwd",
                "usr/bin/link" to "../../../../etc/passwd",
                "usr/bin/link" to "\\etc\\passwd",
                "usr/bin/link" to "ok\u0000bad",
                "escape-dir/link" to "target.txt"
            )
            attacks.forEach { (linkRel, linkTarget) ->
                var rejected = false
                try {
                    validateManifestSymlink(targetDir, linkRel, linkTarget)
                } catch (_: IOException) {
                    rejected = true
                }
                assertTrue("Expected rejection for $linkRel -> $linkTarget", rejected)
            }
        }

    private data class TarSpec(
        val name: String,
        val content: String = "",
        val isDir: Boolean = false,
        val mode: Int = 0b110_100_100
    )

    private fun buildTar(vararg entries: TarSpec): ByteArray {
        val out = ByteArrayOutputStream()
        for (entry in entries) {
            val payload = if (entry.isDir) ByteArray(0) else entry.content.toByteArray(StandardCharsets.UTF_8)
            val header = ByteArray(512)
            val nameBytes = entry.name.toByteArray(StandardCharsets.UTF_8)
            nameBytes.copyInto(header, 0, 0, minOf(nameBytes.size, 100))
            writeOctal(header, 100, 8, entry.mode.toLong())
            writeOctal(header, 124, 12, payload.size.toLong())
            header[156] = (if (entry.isDir) '5' else '0').code.toByte()
            "ustar\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 257)
            "00".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 263)
            out.write(header)
            if (payload.isNotEmpty()) {
                out.write(payload)
                val rem = payload.size % 512
                if (rem != 0) {
                    out.write(ByteArray(512 - rem))
                }
            }
        }
        // Two 512-byte zero blocks terminate the tar archive
        out.write(ByteArray(1024))
        return out.toByteArray()
    }

    private fun writeOctal(header: ByteArray, offset: Int, length: Int, value: Long) {
        val octal = value.toString(8).padStart(length - 1, '0')
        val bytes = octal.toByteArray(StandardCharsets.US_ASCII)
        bytes.copyInto(header, offset, 0, minOf(bytes.size, length - 1))
        header[offset + length - 1] = 0
    }

    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("cosmic-decompress-test").toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }
}
