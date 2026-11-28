package org.cosmicide.exec.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LinuxProcessRunnerTest {
    @Test
    fun `command parser handles whitespace quotes escapes and adjacent fragments`() {
        assertEquals(
            listOf("git", "commit", "-m", "hello world", "it's fine", "plain value"),
            LinuxProcessRunner.parseCommandLine(
                "  git commit -m \"hello world\" 'it\\'s fine' plain\\ value  "
            )
        )
        assertEquals(
            listOf("prefix-middle-suffix"),
            LinuxProcessRunner.parseCommandLine("prefix-\"middle\"-'suffix'")
        )
    }

    @Test
    fun `command parser preserves explicitly empty arguments`() {
        assertEquals(
            listOf("command", "", "", "end"),
            LinuxProcessRunner.parseCommandLine("command '' \"\" end")
        )
    }

    @Test
    fun `command parser preserves trailing escaped slash`() {
        assertEquals(listOf("path\\"), LinuxProcessRunner.parseCommandLine("path\\"))
    }

    @Test
    fun `command parser rejects unclosed quotes`() {
        val error = assertFails<IllegalArgumentException> {
            LinuxProcessRunner.parseCommandLine("command 'unfinished")
        }
        assertEquals("Unclosed quote in command", error.message)
    }

    @Test
    fun `absolute executable is returned without requiring existence`() {
        val absolute = File("/does/not/need/to/exist")

        assertEquals(
            absolute,
            LinuxProcessRunner.resolveExecutable(absolute.path, File("."), emptyList())
        )
    }

    @Test
    fun `relative executable path is resolved canonically against working directory`() =
        withTempDirectory { root ->
            val expected = root.resolve("tools/run").canonicalFile
            assertEquals(
                expected,
                LinuxProcessRunner.resolveExecutable("./tools/../tools/run", root, emptyList())
            )
        }

    @Test
    fun `path lookup selects first matching regular file`() = withTempDirectory { root ->
        val first = root.resolve("first").apply { mkdirs() }
        val second = root.resolve("second").apply { mkdirs() }
        first.resolve("tool").mkdir()
        val expected = second.resolve("tool").apply { writeText("binary") }

        assertEquals(
            expected,
            LinuxProcessRunner.resolveExecutable("tool", root, listOf(first, second))
        )
    }

    @Test
    fun `path lookup reports missing command`() = withTempDirectory { root ->
        val error = assertFails<IllegalArgumentException> {
            LinuxProcessRunner.resolveExecutable("definitely-not-cosmic-command", root, emptyList())
        }
        assertTrue(error.message.orEmpty().contains("Command not found"))
    }

    @Test
    fun `static ELF binary without PT_INTERP is identified as static`() =
        withTempDirectory { root ->
            val file = root.resolve("static_bin")
            createMockElf(file, hasInterpreter = false)
            with(LinuxProcessRunner) {
                assertTrue(file.isElfFile())
                assertFalse(file.hasElfProgramInterpreter())
            }
        }

    @Test
    fun `dynamic ELF binary with PT_INTERP is identified as dynamic`() = withTempDirectory { root ->
        val file = root.resolve("dynamic_bin")
        createMockElf(file, hasInterpreter = true)
        with(LinuxProcessRunner) {
            assertTrue(file.isElfFile())
            assertTrue(file.hasElfProgramInterpreter())
        }
    }

    @Test
    fun `resolveDefaultShell resolves valid shell from etc passwd`() = withTempDirectory { root ->
        val etc = root.resolve("etc").apply { mkdirs() }
        val bin = root.resolve("bin").apply { mkdirs() }
        val customShell = bin.resolve("zsh").apply { writeText("mock-shell") }

        etc.resolve("passwd").writeText(
            """
            root:x:0:0:root:/root:/bin/bash
            user:x:1000:1000:user:/home/user:/bin/zsh
            """.trimIndent()
        )

        assertEquals(customShell, LinuxProcessRunner.resolveDefaultShell(root))
    }

    @Test
    fun `resolveDefaultShell falls back to bin bash when etc passwd missing or invalid`() = withTempDirectory { root ->
        val etc = root.resolve("etc").apply { mkdirs() }
        val expected = root.resolve("bin/bash")

        // Missing passwd file
        assertEquals(expected, LinuxProcessRunner.resolveDefaultShell(root))

        // nologin shell
        etc.resolve("passwd").writeText("user:x:1000:1000:user:/home/user:/sbin/nologin\n")
        assertEquals(expected, LinuxProcessRunner.resolveDefaultShell(root))

        // Non-existent shell file
        etc.resolve("passwd").writeText("user:x:1000:1000:user:/home/user:/bin/nonexistent\n")
        assertEquals(expected, LinuxProcessRunner.resolveDefaultShell(root))
    }

    @Test
    fun `isShell verifies command against etc shells or known shells`() = withTempDirectory { root ->
        val etc = root.resolve("etc").apply { mkdirs() }
        etc.resolve("shells").writeText(
            """
            # Valid shells
            /bin/bash
            /bin/zsh
            /usr/bin/fish
            """.trimIndent()
        )

        assertTrue(LinuxProcessRunner.isShell("fish", root))
        assertTrue(LinuxProcessRunner.isShell("/usr/bin/fish", root))
        assertTrue(LinuxProcessRunner.isShell("zsh", root))
        assertFalse(LinuxProcessRunner.isShell("git", root))

        // Without etc/shells file
        etc.resolve("shells").delete()
        assertTrue(LinuxProcessRunner.isShell("bash", root))
        assertTrue(LinuxProcessRunner.isShell("sh", root))
        assertFalse(LinuxProcessRunner.isShell("python", root))
    }

    private fun createMockElf(file: File, hasInterpreter: Boolean) {
        val phnum = if (hasInterpreter) 2 else 1
        val buffer =
            java.nio.ByteBuffer.allocate(64 + phnum * 56).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buffer.put(
            byteArrayOf(
                0x7F.toByte(),
                'E'.code.toByte(),
                'L'.code.toByte(),
                'F'.code.toByte()
            )
        )
        buffer.put(2.toByte()) // ELFCLASS64
        buffer.put(1.toByte()) // ELFDATA2LSB
        buffer.put(1.toByte()) // EV_CURRENT
        buffer.position(16)
        buffer.putShort(2) // ET_EXEC
        buffer.putShort(183) // EM_AARCH64
        buffer.putInt(1) // e_version
        buffer.putLong(0x400000) // e_entry
        buffer.putLong(64) // e_phoff
        buffer.putLong(0) // e_shoff
        buffer.putInt(0) // e_flags
        buffer.putShort(64) // e_ehsize
        buffer.putShort(56) // e_phentsize
        buffer.putShort(phnum.toShort()) // e_phnum
        buffer.putShort(64) // e_shentsize
        buffer.putShort(0) // e_shnum
        buffer.putShort(0) // e_shstrndx

        // Program header 0: PT_LOAD (1)
        buffer.putInt(1) // p_type = PT_LOAD
        buffer.putInt(5) // p_flags = PF_R | PF_X
        buffer.putLong(0) // p_offset
        buffer.putLong(0x400000) // p_vaddr
        buffer.putLong(0x400000) // p_paddr
        buffer.putLong(0x1000) // p_filesz
        buffer.putLong(0x1000) // p_memsz
        buffer.putLong(0x1000) // p_align

        if (hasInterpreter) {
            // Program header 1: PT_INTERP (3)
            buffer.putInt(3) // p_type = PT_INTERP
            buffer.putInt(4) // p_flags = PF_R
            buffer.putLong(0x200) // p_offset
            buffer.putLong(0x400200) // p_vaddr
            buffer.putLong(0x400200) // p_paddr
            buffer.putLong(32) // p_filesz
            buffer.putLong(32) // p_memsz
            buffer.putLong(1) // p_align
        }

        file.writeBytes(buffer.array())
    }

    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("cosmic-exec-test").toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }
}

private inline fun <reified T : Throwable> assertFails(block: () -> Unit): T {
    try {
        block()
    } catch (error: Throwable) {
        if (error is T) return error
        throw AssertionError("Expected ${T::class.java.name}, got ${error::class.java.name}", error)
    }
    throw AssertionError("Expected ${T::class.java.name}")
}
