/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.PluginEvents
import org.cosmicide.plugin.api.emit
import org.cosmicide.project.Project
import org.cosmicide.util.isInsideCanonicalRoot
import org.cosmicide.util.resolveConfined
import org.cosmicide.workspace.WorkspaceEvent
import org.cosmicide.workspace.WorkspaceService
import java.io.File

/**
 * Callback bridge attached by the active Editor host so [HostWorkspaceService] can open,
 * read live buffers, and save files without leaking Activity/ViewModel references.
 */
interface WorkspaceEditorBridge {
    fun openFile(file: File, line: Int, column: Int): Boolean
    fun saveFile(file: File): Boolean
    fun saveAll(): Boolean
    fun readLiveBuffer(file: File): String? = null
    fun writeLiveBuffer(file: File, content: String): Boolean = false
}

/**
 * Host implementation of [WorkspaceService] enforcing canonical project-root confinement
 * on all file reads/writes and publishing typed [WorkspaceEvent]s on [PluginEvents].
 */
class HostWorkspaceService(
    private val eventsProvider: () -> PluginEvents? = { null }
) : WorkspaceService {

    private val _activeProject = MutableStateFlow<Project?>(null)
    override val activeProject: StateFlow<Project?> = _activeProject.asStateFlow()

    private val _activeFile = MutableStateFlow<File?>(null)
    override val activeFile: StateFlow<File?> = _activeFile.asStateFlow()

    private val _openFiles = MutableStateFlow<List<File>>(emptyList())
    override val openFiles: StateFlow<List<File>> = _openFiles.asStateFlow()

    @Volatile
    private var editorBridge: WorkspaceEditorBridge? = null

    fun attachEditorBridge(bridge: WorkspaceEditorBridge): Disposable {
        editorBridge = bridge
        return Disposable {
            if (editorBridge === bridge) {
                editorBridge = null
            }
        }
    }

    fun updateSession(project: Project?, activeFile: File?, openFiles: List<File>) {
        val previousProject = _activeProject.value
        val previousFile = _activeFile.value
        _activeProject.value = project
        _activeFile.value = activeFile
        _openFiles.value = openFiles

        if (previousProject?.root != project?.root) {
            previousProject?.let { publish(WorkspaceEvent.ProjectClosed(it)) }
            project?.let { publish(WorkspaceEvent.ProjectOpened(it)) }
        }
        if (project != null && previousFile?.absolutePath != activeFile?.absolutePath) {
            publish(WorkspaceEvent.ActiveEditorChanged(project, previousFile, activeFile))
        }
    }

    fun publish(event: WorkspaceEvent) {
        eventsProvider()?.emit(event)
    }

    override fun openFile(file: File, line: Int, column: Int): Boolean {
        val project = _activeProject.value ?: return false
        if (!isInsideProject(project, file)) return false
        return editorBridge?.openFile(file, line, column) ?: false
    }

    override fun saveFile(file: File): Boolean {
        val project = _activeProject.value ?: return false
        if (!isInsideProject(project, file)) return false
        return editorBridge?.saveFile(file) ?: false
    }

    override fun saveAll(): Boolean {
        return editorBridge?.saveAll() ?: false
    }

    override suspend fun readFile(file: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val project = checkNotNull(_activeProject.value) { "No active project" }
            val canonical = requireInsideProject(project, file)
            editorBridge?.readLiveBuffer(canonical) ?: canonical.readText(Charsets.UTF_8)
        }
    }

    override suspend fun writeFile(file: File, content: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val project = checkNotNull(_activeProject.value) { "No active project" }
                val canonical = requireInsideProject(project, file)
                val updatedInEditor = editorBridge?.writeLiveBuffer(canonical, content) == true
                if (!updatedInEditor) {
                    canonical.parentFile?.mkdirs()
                    canonical.writeText(content, Charsets.UTF_8)
                }
                publish(WorkspaceEvent.DocumentSaved(project, canonical, content))
            }
        }

    override fun resolveProjectFile(project: Project, relativePath: String): File? {
        if (relativePath.isBlank() || relativePath.contains('\\')) return null
        return resolveConfined(project.root, relativePath, allowBaseDir = true)
    }

    override suspend fun findFiles(
        project: Project,
        nameContains: String,
        extensions: Set<String>,
        maxResults: Int
    ): List<File> = withContext(Dispatchers.IO) {
        val root = project.root.canonicalFile
        if (!root.isDirectory || maxResults <= 0) return@withContext emptyList()
        val normalizedExt = extensions.map { it.lowercase().removePrefix(".") }.toSet()
        val query = nameContains.trim().lowercase()
        val results = mutableListOf<File>()
        root.walkTopDown()
            .onEnter { dir -> dir.name !in IGNORED_DIRECTORIES }
            .forEach { file ->
                if (results.size >= maxResults) return@forEach
                if (!file.isFile) return@forEach
                if (normalizedExt.isNotEmpty() && file.extension.lowercase() !in normalizedExt) {
                    return@forEach
                }
                if (query.isNotEmpty()) {
                    val rel = file.relativeTo(root).path.lowercase()
                    if (query !in rel) return@forEach
                }
                results += file
            }
        results
    }

    private fun isInsideProject(project: Project, file: File): Boolean =
        isInsideCanonicalRoot(project.root, file, allowRoot = true)

    private fun requireInsideProject(project: Project, file: File): File {
        require(isInsideCanonicalRoot(project.root, file, allowRoot = true)) {
            "Path escapes project root: ${file.path}"
        }
        return file.canonicalFile
    }

    private companion object {
        val IGNORED_DIRECTORIES = setOf(".git", ".gradle", "build", "node_modules", ".idea", ".cosmic")
    }
}
