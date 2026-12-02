/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.workspace

import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.project.Project
import java.io.File

/**
 * Typed workspace & document lifecycle events published on [org.cosmicide.plugin.api.PluginEvents].
 */
sealed interface WorkspaceEvent {
    val project: Project

    data class ProjectOpened(override val project: Project) : WorkspaceEvent
    data class ProjectClosed(override val project: Project) : WorkspaceEvent

    data class DocumentOpened(override val project: Project, val file: File) : WorkspaceEvent
    data class DocumentChanged(
        override val project: Project,
        val file: File,
        val contentVersion: Int
    ) : WorkspaceEvent

    data class DocumentWillSave(
        override val project: Project,
        val file: File,
        val content: String
    ) : WorkspaceEvent

    data class DocumentSaved(
        override val project: Project,
        val file: File,
        val content: String
    ) : WorkspaceEvent

    data class DocumentClosed(override val project: Project, val file: File) : WorkspaceEvent

    data class ActiveEditorChanged(
        override val project: Project,
        val previousFile: File?,
        val activeFile: File?
    ) : WorkspaceEvent

    data class SelectionChanged(
        override val project: Project,
        val file: File,
        val cursor: TextPosition,
        val selection: TextRange
    ) : WorkspaceEvent

    data class FileCreated(override val project: Project, val file: File) : WorkspaceEvent
    data class FileDeleted(override val project: Project, val file: File) : WorkspaceEvent
    data class FileRenamed(
        override val project: Project,
        val oldFile: File,
        val newFile: File
    ) : WorkspaceEvent
}
