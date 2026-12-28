/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import org.cosmicide.App
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.plugin.PluginMarketplace
import org.cosmicide.ui.components.ErrorStateView
import org.cosmicide.ui.editor.EditorScreen
import org.cosmicide.ui.home.HomeScreen
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import org.cosmicide.ui.plugin.DeeplinkInstallRequest
import org.cosmicide.ui.plugin.PluginDeeplinkInstallDialog
import org.cosmicide.ui.plugin.PluginScreenContent
import org.cosmicide.ui.plugin.PluginUserInteractionHost
import org.cosmicide.ui.resource.InstallResourcesScreen
import org.cosmicide.ui.settings.AboutSettingsScreen
import org.cosmicide.ui.settings.EditorSettingsScreen
import org.cosmicide.ui.settings.ExtensionsSettingsScreen
import org.cosmicide.ui.settings.ExtensionsSettingsTab
import org.cosmicide.ui.settings.SettingsScreen
import org.cosmicide.ui.settings.extensions.PluginSettingsSchemaScreen
import org.cosmicide.ui.terminal.TerminalScreen
import org.cosmicide.ui.theme.LocalReducedMotion
import org.cosmicide.ui.theme.expressiveNavPopTransitionSpec
import org.cosmicide.ui.theme.expressiveNavPredictivePopTransitionSpec
import org.cosmicide.ui.theme.expressiveNavTransitionSpec
import org.cosmicide.exec.linux.ShellEnvironment
import org.cosmicide.util.ResourceUtil
import java.io.File

/**
 * Prepares a command to run in an interactive bash shell and then exit.
 * Uses double quotes to wrap the command, allowing bash features like process substitution to work.
 */
private fun commandWithExit(command: String): String {
    val escaped = command
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("$", "\\$")
        .replace("`", "\\`")
    return "bash -l +m -c \"$escaped && exit\""
}

