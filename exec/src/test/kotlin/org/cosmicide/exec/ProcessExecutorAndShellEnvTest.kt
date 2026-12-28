/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.exec

import org.cosmicide.exec.linux.LinuxProcessRunner
import org.cosmicide.exec.linux.ShellEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProcessExecutorAndShellEnvTest {

    @Test
    fun `process executor resolves direct binary, shell, and wrapped commands properly`() =
        withTempDirectory { root ->
            val shell = root.resolve("usr/bin/bash").apply {
                parentFile?.mkdirs()
                writeText("mock-bash")
            }
            val binary = root.resolve("usr/bin/git").apply { writeText("mock-git") }
            val dir = root.resolve("usr/bin")

            // Direct existing absolute file
            val (bin1, args1) = ProcessExecutor.resolveCommand(binary.absolutePath, listOf("status"), shell)
            assertEquals(binary, bin1)
            assertEquals(listOf("status"), args1)

            // Absolute directory is NOT executed directly
            val (binDir, argsDir) = ProcessExecutor.resolveCommand(dir.absolutePath, emptyList(), shell)
            assertEquals(shell, binDir)
            assertTrue(argsDir.contains("-c"))

            // Shell name runs shell directly
            val (binShell, argsShell) = ProcessExecutor.resolveCommand("bash", listOf("-c", "echo hi"), shell)
            assertEquals(shell, binShell)
            assertEquals(listOf("-c", "echo hi"), argsShell)

            // Arbitrary tool name wraps safely via exec "$@"
            val (binCmd, argsCmd) = ProcessExecutor.resolveCommand("gradle", listOf("assemble", "test"), shell)
            assertEquals(shell, binCmd)
            assertEquals(listOf("-l", "+m", "-c", """exec "$@"""", "_", "gradle", "assemble", "test"), argsCmd)
        }

    @Test
    fun `normalizeLibraryPath preserves caller paths, translates virtual paths, and appends link dirs`() =
        withTempDirectory { root ->
            val glibcRoot = root.resolve("arch").apply { mkdirs() }
            val libDir = glibcRoot.resolve("lib").apply { mkdirs() }
            val usrLibDir = glibcRoot.resolve("usr/lib").apply { mkdirs() }
            val customPhysical = root.resolve("custom-libs").apply { mkdirs() }

            val normalized = LinuxProcessRunner.normalizeLibraryPath(
                value = "${customPhysical.absolutePath}:/usr/lib/jvm:/../../outside:${libDir.absolutePath}",
                glibcRoot = glibcRoot,
                linkDirs = listOf(libDir, usrLibDir)
            )

            val entries = normalized.split(':')
            assertEquals(
                listOf(
                    customPhysical.absolutePath,
                    glibcRoot.canonicalFile.resolve("usr/lib/jvm").absolutePath,
                    libDir.absolutePath,
                    usrLibDir.absolutePath
                ),
                entries
            )
        }

    @Test
    fun `resolveDefaultShell rejects passwd entries escaping glibcRoot`() =
        withTempDirectory { root ->
            val glibcRoot = root.resolve("arch").apply { mkdirs() }
            val outsideShell = root.resolve("outside-sh").apply { writeText("escape") }
            val etc = glibcRoot.resolve("etc").apply { mkdirs() }
            etc.resolve("passwd").writeText(
                "user:x:1000:1000:user:/home/user:/../${outsideShell.name}\n"
            )

            assertEquals(glibcRoot.resolve("bin/bash"), LinuxProcessRunner.resolveDefaultShell(glibcRoot))
        }

    @Test
    fun `shell environment parses key value lines and resolves confined PATH entries`() =
        withTempDirectory { root ->
            val env = ShellEnvironment.parseEnvironmentLines(
                sequenceOf(
                    "PATH=/usr/bin:/bin",
                    "JAVA_OPTS=-Xmx2g -Dfoo=bar=baz",
                    "MALFORMED_LINE",
                    "=EMPTY_KEY",
                    ""
                )
            )
            assertEquals(
                mapOf(
                    "PATH" to "/usr/bin:/bin",
                    "JAVA_OPTS" to "-Xmx2g -Dfoo=bar=baz"
                ),
                env
            )

            val runtimeDir = root.resolve("arch").apply { mkdirs() }
            val virtualBin = runtimeDir.resolve("opt/cosmic-toolchain/bin").apply { mkdirs() }
            val physicalDir = root.resolve("extra-bin").apply { mkdirs() }
            val siblingEscape = root.resolve("outside-bin").apply { mkdirs() }

            val resolved = ShellEnvironment.resolvePathEntries(
                pathValue = "${physicalDir.absolutePath}:/opt/cosmic-toolchain/bin:/../${siblingEscape.name}:/does/not/exist",
                runtimeDir = runtimeDir
            )

            assertEquals(
                listOf(physicalDir.canonicalFile, virtualBin.canonicalFile),
                resolved.map { it.canonicalFile }
            )
        }

    @Test
    fun `getPathEntries includes home local bin when present`() =
        withTempDirectory { root ->
            val localBin = root.resolve("home/.local/bin").apply { mkdirs() }
            val bin = root.resolve("bin").apply { mkdirs() }
            val usrBin = root.resolve("usr/bin").apply { mkdirs() }

            val entries = LinuxProcessRunner.getPathEntries(root)
            assertEquals(listOf(localBin, bin, usrBin), entries)
        }

    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("cosmic-exec-extra-test").toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }
}
