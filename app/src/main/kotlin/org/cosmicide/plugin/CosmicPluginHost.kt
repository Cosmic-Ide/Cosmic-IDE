/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.cosmicide.command.CommandExtensionPoints
import org.cosmicide.core.editor.syntax.textmate.TextMateGrammarRegistry
import org.cosmicide.core.editor.treesitter.TreeSitterLanguageRegistry
import org.cosmicide.editor.EditorDebuggerBridge
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.language.registerBuiltinEditorExtensions
import org.cosmicide.mcp.HostMcpClientService
import org.cosmicide.mcp.HostMcpServerService
import org.cosmicide.mcp.IdeMcpBuiltins
import org.cosmicide.mcp.McpExtensionPoints
import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.plugin.api.DefaultExtensionRegistry
import org.cosmicide.plugin.api.DefaultServiceRegistry
import org.cosmicide.plugin.api.ExtensionPoint
import org.cosmicide.plugin.api.ExtensionRegistration
import org.cosmicide.plugin.api.MutableExtensionRegistry
import org.cosmicide.plugin.api.PluginDiagnosticsService
import org.cosmicide.plugin.api.PluginEvents
import org.cosmicide.plugin.customproject.CustomProjectTypePlugin
import org.cosmicide.plugin.runtime.AndroidPluginManager
import org.cosmicide.plugin.runtime.DefaultPluginDiagnosticsService
import org.cosmicide.plugin.runtime.DefaultPluginEvents
import org.cosmicide.plugin.theme.SolarizedThemePlugin
import org.cosmicide.project.IdeServices
import org.cosmicide.project.ProjectExtensionPoints
import org.cosmicide.project.TerminalHostService
import org.cosmicide.ui.UiExtensionPoints
import org.cosmicide.util.FileUtil
import org.cosmicide.vcs.VcsExtensionPoints
import java.io.File

object CosmicPluginHost {

    val extensionRegistry: MutableExtensionRegistry = DefaultExtensionRegistry()
    private val serviceRegistry = DefaultServiceRegistry()

    val diagnostics: PluginDiagnosticsService = DefaultPluginDiagnosticsService()
    val pluginEvents: PluginEvents = DefaultPluginEvents()
    val userInteraction: HostUserInteractionService = HostUserInteractionService()
    val workspace: HostWorkspaceService = HostWorkspaceService(
        eventsProvider = { pluginEvents },
        userInteractionProvider = { userInteraction }
    )

    @Volatile
    var onOpenTerminal: ((title: String, workingDirectory: File, command: String?, arguments: List<String>) -> Boolean)? = null

    val terminalHost: TerminalHostService = object : TerminalHostService {
        override fun openTerminal(
            title: String,
            workingDirectory: File,
            command: String?,
            arguments: List<String>
        ): Boolean = onOpenTerminal?.invoke(title, workingDirectory, command, arguments) ?: false
    }

    lateinit var extensionSettings: ExtensionSettings
        private set

    lateinit var commandRegistry: HostCommandRegistryService
        private set

    lateinit var mcpClient: HostMcpClientService
        private set

    lateinit var mcpServer: HostMcpServerService
        private set

    @Volatile
    private var initialized = false

    @Volatile
    private var pluginsLoaded = false

    var pluginManager: AndroidPluginManager? = null
        private set

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return

            extensionSettings = ExtensionSettings(context)
            commandRegistry = HostCommandRegistryService(
                extensionRegistry = extensionRegistry,
                isEnabled = extensionSettings::isEnabled,
                diagnostics = diagnostics
            )

            registerBuiltinEditorExtensions(context, extensionRegistry)
            val commandExecutionService = AndroidCommandExecutionService(context)
            mcpClient = HostMcpClientService(
                context = context.applicationContext,
                storageFile = File(context.filesDir, "mcp_servers.json"),
                toolProcessServiceProvider = { commandExecutionService },
                activeProjectRootProvider = { workspace.activeProject.value?.root },
                userInteractionProvider = { userInteraction }
            )
            val mcpBuiltins = IdeMcpBuiltins(
                workspace = workspace,
                commandExecution = commandExecutionService,
                terminalHost = terminalHost,
                userInteraction = userInteraction,
                extensionRegistry = extensionRegistry
            )
            mcpServer = HostMcpServerService(
                builtins = mcpBuiltins,
                extensionRegistry = extensionRegistry,
                isExtensionEnabled = extensionSettings::isEnabled
            )
            serviceRegistry.register(IdeServices.COMMAND_EXECUTION, commandExecutionService)
            serviceRegistry.register(IdeServices.TOOL_PROCESS, commandExecutionService)
            serviceRegistry.register(IdeServices.COMMANDS, commandRegistry)
            serviceRegistry.register(IdeServices.WORKSPACE, workspace)
            serviceRegistry.register(IdeServices.USER_INTERACTION, userInteraction)
            serviceRegistry.register(IdeServices.TERMINAL, terminalHost)
            serviceRegistry.register(IdeServices.DEBUGGER, EditorDebuggerBridge)
            serviceRegistry.register(IdeServices.MCP_CLIENT, mcpClient)
            serviceRegistry.register(IdeServices.MCP_SERVER, mcpServer)
            serviceRegistry.register(PluginEvents.KEY, pluginEvents)
            serviceRegistry.register(PluginDiagnosticsService.KEY, diagnostics)

