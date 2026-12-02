/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.command

import kotlinx.coroutines.flow.Flow
import org.cosmicide.core.editor.key.KeyShortcut
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.plugin.api.ExtensionPoint
import org.cosmicide.project.Project
import java.io.File

/**
 * Execution context passed when an [IdeCommand] is invoked from the Command Palette,
 * toolbar, menu, or hardware keyboard shortcut.
 */
interface IdeCommandContext {
    val project: Project?
    val activeFile: File?
    val activeEditor: EditorState?

    fun navigateToPluginScreen(screenId: String, args: Map<String, String> = emptyMap()) = Unit

    fun openFile(file: File, line: Int = 0, column: Int = 0) = Unit
}

/**
 * Represents an executable IDE command discoverable in the Command Palette and bindable to a shortcut.
 */
data class IdeCommand(
    val id: String,
    val title: String,
    val category: String = "General",
    val description: String = "",
    val icon: String? = null,
    val shortcut: KeyShortcut? = null,
    val shortcutHint: String? = null,
    val isEnabled: (IdeCommandContext) -> Boolean = { true },
    val execute: suspend (IdeCommandContext) -> Unit
) {
    init {
        require(id.isNotBlank()) { "Command id must not be blank" }
        require(title.isNotBlank()) { "Command title must not be blank" }
    }
}

/**
 * Extension point for built-in modules and plugins to contribute IDE commands.
 */
interface IdeCommandProvider : ConfigurableExtension {
    fun commands(context: IdeCommandContext): List<IdeCommand>
}

/**
 * Host command registry powering Command Palette search, programmatic invocation, and shortcut dispatch.
 */
interface CommandRegistryService {
    fun commands(context: IdeCommandContext): List<IdeCommand>

    fun search(query: String, context: IdeCommandContext): List<IdeCommand>

    fun findById(commandId: String, context: IdeCommandContext): IdeCommand?

    fun findByShortcut(shortcut: KeyShortcut, context: IdeCommandContext): IdeCommand?

    suspend fun execute(commandId: String, context: IdeCommandContext): Boolean

    fun observeCommands(contextProvider: () -> IdeCommandContext): Flow<List<IdeCommand>>
}

object CommandExtensionPoints {
    @JvmField
    val COMMAND_PROVIDER = ExtensionPoint(
        "org.cosmicide.command.provider",
        IdeCommandProvider::class.java
    )
}
