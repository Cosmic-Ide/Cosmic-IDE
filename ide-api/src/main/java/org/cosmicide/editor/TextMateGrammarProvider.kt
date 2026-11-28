/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor

import org.cosmicide.core.editor.syntax.textmate.TextMateGrammar
import org.cosmicide.plugin.api.ConfigurableExtension

/**
 * Extension point allowing plugins to contribute custom TextMate grammars (`.tmLanguage.json`
 * or programmatic [TextMateGrammar] definitions) to enable rich, incremental syntax highlighting
 * for custom or specialized file types.
 */
interface TextMateGrammarProvider : ConfigurableExtension {
    override val id: String
    override val displayName: String
    val fileExtensions: List<String>

    /**
     * Programmatic grammar definition, or null if [getGrammarJson] is provided.
     */
    fun getGrammar(): TextMateGrammar? = null

    /**
     * JSON grammar string definition, or null if [getGrammar] is provided.
     */
    fun getGrammarJson(): String? = null
}