            pluginManager = AndroidPluginManager(
                context = context,
                extensionRegistry = extensionRegistry,
                pluginRoot = FileUtil.pluginDir,
                serviceRegistry = serviceRegistry
            ).also { manager ->
                manager.loadBuiltins(
                    listOf(
                        CustomProjectTypePlugin.descriptor to CustomProjectTypePlugin(),
                        SolarizedThemePlugin.descriptor to SolarizedThemePlugin()
                    )
                ).forEach { result ->
                    result.onFailure { descriptorId, reason, throwable ->
                        throwable?.printStackTrace()
                        Log.w(
                            TAG,
                            "Failed to load built-in plugin $descriptorId: $reason",
                            throwable
                        )
                    }
                }
            }

            syncPluginTextMateGrammars()
            initialized = true
        }
    }

    fun ensurePluginsLoaded() {
        if (pluginsLoaded) return
        synchronized(this) {
            if (pluginsLoaded) return
            pluginManager?.loadInstalledPlugins()?.forEach { result ->
                result.onFailure { descriptorId, reason, throwable ->
                    throwable?.printStackTrace()
                    Log.w(TAG, "Failed to load plugin $descriptorId: $reason", throwable)
                }
            }
            pluginsLoaded = true
            syncPluginTextMateGrammars()
            syncPluginTreeSitterGrammars()
        }
    }

    fun refreshRuntimeGrammars() {
        syncPluginTextMateGrammars()
        syncPluginTreeSitterGrammars()
    }

    fun syncPluginTreeSitterGrammars() {
        if (!::extensionSettings.isInitialized) return
        val registrations = extensionRegistry.registrations(EditorExtensionPoints.TREE_SITTER_PROVIDER)
        for (registration in registrations) {
            val provider = registration.extension
            if (!extensionSettings.isEnabled(provider)) continue
            runCatching {
                if (provider.languagePointer != 0L) {
                    TreeSitterLanguageRegistry.registerFromPointer(
                        languageId = provider.languageId,
                        pointer = provider.languagePointer,
                        highlightQuery = provider.highlightQuery,
                        fileExtensions = provider.fileExtensions
                    )
                } else if (provider.highlightQuery.isNotBlank()) {
                    TreeSitterLanguageRegistry.registerHighlightQuery(
                        languageId = provider.languageId,
                        highlightQuery = provider.highlightQuery,
                        fileExtensions = provider.fileExtensions
                    )
                }
            }.onFailure { throwable ->
                throwable.printStackTrace()
                Log.w(TAG, "Failed to register Tree-sitter grammar ${provider.id}", throwable)
                diagnostics.recordFault(
                    pluginId = registration.ownerPluginId,
                    operation = "registerTreeSitterGrammar(${provider.id})",
                    error = throwable
                )
            }
        }
    }

    fun syncPluginTextMateGrammars() {
        if (!::extensionSettings.isInitialized) return
        val registrations = extensionRegistry.registrations(EditorExtensionPoints.TEXTMATE_GRAMMAR_PROVIDER)
        for (registration in registrations) {
            val provider = registration.extension
            if (!extensionSettings.isEnabled(provider)) continue
            runCatching {
                provider.getGrammar()?.let { TextMateGrammarRegistry.registerGrammar(it) }
                provider.getGrammarJson()?.takeIf { it.isNotBlank() }?.let {
                    TextMateGrammarRegistry.registerGrammarJson(it)
                }
            }.onFailure { throwable ->
                throwable.printStackTrace()
                Log.w(TAG, "Failed to register TextMate grammar ${provider.id}", throwable)
                diagnostics.recordFault(
                    pluginId = registration.ownerPluginId,
                    operation = "registerTextMateGrammar(${provider.id})",
                    error = throwable
                )
            }
        }
    }

    fun <T> enabledExtensions(point: ExtensionPoint<T>): List<T>
            where T : Any, T : ConfigurableExtension {
        ensurePluginsLoaded()
        return extensionRegistry.extensions(point).filter(extensionSettings::isEnabled)
    }

    fun <T> enabledRegistrations(point: ExtensionPoint<T>): List<ExtensionRegistration<T>>
            where T : Any, T : ConfigurableExtension {
        ensurePluginsLoaded()
        return extensionRegistry.registrations(point).filter { extensionSettings.isEnabled(it.extension) }
    }

    fun <T> observeEnabledExtensions(point: ExtensionPoint<T>): Flow<List<T>>
            where T : Any, T : ConfigurableExtension {
        ensurePluginsLoaded()
        return combine(
            extensionRegistry.observe(point),
            extensionSettings.revision
        ) { list, _ ->
            list.filter(extensionSettings::isEnabled)
        }
    }

    fun <T> observeEnabledRegistrations(point: ExtensionPoint<T>): Flow<List<ExtensionRegistration<T>>>
            where T : Any, T : ConfigurableExtension {
        ensurePluginsLoaded()
        return combine(
            extensionRegistry.observeRegistrations(point),
            extensionSettings.revision
        ) { list, _ ->
            list.filter { extensionSettings.isEnabled(it.extension) }
        }
    }

    fun configurableExtensions(): List<ExtensionSettingsItem> {
        ensurePluginsLoaded()
        return buildList {
            addRegistrations(EditorExtensionPoints.LANGUAGE_PROVIDER, "Editor languages")
            addRegistrations(EditorExtensionPoints.LSP_SERVER_PROVIDER, "Language servers")
            addRegistrations(EditorExtensionPoints.TEXTMATE_GRAMMAR_PROVIDER, "TextMate grammars")
            addRegistrations(EditorExtensionPoints.TREE_SITTER_PROVIDER, "Tree-sitter grammars")
            addRegistrations(EditorExtensionPoints.FORMATTER_PROVIDER, "Formatters")
            addRegistrations(EditorExtensionPoints.PREVIEW_PROVIDER, "Editor previews")
            addRegistrations(EditorExtensionPoints.CUSTOM_EDITOR_TAB_PROVIDER, "Custom editor tabs")
            addRegistrations(EditorExtensionPoints.THEME_PROVIDER, "Editor themes")
            addRegistrations(EditorExtensionPoints.EDITOR_ACTION_PROVIDER, "Editor actions")
            addRegistrations(EditorExtensionPoints.CONTEXT_MENU_PROVIDER, "Editor context menus")
            addRegistrations(EditorExtensionPoints.TEXT_ACTION_PROVIDER, "Editor text actions")
            addRegistrations(EditorExtensionPoints.CODE_ACTION_PROVIDER, "Code actions")
            addRegistrations(EditorExtensionPoints.DIAGNOSTIC_PROVIDER, "Diagnostics")
            addRegistrations(EditorExtensionPoints.GUTTER_DECORATION_PROVIDER, "Gutter decorations")
            addRegistrations(EditorExtensionPoints.INLAY_HINT_PROVIDER, "Inlay hints")
            addRegistrations(EditorExtensionPoints.HOVER_PROVIDER, "Hover providers")
            addRegistrations(EditorExtensionPoints.COMPLETION_PROVIDER, "Completion providers")
            addRegistrations(EditorExtensionPoints.FOLDING_RANGE_PROVIDER, "Folding providers")
            addRegistrations(EditorExtensionPoints.EVENT_SUBSCRIBER, "Editor subscribers")
            addRegistrations(EditorExtensionPoints.SESSION_SUBSCRIBER, "Editor session hooks")
            addRegistrations(EditorExtensionPoints.TOOL_WINDOW_PROVIDER, "Editor tool windows")
            addRegistrations(EditorExtensionPoints.OVERLAY_PROVIDER, "Editor overlays")
            addRegistrations(CommandExtensionPoints.COMMAND_PROVIDER, "Commands")
            addRegistrations(VcsExtensionPoints.VCS_PROVIDER, "Source control")
            addRegistrations(ProjectExtensionPoints.TYPE_PROVIDER, "Project types")
            addRegistrations(ProjectExtensionPoints.CREATION_PROVIDER, "Project creation")
            addRegistrations(ProjectExtensionPoints.ACTION_PROVIDER, "Project actions")
            addRegistrations(ProjectExtensionPoints.COMMAND_PROVIDER, "Project commands")
            addRegistrations(ProjectExtensionPoints.TASK_PROVIDER, "Project tasks")
            addRegistrations(ProjectExtensionPoints.RUN_CONFIGURATION_PROVIDER, "Run configurations")
            addRegistrations(UiExtensionPoints.STATUS_BAR_ITEM, "Status bar")
            addRegistrations(UiExtensionPoints.PLUGIN_SCREEN, "Plugin screens")
            addRegistrations(UiExtensionPoints.SETTINGS_UI, "Plugin settings")
            addRegistrations(UiExtensionPoints.SETTINGS_SCHEMA, "Plugin settings")
            addRegistrations(McpExtensionPoints.MCP_TOOL_PROVIDER, "MCP tools")
        }.distinctBy { it.extension.id }
    }

    private fun <T> MutableList<ExtensionSettingsItem>.addRegistrations(
        point: ExtensionPoint<T>,
        category: String
    ) where T : Any, T : ConfigurableExtension {
        extensionRegistry.registrations(point)
            .filter { it.extension.canDisable }
            .mapTo(this) {
                ExtensionSettingsItem(it.extension, it.ownerPluginId, category)
            }
    }

    private inline fun org.cosmicide.plugin.api.PluginLoadResult.onFailure(
        block: (descriptorId: String, reason: String, throwable: Throwable?) -> Unit
    ) {
        if (this is org.cosmicide.plugin.api.PluginLoadResult.Failed) {
            block(descriptor.id, reason, cause)
        }
    }

    private const val TAG = "CosmicPluginHost"
}
