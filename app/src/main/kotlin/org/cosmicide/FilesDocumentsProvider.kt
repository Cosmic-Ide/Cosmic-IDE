/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import org.cosmicide.util.isInsideCanonicalRoot
import org.cosmicide.util.resolveConfined
import org.cosmicide.util.resolveConfinedChild
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.Path

class FilesDocumentsProvider : DocumentsProvider() {

    private val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        DocumentsContract.Document.COLUMN_FLAGS,
    )

    override fun onCreate(): Boolean = true

    private fun requireResolver(): DocumentsProviderPathResolver {
        val dataDir = context?.dataDir
            ?: throw FileNotFoundException("Application storage root is unavailable")
        return DocumentsProviderPathResolver(dataDir)
    }

    override fun queryRoots(projection: Array<String>?): Cursor {
        val result = MatrixCursor(
            projection ?: arrayOf(
                DocumentsContract.Root.COLUMN_ROOT_ID,
                DocumentsContract.Root.COLUMN_DOCUMENT_ID,
                DocumentsContract.Root.COLUMN_MIME_TYPES,
                DocumentsContract.Root.COLUMN_ICON,
                DocumentsContract.Root.COLUMN_TITLE,
                DocumentsContract.Root.COLUMN_SUMMARY,
                DocumentsContract.Root.COLUMN_FLAGS,
                DocumentsContract.Root.COLUMN_AVAILABLE_BYTES
            )
        )

        val context = context ?: return result

        result.addRow(
            arrayOf<Any>(
                ROOT_ID,
                ROOT_ID,
                "*/*",
                R.mipmap.ic_launcher,
                "Cosmic IDE Files",
                "Application data directory",
                DocumentsContract.Root.FLAG_LOCAL_ONLY or
                        DocumentsContract.Root.FLAG_SUPPORTS_CREATE or
                        DocumentsContract.Root.FLAG_SUPPORTS_SEARCH or
                        DocumentsContract.Root.FLAG_SUPPORTS_RECENTS or
                        DocumentsContract.Root.FLAG_SUPPORTS_IS_CHILD,
                context.dataDir.freeSpace
            )
        )

        return result
    }

    @Throws(FileNotFoundException::class)
    override fun queryDocument(documentId: String?, projection: Array<String>?): Cursor {
        val cols = projection ?: this.projection
        val result = MatrixCursor(cols)
        val resolver = requireResolver()
        val file = resolver.resolveDocumentId(documentId)

        if (file.exists()) {
            val canonicalDocId = resolver.documentIdForFile(file) ?: ROOT_ID
            result.addRow(buildDocumentRow(file, canonicalDocId, cols))
        }

        return result
    }

    @Throws(FileNotFoundException::class)
    override fun queryChildDocuments(
        parentDocumentId: String?,
        projection: Array<String>?,
        sortOrder: String?
    ): Cursor {
        val cols = projection ?: this.projection
        val result = MatrixCursor(cols)
        val resolver = requireResolver()
        val parent = resolver.resolveDocumentId(parentDocumentId)

        val files = parent.listFiles() ?: return result

        files.forEach { file ->
            val documentId = resolver.documentIdForFile(file) ?: return@forEach
            result.addRow(buildDocumentRow(file, documentId, cols))
        }

        return result
    }

    @Throws(FileNotFoundException::class)
    override fun openDocument(
        documentId: String?,
        mode: String?,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        val resolver = requireResolver()
        val file = resolver.resolveDocumentId(documentId)

        if (file.isDirectory) {
            throw FileNotFoundException("Cannot open directory as file: $documentId")
        }

        // External apps might call openDocument before createDocument loop completes
        val isWrite = mode?.contains("w") == true
        if (isWrite) {
            val parent = file.parentFile
            if (parent != null) {
                if (!resolver.isConfinedFile(parent)) {
                    throw FileNotFoundException("Parent escapes root for document $documentId")
                }
                parent.mkdirs()
            }
        }

        val accessMode = try {
            ParcelFileDescriptor.parseMode(mode ?: "r")
        } catch (e: IllegalArgumentException) {
            throw FileNotFoundException("Invalid open mode $mode: ${e.message}")
        }

        return try {
            ParcelFileDescriptor.open(file, accessMode)
        } catch (e: Exception) {
            throw FileNotFoundException("Failed to open document $documentId: ${e.localizedMessage}")
        }
    }

    @Throws(FileNotFoundException::class)
    override fun createDocument(
        parentDocumentId: String?,
        mimeType: String?,
        displayName: String?
    ): String? {
        val resolver = requireResolver()
        val parent = resolver.resolveDocumentId(parentDocumentId)

        if (!parent.exists()) {
            parent.mkdirs()
        }

        if (!parent.isDirectory || !parent.canWrite()) {
            return null
        }

        val targetName = displayName?.takeIf { it.isNotBlank() } ?: "document"
        val file = resolver.resolveChild(parent, targetName)
            ?: throw FileNotFoundException("Invalid document name: $targetName")

        return try {
            val created = if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                file.mkdir()
            } else {
                file.createNewFile()
            }
            if (created) resolver.documentIdForFile(file) else null
        } catch (_: Exception) {
            null
        }
    }

    @Throws(FileNotFoundException::class)
    override fun deleteDocument(documentId: String?) {
        val resolver = requireResolver()
        val file = resolver.resolveMutableDocument(documentId)
        if (file.exists()) {
            file.deleteRecursively()
        }
    }

    @Throws(FileNotFoundException::class)
    override fun renameDocument(documentId: String?, displayName: String?): String? {
        val resolver = requireResolver()
        val file = resolver.resolveMutableDocument(documentId)
        val parent = file.parentFile ?: return null
        val newName = displayName ?: return null
        val newFile = resolver.resolveChild(parent, newName)
            ?: throw FileNotFoundException("Invalid rename target: $newName")

        return if (file.exists() && file.renameTo(newFile)) {
            resolver.documentIdForFile(newFile)
        } else {
            null
        }
    }

    @Throws(FileNotFoundException::class)
    override fun copyDocument(sourceDocumentId: String?, targetParentDocumentId: String?): String? {
        val resolver = requireResolver()
        val source = resolver.resolveDocumentId(sourceDocumentId)
        val targetParent = resolver.resolveDocumentId(targetParentDocumentId)

        if (!source.exists() || !targetParent.isDirectory) return null

        val destination = resolver.resolveTransferDestination(source, targetParent) ?: return null
        if (destination.exists()) {
            destination.deleteRecursively()
        }

        return if (source.copyRecursively(destination)) {
            resolver.documentIdForFile(destination)
        } else {
            null
        }
    }

    @Throws(FileNotFoundException::class)
    override fun moveDocument(
        sourceDocumentId: String?,
        sourceParentDocumentId: String?,
        targetParentDocumentId: String?
    ): String? {
        val resolver = requireResolver()
        val source = resolver.resolveMutableDocument(sourceDocumentId)
        val targetParent = resolver.resolveDocumentId(targetParentDocumentId)

        if (!source.exists() || !targetParent.isDirectory) return null

        val destination = resolver.resolveTransferDestination(source, targetParent) ?: return null
        if (destination.exists()) {
            destination.deleteRecursively()
        }

        return if (source.renameTo(destination)) {
            resolver.documentIdForFile(destination)
        } else {
            null
        }
    }

    private fun buildDocumentRow(
        file: File,
        documentId: String,
        projection: Array<String>
    ): Array<Any> {
        val row = mutableListOf<Any>()

        val flags = if (file.isDirectory) {
            DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE or
                    DocumentsContract.Document.FLAG_SUPPORTS_DELETE or
                    DocumentsContract.Document.FLAG_SUPPORTS_RENAME or
                    DocumentsContract.Document.FLAG_SUPPORTS_MOVE or
                    DocumentsContract.Document.FLAG_SUPPORTS_COPY
        } else {
            DocumentsContract.Document.FLAG_SUPPORTS_WRITE or
                    DocumentsContract.Document.FLAG_SUPPORTS_DELETE or
                    DocumentsContract.Document.FLAG_SUPPORTS_RENAME or
                    DocumentsContract.Document.FLAG_SUPPORTS_MOVE or
                    DocumentsContract.Document.FLAG_SUPPORTS_COPY
        }

        val mimeType = if (file.isDirectory) {
            DocumentsContract.Document.MIME_TYPE_DIR
        } else {
            getMimeType(file)
        }

        projection.forEach { col ->
            when (col) {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID -> row.add(documentId)
                DocumentsContract.Document.COLUMN_DISPLAY_NAME -> row.add(file.name)
                DocumentsContract.Document.COLUMN_MIME_TYPE -> row.add(mimeType)
                DocumentsContract.Document.COLUMN_SIZE -> row.add(file.length())
                DocumentsContract.Document.COLUMN_LAST_MODIFIED -> row.add(file.lastModified())
                DocumentsContract.Document.COLUMN_FLAGS -> row.add(flags)
                else -> row.add("")
            }
        }

        return row.toTypedArray()
    }

    private fun getMimeType(file: File): String {
        val extension = file.extension
        return when (extension.lowercase()) {
            "txt" -> "text/plain"
            "pdf" -> "application/pdf"
            "xml" -> "text/xml"
            "json" -> "application/json"
            "java" -> "text/x-java"
            "kt" -> "text/x-kotlin"
            "py" -> "text/x-python"
            "js" -> "text/javascript"
            "ts" -> "text/typescript"
            "html" -> "text/html"
            "css" -> "text/css"
            "md" -> "text/markdown"
            "png", "jpg", "jpeg", "gif", "webp" -> "image/${extension.lowercase()}"
            else -> "application/octet-stream"
        }
    }

    @Throws(FileNotFoundException::class)
    override fun querySearchDocuments(
        rootId: String?,
        query: String?,
        projection: Array<String>?
    ): Cursor {
        val cols = projection ?: this.projection
        val result = MatrixCursor(cols)
        if (query.isNullOrEmpty()) return result

        val resolver = requireResolver()
        val root = resolver.resolveDocumentId(rootId)
        val visitedDirs = HashSet<Path>()

        fun searchFiles(dir: File, searchQuery: String, depth: Int) {
            if (depth > MAX_SEARCH_DEPTH) return
            val canonicalDir = runCatching { dir.canonicalFile.toPath() }.getOrNull() ?: return
            if (!visitedDirs.add(canonicalDir)) return

            val files = dir.listFiles() ?: return

            files.forEach { file ->
                val documentId = resolver.documentIdForFile(file) ?: return@forEach
                if (file.name.contains(searchQuery, ignoreCase = true)) {
                    result.addRow(buildDocumentRow(file, documentId, cols))
                }

                if (file.isDirectory && !Files.isSymbolicLink(file.toPath())) {
                    searchFiles(file, searchQuery, depth + 1)
                }
            }
        }

        searchFiles(root, query, 0)
        return result
    }

    override fun isChildDocument(parentDocumentId: String?, documentId: String?): Boolean {
        if (parentDocumentId == null || documentId == null) return false
        return try {
            requireResolver().isChildDocument(parentDocumentId, documentId)
        } catch (_: FileNotFoundException) {
            false
        }
    }

    companion object {
        internal const val ROOT_ID = "Files"
        private const val MAX_SEARCH_DEPTH = 64
    }
}

