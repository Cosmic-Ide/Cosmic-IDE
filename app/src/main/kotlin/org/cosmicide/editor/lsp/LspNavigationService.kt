/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.util.FileUtil
import org.eclipse.lsp4j.DocumentSymbol
import org.eclipse.lsp4j.DocumentSymbolParams
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.LocationLink
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.ServerCapabilities
import org.eclipse.lsp4j.SymbolInformation
import org.eclipse.lsp4j.SymbolKind
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.WorkspaceSymbolParams
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.io.File
import java.net.URI
import kotlin.time.Duration.Companion.seconds

@Immutable
data class LspWorkspaceSymbolItem(
    val name: String,
    val kind: SymbolKind,
    val containerName: String?,
    val target: LspNavTarget
)

@Immutable
data class LspDocumentSymbolItem(
    val name: String,
    val detail: String?,
    val kind: SymbolKind,
    val range: Range,
    val selectionRange: Range,
    val children: List<LspDocumentSymbolItem> = emptyList()
) {
    fun flatten(): List<LspDocumentSymbolItem> {
        val list = mutableListOf(this)
        children.forEach { list.addAll(it.flatten()) }
        return list
    }
}

data class DecodedSemanticToken(
    val line: Int,
    val startChar: Int,
    val length: Int,
    val tokenType: String,
    val tokenModifiers: List<String>
)

@Immutable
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

    val locationKey: String
        get() = "${(file?.absolutePath ?: uri).replace('\\', '/')}:" +
                "${range.start.line}:${range.start.character}"
}

object LspNavigationService {

    val SEMANTIC_TOKEN_TYPES = listOf(
        "type", "class", "enum", "interface", "struct",
        "typeParameter", "parameter", "variable", "property", "enumMember",
        "event", "function", "method", "macro", "keyword", "modifier",
        "comment", "string", "number", "regexp", "operator", "decorator", "namespace"
    )

    val SEMANTIC_TOKEN_MODIFIERS = listOf(
        "declaration", "definition", "readonly", "static", "deprecated",
        "abstract", "async", "modification", "documentation", "defaultLibrary"
    )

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

