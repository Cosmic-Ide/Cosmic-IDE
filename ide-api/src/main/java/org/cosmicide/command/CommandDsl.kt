/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.command

import org.cosmicide.core.editor.key.KeyShortcut
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.register

/**
 * Registers a single IDE command with optional shortcut and enablement predicate.
 */
fun PluginContext.registerCommand(
    id: String,
    title: String,
    category: String = descriptor.name,
    description: String = "",
    icon: String? = null,
    shortcut: KeyShortcut? = null,
    shortcutHint: String? = null,
    priority: Int = 350,
    isEnabled: (IdeCommandContext) -> Boolean = { true },
    execute: suspend (IdeCommandContext) -> Unit
): Disposable {
    val command = IdeCommand(
        id = id,
        title = title,
        category = category,
        description = description,
        icon = icon,
        shortcut = shortcut,
        shortcutHint = shortcutHint,
        isEnabled = isEnabled,
        execute = execute
    )
    val provider = object : IdeCommandProvider {
        override val id: String = id
        override val displayName: String = title
        override val description: String = description

        override fun commands(context: IdeCommandContext): List<IdeCommand> = listOf(command)
    }
    return register(CommandExtensionPoints.COMMAND_PROVIDER, provider, priority)
}

/**
 * Registers a dynamic command provider contributing multiple commands.
 */
fun PluginContext.registerCommands(
    id: String,
    displayName: String,
    description: String = "",
    priority: Int = 350,
    provider: (IdeCommandContext) -> List<IdeCommand>
): Disposable {
    val impl = object : IdeCommandProvider {
        override val id: String = id
        override val displayName: String = displayName
        override val description: String = description

        override fun commands(context: IdeCommandContext): List<IdeCommand> = provider(context)
    }
    return register(CommandExtensionPoints.COMMAND_PROVIDER, impl, priority)
}
