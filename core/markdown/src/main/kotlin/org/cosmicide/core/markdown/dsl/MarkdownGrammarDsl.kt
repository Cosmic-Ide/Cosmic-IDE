/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.dsl

import org.cosmicide.core.editor.syntax.textmate.GrammarRule
import org.cosmicide.core.editor.syntax.textmate.TextMateGrammar
import org.cosmicide.core.editor.syntax.textmate.TextMateGrammarRegistry

@DslMarker
annotation class MarkdownGrammarDsl

@MarkdownGrammarDsl
class GrammarRuleBuilder {
    var name: String? = null
    var match: String? = null
    var begin: String? = null
    var end: String? = null
    var include: String? = null
    var contentName: String? = null
    private val capturesMap = mutableMapOf<Int, String>()
    private val subPatterns = mutableListOf<GrammarRule>()

    fun capture(group: Int, scope: String) {
        capturesMap[group] = scope
    }

    fun pattern(init: GrammarRuleBuilder.() -> Unit) {
        subPatterns.add(GrammarRuleBuilder().apply(init).build())
    }

    fun build(): GrammarRule = GrammarRule(
        name = name,
        match = match,
        captures = capturesMap.toMap(),
        begin = begin,
        end = end,
        patterns = subPatterns.toList(),
        include = include,
        contentName = contentName
    )
}

@MarkdownGrammarDsl
class TextMateGrammarBuilder(
    val scopeName: String,
    val fileTypes: List<String>
) {
    private val patterns = mutableListOf<GrammarRule>()
    private val repository = mutableMapOf<String, GrammarRule>()

    fun pattern(init: GrammarRuleBuilder.() -> Unit) {
        patterns.add(GrammarRuleBuilder().apply(init).build())
    }

    fun rule(name: String, match: String) {
        patterns.add(GrammarRule(name = name, match = match))
    }

    fun repositoryRule(id: String, init: GrammarRuleBuilder.() -> Unit) {
        repository[id] = GrammarRuleBuilder().apply(init).build()
    }

    fun build(): TextMateGrammar = TextMateGrammar(
        scopeName = scopeName,
        fileTypes = fileTypes,
        patterns = patterns.toList(),
        repository = repository.toMap()
    )
}

@MarkdownGrammarDsl
class MarkdownGrammarRegistryDsl {

    /**
     * Registers a new language grammar using a declarative Kotlin DSL.
     */
    fun grammar(
        language: String,
        scopeName: String = "source.${language.lowercase()}",
        fileTypes: List<String> = listOf(language.lowercase()),
        builder: TextMateGrammarBuilder.() -> Unit
    ) {
        val grammar = TextMateGrammarBuilder(scopeName, fileTypes).apply(builder).build()
        TextMateGrammarRegistry.registerGrammar(grammar)
    }

    /**
     * Registers a grammar directly from a TextMate JSON grammar string.
     */
    fun grammarJson(json: String) {
        TextMateGrammarRegistry.registerGrammarJson(json)
    }
}

/**
 * Top-level DSL function to register TextMate code block grammars for Markdown.
 */
fun registerMarkdownGrammars(block: MarkdownGrammarRegistryDsl.() -> Unit) {
    MarkdownGrammarRegistryDsl().apply(block)
}
