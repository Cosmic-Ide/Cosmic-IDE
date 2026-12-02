/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import android.util.Log
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.lsp.LspEditorCoordinator
import org.cosmicide.editor.CustomEditorTabProvider
import org.cosmicide.editor.EditorPreviewProvider
import org.cosmicide.editor.EditorPreviewRenderRequest
import org.cosmicide.project.Project
import org.cosmicide.ui.components.ConnectedToggleGroup
import org.cosmicide.ui.components.ToggleOption
import java.io.File

@Composable
internal fun TextEditorContent(
    project: Project,
    file: File,
    previewProvider: EditorPreviewProvider?,
    additionalBottomPadding: Float = 0f,
    customTabProvider: CustomEditorTabProvider? = null,
    initialContent: String? = null,
    onPositionChange: ((line: Int, column: Int) -> Unit)? = null,
    onContentChange: ((String) -> Unit)? = null,
    onCoordinatorChanged: ((LspEditorCoordinator?) -> Unit)? = null,
) {
    var position by remember(file.absolutePath) { mutableStateOf("1:1") }
    var showingPreview by rememberSaveable(file.absolutePath) { mutableStateOf(false) }
    var currentContent by remember(file.absolutePath) { mutableStateOf(initialContent) }
    val supportsPreview = previewProvider != null || customTabProvider != null

    // Load file text off main thread if preview is toggled before any edit occurred
    LaunchedEffect(file.absolutePath, showingPreview) {
        if (showingPreview && currentContent == null) {
            currentContent = withContext(Dispatchers.IO) {
                runCatching { file.readText() }.getOrDefault("")
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$position  ·  UTF-8",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontFamily = FontFamily.Monospace,
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(bottom = additionalBottomPadding.dp)
                .systemGestureExclusion()
        ) {
            if (showingPreview && supportsPreview) {
                if (customTabProvider != null) {
                    customTabProvider.Content(
                        project = project,
                        file = file,
                        textContent = currentContent
                    )
                } else if (previewProvider != null) {
                    PreviewProviderContent(
                        provider = previewProvider,
                        project = project,
                        file = file,
                        content = currentContent,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                key(file.absolutePath) {
                    CustomComposeEditorContent(
                        file = file,
                        project = project,
                        onContentChange = { newText ->
                            currentContent = newText
                            onContentChange?.invoke(newText)
                        },
                        onPositionChange = { line, col ->
                            position = "${line + 1}:${col + 1}"
                            onPositionChange?.invoke(line, col)
                        },
                        onCoordinatorChanged = onCoordinatorChanged,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            if (supportsPreview) {
                val previewOptions = remember {
                    listOf(
                        ToggleOption(value = false, label = "", icon = Icons.Rounded.Code, contentDescription = "Show code"),
                        ToggleOption(value = true, label = "", icon = Icons.Rounded.Visibility, contentDescription = "Show preview"),
                    )
                }
                ConnectedToggleGroup(
                    options = previewOptions,
                    selectedValue = showingPreview,
                    onSelect = { showingPreview = it },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                )
            }
        }
    }
}

@Composable
internal fun PreviewProviderContent(
    provider: EditorPreviewProvider,
    project: Project,
    file: File,
    content: String?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val backgroundColor = MaterialTheme.colorScheme.surface.toArgb()
    val contentColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val request = EditorPreviewRenderRequest(
        context = context,
        project = project,
        file = file,
        content = content,
        backgroundColor = backgroundColor,
        contentColor = contentColor
    )

    key(provider.id, file.absolutePath) {
        AndroidView(
            modifier = modifier.background(MaterialTheme.colorScheme.surface),
            factory = {
                runCatching { provider.createView(request) }
                    .getOrElse { error ->
                        TextView(it).apply {
                            setTextColor(contentColor)
                            setBackgroundColor(backgroundColor)
                            text = "Preview failed: ${error.message.orEmpty()}"
                            setPadding(24, 24, 24, 24)
                        }
                    }
            },
            update = { view ->
                runCatching { provider.updateView(view, request) }
                    .onFailure {
                        Log.w("EditorPreview", "Provider ${provider.id} failed to update", it)
                    }
            },
            onRelease = { view ->
                runCatching { provider.releaseView(view) }
                    .onFailure {
                        Log.w("EditorPreview", "Provider ${provider.id} failed to release", it)
                    }
            }
        )
    }
}