/**
 * Canonical path-confinement resolver for [FilesDocumentsProvider].
 * All document IDs, child names, and transfer targets are validated against [rootDir].
 */
internal class DocumentsProviderPathResolver(rootDir: File) {

    val canonicalRoot: File = rootDir.canonicalFile

    fun isConfinedFile(candidate: File): Boolean =
        isInsideCanonicalRoot(canonicalRoot, candidate, allowRoot = true)

    @Throws(FileNotFoundException::class)
    fun resolveDocumentId(documentId: String?): File {
        if (documentId == null || documentId == FilesDocumentsProvider.ROOT_ID) {
            return canonicalRoot
        }
        return resolveConfined(
            baseDir = canonicalRoot,
            relativePath = documentId,
            allowBaseDir = true
        ) ?: throw FileNotFoundException("Invalid or unconfined document ID: $documentId")
    }

    @Throws(FileNotFoundException::class)
    fun resolveMutableDocument(documentId: String?): File {
        val file = resolveDocumentId(documentId)
        if (file == canonicalRoot) {
            throw FileNotFoundException("Cannot modify root directory")
        }
        return file
    }

    fun resolveChild(parent: File, childName: String): File? {
        if (!isInsideCanonicalRoot(canonicalRoot, parent, allowRoot = true)) return null
        val child = resolveConfinedChild(parent, childName) ?: return null
        return child.takeIf { isInsideCanonicalRoot(canonicalRoot, it, allowRoot = false) }
    }

