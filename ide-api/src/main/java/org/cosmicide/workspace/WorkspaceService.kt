/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.workspace

import kotlinx.coroutines.flow.StateFlow
import org.cosmicide.project.Project
import java.io.File

/**
 * Snapshot of the active editor's selection or cursor range.
 */
data class EditorSelectionSnapshot(
    val file: File,
    val startLine: Int,
    val startColumn: Int,
    val endLine: Int,
    val endColumn: Int,
    val selectedText: String
)

/**
 * Snapshot of a diagnostic reported in an open editor.
 */
data class EditorDiagnosticSnapshot(
    val file: File,
    val startLine: Int,
    val startColumn: Int,
    val endLine: Int,
    val endColumn: Int,
    val severity: String,
    val message: String,
    val source: String? = null
)

/**
 * Host workspace & virtual-filesystem service providing safe, project-confined file operations
 * and reactive editor session state to plugins.
 */
interface WorkspaceService {
    val activeProject: StateFlow<Project?>
    val activeFile: StateFlow<File?>
    val openFiles: StateFlow<List<File>>

    fun openFile(file: File, line: Int = 0, column: Int = 0): Boolean

    fun saveFile(file: File): Boolean

    fun saveAll(): Boolean

    /**
     * Reads UTF-8 text from [file] (preferring the live in-memory buffer if open).
     * Rejects paths outside the active project root.
     */
    suspend fun readFile(file: File): Result<String>

    /**
     * Writes UTF-8 [content] to [file] (updating the open buffer if present).
     * Rejects paths outside the active project root.
     */
    suspend fun writeFile(file: File, content: String): Result<Unit>

    /**
     * Resolves a relative path safely inside [project]'s canonical root, returning null if it escapes.
     */
    fun resolveProjectFile(project: Project, relativePath: String): File?

    /**
     * Searches files within [project] whose project-relative path matches [nameContains] or [extension].
     */
    suspend fun findFiles(
        project: Project,
        nameContains: String = "",
        extensions: Set<String> = emptySet(),
        maxResults: Int = 200
    ): List<File>

    /**
     * Returns the active editor selection/cursor snapshot, or null if no editor is active.
     */
    fun getActiveSelection(): EditorSelectionSnapshot? = null

    /**
     * Returns diagnostics for [file], or across all open files if [file] is null.
     */
    fun getDiagnostics(file: File? = null): List<EditorDiagnosticSnapshot> = emptyList()

    /**
     * Proposes an edit to [file] with a diff preview and user approval dialog.
     * Returns `true` if approved and written, `false` if rejected by the user.
     */
    suspend fun proposeEditWithDiff(
        file: File,
        newContent: String,
        title: String = "Apply Edit",
        description: String = ""
    ): Result<Boolean> = writeFile(file, newContent).map { true }

    /**
     * Lists available Cosmic IDE projects in the workspace root.
     */
    fun listProjects(): List<Project> = emptyList()

    /**
     * Sets the active project when operating outside an open editor screen.
     */
    fun selectProject(project: Project?) = Unit
}
