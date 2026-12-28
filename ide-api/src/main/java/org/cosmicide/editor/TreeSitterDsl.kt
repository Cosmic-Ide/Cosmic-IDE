/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor

import org.cosmicide.plugin.api.CompositeDisposable
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.register

/**
 * Contributes a Tree-sitter grammar and highlight query for rich, real-time AST syntax highlighting.
 * Automatically unregisters the grammar from [org.cosmicide.core.editor.treesitter.TreeSitterLanguageRegistry]
 * when the returned [Disposable] is disposed or the plugin unloads.
 */
fun PluginContext.registerTreeSitterGrammar(
    id: String,
    displayName: String,
    languageId: String,
    highlightQuery: String,
    languagePointer: Long = 0L,
    priority: Int = 350,
    vararg fileExtensions: String
): Disposable {
    require(id.isNotBlank()) { "Grammar id must not be blank" }
    require(displayName.isNotBlank()) { "Display name must not be blank" }
    require(languageId.isNotBlank()) { "Language id must not be blank" }
    require(highlightQuery.isNotBlank()) { "Highlight query must not be blank" }

    val extensionsList = fileExtensions.map { it.lowercase().removePrefix(".") }
    var registeredNativeOrQuery = false

    if (languagePointer != 0L) {
        registeredNativeOrQuery = runCatching {
            org.cosmicide.core.editor.treesitter.TreeSitterLanguageRegistry.registerFromPointer(
                languageId = languageId,
                pointer = languagePointer,
                highlightQuery = highlightQuery,
                fileExtensions = extensionsList
            )
            true
        }.getOrDefault(false)
    } else {
        registeredNativeOrQuery = runCatching {
            org.cosmicide.core.editor.treesitter.TreeSitterLanguageRegistry.registerHighlightQuery(
                languageId = languageId,
                highlightQuery = highlightQuery,
                fileExtensions = extensionsList
            )
            true
        }.getOrDefault(false)
    }

    val provider = object : TreeSitterGrammarProvider {
        override val id: String = id
        override val displayName: String = displayName
        override val languageId: String = languageId
        override val fileExtensions: List<String> = extensionsList
        override val highlightQuery: String = highlightQuery
        override val languagePointer: Long = languagePointer
    }

    val composite = CompositeDisposable()
    composite.add(register(EditorExtensionPoints.TREE_SITTER_PROVIDER, provider, priority))
    if (registeredNativeOrQuery) {
        composite.onDispose {
            runCatching {
                org.cosmicide.core.editor.treesitter.TreeSitterLanguageRegistry.unregisterLanguage(languageId)
            }
        }
    }
    return registerDisposable(composite)
}

/**
 * Registers a Tree-sitter grammar by loading its highlight query from a classpath resource
 * and safely resolving its native language pointer (returning 0L if native loading fails).
 */
fun PluginContext.registerTreeSitterFromResource(
    id: String,
    displayName: String,
    languageId: String,
    resourcePath: String = "tree-sitter/highlights.scm",
    ownerClass: Class<*>,
    fileExtensions: Set<String>,
    priority: Int = 350,
    pointerProvider: () -> Long = { 0L }
): Disposable {
    val cleanPath = resourcePath.removePrefix("/")
    val query = runCatching {
        val stream = ownerClass.classLoader?.getResourceAsStream(cleanPath)
            ?: ownerClass.getResourceAsStream("/$cleanPath")
        stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
    }.onFailure { error ->
        logger.warn("Failed to read Tree-sitter query resource '$resourcePath' for $id", error)
    }.getOrDefault("")

    if (query.isBlank()) {
        logger.warn("Tree-sitter query resource '$resourcePath' is missing or empty for $id")
        return Disposable {}
    }

    val pointer = runCatching(pointerProvider)
        .onFailure { error ->
            logger.warn("Native Tree-sitter parser unavailable for $languageId; falling back to query only", error)
        }
        .getOrDefault(0L)

    return registerTreeSitterGrammar(
        id = id,
        displayName = displayName,
        languageId = languageId,
        highlightQuery = query,
        languagePointer = pointer,
        priority = priority,
        fileExtensions = fileExtensions.toTypedArray()
    )
}