    fun isPositionInRange(line: Int, column: Int, range: Range): Boolean {
        if (line < range.start.line || line > range.end.line) return false
        if (line == range.start.line && column < range.start.character) return false
        if (line == range.end.line && column > range.end.character) return false
        return true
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

    fun Location.toNavTarget(
        currentFile: File? = null,
        currentContent: String? = null
    ): LspNavTarget {
        val f = uriToFile(uri)
        val preview = resolvePreviewText(f, range.start.line, currentFile, currentContent)
        return LspNavTarget(uri, range, f, preview)
    }

    fun LocationLink.toNavTarget(
        currentFile: File? = null,
        currentContent: String? = null
    ): LspNavTarget {
        val targetRange = targetSelectionRange ?: targetRange
        val f = uriToFile(targetUri)
        val preview = resolvePreviewText(f, targetRange.start.line, currentFile, currentContent)
        return LspNavTarget(targetUri, targetRange, f, preview)
    }

    suspend fun queryWorkspaceSymbols(
        session: LspSession,
        query: String
    ): List<LspWorkspaceSymbolItem> = withContext(Dispatchers.IO) {
        if (!session.capabilities.supportsWorkspaceSymbol()) return@withContext emptyList()
        val params = WorkspaceSymbolParams(query)
        runCatching {
            withTimeout(8.seconds) {
                val future = session.server.workspaceService.symbol(params)
                val response = future?.get() ?: return@withTimeout emptyList()
                val results = mutableListOf<LspWorkspaceSymbolItem>()
                if (response.isLeft) {
                    response.left?.forEach { sym ->
                        val target = sym.location.toNavTarget()
                        results.add(
                            LspWorkspaceSymbolItem(
                                name = sym.name,
                                kind = sym.kind,
                                containerName = sym.containerName,
                                target = target
                            )
                        )
                    }
                } else {
                    response.right?.forEach { sym ->
                        val loc = sym.location
                        val target = if (loc.isLeft) {
                            loc.left.toNavTarget()
                        } else {
                            val wsLoc = loc.right
                            val f = uriToFile(wsLoc.uri)
                            LspNavTarget(wsLoc.uri, Range(Position(0, 0), Position(0, 0)), f, null)
                        }
                        results.add(
                            LspWorkspaceSymbolItem(
                                name = sym.name,
                                kind = sym.kind,
                                containerName = sym.containerName,
                                target = target
                            )
                        )
                    }
                }
                results
            }
        }.getOrDefault(emptyList())
    }

    suspend fun queryDocumentSymbols(
        session: LspSession,
        file: File
    ): List<LspDocumentSymbolItem> = withContext(Dispatchers.IO) {
        val uri = file.toURI().toString()
        val params = DocumentSymbolParams(TextDocumentIdentifier(uri))
        runCatching {
            withTimeout(8.seconds) {
                val response = session.server.textDocumentService.documentSymbol(params)?.get().orEmpty()
                parseDocumentSymbols(response)
            }
        }.getOrDefault(emptyList())
    }

    private fun parseDocumentSymbols(
        raw: List<Either<SymbolInformation, DocumentSymbol>>
    ): List<LspDocumentSymbolItem> {
        return raw.mapNotNull { either ->
            if (either.isLeft) {
                val info = either.left ?: return@mapNotNull null
                LspDocumentSymbolItem(
                    name = info.name,
                    detail = info.containerName,
                    kind = info.kind,
                    range = info.location.range,
                    selectionRange = info.location.range,
                    children = emptyList()
                )
            } else {
                val docSym = either.right ?: return@mapNotNull null
                toDocumentSymbolItem(docSym)
            }
        }
    }

    private fun toDocumentSymbolItem(docSym: DocumentSymbol): LspDocumentSymbolItem {
        return LspDocumentSymbolItem(
            name = docSym.name,
            detail = docSym.detail,
            kind = docSym.kind,
            range = docSym.range,
            selectionRange = docSym.selectionRange ?: docSym.range,
            children = docSym.children.orEmpty().map { toDocumentSymbolItem(it) }
        )
    }

    fun decodeSemanticTokens(
        data: List<Int>,
        tokenTypes: List<String>,
        tokenModifiers: List<String>
    ): List<DecodedSemanticToken> {
        val result = mutableListOf<DecodedSemanticToken>()
        var currentLine = 0
        var currentStartChar = 0
        var i = 0
        while (i + 4 < data.size) {
            val deltaLine = data[i]
            val deltaStartChar = data[i + 1]
            val length = data[i + 2]
            val tokenTypeIdx = data[i + 3]
            val tokenModifiersBitmask = data[i + 4]

            currentLine += deltaLine
            if (deltaLine > 0) {
                currentStartChar = deltaStartChar
            } else {
                currentStartChar += deltaStartChar
            }

            val type = tokenTypes.getOrNull(tokenTypeIdx) ?: "unknown"
            val mods = mutableListOf<String>()
            for (bit in tokenModifiers.indices) {
                if ((tokenModifiersBitmask and (1 shl bit)) != 0) {
                    mods.add(tokenModifiers[bit])
                }
            }

            result.add(DecodedSemanticToken(currentLine, currentStartChar, length, type, mods))
            i += 5
        }
        return result
    }

    fun comparePositions(a: Position, b: Position): Int {
        val lineDiff = a.line.compareTo(b.line)
        return if (lineDiff != 0) lineDiff else a.character.compareTo(b.character)
    }

    fun applyTextEdits(buffer: TextBuffer, edits: List<TextEdit>) {
        if (edits.isEmpty()) return
        val sorted = edits.withIndex().sortedWith { a, b ->
            val endCmp = comparePositions(b.value.range.end, a.value.range.end)
            if (endCmp != 0) endCmp
            else {
                val startCmp = comparePositions(b.value.range.start, a.value.range.start)
                if (startCmp != 0) startCmp else b.index.compareTo(a.index)
            }
        }
        for (indexedEdit in sorted) {
            val range = indexedEdit.value.range
            val r = TextRange(
                TextPosition(range.start.line, range.start.character),
                TextPosition(range.end.line, range.end.character)
            )
            buffer.replace(r, indexedEdit.value.newText)
        }
    }
}

fun ServerCapabilities?.supportsFormatting(): Boolean {
    val p = this?.documentFormattingProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsRangeFormatting(): Boolean {
    val p = this?.documentRangeFormattingProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsDocumentHighlight(): Boolean {
    val p = this?.documentHighlightProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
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

fun ServerCapabilities?.supportsPrepareRename(): Boolean {
    val p = this?.renameProvider ?: return false
    return p.isRight && p.right?.prepareProvider == true
}

fun ServerCapabilities?.supportsCodeAction(): Boolean {
    val p = this?.codeActionProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsHover(): Boolean {
    val p = this?.hoverProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsWorkspaceSymbol(): Boolean {
    val p = this?.workspaceSymbolProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsDocumentSymbol(): Boolean {
    val p = this?.documentSymbolProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsCallHierarchy(): Boolean {
    val p = this?.callHierarchyProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsTypeHierarchy(): Boolean {
    val p = this?.typeHierarchyProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsSelectionRange(): Boolean {
    val p = this?.selectionRangeProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsDocumentLink(): Boolean {
    return this?.documentLinkProvider != null
}

fun ServerCapabilities?.supportsDocumentColor(): Boolean {
    val p = this?.colorProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsInlayHints(): Boolean {
    val p = this?.inlayHintProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsSemanticTokens(): Boolean {
    return this?.semanticTokensProvider != null
}

fun ServerCapabilities?.supportsFoldingRange(): Boolean {
    val p = this?.foldingRangeProvider ?: return false
    return (p.isLeft && p.left == true) || (p.isRight && p.right != null)
}

fun ServerCapabilities?.supportsCodeLens(): Boolean {
    return this?.codeLensProvider != null
}

fun ServerCapabilities?.supportsOnTypeFormatting(): Boolean {
    return this?.documentOnTypeFormattingProvider != null
}

fun ServerCapabilities?.hasAnySymbolAction(): Boolean {
    return supportsDefinition() || supportsDeclaration() || supportsImplementation() ||
            supportsTypeDefinition() || supportsReferences() || supportsRename() ||
            supportsCodeAction() || supportsHover() || supportsCallHierarchy() ||
            supportsTypeHierarchy() || supportsDocumentLink() || supportsDocumentColor() ||
            supportsCodeLens()
}

fun TextBuffer.getIdentifierRangeAt(line: Int, column: Int): Range? {
    if (line < 0 || line >= lineCount) return null
    val lineText = getLine(line)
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

fun TextBuffer.getIdentifierAt(line: Int, column: Int): String? {
    val range = getIdentifierRangeAt(line, column) ?: return null
    return getLine(line).substring(range.start.character, range.end.character)
}

/**
 * Resolves a `file:///tmp/...` URI reported by a language server to the app-private directory that
 * the glibc path shim mounted as `/tmp` inside the server process.
 */
fun redirectLspFilePath(file: File): File {
    val path = file.absolutePath
    if (!path.startsWith("/tmp/")) return file
    val relative = path.removePrefix("/tmp/")

    val tmpRoots = buildList {
        System.getenv("TMPDIR")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
        System.getenv("TEMP")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
        System.getenv("TMP")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
        if (FileUtil.isInitialized) {
            add(FileUtil.dataDir.resolve("arch/tmp"))
            add(FileUtil.dataDir.resolve("glibc/tmp"))
        }
    }.distinctBy { it.absolutePath }

    tmpRoots.forEach { root ->
        val candidate = File(root, relative)
        if (candidate.exists()) return candidate
    }

    tmpRoots.forEach { root ->
        if (!root.isDirectory) return@forEach
        findAllBySuffix(root, relative)?.let { return it }
        val nameMatches = findAll(root, relative.substringAfterLast('/'))
        nameMatches.firstOrNull { it.absolutePath.replace('\\', '/').endsWith(relative) }
            ?.let { return it }
        nameMatches.firstOrNull()?.let { return it }
    }

    return file
}

private fun findAllBySuffix(dir: File, suffix: String): File? {
    if (!dir.isDirectory) return null
    val children = runCatching { dir.listFiles() }.getOrNull() ?: return null
    for (child in children) {
        if (child.isDirectory) {
            findAllBySuffix(child, suffix)?.let { return it }
        } else if (child.isFile && child.absolutePath.replace('\\', '/').endsWith(suffix)) {
            return child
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
