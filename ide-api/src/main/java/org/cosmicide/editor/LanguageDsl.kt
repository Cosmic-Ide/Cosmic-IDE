/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 */

package org.cosmicide.editor

import org.cosmicide.core.editor.syntax.textmate.TextMateGrammar
import org.cosmicide.core.editor.syntax.textmate.TextMateGrammarRegistry
import org.cosmicide.plugin.api.CompositeDisposable
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.register

/**
 * Contributes a compiled [TextMateGrammar] for syntax highlighting.
 * Restores any previously registered grammar for the same scope on disposal.
 */
fun PluginContext.registerTextMateGrammar(
    grammar: TextMateGrammar,
    displayName: String = grammar.scopeName,
    priority: Int = 350
): Disposable {
    val previous = TextMateGrammarRegistry.getGrammarForScope(grammar.scopeName)?.rawGrammar
    TextMateGrammarRegistry.registerGrammar(grammar)

    val provider = object : TextMateGrammarProvider {
        override val id: String = grammar.scopeName
        override val displayName: String = displayName
        override val fileExtensions: List<String> = grammar.fileTypes
        override fun getGrammar(): TextMateGrammar = grammar
    }

    val composite = CompositeDisposable()
    composite.add(register(EditorExtensionPoints.TEXTMATE_GRAMMAR_PROVIDER, provider, priority))
    if (previous != null) {
        composite.onDispose {
            runCatching { TextMateGrammarRegistry.registerGrammar(previous) }
        }
    }
    return registerDisposable(composite)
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

    var previousGrammar: TextMateGrammar? = null
    runCatching {
        val parsed = org.cosmicide.core.editor.syntax.textmate.TextMateGrammarParser.parse(grammarJson)
        previousGrammar = TextMateGrammarRegistry.getGrammarForScope(parsed.scopeName)?.rawGrammar
        val effective = if (extensionsList.isNotEmpty()) {
            parsed.copy(fileTypes = (parsed.fileTypes + extensionsList).distinct())
        } else {
            parsed
        }
        TextMateGrammarRegistry.registerGrammar(effective)
    }

    val provider = object : TextMateGrammarProvider {
        override val id: String = id
        override val displayName: String = displayName
        override val fileExtensions: List<String> = extensionsList
        override fun getGrammarJson(): String = grammarJson
    }

    val composite = CompositeDisposable()
    composite.add(register(EditorExtensionPoints.TEXTMATE_GRAMMAR_PROVIDER, provider, priority))
    val prev = previousGrammar
    if (prev != null) {
        composite.onDispose {
            runCatching { TextMateGrammarRegistry.registerGrammar(prev) }
        }
    }
    return registerDisposable(composite)
}


