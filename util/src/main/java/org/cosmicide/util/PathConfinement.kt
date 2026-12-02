/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.util

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

private const val MAX_SYMLINK_DEPTH = 40

/**
 * Returns true if [candidate] resolves strictly within [root] (or equals [root] when
 * [allowRoot] is true) after canonicalizing existing path segments and checking symbolic links
 * — including dangling symlinks — along the path.
 *
 * Uses segment-based [Path.startsWith] comparison to avoid prefix traps such as
 * `/foo/bar2` matching `/foo/bar`.
 */
fun isInsideCanonicalRoot(
    root: File,
    candidate: File,
    allowRoot: Boolean = true
): Boolean {
    val canonicalRoot = resolveRealOrNormalizedPath(root) ?: return false
    val resolvedCandidate = resolveRealOrNormalizedPath(candidate) ?: return false
    if (!resolvedCandidate.startsWith(canonicalRoot)) return false
    if (!allowRoot && resolvedCandidate == canonicalRoot) return false
    return true
}

/**
 * Resolves [relativePath] under [baseDir] and verifies that the resolved path (including any
 * existing or dangling symbolic links along the path) remains confined within [baseDir].
 *
 * Returns the resolved [File], or `null` if [relativePath] is absolute, contains NUL bytes,
 * traverses outside [baseDir], encounters a symlink cycle, or escapes [baseDir] via a symlink.
 */
fun resolveConfined(
    baseDir: File,
    relativePath: String,
    allowBaseDir: Boolean = true
): File? {
    if (relativePath.indexOf('\u0000') != -1) return null

    val normalizedInput = relativePath.replace('\\', '/')
    if (normalizedInput.startsWith("/")) return null
    if (hasWindowsDrivePrefix(normalizedInput)) return null

    val canonicalBase = resolveRealOrNormalizedPath(baseDir) ?: return null
    if (normalizedInput.isEmpty() || normalizedInput == ".") {
        return if (allowBaseDir) canonicalBase.toFile() else null
    }

    val segments = normalizedInput.split('/').filter { it.isNotEmpty() && it != "." }
    val resolvedPath = resolveSegmentsWithSymlinks(
        startDir = canonicalBase,
        segments = segments,
        depth = 0
    ) ?: return null

    if (!resolvedPath.startsWith(canonicalBase)) return null
    if (!allowBaseDir && resolvedPath == canonicalBase) return null
    return resolvedPath.toFile()
}

/**
 * Resolves a single direct child filename [childName] under [baseDir], rejecting empty names,
 * `.`, `..`, path separators (`/` or `\`), NUL bytes, and symlink escapes.
 */
fun resolveConfinedChild(
    baseDir: File,
    childName: String
): File? {
    if (childName.isEmpty() || childName == "." || childName == "..") return null
    if (childName.indexOf('\u0000') != -1) return null
    if (childName.indexOf('/') != -1 || childName.indexOf('\\') != -1) return null
    return resolveConfined(baseDir, childName, allowBaseDir = false)
}

private fun hasWindowsDrivePrefix(path: String): Boolean =
    path.length >= 2 && path[0].isLetter() && path[1] == ':'

/**
 * Resolves [file] to an absolute normalized [Path] where every existing component — and every
 * symbolic link target, even if dangling — has been expanded. Returns `null` on I/O error or
 * symlink loop.
 */
private fun resolveRealOrNormalizedPath(file: File): Path? {
    return try {
        val absolute = file.toPath().toAbsolutePath()
        val root = absolute.root ?: return null
        val segments = ArrayList<String>(absolute.nameCount)
        for (i in 0 until absolute.nameCount) {
            segments += absolute.getName(i).toString()
        }
        resolveSegmentsWithSymlinks(startDir = root, segments = segments, depth = 0)
    } catch (_: Exception) {
        null
    }
}

private fun resolveSegmentsWithSymlinks(
    startDir: Path,
    segments: List<String>,
    depth: Int
): Path? {
    if (depth > MAX_SYMLINK_DEPTH) return null

    var current = startDir.normalize()
    for (segment in segments) {
        if (segment.isEmpty() || segment == ".") continue
        if (segment == "..") {
            current = current.parent ?: return null
            continue
        }

        val next = current.resolve(segment)
        current = if (Files.isSymbolicLink(next)) {
            val linkTarget = try {
                Files.readSymbolicLink(next)
            } catch (_: IOException) {
                return null
            }
            val targetBase = if (linkTarget.isAbsolute) {
                linkTarget.root ?: return null
            } else {
                current
            }
            val targetSegments = ArrayList<String>(linkTarget.nameCount)
            for (i in 0 until linkTarget.nameCount) {
                targetSegments += linkTarget.getName(i).toString()
            }
            resolveSegmentsWithSymlinks(
                startDir = targetBase,
                segments = targetSegments,
                depth = depth + 1
            ) ?: return null
        } else {
            next
        }
    }
    return current.normalize()
}
