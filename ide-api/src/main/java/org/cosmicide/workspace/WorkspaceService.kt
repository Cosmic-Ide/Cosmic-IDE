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
}
