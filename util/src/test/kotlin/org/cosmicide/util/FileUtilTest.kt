package org.cosmicide.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class FileUtilTest {
    @Test
    fun `initialization creates each persistent data root`() {
        val root = Files.createTempDirectory("cosmic-file-util").toFile()
        try {
            FileUtil.init(root)

            assertTrue(FileUtil.isInitialized)
            assertEquals(root.resolve("projects"), FileUtil.projectDir)
            assertEquals(root.resolve("plugins"), FileUtil.pluginDir)
            assertTrue(FileUtil.projectDir.isDirectory)
            assertTrue(FileUtil.pluginDir.isDirectory)
        } finally {
            root.deleteRecursively()
        }
    }
}
