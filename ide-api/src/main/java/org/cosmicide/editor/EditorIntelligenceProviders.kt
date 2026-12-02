/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor

import androidx.compose.runtime.Composable
import org.cosmicide.core.editor.completion.CompletionItem
import org.cosmicide.core.editor.diagnostic.DiagnosticItem
import org.cosmicide.core.editor.folding.FoldRegion
import org.cosmicide.core.editor.gutter.GutterItem
import org.cosmicide.core.editor.inlay.InlayHintItem
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.DisposableScope
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.register
import org.cosmicide.project.Project
import java.io.File

/**
 * Snapshot of an open editor document passed to intelligence providers.
 */
data class EditorDocumentContext(
    val project: Project,
    val file: File,
    val text: String,
    val cursor: TextPosition = TextPosition.Zero,
    val selection: TextRange = TextRange.Zero
) {
    val extension: String
        get() = file.extension.lowercase()
}

data class EditorTextEdit(
    val range: TextRange,
    val newText: String
)

enum class EditorCodeActionKind {
    QUICK_FIX,
    REFACTOR,
    SOURCE,
    OTHER
}

data class EditorCodeAction(
    val id: String,
    val title: String,
    val kind: EditorCodeActionKind = EditorCodeActionKind.QUICK_FIX,
    val isPreferred: Boolean = false,
    val edits: List<EditorTextEdit> = emptyList(),
    val commandId: String? = null,
    val apply: ((EditorState) -> Unit)? = null
) {
    init {
        require(id.isNotBlank()) { "Code action id must not be blank" }
        require(title.isNotBlank()) { "Code action title must not be blank" }
    }
}

/** Contributes quick fixes and refactorings for a document range. */
interface CodeActionProvider : ConfigurableExtension {
    val priority: Int
        get() = 0

    fun supports(context: EditorDocumentContext): Boolean

    suspend fun provideCodeActions(
        context: EditorDocumentContext,
        range: TextRange,
        diagnostics: List<DiagnosticItem> = emptyList()
    ): List<EditorCodeAction>
}

/** Contributes non-LSP diagnostics (linters, style checkers, static analyzers). */
interface DiagnosticProvider : ConfigurableExtension {
    val priority: Int
        get() = 0

    fun supports(context: EditorDocumentContext): Boolean

    suspend fun analyze(context: EditorDocumentContext): List<DiagnosticItem>
}

/** Contributes custom gutter items (bookmarks, test run icons, VCS change markers). */
interface GutterDecorationProvider : ConfigurableExtension {
    val priority: Int
        get() = 0

    fun supports(context: EditorDocumentContext): Boolean

    suspend fun provideDecorations(context: EditorDocumentContext): List<GutterItem>
}

/** Contributes inline parameter/type hints for a document range. */
interface InlayHintProvider : ConfigurableExtension {
    val priority: Int
        get() = 0

    fun supports(context: EditorDocumentContext): Boolean

    suspend fun provideInlayHints(
        context: EditorDocumentContext,
        visibleLineRange: IntRange
    ): List<InlayHintItem>
}

/** Contributes hover documentation Markdown/plain text at a cursor position. */
interface HoverProvider : ConfigurableExtension {
    val priority: Int
        get() = 0

    fun supports(context: EditorDocumentContext): Boolean

    suspend fun provideHover(
        context: EditorDocumentContext,
        position: TextPosition
    ): String?
}

/** Contributes non-LSP code completions (snippets, framework symbols, DSL keywords). */
interface CompletionProvider : ConfigurableExtension {
    val priority: Int
        get() = 0

    fun supports(context: EditorDocumentContext): Boolean

    suspend fun provideCompletions(
        context: EditorDocumentContext,
        position: TextPosition,
        prefix: String
    ): List<CompletionItem>
}

/** Contributes collapsible code folding regions. */
interface FoldingRangeProvider : ConfigurableExtension {
    val priority: Int
        get() = 0

    fun supports(context: EditorDocumentContext): Boolean

    suspend fun provideFoldingRanges(context: EditorDocumentContext): List<FoldRegion>
}

/**
 * Compose-native replacement for legacy View-based [EditorPreviewProvider], allowing plugins
 * to render rich custom viewers or specialized editors (e.g. Markdown, SVG, JSON, Diff) inside editor tabs.
 */
interface CustomEditorTabProvider : ConfigurableExtension {
    val priority: Int
        get() = 0

    val presentation: EditorPreviewPresentation
        get() = EditorPreviewPresentation.CODE_AND_PREVIEW

    fun supports(project: Project, file: File): Boolean

    @Composable
    fun Content(project: Project, file: File, textContent: String?)
}

/**
 * Lifecycle-safe replacement for [EditorEventSubscriber] that provides a [DisposableScope]
 * so plugins can register cleanup callbacks deterministically when an editor session closes.
 */
interface EditorSessionSubscriber : ConfigurableExtension {
    fun onEditorSessionStarted(
        editor: EditorState,
        project: Project,
        file: File,
        disposables: DisposableScope
    )
}

/** Subscribes to editor session lifecycle with deterministic [DisposableScope] cleanup. */
fun PluginContext.subscribeEditorSession(
    id: String = "${descriptor.id}.editorSession",
    displayName: String = "${descriptor.name} Editor Session",
    priority: Int = 350,
    onStarted: (editor: EditorState, project: Project, file: File, disposables: DisposableScope) -> Unit
): Disposable {
    val subscriber = object : EditorSessionSubscriber {
        override val id: String = id
        override val displayName: String = displayName

        override fun onEditorSessionStarted(
            editor: EditorState,
            project: Project,
            file: File,
            disposables: DisposableScope
        ) {
            onStarted(editor, project, file, disposables)
        }
    }
    return register(EditorExtensionPoints.SESSION_SUBSCRIBER, subscriber, priority)
}
