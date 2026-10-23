package org.cosmicide.editor.lsp

import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.lsp.requests.Timeout
import io.github.rosemoe.sora.lsp.requests.Timeouts
import io.github.rosemoe.sora.lsp.utils.createTextDocumentIdentifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionContext
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.CodeActionTriggerKind
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.DeclarationParams
import org.eclipse.lsp4j.DefinitionParams
import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.ImplementationParams
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.LocationLink
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.ReferenceContext
import org.eclipse.lsp4j.ReferenceParams
import org.eclipse.lsp4j.RenameParams
import org.eclipse.lsp4j.ServerCapabilities
import org.eclipse.lsp4j.TypeDefinitionParams
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.io.File
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

data class LspNavTarget(
    val uri: String,
    val range: Range,
    val file: File?,
    val previewText: String? = null
) {
    val fileName: String
        get() = file?.name ?: uri.substringAfterLast('/')

    val lineNumber: Int
        get() = range.start.line + 1

    val columnNumber: Int
        get() = range.start.character + 1
}

object LspNavigationService {

    fun uriToFile(uriString: String): File? {
        return runCatching {
            val uri = URI(uriString)
            if (uri.scheme?.equals("file", ignoreCase = true) == true) {
                redirectLspFilePath(File(uri.path))
            } else {
                null
            }
        }.getOrNull()
    }

