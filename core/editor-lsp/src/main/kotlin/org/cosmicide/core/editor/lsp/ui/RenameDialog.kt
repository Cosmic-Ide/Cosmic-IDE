/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.lsp.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.launch
import org.cosmicide.core.editor.lsp.LspEditorCoordinator
import org.cosmicide.core.editor.theme.EditorTheme

/**
 * Material 3 dialog for LSP symbol rename.
 * Pre-fills the current symbol identifier and commits workspace-wide edits on confirm.
 */
@Composable
fun RenameDialog(
    coordinator: LspEditorCoordinator,
    theme: EditorTheme? = null
) {
    if (!coordinator.isRenameDialogVisible) return

    val initial = coordinator.renameInitialName
    var textValue by remember(initial) {
        mutableStateOf(
            TextFieldValue(
                text = initial,
                selection = TextRange(0, initial.length)
            )
        )
    }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    AlertDialog(
        onDismissRequest = { coordinator.dismissRenameDialog() },
        title = {
            Text(text = "Rename Symbol")
        },
        text = {
            OutlinedTextField(
                value = textValue,
                onValueChange = { textValue = it },
                label = { Text("New Name") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
            )
        },
        confirmButton = {
            Button(
                enabled = textValue.text.isNotBlank() && textValue.text.trim() != initial,
                onClick = {
                    val newName = textValue.text.trim()
                    coordinator.scope.launch {
                        coordinator.executeRename(newName)
                    }
                }
            ) {
                Text("Rename")
            }
        },
        dismissButton = {
            TextButton(onClick = { coordinator.dismissRenameDialog() }) {
                Text("Cancel")
            }
        }
    )
}
