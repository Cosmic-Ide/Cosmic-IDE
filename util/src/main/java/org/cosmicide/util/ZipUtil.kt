package org.cosmicide.util

import android.system.Os
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

fun InputStream.unzip(
    targetDir: File,
    stripPrefix: String = "",
    skipExisting: Boolean = false,
    symlinkManifest: String = ".symlinks"
) {
    targetDir.mkdirs()
    val canonicalTargetDir = targetDir.canonicalFile
    val normalizedStripPrefix = stripPrefix
        .replace('\\', '/')
        .trimStart('/')
        .trimEnd('/')
        .let { if (it.isEmpty()) "" else "$it/" }

    val symlinks = mutableListOf<Pair<String, String>>()

    fun cleanEntryName(name: String): String? {
        val cleanName = name
            .replace('\\', '/')
            .trimStart('/')

        if (cleanName.isBlank()) return null
        if (cleanName.indexOf('\u0000') != -1) return null

        val relativeName = if (normalizedStripPrefix.isNotEmpty()) {
            when {
                cleanName == normalizedStripPrefix.trimEnd('/') -> return null
                cleanName.startsWith(normalizedStripPrefix) -> cleanName.removePrefix(
                    normalizedStripPrefix
                )

                else -> return null
            }
        } else {
            cleanName
        }

        if (relativeName.isBlank()) return null

        val parts = relativeName.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it.isBlank() || it == "." || it == ".." }) return null

        return parts.joinToString("/")
    }

    ZipInputStream(this).use { zipIn ->
        while (true) {
            val ze = zipIn.nextEntry ?: break

            try {
                val relativeName = cleanEntryName(ze.name)
                    ?: continue

                if (!ze.isDirectory && relativeName == symlinkManifest) {
                    val manifestText = zipIn
                        .readBytes()
                        .toString(Charsets.UTF_8)

                    manifestText
                        .lineSequence()
                        .forEach { line ->
                            val tab = line.indexOf('\t')
                            if (tab <= 0) return@forEach

                            val linkPath = line.substring(0, tab).trim()
                            val linkTarget = line.substring(tab + 1).trim()

                            if (linkPath.isNotBlank() && linkTarget.isNotBlank()) {
                                symlinks += linkPath to linkTarget
                            }
                        }

                    continue
                }

                val resolved = resolveConfined(
                    baseDir = canonicalTargetDir,
                    relativePath = relativeName,
                    allowBaseDir = false
                ) ?: throw SecurityException("Entry with an illegal path: ${ze.name}")

                if (ze.isDirectory) {
                    resolved.mkdirs()
                    continue
                }

                val parent = resolved.parentFile
                if (parent != null) {
                    if (!isInsideCanonicalRoot(canonicalTargetDir, parent)) {
                        throw SecurityException("Entry parent escapes target directory: ${ze.name}")
                    }
                    parent.mkdirs()
                }

                if (!skipExisting || !resolved.exists()) {
                    resolved.outputStream().use { output ->
                        zipIn.copyTo(output)
                    }
                }
            } finally {
                try {
                    zipIn.closeEntry()
                } catch (_: Exception) {
                    // If a malformed entry or platform quirk already closed it,
                    // do not crash extraction cleanup.
                }
            }
        }
    }

    symlinks.forEach { (relativeLinkPath, rawTarget) ->
        val linkName = relativeLinkPath
            .replace('\\', '/')
            .trimStart('/')

        val targetName = rawTarget
            .replace('\\', '/')

        if (linkName.isBlank()) return@forEach
        if (targetName.isBlank()) return@forEach
        if (targetName.startsWith("/")) return@forEach
        if (linkName.indexOf('\u0000') != -1 || targetName.indexOf('\u0000') != -1) return@forEach

        val linkParts = linkName.split('/')
        if (linkParts.any { it.isBlank() || it == "." || it == ".." }) return@forEach

        val linkFile = resolveConfined(
            baseDir = canonicalTargetDir,
            relativePath = linkName,
            allowBaseDir = false
        ) ?: return@forEach

        val linkParent = linkFile.parentFile ?: return@forEach
        if (!isInsideCanonicalRoot(canonicalTargetDir, linkParent)) return@forEach

        val resolvedTarget = linkParent.resolve(targetName)
        if (!isInsideCanonicalRoot(canonicalTargetDir, resolvedTarget)) return@forEach

        linkParent.mkdirs()

        val existingSymlinkTarget = try {
            Os.readlink(linkFile.path)
        } catch (_: Exception) {
            null
        }

        if (existingSymlinkTarget == targetName) {
            return@forEach
        }

        if (linkFile.exists() || existingSymlinkTarget != null) {
            linkFile.delete()
        }

        Os.symlink(targetName, linkFile.path)
    }
}

fun InputStream.unzip(outputStream: OutputStream) {
    ZipInputStream(this).use { zipIn ->
        while (true) {
            val ze = zipIn.nextEntry ?: break

            try {
                if (!ze.isDirectory) {
                    zipIn.copyTo(outputStream)
                }
            } finally {
                try {
                    zipIn.closeEntry()
                } catch (_: Exception) {
                }
            }
        }
    }
}

fun File.compressToZip(outputStream: OutputStream) {
    ZipOutputStream(outputStream.buffered()).use { zipOut ->
        if (isFile) {
            zipOut.putNextEntry(ZipEntry(name))
            inputStream().use { input ->
                input.copyTo(zipOut)
            }
            zipOut.closeEntry()
            return
        }

        walk().forEach { file ->
            if (file.isFile) {
                val entryName = file.toRelativeString(this).replace(File.separatorChar, '/')
                val zipEntry = ZipEntry(entryName)
                zipOut.putNextEntry(zipEntry)

                file.inputStream().use { input ->
                    input.copyTo(zipOut)
                }

                zipOut.closeEntry()
            }
        }
    }
}