    /**
     * Resolves the destination of a copy or move operation, rejecting escapes, same-file
     * self-overwrites, and transfers of a directory into itself or any of its descendants.
     */
    fun resolveTransferDestination(source: File, targetParent: File): File? {
        if (!isInsideCanonicalRoot(canonicalRoot, source, allowRoot = true)) return null
        if (!isInsideCanonicalRoot(canonicalRoot, targetParent, allowRoot = true)) return null

        val destination = resolveChild(targetParent, source.name) ?: return null
        if (isInsideCanonicalRoot(source, destination, allowRoot = true)) {
            return null
        }
        return destination
    }

    fun documentIdForFile(file: File): String? {
        if (!isInsideCanonicalRoot(canonicalRoot, file, allowRoot = true)) return null
        val canonicalFile = runCatching { file.canonicalFile }.getOrNull() ?: return null
        if (canonicalFile == canonicalRoot) return FilesDocumentsProvider.ROOT_ID

        val relativePath = canonicalRoot.toPath().relativize(canonicalFile.toPath())
        val segments = (0 until relativePath.nameCount).map { relativePath.getName(it).toString() }
        return if (segments.isEmpty()) FilesDocumentsProvider.ROOT_ID else segments.joinToString("/")
    }

    fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        val parent = try {
            resolveDocumentId(parentDocumentId)
        } catch (_: FileNotFoundException) {
            return false
        }
        val doc = try {
            resolveDocumentId(documentId)
        } catch (_: FileNotFoundException) {
            return false
        }
        return isInsideCanonicalRoot(parent, doc, allowRoot = true)
    }
}
