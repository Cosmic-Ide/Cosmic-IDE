package org.cosmicide.core.editor.lsp

import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.WorkspaceEdit
import java.net.URI

/**
 * Callbacks provided by the host application to handle navigation, messages,
 * and workspace-wide operations triggered by LSP features.
 */
data class LspEditorCallbacks(
    /**
     * Triggered when definition or reference navigation resolves to a location.
     * If the location is within the active document, [LspEditorCoordinator] moves the cursor automatically.
     * If the target is in a different file/URI, this callback is invoked for the host application to open/switch tabs.
     */
    val onNavigate: (uri: URI, line: Int, column: Int) -> Unit = { _, _, _ -> },

    /**
     * Triggered when navigation (references, definitions, implementations) resolves to multiple locations,
     * allowing the host application to present a picker sheet/panel.
     */
    val onLocationsFound: ((title: String, locations: List<Location>) -> Unit)? = null,

    /**
     * Triggered to notify the host application (e.g. Toast, Snackbar, or Log).
     */
    val onShowMessage: (message: String, isError: Boolean) -> Unit = { _, _ -> },

    /**
     * Triggered whenever published diagnostics for the active document are updated.
     */
    val onDiagnosticsUpdated: (diagnostics: List<Diagnostic>) -> Unit = {},

    /**
     * Triggered when the diagnostic under the editor's cursor changes (or null when off diagnostic).
     */
    val onActiveDiagnosticChanged: (diagnostic: Diagnostic?) -> Unit = {},

    /**
     * Triggered when an applied code action or quick fix includes workspace-level edits across other files.
     */
    val onApplyWorkspaceEdit: ((WorkspaceEdit) -> Boolean)? = null,

    /**
     * Triggered when a document link is clicked/opened.
     */
    val onOpenDocumentLink: ((URI) -> Unit)? = null
)
