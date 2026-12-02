/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.lsp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.cosmicide.core.editor.lsp.ui.HoverDocPopup
import org.cosmicide.core.editor.lsp.ui.SignatureHelpPopup
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.graphics.Color
import org.cosmicide.core.editor.ui.CodeEditor
import org.cosmicide.core.editor.ui.CodeEditorOptions

/**
 * Connects an [LspEditorCoordinator] to the native [CodeEditor],
 * augmenting selection actions and managing the coordinator lifecycle
 * along with rich Hover Docs and Signature Help overlays.
 *
 * If [coordinator] is null or in a connecting state, the underlying [CodeEditor]
 * remains 100% active and interactive without any blocking.
 */
@Composable
fun LspCodeEditor(
    state: EditorState,
    coordinator: LspEditorCoordinator? = null,
    modifier: Modifier = Modifier,
    theme: EditorTheme = EditorTheme.CosmicDark,
    options: CodeEditorOptions = CodeEditorOptions.Default,
    autoDisposeCoordinator: Boolean = true,
    onCursorChange: ((TextPosition) -> Unit)? = null
) {
    if (coordinator != null && autoDisposeCoordinator) {
        DisposableEffect(coordinator) {
            onDispose {
                coordinator.dispose()
            }
        }
    }

    // Wire LSP selection actions and hide selection menu while code action popup is visible
    val effectiveOptions = remember(
        options,
        coordinator,
        coordinator?.isCodeActionPopupVisible,
        coordinator?.activeQuickFixes
    ) {
        if (coordinator != null) {
            options.copy(
                showSelectionMenu = options.showSelectionMenu && !coordinator.isCodeActionPopupVisible,
                customSelectionActions = options.customSelectionActions + coordinator.createSelectionActions()
            )
        } else {
            options
        }
    }

    // Automatically resolve documentation, signatures, edits, and commands for active completion item
    val manager = state.completionManager
    LaunchedEffect(manager.selectedIndex, manager.isVisible, coordinator) {
        if (coordinator != null && manager.isVisible) {
            val item = manager.filteredItems.getOrNull(manager.selectedIndex)
            if (item != null && item.rawLspItem != null) {
                coordinator.resolveCompletionItem(item)
            }
        }
    }

    Box(modifier = modifier) {
        CodeEditor(
            state = state,
            modifier = Modifier.fillMaxSize(),
            theme = theme,
            options = effectiveOptions,
            onCursorChange = { pos ->
                coordinator?.onCursorPositionChanged(pos)
                onCursorChange?.invoke(pos)
            },
            onLongPress = { pos ->
                coordinator?.onLongPress(pos)
            }
        )

        if (coordinator != null) {
            val metrics = state.lineMetrics
            val cursorInUpperHalf = if (metrics != null && state.viewportHeight > 0f) {
                val cursorVLine = state.foldingModel.physicalToVisual(state.cursorPosition.line)
                val cursorCenterY = cursorVLine * metrics.lineHeight - state.scrollY + (metrics.lineHeight / 2f)
                cursorCenterY < state.viewportHeight / 2f
            } else {
                true
            }
            val oppositeAlignment = if (cursorInUpperHalf) Alignment.BottomCenter else Alignment.TopCenter
            val completionVisible = state.completionManager.isVisible && state.completionManager.filteredItems.isNotEmpty()
            val completionBelow = if (metrics != null && state.viewportHeight > 0f) {
                val cursorVLine = state.foldingModel.physicalToVisual(state.cursorPosition.line)
                val cursorTopY = cursorVLine * metrics.lineHeight - state.scrollY
                val spaceBelow = (state.viewportHeight - (cursorTopY + metrics.lineHeight)).coerceAtLeast(0f)
                val spaceAbove = cursorTopY.coerceAtLeast(0f)
                spaceBelow >= spaceAbove
            } else {
                true
            }
            val signatureAlignment = if (completionVisible) {
                if (completionBelow) Alignment.TopCenter else Alignment.BottomCenter
            } else {
                oppositeAlignment
            }

            // Subtle, non-blocking progress indicator when LSP is initializing in the background
            if (coordinator.isConnecting) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(2.dp),
                    color = theme.cursorColor.copy(alpha = 0.7f),
                    trackColor = Color.Transparent
                )
            }

            // Signature Help positioned away from the active cursor line (and completion list)
            SignatureHelpPopup(
                coordinator = coordinator,
                theme = theme,
                modifier = Modifier
                    .align(signatureAlignment)
                    .padding(vertical = 8.dp)
            )

            // Floating Hover Documentation card placed in the opposite half from the cursor
            HoverDocPopup(
                coordinator = coordinator,
                theme = theme,
                modifier = Modifier
                    .align(oppositeAlignment)
                    .padding(vertical = 8.dp)
            )

            // Floating Code Action & Quick Fix popup
            org.cosmicide.core.editor.lsp.ui.CodeActionPopup(
                coordinator = coordinator,
                theme = theme,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(16.dp)
            )

            // Rename dialog overlay
            org.cosmicide.core.editor.lsp.ui.RenameDialog(
                coordinator = coordinator,
                theme = theme
            )
        }
    }
}
