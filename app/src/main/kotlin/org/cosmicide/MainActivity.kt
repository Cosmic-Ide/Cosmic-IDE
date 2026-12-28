/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.cosmicide.app.AppContainer
import org.cosmicide.app.LocalAppContainer
import org.cosmicide.editor.lsp.LspEditorLanguageProvider
import org.cosmicide.service.KeepAliveService
import org.cosmicide.ui.IDENavigation
import org.cosmicide.ui.donation.DonationPromptTracker
import org.cosmicide.ui.plugin.DeeplinkInstallRequest
import org.cosmicide.ui.theme.IDETheme
import org.cosmicide.ui.theme.LocalDarkTheme

class MainActivity : ComponentActivity() {

    private var activeInstallRequest by mutableStateOf<DeeplinkInstallRequest?>(null)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        if (savedInstanceState == null) {
            DonationPromptTracker.recordLaunch(applicationContext)
        }
        startKeepAliveService()
        handleInstallDeeplink(intent)
        val appContainer = AppContainer(applicationContext)

        setContent {
            CompositionLocalProvider(LocalAppContainer provides appContainer) {
                IDETheme {
                    val colorScheme = MaterialTheme.colorScheme
                    val darkTheme = LocalDarkTheme.current
                    LaunchedEffect(darkTheme) {
                        enableEdgeToEdge(
                            statusBarStyle = if (darkTheme) {
                                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                            } else {
                                SystemBarStyle.light(
                                    android.graphics.Color.TRANSPARENT,
                                    android.graphics.Color.TRANSPARENT,
                                )
                            },
                            navigationBarStyle = if (darkTheme) {
                                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                            } else {
                                SystemBarStyle.light(
                                    android.graphics.Color.TRANSPARENT,
                                    android.graphics.Color.TRANSPARENT,
                                )
                            },
                        )
                    }
                    LaunchedEffect(colorScheme, darkTheme) {
                        loadEditorThemes(colorScheme)
                    }
                    IDENavigation(
                        activeInstallRequest = activeInstallRequest,
                        onDismissInstallRequest = { activeInstallRequest = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleInstallDeeplink(intent)
    }

    private fun handleInstallDeeplink(intent: Intent?) {
        val uri: Uri = intent?.data ?: return
        if (uri.scheme.equals("cosmic", ignoreCase = true) && uri.host.equals("mcp-oauth", ignoreCase = true)) {
            lifecycleScope.launch {
                org.cosmicide.plugin.CosmicPluginHost.mcpClient.handleOAuthCallback(uri)
            }
            return
        }
        if (uri.scheme.equals("cosmic", ignoreCase = true) && uri.host.equals("install", ignoreCase = true)) {
            val license = uri.getQueryParameter("license") ?: uri.getQueryParameter("licenseKey")
            val token = uri.getQueryParameter("token").orEmpty()
            val marketplace = uri.getQueryParameter("marketplace")
                ?: "https://plugins.ide.invokevirtual.org"

            if (!license.isNullOrBlank()) {
                activeInstallRequest = DeeplinkInstallRequest(
                    licenseKey = license,
                    token = token,
                    marketplaceUrl = marketplace,
                )
            }
        }
    }

    private fun loadEditorThemes(colorScheme: ColorScheme) {
        LspEditorLanguageProvider.updateColors(colorScheme)
    }

    private fun startKeepAliveService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                100,
            )
        }
        runCatching { KeepAliveService.start(this) }
            .onFailure { Log.w(TAG, "Could not start keep-alive service", it) }
    }

    private companion object {
        const val TAG = "MainActivity"
    }
}