@ExperimentalMaterial3Api
@Composable
fun IDENavigation(
    activeInstallRequest: DeeplinkInstallRequest? = null,
    onDismissInstallRequest: () -> Unit = {},
) {
    val context = LocalContext.current
    val reducedMotion = LocalReducedMotion.current
    val mainSnackbarHostState = remember { SnackbarHostState() }
    val initialScreen: Screen = when {
        ResourceUtil.isEnvironmentIncomplete() -> InstallResourceScreen
        else -> Home
    }
    val backStack = rememberNavBackStack(initialScreen)

    PluginUserInteractionHost(snackbarHostState = mainSnackbarHostState)

    val runSetupInTerminal: (String) -> Unit = { command ->
        backStack.add(
            TerminalSession(
                command = commandWithExit(command),
                workingDirectory = context.filesDir.absolutePath,
                title = "Plugin Setup",
                showCompletionOnSuccess = true,
            ),
        )
    }

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        transitionSpec = expressiveNavTransitionSpec(reducedMotion),
        popTransitionSpec = expressiveNavPopTransitionSpec(reducedMotion),
        predictivePopTransitionSpec = expressiveNavPredictivePopTransitionSpec(reducedMotion),
    ) { key ->
        return@NavDisplay when (key) {
            is InstallResourceScreen -> NavEntry(key) {
                InstallResourcesScreen {
                    backStack.removeLastOrNull()
                    backStack.add(TerminalSetupScreen)
                }
            }

            is Home -> NavEntry(key) {
                HomeScreen(
                    onNavigateToEditor = { project ->
                        backStack.add(Editor(project))
                    },
                    onNavigateToSettings = { backStack.add(Settings) },
                    onOpenPluginScreen = { pluginId, screenId ->
                        backStack.add(PluginScreen(pluginId, screenId))
                    },
                )
            }

            is Editor -> NavEntry(key) {
                EditorScreen(
                    key.project,
                    onNavigateToPluginScreen = { pluginId, screenId, args ->
                        backStack.add(PluginScreen(pluginId, screenId, args))
                    },
                    onCloseProject = { backStack.removeLastOrNull() },
                )
            }

            is Settings -> NavEntry(key) {
                SettingsScreen(
                    onBack = { backStack.removeLastOrNull() },
                    onNavigateToCategory = { category ->
                        backStack.add(SettingsCategoryScreen(category.destination))
                    },
                    onNavigateToPluginSettings = { id ->
                        backStack.add(PluginSettingsScreen(id))
                    },
                    onRunSetupInTerminal = runSetupInTerminal,
                    onNavigateToPluginScreen = { pluginId, screenId, args ->
                        backStack.add(PluginScreen(pluginId, screenId, args))
                    },
                    onRepairEnvironment = {
                        backStack.add(TerminalSetupScreen)
                    },
                )
            }

            is SettingsCategoryScreen -> NavEntry(key) {
                when (key.destination) {
                    SettingsDestination.EDITOR ->
                        EditorSettingsScreen(onBack = { backStack.removeLastOrNull() })

                    SettingsDestination.EXTENSIONS ->
                        ExtensionsSettingsScreen(
                            onBack = { backStack.removeLastOrNull() },
                            onRunSetupInTerminal = runSetupInTerminal,
                            onNavigateToPluginScreen = { pluginId, screenId, args ->
                                backStack.add(PluginScreen(pluginId, screenId, args))
                            },
                            initialTab = key.initialTab?.let { name ->
                                ExtensionsSettingsTab.entries.firstOrNull { it.name == name }
                            } ?: ExtensionsSettingsTab.PLUGINS,
                        )

                    SettingsDestination.TERMINAL ->
                        TerminalScreen(onNavigateBack = { backStack.removeLastOrNull() })

                    SettingsDestination.ABOUT -> AboutSettingsScreen(
                        gotoResourceScreen = {
                            backStack.add(TerminalSetupScreen)
                        },
                        onBack = { backStack.removeLastOrNull() },
                    )
                }
            }

            is TerminalSetupScreen -> NavEntry(key) {
                val setupScript = remember { ResourceUtil.prepareSetupScript() }
                TerminalScreen(
                    onNavigateBack = {
                        backStack.removeLastOrNull()
                        backStack.add(Home)
                    },
                    initialCommand = "bash ${setupScript.absolutePath} ${context.filesDir.absolutePath} ${context.cacheDir.absolutePath}",
                    workingDir = context.filesDir,
                    setup = true,
                    onProcessExit = { exitCode ->
                        if ((exitCode == 0) && !ResourceUtil.isEnvironmentIncomplete()) {
                            context.filesDir.resolve("glibc").deleteRecursively()

                            backStack.removeLastOrNull()

                            backStack.add(
                                SettingsCategoryScreen(
                                    destination = SettingsDestination.EXTENSIONS,
                                    initialTab = ExtensionsSettingsTab.PLUGINS.name,
                                ),
                            )
                        }
                    },
                )
            }

            is TerminalSession -> NavEntry(key) {
                TerminalScreen(
                    onNavigateBack = { backStack.removeLastOrNull() },
                    initialCommand = key.command,
                    workingDir = File(key.workingDirectory),
                    initialTitle = key.title,
                    showCompletionOnSuccess = key.showCompletionOnSuccess,
                    onProcessExit = { exitCode ->
                        if (key.showCompletionOnSuccess && exitCode == 0) {
                            ShellEnvironment.invalidate()
                        }
                    },
                )
            }

            is PluginSettingsScreen -> NavEntry(key) {
                val uiExtension = remember(key.extensionId) {
                    CosmicPluginHost.enabledExtensions(UiExtensionPoints.SETTINGS_UI)
                        .find { it.id == key.extensionId }
                }
                val schemaExtension = remember(key.extensionId, uiExtension) {
                    if (uiExtension != null) {
                        null
                    } else {
                        CosmicPluginHost.enabledExtensions(UiExtensionPoints.SETTINGS_SCHEMA)
                            .find { it.id == key.extensionId }
                    }
                }
                when {
                    uiExtension != null -> {
                        val screenScope = remember(backStack) {
                            object : PluginScreenScope {
                                override fun navigateBack() {
                                    backStack.removeLastOrNull()
                                }
                            }
                        }
                        CompositionLocalProvider(LocalPluginScreenScope provides screenScope) {
                            Surface(
                                modifier = Modifier.fillMaxSize(),
                                color = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                uiExtension.Content()
                            }
                        }
                    }
                    schemaExtension != null -> PluginSettingsSchemaScreen(
                        provider = schemaExtension,
                        onBack = { backStack.removeLastOrNull() },
                    )
                    else -> NavigationFallbackScreen(
                        title = "Plugin Settings",
                        message = "The requested plugin settings provider (${key.extensionId}) is unavailable or disabled.",
                        onBack = { backStack.removeLastOrNull() },
                    )
                }
            }

            is PluginScreen -> NavEntry(key) {
                PluginScreenContent(
                    pluginId = key.pluginId,
                    screenId = key.screenId,
                    args = key.args,
                    onBack = { backStack.removeLastOrNull() },
                    onNavigateToPluginScreen = { screenId, args ->
                        backStack.add(PluginScreen(key.pluginId, screenId, args))
                    },
                )
            }

            else -> NavEntry(key) {
                NavigationFallbackScreen(
                    title = "Unavailable Screen",
                    message = "This destination could not be opened: $key",
                    onBack = { backStack.removeLastOrNull() },
                )
            }
        }
    }

    activeInstallRequest?.let { req ->
        val marketplace = remember {
            PluginMarketplace(context.applicationContext) { CosmicPluginHost.pluginManager }
        }
        androidx.compose.runtime.DisposableEffect(marketplace) {
            onDispose { marketplace.close() }
        }
        PluginDeeplinkInstallDialog(
            request = req,
            marketplace = marketplace,
            onDismiss = onDismissInstallRequest,
            onRunSetupInTerminal = runSetupInTerminal,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NavigationFallbackScreen(
    title: String,
    message: String,
    onBack: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            TopAppBar(
                title = { Text(title, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            ErrorStateView(
                title = title,
                message = message,
                retryLabel = "Go Back",
                onRetry = onBack,
            )
        }
    }
}
