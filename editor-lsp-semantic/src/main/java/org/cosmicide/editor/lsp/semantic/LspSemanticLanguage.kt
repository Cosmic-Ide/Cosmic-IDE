/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import android.os.Bundle
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.completion.CompletionCancelledException
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.format.Formatter
import io.github.rosemoe.sora.lang.smartEnter.NewlineHandler
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.widget.SymbolPairMatch

/**
 * A fast, lightweight [Language] for Sora Editor that provides LSP semantic highlighting.
 *
 * Operates standalone or decorates an optional [baseLanguage] without requiring TextMate.
 */
class LspSemanticLanguage(
    val baseLanguage: Language? = null,
    val colorMapper: SemanticColorMapper = SemanticColorMapper()
) : EmptyLanguage() {

    val semanticAnalyzeManager = LspSemanticAnalyzeManager(
        colorMapper = colorMapper,
        baseAnalyzeManager = baseLanguage?.analyzeManager
    )

    override fun getAnalyzeManager(): AnalyzeManager = semanticAnalyzeManager

    override fun getInterruptionLevel(): Int =
        baseLanguage?.interruptionLevel ?: super.getInterruptionLevel()

    @Throws(CompletionCancelledException::class)
    override fun requireAutoComplete(
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle
    ) {
        if (baseLanguage != null) {
            baseLanguage.requireAutoComplete(content, position, publisher, extraArguments)
        } else {
            super.requireAutoComplete(content, position, publisher, extraArguments)
        }
    }

    override fun getIndentAdvance(content: ContentReference, line: Int, column: Int): Int {
        return baseLanguage?.getIndentAdvance(content, line, column)
            ?: super.getIndentAdvance(content, line, column)
    }

    override fun getIndentAdvance(
        content: ContentReference,
        line: Int,
        column: Int,
        spaceCountOnLine: Int,
        tabCountOnLine: Int
    ): Int {
        return baseLanguage?.getIndentAdvance(content, line, column, spaceCountOnLine, tabCountOnLine)
            ?: super.getIndentAdvance(content, line, column, spaceCountOnLine, tabCountOnLine)
    }

    override fun useTab(): Boolean = baseLanguage?.useTab() ?: super.useTab()

    override fun getFormatter(): Formatter = baseLanguage?.formatter ?: super.getFormatter()

    override fun getSymbolPairs(): SymbolPairMatch? =
        baseLanguage?.symbolPairs ?: super.getSymbolPairs()

    override fun getNewlineHandlers(): Array<NewlineHandler>? =
        baseLanguage?.newlineHandlers ?: super.getNewlineHandlers()

    override fun destroy() {
        semanticAnalyzeManager.destroy()
        baseLanguage?.destroy()
        super.destroy()
    }
}
