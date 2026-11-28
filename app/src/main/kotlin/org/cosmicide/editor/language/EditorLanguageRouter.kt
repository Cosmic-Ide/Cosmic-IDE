package org.cosmicide.editor.language

import android.util.Log
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.EditorLanguageRequest
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.project.Project
import java.io.File

private const val TAG = "EditorLanguageRouter"

fun EditorState.configureLanguageFor(project: Project, file: File) {
    val request = EditorLanguageRequest(
        state = this,
        project = project,
        file = file
    )

    CosmicPluginHost
        .enabledExtensions(EditorExtensionPoints.LANGUAGE_PROVIDER)
        .asSequence()
        .filter { provider ->
            runCatching { provider.supports(request) }
                .onFailure { Log.w(TAG, "Language provider ${provider.id} failed to match", it) }
                .getOrDefault(false)
        }
        .any { provider ->
            runCatching {
                provider.configure(request)
            }.onFailure {
                Log.w(TAG, "Language provider ${provider.id} failed", it)
            }.getOrDefault(false)
        }
}
