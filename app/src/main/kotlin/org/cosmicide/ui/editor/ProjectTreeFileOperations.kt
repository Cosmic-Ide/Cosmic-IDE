package org.cosmicide.ui.editor

import java.io.File

/** Owns validated filesystem mutations initiated by the project tree. */
internal class ProjectTreeFileOperations(rootDirectory: File) {
    private val root = rootDirectory.canonicalFile

    fun create(
        parentDirectory: File,
        name: String,
        suffix: String = "",
        directory: Boolean = false
    ): File {
        val parent = requireInsideRoot(parentDirectory, allowRoot = true)
        require(parent.isDirectory) { "The destination folder no longer exists" }
        val cleanName = validatedName(name)
        val finalName = if (suffix.isNotEmpty() && !cleanName.endsWith(suffix)) {
            cleanName + suffix
        } else {
            cleanName
        }
        val target = resolveChild(parent, finalName)
        require(!target.exists()) { "${target.name} already exists" }

        val created = if (directory) target.mkdir() else target.createNewFile()
        check(created) { "Could not create ${target.name}" }
        return target
    }

    fun createWithTemplate(
        parentDirectory: File,
        name: String,
        suffix: String = "",
        templateContent: String
    ): File {
        val created = create(
            parentDirectory = parentDirectory,
            name = name,
            suffix = suffix,
            directory = false
        )
        if (templateContent.isNotEmpty()) {
            created.writeText(templateContent)
        }
        return created
    }

    fun rename(targetFile: File, newName: String): File {
        val target = requireInsideRoot(targetFile)
        require(target.exists()) { "${target.name} no longer exists" }
        val parent = target.parentFile ?: error("The project root cannot be renamed")
        val renamed = resolveChild(parent, validatedName(newName))
        require(!renamed.exists()) { "${renamed.name} already exists" }
        check(target.renameTo(renamed)) { "Could not rename ${target.name}" }
        return renamed
    }

    fun duplicate(targetFile: File): File {
        val target = requireInsideRoot(targetFile)
        require(target.exists()) { "${target.name} no longer exists" }
        val parent = target.parentFile ?: error("The project root cannot be duplicated")
        val base = if (target.isFile) target.nameWithoutExtension else target.name
        val ext = if (target.isFile && target.extension.isNotEmpty()) ".${target.extension}" else ""

        var candidate = resolveChild(parent, "${base}_copy$ext")
        var counter = 2
        while (candidate.exists()) {
            candidate = resolveChild(parent, "${base}_copy_$counter$ext")
            counter++
        }

        if (target.isDirectory) {
            check(target.copyRecursively(candidate, overwrite = false)) {
                "Could not duplicate ${target.name}"
            }
        } else {
            target.copyTo(candidate, overwrite = false)
        }
        return candidate
    }

    fun move(sourceFile: File, destinationDirectory: File): File {
        val source = requireInsideRoot(sourceFile)
        val destDir = requireInsideRoot(destinationDirectory, allowRoot = true)
        require(source.exists()) { "${source.name} no longer exists" }
        require(destDir.isDirectory) { "Destination must be an existing folder" }
        if (source.isDirectory) {
            require(!destDir.toPath().startsWith(source.toPath())) {
                "Cannot move a folder into itself"
            }
        }
        val target = resolveChild(destDir, source.name)
        require(!target.exists()) { "${target.name} already exists in ${destDir.name}" }
        check(source.renameTo(target)) { "Could not move ${source.name}" }
        return target
    }

    fun delete(targetFile: File) {
        val target = requireInsideRoot(targetFile)
        require(target.exists()) { "${target.name} no longer exists" }
        check(target.deleteRecursively()) { "Could not delete ${target.name}" }
    }

    fun relativePath(file: File): String {
        val canonical = runCatching { file.canonicalFile }.getOrDefault(file)
        return canonical.relativeToOrNull(root)?.path?.replace('\\', '/') ?: file.name
    }

    fun inferPackageName(parentDirectory: File): String? {
        val rel = relativePath(parentDirectory)
        val markers = listOf("src/main/kotlin/", "src/main/java/", "src/test/kotlin/", "src/test/java/", "src/")
        for (marker in markers) {
            val idx = rel.indexOf(marker)
            if (idx >= 0) {
                val pkgPath = rel.substring(idx + marker.length).trim('/')
                if (pkgPath.isNotEmpty()) {
                    return pkgPath.replace('/', '.')
                }
            }
        }
        return null
    }

    private fun validatedName(rawName: String): String {
        val name = rawName.trim()
        require(name.isNotEmpty()) { "Name is required" }
        require(name != "." && name != "..") { "Invalid name" }
        require('/' !in name && '\\' !in name) { "Name cannot contain path separators" }
        return name
    }

    private fun resolveChild(parent: File, name: String): File {
        val target = parent.resolve(name).canonicalFile
        require(target.parentFile == parent.canonicalFile) {
            "The destination must remain inside its current folder"
        }
        requireInsideRoot(target)
        return target
    }

    private fun requireInsideRoot(file: File, allowRoot: Boolean = false): File {
        val target = file.canonicalFile
        val insideRoot = target.toPath().startsWith(root.toPath())
        require(insideRoot && (allowRoot || target != root)) {
            "Project tree operations must remain inside the project"
        }
        return target
    }

    companion object {
        fun kotlinClassTemplate(rawName: String, packageName: String?): String {
            val className = rawName.trim().removeSuffix(".kt").ifBlank { "NewClass" }
            return buildString {
                if (!packageName.isNullOrBlank()) {
                    appendLine("package $packageName")
                    appendLine()
                }
                appendLine("class $className {")
                appendLine("}")
            }
        }

        fun javaClassTemplate(rawName: String, packageName: String?): String {
            val className = rawName.trim().removeSuffix(".java").ifBlank { "NewClass" }
            return buildString {
                if (!packageName.isNullOrBlank()) {
                    appendLine("package $packageName;")
                    appendLine()
                }
                appendLine("public class $className {")
                appendLine("}")
            }
        }
    }
}
