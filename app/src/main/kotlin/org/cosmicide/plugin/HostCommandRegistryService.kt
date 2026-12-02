/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.cosmicide.command.CommandExtensionPoints
import org.cosmicide.command.CommandRegistryService
import org.cosmicide.command.IdeCommand
import org.cosmicide.command.IdeCommandContext
import org.cosmicide.command.IdeCommandProvider
import org.cosmicide.core.editor.key.KeyShortcut
import org.cosmicide.plugin.api.ExtensionRegistry
import org.cosmicide.plugin.api.PluginDiagnosticsService
import org.cosmicide.plugin.runtime.SafeExtensionExecutor

/**
 * Host implementation of [CommandRegistryService] aggregating enabled [IdeCommandProvider]s
 * with fault isolation and fuzzy/prefix ranking for the Command Palette.
 */
class HostCommandRegistryService(
    private val extensionRegistry: ExtensionRegistry,
    private val isEnabled: (IdeCommandProvider) -> Boolean = { true },
    private val diagnostics: PluginDiagnosticsService? = null
) : CommandRegistryService {

    override fun commands(context: IdeCommandContext): List<IdeCommand> {
        val seenIds = HashSet<String>()
        return buildList {
            for (registration in extensionRegistry.registrations(CommandExtensionPoints.COMMAND_PROVIDER)) {
                val provider = registration.extension
                if (!isEnabled(provider)) continue
                val contributed = SafeExtensionExecutor.run(
                    pluginId = registration.ownerPluginId,
                    operation = "commands:${provider.id}",
                    diagnostics = diagnostics,
                    fallback = emptyList()
                ) {
                    provider.commands(context)
                }
                for (command in contributed) {
                    val enabled = SafeExtensionExecutor.run(
                        pluginId = registration.ownerPluginId,
                        operation = "command.isEnabled:${command.id}",
                        diagnostics = diagnostics,
                        fallback = false
                    ) {
                        command.isEnabled(context)
                    }
                    if (enabled && seenIds.add(command.id)) {
                        add(command)
                    }
                }
            }
        }
    }

    override fun search(query: String, context: IdeCommandContext): List<IdeCommand> {
        val all = commands(context)
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return all
        val tokens = trimmed.lowercase().split(Regex("\\s+")).filter(String::isNotBlank)
        return all
            .mapNotNull { cmd ->
                val score = scoreCommand(cmd, tokens, trimmed.lowercase())
                if (score > 0) cmd to score else null
            }
            .sortedWith(compareByDescending<Pair<IdeCommand, Int>> { it.second }.thenBy { it.first.title })
            .map { it.first }
    }

    override fun findById(commandId: String, context: IdeCommandContext): IdeCommand? {
        return commands(context).firstOrNull { it.id == commandId }
    }

    override fun findByShortcut(shortcut: KeyShortcut, context: IdeCommandContext): IdeCommand? {
        return commands(context).firstOrNull { it.shortcut == shortcut }
    }

    override suspend fun execute(commandId: String, context: IdeCommandContext): Boolean {
        val match = findRegistrationAndCommand(commandId, context) ?: return false
        val (ownerPluginId, command) = match
        return SafeExtensionExecutor.runSuspend(
            pluginId = ownerPluginId,
            operation = "command.execute:$commandId",
            diagnostics = diagnostics,
            fallback = false
        ) {
            command.execute(context)
            true
        }
    }

    override fun observeCommands(contextProvider: () -> IdeCommandContext): Flow<List<IdeCommand>> {
        return extensionRegistry.observeRegistrations(CommandExtensionPoints.COMMAND_PROVIDER).map {
            commands(contextProvider())
        }
    }

    private fun findRegistrationAndCommand(
        commandId: String,
        context: IdeCommandContext
    ): Pair<String, IdeCommand>? {
        for (registration in extensionRegistry.registrations(CommandExtensionPoints.COMMAND_PROVIDER)) {
            val provider = registration.extension
            if (!isEnabled(provider)) continue
            val contributed = SafeExtensionExecutor.run(
                pluginId = registration.ownerPluginId,
                operation = "commands:${provider.id}",
                diagnostics = diagnostics,
                fallback = emptyList()
            ) {
                provider.commands(context)
            }
            val found = contributed.firstOrNull { it.id == commandId }
            if (found != null) {
                val enabled = SafeExtensionExecutor.run(
                    pluginId = registration.ownerPluginId,
                    operation = "command.isEnabled:${found.id}",
                    diagnostics = diagnostics,
                    fallback = false
                ) {
                    found.isEnabled(context)
                }
                if (enabled) return registration.ownerPluginId to found
            }
        }
        return null
    }

    private fun scoreCommand(command: IdeCommand, tokens: List<String>, fullQuery: String): Int {
        val title = command.title.lowercase()
        val category = command.category.lowercase()
        val description = command.description.lowercase()
        val id = command.id.lowercase()
        val searchable = "$category $title $description $id"
        if (!tokens.all { it in searchable }) return 0
        var score = 10
        if (title == fullQuery) score += 100
        else if (title.startsWith(fullQuery)) score += 60
        else if (fullQuery in title) score += 35
        if (fullQuery in category) score += 15
        return score
    }
}
