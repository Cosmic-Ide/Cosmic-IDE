/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import android.os.Bundle
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.StyleReceiver
import io.github.rosemoe.sora.lang.analysis.StyleUpdateRange
import io.github.rosemoe.sora.lang.brackets.BracketsProvider
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer
import io.github.rosemoe.sora.lang.styling.MappedSpans
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.inlayHint.InlayHintsContainer
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import java.util.concurrent.ConcurrentHashMap

/**
 * A fast, lightweight [AnalyzeManager] for Sora Editor that applies LSP semantic highlighting.
 *
 * Can function completely standalone (direct fast span generation) or decorate an optional
 * base [AnalyzeManager], requiring no TextMate or tm4e dependencies.
 */
class LspSemanticAnalyzeManager(
    val colorMapper: SemanticColorMapper = SemanticColorMapper(),
    val baseAnalyzeManager: AnalyzeManager? = null
) : AnalyzeManager {

    @Volatile
    private var outerReceiver: StyleReceiver? = null

    @Volatile
    private var lastBaseStyles: Styles? = null

    @Volatile
    private var currentContent: ContentReference? = null

    private val semanticTokensByLine = ConcurrentHashMap<Int, List<SemanticToken>>()

    private val internalProxyReceiver = object : StyleReceiver {
        override fun setStyles(sourceManager: AnalyzeManager, styles: Styles?) {
            lastBaseStyles = styles
            val enhanced = styles?.let(::enhanceBaseStyles) ?: generateDirectStyles()
            outerReceiver?.setStyles(this@LspSemanticAnalyzeManager, enhanced)
        }

        override fun setStyles(sourceManager: AnalyzeManager, styles: Styles?, action: Runnable?) {
            lastBaseStyles = styles
            val enhanced = styles?.let(::enhanceBaseStyles) ?: generateDirectStyles()
            outerReceiver?.setStyles(this@LspSemanticAnalyzeManager, enhanced, action)
        }

        override fun updateStyles(sourceManager: AnalyzeManager, styles: Styles, range: StyleUpdateRange) {
            lastBaseStyles = styles
            val enhanced = enhanceBaseStyles(styles)
            outerReceiver?.updateStyles(this@LspSemanticAnalyzeManager, enhanced, range)
        }

        override fun setDiagnostics(sourceManager: AnalyzeManager, diagnostics: DiagnosticsContainer?) {
            outerReceiver?.setDiagnostics(this@LspSemanticAnalyzeManager, diagnostics)
        }

        override fun setInlayHints(sourceManager: AnalyzeManager, inlayHints: InlayHintsContainer?) {
            outerReceiver?.setInlayHints(this@LspSemanticAnalyzeManager, inlayHints)
        }

        override fun updateBracketProvider(sourceManager: AnalyzeManager, provider: BracketsProvider?) {
            outerReceiver?.updateBracketProvider(this@LspSemanticAnalyzeManager, provider)
        }
    }

    init {
        baseAnalyzeManager?.setReceiver(internalProxyReceiver)
    }

    override fun setReceiver(receiver: StyleReceiver?) {
        outerReceiver = receiver
        if (receiver == null) {
            baseAnalyzeManager?.setReceiver(null)
        } else {
            baseAnalyzeManager?.setReceiver(internalProxyReceiver)
            if (baseAnalyzeManager == null && semanticTokensByLine.isNotEmpty()) {
                reapplyStyles()
            }
        }
    }

    override fun reset(content: ContentReference, extraArguments: Bundle) {
        currentContent = content
        baseAnalyzeManager?.reset(content, extraArguments)
        if (baseAnalyzeManager == null) {
            reapplyStyles()
        }
    }

    override fun insert(start: CharPosition, end: CharPosition, insertedContent: CharSequence) {
        baseAnalyzeManager?.insert(start, end, insertedContent)
    }

    override fun delete(start: CharPosition, end: CharPosition, deletedContent: CharSequence) {
        baseAnalyzeManager?.delete(start, end, deletedContent)
    }

    override fun rerun() {
        baseAnalyzeManager?.rerun() ?: reapplyStyles()
    }

    override fun destroy() {
        baseAnalyzeManager?.setReceiver(null)
        baseAnalyzeManager?.destroy()
        outerReceiver = null
        lastBaseStyles = null
        currentContent = null
        semanticTokensByLine.clear()
        colorMapper.clearCache()
    }

    /**
     * Updates the current semantic tokens and refreshes the editor styles immediately.
     */
    fun updateSemanticTokens(tokens: Map<Int, List<SemanticToken>>) {
        semanticTokensByLine.clear()
        semanticTokensByLine.putAll(tokens)
        reapplyStyles()
    }

    /**
     * Clears all semantic tokens and restores pure base grammar styles.
     */
    fun clearSemanticTokens() {
        semanticTokensByLine.clear()
        reapplyStyles()
    }

    /**
     * Reapplies semantic tokens and posts to the editor receiver.
     */
    fun reapplyStyles() {
        val base = lastBaseStyles
        val styles = if (base?.spans != null) {
            enhanceBaseStyles(base)
        } else {
            generateDirectStyles()
        }
        outerReceiver?.setStyles(this, styles)
    }

    internal fun enhanceBaseStyles(baseStyles: Styles): Styles {
        val baseSpans = baseStyles.spans ?: return baseStyles
        if (semanticTokensByLine.isEmpty()) return baseStyles

        val lineCount = baseSpans.lineCount
        val reader = baseSpans.read()
        val builder = MappedSpans.Builder(lineCount)

        try {
            for (line in 0 until lineCount) {
                val lineSpans = reader.getSpansOnLine(line)
                val lineTokens = semanticTokensByLine[line] ?: emptyList()
                val merged = SpanMerger.mergeLine(lineSpans, lineTokens) { token ->
                    colorMapper.resolveStyle(token)
                }
                for (span in merged) {
                    builder.add(line, span)
                }
            }
            if (lineCount > 0) {
                builder.determine(lineCount - 1)
            }
            builder.addNormalIfNull()
        } finally {
            reader.moveToLine(-1)
        }

        val newStyles = Styles()
        newStyles.spans = builder.build()
        newStyles.blocks = baseStyles.blocks
        newStyles.suppressSwitch = baseStyles.suppressSwitch
        newStyles.indentCountMode = baseStyles.indentCountMode
        newStyles.lineStyles = baseStyles.lineStyles
        newStyles.styleTypeCount = baseStyles.styleTypeCount
        return newStyles
    }

    internal fun generateDirectStyles(): Styles {
        val content = currentContent
        val maxTokenLine = semanticTokensByLine.keys.maxOrNull() ?: 0
        val lineCount = (content?.lineCount ?: (maxTokenLine + 1)).coerceAtLeast(1)
        val builder = MappedSpans.Builder(lineCount)

        for (line in 0 until lineCount) {
            val lineTokens = semanticTokensByLine[line] ?: emptyList()
            val spans = FastSpanBuilder.buildLineSpans(lineTokens) { token ->
                colorMapper.resolveStyle(token)
            }
            for (span in spans) {
                builder.add(line, span)
            }
        }
        if (lineCount > 0) {
            builder.determine(lineCount - 1)
        }
        builder.addNormalIfNull()

        val styles = Styles()
        styles.spans = builder.build()
        return styles
    }
}
