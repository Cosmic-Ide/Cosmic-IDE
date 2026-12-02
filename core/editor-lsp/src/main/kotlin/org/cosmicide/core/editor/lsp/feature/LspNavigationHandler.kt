package org.cosmicide.core.editor.lsp.feature

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.lsp.LspEditorCallbacks
import org.cosmicide.core.editor.lsp.LspServerClient
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.state.EditorState
import org.eclipse.lsp4j.DeclarationParams
import org.eclipse.lsp4j.DefinitionParams
import org.eclipse.lsp4j.ImplementationParams
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.LocationLink
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.ReferenceContext
import org.eclipse.lsp4j.ReferenceParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TypeDefinitionParams
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.net.URI

/**
 * Handles navigation operations (definition, type definition, implementation, declaration, references).
 */
class LspNavigationHandler(
    private val state: EditorState,
    private val uri: URI,
    var client: LspServerClient,
    private val callbacks: () -> LspEditorCallbacks,
    private val ioDispatcher: CoroutineDispatcher,
    private val mainDispatcher: CoroutineDispatcher
) {

    suspend fun goToDefinition(
        line: Int = state.cursorPosition.line,
        column: Int = state.cursorPosition.column
    ): Boolean = withContext(ioDispatcher) {
        runCatching {
            val params = DefinitionParams(
                TextDocumentIdentifier(uri.toString()),
                Position(line, column)
            )
            val result = client.definition(params) ?: return@runCatching false
            navigateLocationResult(result, "definition")
        }.getOrElse {
            withContext(mainDispatcher) {
                callbacks().onShowMessage("No definition found", false)
            }
            false
        }
    }

    suspend fun goToTypeDefinition(
        line: Int = state.cursorPosition.line,
        column: Int = state.cursorPosition.column
    ): Boolean = withContext(ioDispatcher) {
        runCatching {
            val params = TypeDefinitionParams(
                TextDocumentIdentifier(uri.toString()),
                Position(line, column)
            )
            val result = client.typeDefinition(params) ?: return@runCatching false
            navigateLocationResult(result, "type definition")
        }.getOrElse {
            withContext(mainDispatcher) {
                callbacks().onShowMessage("No type definition found", false)
            }
            false
        }
    }

    suspend fun goToImplementation(
        line: Int = state.cursorPosition.line,
        column: Int = state.cursorPosition.column
    ): Boolean = withContext(ioDispatcher) {
        runCatching {
            val params = ImplementationParams(
                TextDocumentIdentifier(uri.toString()),
                Position(line, column)
            )
            val result = client.implementation(params) ?: return@runCatching false
            navigateLocationResult(result, "implementation")
        }.getOrElse {
            withContext(mainDispatcher) {
                callbacks().onShowMessage("No implementation found", false)
            }
            false
        }
    }

    suspend fun goToDeclaration(
        line: Int = state.cursorPosition.line,
        column: Int = state.cursorPosition.column
    ): Boolean = withContext(ioDispatcher) {
        runCatching {
            val params = DeclarationParams(
                TextDocumentIdentifier(uri.toString()),
                Position(line, column)
            )
            val result = client.declaration(params) ?: return@runCatching false
            navigateLocationResult(result, "declaration")
        }.getOrElse {
            withContext(mainDispatcher) {
                callbacks().onShowMessage("No declaration found", false)
            }
            false
        }
    }

    suspend fun findReferences(
        line: Int = state.cursorPosition.line,
        column: Int = state.cursorPosition.column
    ): List<Location> = withContext(ioDispatcher) {
        runCatching {
            val params = ReferenceParams().apply {
                textDocument = TextDocumentIdentifier(uri.toString())
                position = Position(line, column)
                context = ReferenceContext(true)
            }
            val locs = client.references(params).orEmpty()
            if (locs.isEmpty()) {
                withContext(mainDispatcher) {
                    callbacks().onShowMessage("No references found", false)
                }
            } else {
                val multiCallback = callbacks().onLocationsFound
                if (locs.size > 1 && multiCallback != null) {
                    withContext(mainDispatcher) {
                        multiCallback("References (${locs.size})", locs)
                    }
                } else {
                    withContext(mainDispatcher) {
                        callbacks().onShowMessage("Found ${locs.size} reference(s)", false)
                    }
                    val first = locs.first()
                    val targetUri = URI(first.uri)
                    withContext(mainDispatcher) {
                        if (isSameDocument(targetUri, uri)) {
                            state.scrollToPosition(TextPosition(first.range.start.line, first.range.start.character), center = true)
                        } else {
                            callbacks().onNavigate(targetUri, first.range.start.line, first.range.start.character)
                        }
                    }
                }
            }
            locs
        }.getOrDefault(emptyList())
    }

    private suspend fun navigateLocationResult(
        result: Either<List<Location>, List<LocationLink>>,
        featureName: String
    ): Boolean {
        val allLocations: List<Location> = when {
            result.isLeft -> result.left.orEmpty()
            result.isRight -> result.right.orEmpty().map { link ->
                Location(link.targetUri, link.targetSelectionRange ?: link.targetRange)
            }
            else -> emptyList()
        }
        if (allLocations.isEmpty()) return false

        val multiCallback = callbacks().onLocationsFound
        if (allLocations.size > 1 && multiCallback != null) {
            val title = featureName.replaceFirstChar { it.uppercase() } + " (${allLocations.size})"
            withContext(mainDispatcher) {
                multiCallback(title, allLocations)
            }
            return true
        }

        val first = allLocations.first()
        val targetUri = URI(first.uri)
        val targetLine = first.range.start.line
        val targetCol = first.range.start.character

        withContext(mainDispatcher) {
            if (isSameDocument(targetUri, uri)) {
                state.scrollToPosition(TextPosition(targetLine, targetCol), center = true)
                callbacks().onShowMessage("Navigated to L${targetLine + 1}", false)
            } else {
                callbacks().onNavigate(targetUri, targetLine, targetCol)
            }
        }
        return true
    }

    private fun isSameDocument(uri1: URI, uri2: URI): Boolean {
        if (uri1 == uri2) return true
        val path1 = uri1.path ?: uri1.schemeSpecificPart
        val path2 = uri2.path ?: uri2.schemeSpecificPart
        return path1.trimEnd('/') == path2.trimEnd('/')
    }
}
