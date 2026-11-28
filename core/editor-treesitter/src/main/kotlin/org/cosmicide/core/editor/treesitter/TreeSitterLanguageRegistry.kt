/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.treesitter

import io.github.treesitter.ktreesitter.Language
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe registry for Tree-sitter languages, query definitions, and file extension associations.
 * Grammars and highlight queries are contributed dynamically by plugins and language providers.
 */
object TreeSitterLanguageRegistry {

    private val languages = ConcurrentHashMap<String, TreeSitterLanguage>()
    private val queries = ConcurrentHashMap<String, String>()
    private val extensionMap = ConcurrentHashMap<String, String>()

    /**
     * Registers a [TreeSitterLanguage] instance.
     */
    fun registerLanguage(language: TreeSitterLanguage) {
        val key = language.languageId.lowercase()
        languages[key] = language
        queries[key] = language.highlightQuerySource
        for (ext in language.fileExtensions) {
            extensionMap[ext.lowercase().trimStart('.')] = key
        }
    }

    /**
     * Registers a Tree-sitter language with its [Language] instance, highlight query source, and file extensions.
     */
    fun registerLanguage(
        languageId: String,
        language: Language,
        highlightQuery: String,
        fileExtensions: List<String> = emptyList()
    ): TreeSitterLanguage {
        val tsLang = TreeSitterLanguage(
            languageId = languageId,
            language = language,
            highlightQuerySource = highlightQuery,
            fileExtensions = fileExtensions
        )
        registerLanguage(tsLang)
        return tsLang
    }

    /**
     * Registers a Tree-sitter language using a raw native pointer to the C `TSLanguage` struct and a highlight query.
     */
    fun registerFromPointer(
        languageId: String,
        pointer: Long,
        highlightQuery: String,
        fileExtensions: List<String> = emptyList()
    ): TreeSitterLanguage {
        require(pointer != 0L) { "Native pointer for language '$languageId' must not be zero" }
        require(highlightQuery.isNotBlank()) { "Highlight query for language '$languageId' must not be blank" }
        val lang = Language(pointer)
        return registerLanguage(
            languageId = languageId,
            language = lang,
            highlightQuery = highlightQuery,
            fileExtensions = fileExtensions
        )
    }

    /**
     * Registers a highlight query source for a language identifier and associates file extensions.
     */
    fun registerHighlightQuery(
        languageId: String,
        highlightQuery: String,
        fileExtensions: List<String> = emptyList()
    ) {
        require(languageId.isNotBlank()) { "Language id must not be blank" }
        require(highlightQuery.isNotBlank()) { "Highlight query must not be blank" }
        val key = languageId.lowercase()
        queries[key] = highlightQuery
        for (ext in fileExtensions) {
            extensionMap[ext.lowercase().trimStart('.')] = key
        }
    }

    /**
     * Retrieves the highlight query source for a language identifier.
     */
    fun getHighlightQuery(languageId: String): String? {
        val key = languageId.lowercase()
        return queries[key] ?: languages[key]?.highlightQuerySource
    }

    /**
     * Retrieves the highlight query source associated with a file extension.
     */
    fun getHighlightQueryForExtension(extension: String): String? {
        val ext = extension.lowercase().trimStart('.')
        val langId = extensionMap[ext] ?: return null
        return getHighlightQuery(langId)
    }

    /**
     * Retrieves the language identifier associated with a file extension.
     */
    fun getLanguageIdForExtension(extension: String): String? {
        val ext = extension.lowercase().trimStart('.')
        return extensionMap[ext]
    }

    /**
     * Associates file extensions with a language identifier.
     */
    fun registerExtensions(languageId: String, vararg extensions: String) {
        for (ext in extensions) {
            extensionMap[ext.lowercase().trimStart('.')] = languageId.lowercase()
        }
    }

    /**
     * Retrieves a registered [TreeSitterLanguage] by its identifier.
     */
    fun getLanguage(languageId: String): TreeSitterLanguage? {
        return languages[languageId.lowercase()]
    }

    /**
     * Retrieves a registered [TreeSitterLanguage] by file extension.
     */
    fun getLanguageForExtension(extension: String): TreeSitterLanguage? {
        val ext = extension.lowercase().trimStart('.')
        val langId = extensionMap[ext] ?: return null
        return languages[langId]
    }

    /**
     * Checks if a language is registered.
     */
    fun isLanguageRegistered(languageId: String): Boolean {
        return languages.containsKey(languageId.lowercase())
    }

    /**
     * Returns all registered [TreeSitterLanguage] instances.
     */
    fun getAllLanguages(): Collection<TreeSitterLanguage> {
        return languages.values
    }

    /**
     * Unregisters a language and frees its resources.
     */
    fun unregisterLanguage(languageId: String) {
        val removed = languages.remove(languageId.lowercase())
        removed?.close()
        queries.remove(languageId.lowercase())
        extensionMap.values.removeIf { it == languageId.lowercase() }
    }

    /**
     * Clears all registered languages and mappings.
     */
    fun clear() {
        for (lang in languages.values) {
            lang.close()
        }
        languages.clear()
        queries.clear()
        extensionMap.clear()
    }
}
