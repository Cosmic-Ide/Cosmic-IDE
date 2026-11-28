/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 */

package org.cosmicide.editor

import org.cosmicide.core.editor.syntax.textmate.TextMateGrammar
import org.cosmicide.core.editor.syntax.textmate.TextMateGrammarRegistry
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.register

/**
 * Contributes a compiled [TextMateGrammar] for syntax highlighting.
 */
fun PluginContext.registerTextMateGrammar(
    grammar: TextMateGrammar,
    displayName: String = grammar.scopeName,
    priority: Int = 350
): Disposable {
    TextMateGrammarRegistry.registerGrammar(grammar)

    val provider = object : TextMateGrammarProvider {
        override val id: String = grammar.scopeName
        override val displayName: String = displayName
        override val fileExtensions: List<String> = grammar.fileTypes
        override fun getGrammar(): TextMateGrammar = grammar
    }

    return register(EditorExtensionPoints.TEXTMATE_GRAMMAR_PROVIDER, provider, priority)
}

/**
 * Contributes a TextMate syntax highlighting grammar from a JSON string.
 */
fun PluginContext.registerTextMateGrammar(
    id: String,
    displayName: String,
    grammarJson: String,
    priority: Int = 350,
    vararg fileExtensions: String
): Disposable {
    require(id.isNotBlank()) { "Grammar id must not be blank" }
    require(displayName.isNotBlank()) { "Display name must not be blank" }
    require(grammarJson.isNotBlank()) { "Grammar JSON/content must not be blank" }

    val extensionsList = if (fileExtensions.isNotEmpty()) {
        fileExtensions.map { it.lowercase().removePrefix(".") }
    } else emptyList()

    // Dynamically register in TextMateGrammarRegistry
    runCatching {
        val grammar = TextMateGrammarRegistry.registerGrammarJson(grammarJson)
        // If fileExtensions were provided explicitly, register them in registry as well
        if (extensionsList.isNotEmpty()) {
            for (ext in extensionsList) {
                TextMateGrammarRegistry.registerGrammar(
                    grammar.rawGrammar.copy(fileTypes = grammar.rawGrammar.fileTypes + ext)
                )
            }
        }
    }

    val provider = object : TextMateGrammarProvider {
        override val id: String = id
        override val displayName: String = displayName
        override val fileExtensions: List<String> = extensionsList
        override fun getGrammarJson(): String = grammarJson
    }

    return register(EditorExtensionPoints.TEXTMATE_GRAMMAR_PROVIDER, provider, priority)
}


