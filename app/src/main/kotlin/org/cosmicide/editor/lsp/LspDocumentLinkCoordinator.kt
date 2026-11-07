/*
 * Cosmic IDE - An Android-based extensible modern IDE
 * Copyright (C) 2026 Cosmic IDE Open Source Project
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import android.content.Context
import android.graphics.Color
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.lang.styling.HighlightTextContainer
import io.github.rosemoe.sora.lang.styling.HighlightTextProvider
import io.github.rosemoe.sora.lang.styling.color.ConstColor
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.editor.navigation.EditorNavigationCoordinator
import org.cosmicide.editor.navigation.NavigationTarget
import org.cosmicide.util.CustomTabUtil
import org.eclipse.lsp4j.DocumentLink
import org.eclipse.lsp4j.Range
import java.io.File
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds

/**
 * Coordinates LSP document links (`textDocument/documentLink`, `documentLink/resolve`).
 *
 * Discovers and highlights web URLs and file targets within the document and allows opening
 * them via browser or in-IDE editor navigation.
 */
class LspDocumentLinkCoordinator(
    private val codeEditor: CodeEditor,
    private val lspEditor: LspEditor
) : HighlightTextProvider {

    private var queryJob: Job? = null
    private var subscription: io.github.rosemoe.sora.event.SubscriptionReceipt<*>? = null
    private var cachedLinks = listOf<DocumentLink>()
    private var cachedHighlights = listOf<HighlightTextContainer.HighlightText>()

    fun start() {
        codeEditor.registerHighlightTextProvider(this)
        subscription = codeEditor.subscribeAlways<ContentChangeEvent> {
            refreshDebounced()
        }
        refresh()
    }

    fun refreshDebounced() {
        queryJob?.cancel()
        queryJob = lspEditor.coroutineScope.launch {
            delay(400.milliseconds)
            loadLinks()
        }
    }

    fun refresh() {
        queryJob?.cancel()
        queryJob = lspEditor.coroutineScope.launch {
            loadLinks()
        }
    }

    private suspend fun loadLinks() {
        if (!lspEditor.isConnected) return
        val links = LspNavigationService.queryDocumentLinks(lspEditor)
        cachedLinks = links

        val linkBorder = ConstColor(Color.argb(160, 66, 133, 244)) // translucent blue underline
        val linkBg = ConstColor(Color.argb(25, 66, 133, 244))

        val highlights = links.map { link ->
            HighlightTextContainer.HighlightText(
                link.range.start.line,
                link.range.start.character,
                link.range.end.line,
                link.range.end.character,
                linkBg,
                linkBorder
            )
        }
        cachedHighlights = highlights

        withContext(Dispatchers.Main) {
            codeEditor.invalidateHighlightTexts()
        }
    }

    fun getLinks(): List<DocumentLink> = cachedLinks

    fun getLinkAt(line: Int, column: Int): DocumentLink? {
        return cachedLinks.firstOrNull { isPositionInRange(line, column, it.range) }
    }

    fun openLink(context: Context, link: DocumentLink, scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            val resolved = LspNavigationService.resolveDocumentLink(lspEditor, link)
            val target = resolved.target ?: return@launch

            withContext(Dispatchers.Main) {
                if (target.startsWith("http://", ignoreCase = true) || target.startsWith(
                        "https://",
                        ignoreCase = true
                    )
                ) {
                    CustomTabUtil.openUrl(context, target)
                } else if (target.startsWith("file://", ignoreCase = true)) {
                    runCatching {
                        val file = File(URI(target).path)
                        EditorNavigationCoordinator.navigate(NavigationTarget(file, 0, 0))
                    }
                } else {
                    val file = File(target)
                    if (file.exists()) {
                        EditorNavigationCoordinator.navigate(NavigationTarget(file, 0, 0))
                    }
                }
            }
        }
    }

    override fun provideHighlightTexts(container: HighlightTextContainer) {
        container.addAll(cachedHighlights)
    }

    fun dispose() {
        queryJob?.cancel()
        subscription?.unsubscribe()
        codeEditor.unregisterHighlightTextProvider(this)
        cachedLinks = emptyList()
        cachedHighlights = emptyList()
        codeEditor.post { codeEditor.invalidateHighlightTexts() }
    }

    companion object {
        fun isPositionInRange(line: Int, column: Int, range: Range): Boolean =
            LspNavigationService.isPositionInRange(line, column, range)
    }
}
