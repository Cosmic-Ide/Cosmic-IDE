/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.register
import org.cosmicide.project.Project
import java.io.File

enum class StatusBarAlignment {
    START,
    END
}

enum class StatusBarTone {
    NEUTRAL,
    ACCENT,
    SUCCESS,
    WARNING,
    ERROR
}

/**
 * Compact status bar item contributed by a plugin (e.g., Git branch, LSP status, build target).
 */
data class StatusBarItem(
    val id: String,
    val text: String,
    val icon: String? = null,
    val tooltip: String = "",
    val alignment: StatusBarAlignment = StatusBarAlignment.START,
    val priority: Int = 0,
    val tone: StatusBarTone = StatusBarTone.NEUTRAL,
    val onClick: (() -> Unit)? = null
) {
    init {
        require(id.isNotBlank()) { "Status bar item id must not be blank" }
    }
}

/**
 * Context for evaluating and observing status bar items in the active editor session.
 */
data class StatusBarContext(
    val project: Project,
    val activeFile: File?,
    val navigateToPluginScreen: (screenId: String, args: Map<String, String>) -> Unit = { _, _ -> }
)

/**
 * Extension point allowing plugins to contribute reactive items to the bottom IDE status bar.
 */
interface StatusBarItemProvider : ConfigurableExtension {
    fun observeItem(context: StatusBarContext): Flow<StatusBarItem?>
}

/**
 * Registers a static or reactive status bar item provider in one call.
 */
fun PluginContext.registerStatusBarItem(
    id: String,
    displayName: String = id,
    priority: Int = 350,
    observe: (StatusBarContext) -> Flow<StatusBarItem?>
): Disposable {
    val provider = object : StatusBarItemProvider {
        override val id: String = id
        override val displayName: String = displayName

        override fun observeItem(context: StatusBarContext): Flow<StatusBarItem?> = observe(context)
    }
    return register(UiExtensionPoints.STATUS_BAR_ITEM, provider, priority)
}

/**
 * Registers a synchronous snapshot status bar item.
 */
fun PluginContext.registerStaticStatusBarItem(
    id: String,
    displayName: String = id,
    priority: Int = 350,
    build: (StatusBarContext) -> StatusBarItem?
): Disposable = registerStatusBarItem(id, displayName, priority) { context ->
    flowOf(build(context))
}
