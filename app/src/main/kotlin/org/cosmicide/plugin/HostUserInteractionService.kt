/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.cosmicide.ui.NotificationSeverity
import org.cosmicide.ui.QuickPickItem
import org.cosmicide.ui.UserInteractionService

data class PluginNotificationEvent(
    val message: String,
    val severity: NotificationSeverity = NotificationSeverity.INFO,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null
)

sealed interface PendingPluginPrompt {
    data class Confirm(
        val title: String,
        val message: String,
        val confirmLabel: String,
        val cancelLabel: String,
        val destructive: Boolean,
        val response: CompletableDeferred<Boolean>
    ) : PendingPluginPrompt

    data class Input(
        val title: String,
        val message: String,
        val placeholder: String,
        val initialValue: String,
        val confirmLabel: String,
        val validator: ((String) -> String?)?,
        val response: CompletableDeferred<String?>
    ) : PendingPluginPrompt

    data class QuickPick(
        val title: String,
        val items: List<QuickPickItem>,
        val placeholder: String,
        val response: CompletableDeferred<QuickPickItem?>
    ) : PendingPluginPrompt

    data class DiffApproval(
        val title: String,
        val description: String,
        val filePath: String,
        val unifiedDiff: String,
        val response: CompletableDeferred<Boolean>
    ) : PendingPluginPrompt
}

/**
 * Host implementation of [UserInteractionService].
 * UI hosts collect [notifications] into a SnackbarHost and render [activePrompt] via dialogs/sheets.
 */
class HostUserInteractionService : UserInteractionService {
    private val promptMutex = Mutex()

    private val _notifications = MutableSharedFlow<PluginNotificationEvent>(
        replay = 0,
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val notifications: SharedFlow<PluginNotificationEvent> = _notifications.asSharedFlow()

    private val _activePrompt = MutableStateFlow<PendingPluginPrompt?>(null)
    val activePrompt: StateFlow<PendingPluginPrompt?> = _activePrompt.asStateFlow()

    override fun notify(
        message: String,
        severity: NotificationSeverity,
        actionLabel: String?,
        onAction: (() -> Unit)?
    ) {
        _notifications.tryEmit(
            PluginNotificationEvent(
                message = message,
                severity = severity,
                actionLabel = actionLabel,
                onAction = onAction
            )
        )
    }

    override suspend fun confirm(
        title: String,
        message: String,
        confirmLabel: String,
        cancelLabel: String,
        destructive: Boolean
    ): Boolean = promptMutex.withLock {
        val deferred = CompletableDeferred<Boolean>()
        val prompt = PendingPluginPrompt.Confirm(
            title = title,
            message = message,
            confirmLabel = confirmLabel,
            cancelLabel = cancelLabel,
            destructive = destructive,
            response = deferred
        )
        _activePrompt.value = prompt
        try {
            deferred.await()
        } finally {
            if (_activePrompt.value === prompt) _activePrompt.value = null
        }
    }

    override suspend fun promptInput(
        title: String,
        message: String,
        placeholder: String,
        initialValue: String,
        confirmLabel: String,
        validator: ((String) -> String?)?
    ): String? = promptMutex.withLock {
        val deferred = CompletableDeferred<String?>()
        val prompt = PendingPluginPrompt.Input(
            title = title,
            message = message,
            placeholder = placeholder,
            initialValue = initialValue,
            confirmLabel = confirmLabel,
            validator = validator,
            response = deferred
        )
        _activePrompt.value = prompt
        try {
            deferred.await()
        } finally {
            if (_activePrompt.value === prompt) _activePrompt.value = null
        }
    }

    override suspend fun showQuickPick(
        title: String,
        items: List<QuickPickItem>,
        placeholder: String
    ): QuickPickItem? = promptMutex.withLock {
        val deferred = CompletableDeferred<QuickPickItem?>()
        val prompt = PendingPluginPrompt.QuickPick(
            title = title,
            items = items,
            placeholder = placeholder,
            response = deferred
        )
        _activePrompt.value = prompt
        try {
            deferred.await()
        } finally {
            if (_activePrompt.value === prompt) _activePrompt.value = null
        }
    }

    suspend fun confirmDiff(
        title: String,
        description: String,
        filePath: String,
        unifiedDiff: String
    ): Boolean = promptMutex.withLock {
        val deferred = CompletableDeferred<Boolean>()
        val prompt = PendingPluginPrompt.DiffApproval(
            title = title,
            description = description,
            filePath = filePath,
            unifiedDiff = unifiedDiff,
            response = deferred
        )
        _activePrompt.value = prompt
        try {
            deferred.await()
        } finally {
            if (_activePrompt.value === prompt) _activePrompt.value = null
        }
    }
}
