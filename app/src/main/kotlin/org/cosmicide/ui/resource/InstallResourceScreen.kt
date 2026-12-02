/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.resource

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.ui.components.AppLoadingIndicator
import org.cosmicide.ui.components.WavyProgressBar
import org.cosmicide.util.extractTarZstStream
import org.cosmicide.util.restoreSymlinksFromManifest

@Composable
fun InstallResourcesScreen(
    onComplete: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var isRunning by remember { mutableStateOf(false) }
    var hasError by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Set up Cosmic IDE runtime") }
    var progressDetailsText by remember {
        mutableStateOf("Extract the bundled Linux compatibility runtime so compilers, Gradle, and language servers can run locally.")
    }

    val runSetupChain: () -> Unit = {
        isRunning = true
        hasError = false
        scope.launch {
            val glibcTargetDir = context.filesDir.resolve("glibc")
            if (!glibcTargetDir.exists() || glibcTargetDir.listFiles()?.isEmpty() == true) {
                glibcTargetDir.mkdirs()
                statusText = "Setting up local runtime…"
                progressDetailsText = "Extracting compatibility libraries and restoring symlinks."

                val extractionSuccessGl = withContext(Dispatchers.IO) {
                    runCatching {
                        context.assets.open("glibc.tar.zst").use { assetIn ->
                            extractTarZstStream(assetIn, glibcTargetDir, "glibc/", longMax = 30)
                        } && restoreSymlinksFromManifest(glibcTargetDir)
                    }.getOrDefault(false)
                }

                if (!extractionSuccessGl) {
                    hasError = true
                    statusText = "Runtime setup failed"
                    progressDetailsText = "Could not deploy the bundled glibc runtime. Check available storage and try again."
                    isRunning = false
                    return@launch
                }
            }

            statusText = "Core runtime initialized"
            progressDetailsText = "Launching environment setup…"
            isRunning = false
            onComplete()
        }
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = "Environment Setup",
                        style = MaterialTheme.typography.titleLargeEmphasized,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 420.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (isRunning) {
                    AppLoadingIndicator(
                        contained = true,
                        size = 76.dp,
                        contentDescription = statusText,
                    )
                } else {
                    Surface(
                        modifier = Modifier.size(80.dp),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = if (hasError) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        contentColor = if (hasError) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (hasError) {
                                    Icons.Rounded.ErrorOutline
                                } else {
                                    Icons.Rounded.DownloadForOffline
                                },
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                Text(
                    text = statusText,
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = progressDetailsText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (hasError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(24.dp))

                AnimatedVisibility(visible = isRunning) {
                    WavyProgressBar(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = runSetupChain,
                    enabled = !isRunning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = if (hasError) Icons.Rounded.Refresh else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = if (hasError) "Retry Environment Setup" else "Initialize Workspace Environment",
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )
                }
            }
        }
    }
}
