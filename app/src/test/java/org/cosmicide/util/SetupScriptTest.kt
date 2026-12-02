/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

class SetupScriptTest {

    private fun setupScriptFile(): File =
        listOf(
            File("src/main/assets/setup.sh"),
            File("app/src/main/assets/setup.sh"),
        ).firstOrNull { it.isFile }
            ?: error("Could not locate setup.sh from working dir ${File(".").absolutePath}")

    private fun runBash(command: String): Pair<Int, String> {
        val process = ProcessBuilder("bash", "-c", command)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()
        return exitCode to output
    }

    private fun withSandbox(block: (filesDir: File, cacheDir: File) -> Unit) {
        val root = Files.createTempDirectory("cosmic-setup-script-test").toFile()
        try {
            val filesDir = root.resolve("files").apply { mkdirs() }
            val cacheDir = root.resolve("cache").apply { mkdirs() }
            block(filesDir, cacheDir)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun runSetupFunction(filesDir: File, cacheDir: File, body: String): Pair<Int, String> {
        val scriptPath = setupScriptFile().absolutePath
        return runBash(
            """
            set -euo pipefail
            source "$scriptPath" "${filesDir.absolutePath}" "${cacheDir.absolutePath}"
            $body
            """.trimIndent(),
        )
    }

    @Test
    fun `setup script has valid bash syntax and installs filesystem before glibc and wrappers`() {
        val script = setupScriptFile()
        val (exitCode, output) = runBash("bash -n \"${script.absolutePath}\"")
        assertEquals("bash -n failed:\n$output", 0, exitCode)

        val text = script.readText()
        val setupPacmanStart = text.indexOf("setup_pacman()")
        assertTrue("setup_pacman function missing", setupPacmanStart >= 0)
        val setupPacmanBody = text.substring(setupPacmanStart)

        val filesystemInstallIndex = setupPacmanBody.indexOf("--needed --quiet filesystem")
        val glibcInstallIndex = setupPacmanBody.indexOf("--ignore \"\" --nodeps --nodeps gpkg/glibc")
        val wrappersIndex = setupPacmanBody.indexOf("install_makepkg_wrappers")

        assertTrue("filesystem install missing", filesystemInstallIndex >= 0)
        assertTrue("gpkg/glibc --nodeps --nodeps install missing", glibcInstallIndex > filesystemInstallIndex)
        assertTrue(
            "install_makepkg_wrappers must not run before filesystem install",
            wrappersIndex > glibcInstallIndex,
        )
        assertFalse(
            "duplicate bash package entry should not be present",
            setupPacmanBody.contains("bash \\\n        bash \\"),
        )
        assertFalse(
            "pacman_install should not point --hookdir at Android cache dir",
            setupPacmanBody.contains("--hookdir \"\$CACHE_DIR\""),
        )
    }

    @Test
    fun `relocate_gpkg_glibc preserves usr-merge symlinks and avoids bogus top-level dirs`() =
        withSandbox { filesDir, cacheDir ->
            val arch = filesDir.resolve("arch")
            arch.resolve("usr/bin").mkdirs()
            arch.resolve("usr/lib").mkdirs()
            arch.resolve("etc").apply { mkdirs() }.resolve("resolv.conf").writeText("nameserver 1.1.1.1\n")

            Files.createSymbolicLink(arch.resolve("bin").toPath(), Path.of("usr/bin"))
            Files.createSymbolicLink(arch.resolve("sbin").toPath(), Path.of("usr/bin"))
            Files.createSymbolicLink(arch.resolve("lib").toPath(), Path.of("usr/lib"))
            Files.createSymbolicLink(arch.resolve("lib64").toPath(), Path.of("usr/lib"))
            Files.createSymbolicLink(arch.resolve("usr/sbin").toPath(), Path.of("bin"))

            val staged = arch.resolve("data/data/org.cosmicide/files/arch")
            staged.resolve("bin").apply { mkdirs() }.resolve("ldd").writeText("ldd-script")
            staged.resolve("sbin").apply { mkdirs() }.resolve("ldconfig").writeText("ldconfig-bin")
            staged.resolve("lib").apply { mkdirs() }.resolve("libc.so.6").writeText("glibc-lib")
            staged.resolve("include").apply { mkdirs() }.resolve("stdio.h").writeText("stdio")
            staged.resolve("libexec").apply { mkdirs() }.resolve("getconf").writeText("getconf")
            staged.resolve("share/i18n").apply { mkdirs() }.resolve("UTF-8").writeText("utf8")
            staged.resolve("share/doc").apply { mkdirs() }.resolve("README").writeText("skip")
            staged.resolve("share/LICENSES").apply { mkdirs() }.resolve("COPYING").writeText("skip")
            staged.resolve("etc").apply { mkdirs() }.resolve("rpc").writeText("rpc-data")
            staged.resolve("etc/resolv.conf").writeText("should-not-overwrite")

            val (exitCode, output) = runSetupFunction(filesDir, cacheDir, "relocate_gpkg_glibc")
            assertEquals("relocate_gpkg_glibc failed:\n$output", 0, exitCode)

            assertTrue("arch/bin must stay a symlink", Files.isSymbolicLink(arch.resolve("bin").toPath()))
            assertTrue("arch/sbin must stay a symlink", Files.isSymbolicLink(arch.resolve("sbin").toPath()))
            assertTrue("arch/lib must stay a symlink", Files.isSymbolicLink(arch.resolve("lib").toPath()))
            assertTrue("arch/lib64 must stay a symlink", Files.isSymbolicLink(arch.resolve("lib64").toPath()))
            assertTrue("arch/usr/sbin must stay a symlink", Files.isSymbolicLink(arch.resolve("usr/sbin").toPath()))

            assertEquals("ldd-script", arch.resolve("usr/bin/ldd").readText())
            assertEquals("ldconfig-bin", arch.resolve("usr/bin/ldconfig").readText())
            assertEquals("glibc-lib", arch.resolve("usr/lib/libc.so.6").readText())
            assertEquals("stdio", arch.resolve("usr/include/stdio.h").readText())
            assertEquals("getconf", arch.resolve("usr/libexec/getconf").readText())
            assertEquals("utf8", arch.resolve("usr/share/i18n/UTF-8").readText())
            assertEquals("rpc-data", arch.resolve("etc/rpc").readText())
            assertEquals("nameserver 1.1.1.1\n", arch.resolve("etc/resolv.conf").readText())

            assertFalse("share/doc must be excluded", arch.resolve("usr/share/doc").exists())
            assertFalse("share/LICENSES must be excluded", arch.resolve("usr/share/LICENSES").exists())
            assertFalse("arch/usr/etc must not be created", arch.resolve("usr/etc").exists())
            assertFalse("arch/include must not be created", arch.resolve("include").exists())
            assertFalse("arch/share must not be created", arch.resolve("share").exists())
            assertFalse("arch/libexec must not be created", arch.resolve("libexec").exists())
            assertFalse("arch/data must be cleaned up", arch.resolve("data").exists())
        }

    @Test
    fun `install_makepkg_wrappers writes only to arch usr bin and preserves arch bin symlink`() =
        withSandbox { filesDir, cacheDir ->
            val arch = filesDir.resolve("arch")
            arch.resolve("usr/bin").mkdirs()
            Files.createSymbolicLink(arch.resolve("bin").toPath(), Path.of("usr/bin"))

            val (exitCode, output) = runSetupFunction(filesDir, cacheDir, "install_makepkg_wrappers")
            assertEquals("install_makepkg_wrappers failed:\n$output", 0, exitCode)

            assertTrue("arch/bin must stay a symlink", Files.isSymbolicLink(arch.resolve("bin").toPath()))
            assertTrue(arch.resolve("usr/bin/fakeroot").canExecute())
            assertTrue(arch.resolve("usr/bin/sudo").canExecute())
            assertTrue(arch.resolve("bin/fakeroot").canExecute())
            assertFalse("must not duplicate wrappers into glibc/bin", filesDir.resolve("glibc/bin/fakeroot").exists())
            assertFalse("must not duplicate wrappers into glibc/usr/bin", filesDir.resolve("glibc/usr/bin/sudo").exists())
        }

    @Test
    fun `is_arch_runtime_installed distinguishes partial failed state from complete install`() =
        withSandbox { filesDir, cacheDir ->
            val arch = filesDir.resolve("arch")
            arch.resolve("usr/bin").apply { mkdirs() }.resolve("fakeroot").writeText("wrapper")

            val (partialCode, _) = runSetupFunction(filesDir, cacheDir, "is_arch_runtime_installed")
            assertFalse("partial state must not be detected as installed", partialCode == 0)

            arch.resolve("usr/bin/bash").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
            arch.resolve("usr/bin/pacman").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
            arch.resolve("usr/lib").apply { mkdirs() }.resolve("libc.so.6").writeText("libc")
            arch.resolve("var/lib/pacman/local/filesystem-2024.11.21-1").mkdirs()
            Files.createSymbolicLink(arch.resolve("bin").toPath(), Path.of("usr/bin"))
            Files.createSymbolicLink(arch.resolve("lib").toPath(), Path.of("usr/lib"))

            val (completeCode, output) = runSetupFunction(filesDir, cacheDir, "is_arch_runtime_installed")
            assertEquals("complete runtime should be detected as installed:\n$output", 0, completeCode)
        }
}
