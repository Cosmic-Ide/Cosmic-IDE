package org.cosmicide.ui.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.plugin.PluginFallbackCard
import org.cosmicide.ui.LocalPluginScreenScope
import org.cosmicide.ui.PluginScreenScope
import org.cosmicide.ui.UiExtensionPoints
import java.io.File

val LocalPluginBackHandler = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
fun PluginScreenContent(
    pluginId: String,
    screenId: String,
    args: Map<String, String>,
    onBack: () -> Unit,
    onNavigateToPluginScreen: (screenId: String, args: Map<String, String>) -> Unit = { _, _ -> },
    onOpenFile: (file: File, line: Int, column: Int) -> Unit = { file, line, col ->
        CosmicPluginHost.workspace.openFile(file, line, col)
    }
) {
    val registrations by remember {
        CosmicPluginHost.observeEnabledRegistrations(UiExtensionPoints.PLUGIN_SCREEN)
    }.collectAsState(
        initial = CosmicPluginHost.enabledRegistrations(UiExtensionPoints.PLUGIN_SCREEN)
    )

    val provider = remember(registrations, pluginId, screenId) {
        registrations.firstOrNull {
            it.ownerPluginId == pluginId && it.extension.screenId == screenId
        }?.extension
    }

    val screenScope = remember(onBack, onNavigateToPluginScreen, onOpenFile) {
        object : PluginScreenScope {
            override fun navigateBack() = onBack()
            override fun navigateToPluginScreen(screenId: String, args: Map<String, String>) =
                onNavigateToPluginScreen(screenId, args)
            override fun openFile(file: File, line: Int, column: Int) =
                onOpenFile(file, line, column)
        }
    }

    CompositionLocalProvider(
        LocalPluginBackHandler provides onBack,
        LocalPluginScreenScope provides screenScope
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            if (provider != null) {
                provider.Content(args)
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        PluginFallbackCard(
                            title = "Plugin screen unavailable",
                            message = "The screen '$pluginId/$screenId' is disabled or not installed."
                        )
                        Button(onClick = onBack) {
                            Text("Go back")
                        }
                    }
                }
            }
        }
    }
}
