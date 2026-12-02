package org.cosmicide.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProjectTreeFileOperationsTest {
    @Test
    fun `creates renames and deletes entries inside project`() = withProject { root, operations ->
        val source = operations.create(root, "src", directory = true)
        val created = operations.create(source, "Main", suffix = ".kt")
        val renamed = operations.rename(created, "App.kt")

        assertEquals("App.kt", renamed.name)
        assertTrue(renamed.isFile)

        operations.delete(renamed)
        assertFalse(renamed.exists())
    }

    @Test
    fun `rejects path traversal names`() = withProject { root, operations ->
        assertThrows(IllegalArgumentException::class.java) {
            operations.create(root, "../outside")
        }
        assertThrows(IllegalArgumentException::class.java) {
            operations.create(root, "nested/file")
        }
    }

    @Test
    fun `cannot rename or delete project root`() = withProject { root, operations ->
        assertThrows(IllegalArgumentException::class.java) {
            operations.rename(root, "renamed")
        }
        assertThrows(IllegalArgumentException::class.java) {
            operations.delete(root)
        }
    }

    @Test
    fun `cannot mutate a file outside project`() = withProject { _, operations ->
        val outside = File.createTempFile("cosmic-outside", ".txt")
        try {
            assertThrows(IllegalArgumentException::class.java) {
                operations.delete(outside)
            }
        } finally {
            outside.delete()
        }
    }

    @Test
    fun `duplicates moves and creates templated classes with inferred package`() = withProject { root, operations ->
        val pkgDir = File(root, "src/main/kotlin/com/example/demo").apply { mkdirs() }
        val pkg = operations.inferPackageName(pkgDir)
        assertEquals("com.example.demo", pkg)

        val created = operations.createWithTemplate(
            parentDirectory = pkgDir,
            name = "Greeter",
            suffix = ".kt",
            templateContent = ProjectTreeFileOperations.kotlinClassTemplate("Greeter", pkg)
        )
        assertTrue(created.readText().contains("package com.example.demo"))
        assertTrue(created.readText().contains("class Greeter"))

        val dup1 = operations.duplicate(created)
        assertEquals("Greeter_copy.kt", dup1.name)
        val dup2 = operations.duplicate(created)
        assertEquals("Greeter_copy_2.kt", dup2.name)

        val targetDir = operations.create(root, "moved", directory = true)
        val moved = operations.move(dup1, targetDir)
        assertEquals(File(targetDir, "Greeter_copy.kt").canonicalFile, moved.canonicalFile)
        assertFalse(dup1.exists())
        assertTrue(moved.exists())

        // Cannot move directory into itself
        val childDir = operations.create(targetDir, "sub", directory = true)
        assertThrows(IllegalArgumentException::class.java) {
            operations.move(targetDir, childDir)
        }
    }

    private fun withProject(block: (File, ProjectTreeFileOperations) -> Unit) {
        val root = Files.createTempDirectory("cosmic-project").toFile()
        try {
            block(root, ProjectTreeFileOperations(root))
        } finally {
            root.deleteRecursively()
        }
    }
}