    fun resolvePreviewText(
        file: File?,
        line: Int,
        currentFile: File? = null,
        currentContent: String? = null
    ): String? {
        if (file == null) return null
        if (currentFile != null && currentContent != null && file.absolutePath == currentFile.absolutePath) {
            val lines = currentContent.lineSequence()
            return findBestPreviewLine(lines.drop(line))
        }
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            file.useLines { lines ->
                findBestPreviewLine(lines.drop(line))
            }
        }.getOrNull()
    }

    private fun findBestPreviewLine(lines: Sequence<String>): String? {
        val candidates = lines.take(5).map { it.trim() }.filter { it.isNotBlank() }.toList()
        if (candidates.isEmpty()) return null
        return candidates.firstOrNull { line ->
            !line.startsWith("@") && line != "{" && line != "}"
        } ?: candidates.first()
    }

    private fun Location.toNavTarget(
        currentFile: File? = null,
        currentContent: String? = null
    ): LspNavTarget {
        val f = uriToFile(uri)
        val preview = resolvePreviewText(f, range.start.line, currentFile, currentContent)
        return LspNavTarget(uri, range, f, preview)
    }

    private fun LocationLink.toNavTarget(
        currentFile: File? = null,
        currentContent: String? = null
    ): LspNavTarget {
        val targetRange = targetSelectionRange ?: targetRange
        val f = uriToFile(targetUri)
        val preview = resolvePreviewText(f, targetRange.start.line, currentFile, currentContent)
        return LspNavTarget(targetUri, targetRange, f, preview)
    }

    suspend fun queryDefinitions(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<LspNavTarget> = withContext(Dispatchers.IO) {
        val currentFile = lspEditor.uri.toFile()
        val currentContent = lspEditor.editorContent
        val params = DefinitionParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(Timeout[Timeouts.DEFINITION].toLong().milliseconds.coerceAtLeast(8.seconds)) {
                val result = lspEditor.requestManager.definition(params)?.await() ?: return@withTimeout emptyList()
                if (result.isLeft) {
                    result.left.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                } else {
                    result.right.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryDeclarations(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<LspNavTarget> = withContext(Dispatchers.IO) {
        val currentFile = lspEditor.uri.toFile()
        val currentContent = lspEditor.editorContent
        val params = DeclarationParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(8.seconds) {
                val result = lspEditor.requestManager.declaration(params)?.await() ?: return@withTimeout emptyList()
                if (result.isLeft) {
                    result.left.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                } else {
                    result.right.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryImplementations(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<LspNavTarget> = withContext(Dispatchers.IO) {
        val currentFile = lspEditor.uri.toFile()
        val currentContent = lspEditor.editorContent
        val params = ImplementationParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(8.seconds) {
                val result = lspEditor.requestManager.implementation(params)?.await() ?: return@withTimeout emptyList()
                if (result.isLeft) {
                    result.left.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                } else {
                    result.right.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryTypeDefinitions(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<LspNavTarget> = withContext(Dispatchers.IO) {
        val currentFile = lspEditor.uri.toFile()
        val currentContent = lspEditor.editorContent
        val params = TypeDefinitionParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(8.seconds) {
                val result = lspEditor.requestManager.typeDefinition(params)?.await() ?: return@withTimeout emptyList()
                if (result.isLeft) {
                    result.left.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                } else {
                    result.right.orEmpty().map { it.toNavTarget(currentFile, currentContent) }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryReferences(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): List<LspNavTarget> = withContext(Dispatchers.IO) {
        val currentFile = lspEditor.uri.toFile()
        val currentContent = lspEditor.editorContent
        val params = ReferenceParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column),
            ReferenceContext(true)
        )
        runCatching {
            withTimeout(Timeout[Timeouts.REFERENCES].toLong().milliseconds.coerceAtLeast(10.seconds)) {
                val result = lspEditor.requestManager.references(params)?.await().orEmpty()
                result.filterNotNull().map { it.toNavTarget(currentFile, currentContent) }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryRename(
        lspEditor: LspEditor,
        line: Int,
        column: Int,
        newName: String
    ): WorkspaceEdit? = withContext(Dispatchers.IO) {
        val params = RenameParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column),
            newName
        )
        runCatching {
            withTimeout(8.seconds) {
                lspEditor.requestManager.rename(params)?.await()
            }
        }.getOrNull()
    }

    suspend fun queryCodeActions(
        lspEditor: LspEditor,
        range: Range
    ): List<Either<Command, CodeAction>> = withContext(Dispatchers.IO) {
        val params = CodeActionParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            range,
            CodeActionContext(emptyList()).apply {
                triggerKind = CodeActionTriggerKind.Invoked
            }
        )
        runCatching {
            withTimeout(Timeout[Timeouts.CODEACTION].toLong().milliseconds.coerceAtLeast(8.seconds)) {
                lspEditor.requestManager.codeAction(params)?.await().orEmpty()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryHover(
        lspEditor: LspEditor,
        line: Int,
        column: Int
    ): String? = withContext(Dispatchers.IO) {
        val params = HoverParams(
            lspEditor.uri.createTextDocumentIdentifier(),
            Position(line, column)
        )
        runCatching {
            withTimeout(Timeout[Timeouts.HOVER].toLong().milliseconds.coerceAtLeast(8.seconds)) {
                val hover: Hover = lspEditor.requestManager.hover(params)?.await() ?: return@withTimeout null
                LspHoverFormatter.format(hover)
            }
        }.getOrNull()?.takeIf(String::isNotBlank)
    }
}

fun ServerCapabilities?.supportsDefinition(): Boolean {
    val p = this?.definitionProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsDeclaration(): Boolean {
    val p = this?.declarationProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsImplementation(): Boolean {
    val p = this?.implementationProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsTypeDefinition(): Boolean {
    val p = this?.typeDefinitionProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsReferences(): Boolean {
    val p = this?.referencesProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsRename(): Boolean {
    val p = this?.renameProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsCodeAction(): Boolean {
    val p = this?.codeActionProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsHover(): Boolean {
    val p = this?.hoverProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.hasAnySymbolAction(): Boolean {
    return supportsDefinition() || supportsDeclaration() || supportsImplementation() ||
            supportsTypeDefinition() || supportsReferences() || supportsRename() ||
            supportsCodeAction() || supportsHover()
}

fun io.github.rosemoe.sora.text.Content.getIdentifierRangeAt(line: Int, column: Int): Range? {
    if (line < 0 || line >= lineCount) return null
    val lineText = getLineString(line)
    if (lineText.isEmpty()) return null
    val col = column.coerceIn(0, lineText.length)
    val checkIdx = if (col < lineText.length && (lineText[col].isJavaIdentifierPart() || lineText[col] == '$')) {
        col
    } else {
        return null
    }

    var start = checkIdx
    while (start > 0 && (lineText[start - 1].isJavaIdentifierPart() || lineText[start - 1] == '$')) {
        start--
    }
    var end = checkIdx
    while (end < lineText.length && (lineText[end].isJavaIdentifierPart() || lineText[end] == '$')) {
        end++
    }
    if (start >= end) return null
    return Range(Position(line, start), Position(line, end))
}

fun io.github.rosemoe.sora.text.Content.getIdentifierAt(line: Int, column: Int): String? {
    val range = getIdentifierRangeAt(line, column) ?: return null
    return getLineString(line).substring(range.start.character, range.end.character)
}

fun redirectLspFilePath(file: File): File {
    val path = file.absolutePath
    if (!path.startsWith("/tmp/")) return file
    val relative = path.removePrefix("/tmp/")

    val candidates = mutableListOf<File>()
    System.getenv("TMPDIR")?.takeIf { it.isNotBlank() }?.let { candidates.add(File(it, relative)) }
    System.getenv("TEMP")?.takeIf { it.isNotBlank() }?.let { candidates.add(File(it, relative)) }
    System.getenv("TMP")?.takeIf { it.isNotBlank() }?.let { candidates.add(File(it, relative)) }
    // Common app-private locations
    runCatching {
        val appDir = file.parentFile?.parentFile?.parentFile?.parentFile // rough guess
    }
    // Try to find under common cosmic dirs if they exist
    listOf(
        "/data/data/org.cosmicide/files/arch/tmp",
        "/data/data/org.cosmicide/files/glibc/tmp",
        "/data/user/0/org.cosmicide/files/arch/tmp",
        "/data/user/0/org.cosmicide/files/glibc/tmp"
    ).forEach { candidates.add(File(it, relative)) }

    for (candidate in candidates) {
        if (candidate.exists()) {
            return candidate
        }
    }

    // Also try recursive search in common tmp dirs as last resort
    listOf(
        "/data/data/org.cosmicide/files/arch/tmp",
        "/data/data/org.cosmicide/files/glibc/tmp",
        "/data/user/0/org.cosmicide/files/arch/tmp",
        "/data/user/0/org.cosmicide/files/glibc/tmp"
    ).forEach { base ->
        val baseDir = File(base)
        if (!baseDir.exists()) return@forEach
        val matches = findAllBySuffix(baseDir, relative)
        if (matches.isNotEmpty()) {
            return matches.first()
        }
        val nameMatches = findAll(baseDir, relative.substringAfterLast('/'))
        if (nameMatches.isNotEmpty()) {
            // pick one that ends with the full relative path suffix
            val match = nameMatches.firstOrNull { it.absolutePath.replace('\\', '/').endsWith(relative) }
            if (match != null) return match
            // else just pick first match as last resort
            return nameMatches.first()
        }
    }

    return file
}

private fun findAllBySuffix(dir: File, suffix: String): List<File> {
    if (!dir.exists() || !dir.isDirectory) return emptyList()
    val result = mutableListOf<File>()
    try {
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                result.addAll(findAllBySuffix(child, suffix))
            } else if (child.isFile) {
                if (child.absolutePath.replace('\\', '/').endsWith(suffix)) {
                    result.add(child)
                }
            }
        }
    } catch (_: Exception) {
    }
    return result
}

private fun findFile(dir: File, name: String): File? {
    if (!dir.exists() || !dir.isDirectory) return null
    val direct = File(dir, name)
    if (direct.exists()) return direct
    dir.listFiles()?.forEach { child ->
        if (child.isDirectory) {
            val found = findFile(child, name)
            if (found != null) return found
        }
    }
    return null
}

private fun findAll(dir: File, name: String): List<File> {
    if (!dir.exists() || !dir.isDirectory) return emptyList()
    val result = mutableListOf<File>()
    val direct = File(dir, name)
    if (direct.exists()) result.add(direct)
    dir.listFiles()?.forEach { child ->
        if (child.isDirectory) {
            result.addAll(findAll(child, name))
        }
    }
    return result
}

