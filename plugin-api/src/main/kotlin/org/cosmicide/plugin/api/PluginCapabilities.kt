/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.api

/**
 * Standard capability identifiers declared in `plugin.json`'s `capabilities` array.
 */
object PluginCapabilities {
    const val EDITOR_LSP = "editor.lsp"
    const val EDITOR_LANGUAGE = "editor.language"
    const val EDITOR_FORMATTER = "editor.formatter"
    const val EDITOR_THEME = "editor.theme"
    const val EDITOR_PREVIEW = "editor.preview"
    const val EDITOR_ACTION = "editor.action"
    const val EDITOR_INTELLIGENCE = "editor.intelligence"
    const val EDITOR_EVENTS = "editor.events"
    const val EDITOR_DEBUGGER = "editor.debugger"

    const val PROJECT_TYPE = "project.type"
    const val PROJECT_CREATE = "project.create"
    const val PROJECT_ACTIONS = "project.actions"
    const val PROJECT_COMMANDS = "project.commands"
    const val PROJECT_TASKS = "project.tasks"
    const val PROJECT_RUN = "project.run"

    const val UI_SCREEN = "ui.screen"
    const val UI_SETTINGS = "ui.settings"
    const val UI_TOOL_WINDOW = "ui.toolWindow"
    const val UI_OVERLAY = "ui.overlay"
    const val UI_STATUS_BAR = "ui.statusBar"
    const val UI_NOTIFICATIONS = "ui.notifications"

    const val COMMANDS_REGISTER = "commands.register"
    const val WORKSPACE_READ = "workspace.read"
    const val WORKSPACE_WRITE = "workspace.write"
    const val VCS_PROVIDER = "vcs.provider"
    const val PROCESS_EXECUTE = "process.execute"
    const val TERMINAL_OPEN = "terminal.open"
    const val HOOKS_RUNTIME = "hooks.runtime"
    const val MCP_CLIENT = "mcp.client"
    const val MCP_SERVER = "mcp.server"
    const val MCP_TOOLS_REGISTER = "mcp.tools.register"

    val KNOWN_CAPABILITIES: Set<String> = setOf(
        EDITOR_LSP,
        EDITOR_LANGUAGE,
        EDITOR_FORMATTER,
        EDITOR_THEME,
        EDITOR_PREVIEW,
        EDITOR_ACTION,
        EDITOR_INTELLIGENCE,
        EDITOR_EVENTS,
        EDITOR_DEBUGGER,
        PROJECT_TYPE,
        PROJECT_CREATE,
        PROJECT_ACTIONS,
        PROJECT_COMMANDS,
        PROJECT_TASKS,
        PROJECT_RUN,
        UI_SCREEN,
        UI_SETTINGS,
        UI_TOOL_WINDOW,
        UI_OVERLAY,
        UI_STATUS_BAR,
        UI_NOTIFICATIONS,
        COMMANDS_REGISTER,
        WORKSPACE_READ,
        WORKSPACE_WRITE,
        VCS_PROVIDER,
        PROCESS_EXECUTE,
        TERMINAL_OPEN,
        HOOKS_RUNTIME,
        MCP_CLIENT,
        MCP_SERVER,
        MCP_TOOLS_REGISTER
    )
}

/**
 * Thrown when a plugin attempts an operation requiring a capability not declared in its manifest.
 */
class MissingPluginCapabilityException(
    val pluginId: String,
    val capability: String
) : SecurityException("Plugin '$pluginId' does not declare required capability '$capability'")
