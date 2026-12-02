/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui

enum class NotificationSeverity {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

data class QuickPickItem(
    val id: String,
    val label: String,
    val description: String = "",
    val detail: String = "",
    val icon: String? = null
) {
    init {
        require(id.isNotBlank()) { "QuickPickItem id must not be blank" }
        require(label.isNotBlank()) { "QuickPickItem label must not be blank" }
    }
}

/**
 * Host UI feedback and prompt service allowing plugins to display snackbar notifications,
 * confirmation dialogs, text input prompts, and quick-pick menus without coupling to Compose screens.
 */
interface UserInteractionService {
    fun notify(
        message: String,
        severity: NotificationSeverity = NotificationSeverity.INFO,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null
    )

    suspend fun confirm(
        title: String,
        message: String,
        confirmLabel: String = "Confirm",
        cancelLabel: String = "Cancel",
        destructive: Boolean = false
    ): Boolean

    suspend fun promptInput(
        title: String,
        message: String = "",
        placeholder: String = "",
        initialValue: String = "",
        confirmLabel: String = "OK",
        validator: ((String) -> String?)? = null
    ): String?

    suspend fun showQuickPick(
        title: String,
        items: List<QuickPickItem>,
        placeholder: String = "Filter…"
    ): QuickPickItem?
}
