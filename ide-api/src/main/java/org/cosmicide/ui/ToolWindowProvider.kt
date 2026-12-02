/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.project.Project
import java.io.File

enum class ToolWindowLocation {
    BOTTOM,
    SIDE
}

/**
 * Contributes a custom Compose panel to the Editor bottom tool window or side drawer.
 */
interface EditorToolWindowProvider : ConfigurableExtension {
    val tabId: String
    val title: String
    val icon: String?
        get() = null
    val location: ToolWindowLocation
        get() = ToolWindowLocation.BOTTOM
    val order: Int
        get() = 100

    fun supports(project: Project): Boolean = true

    fun observeBadgeCount(project: Project): Flow<Int> = flowOf(0)

    @Composable
    fun Content(project: Project, activeFile: File?)
}

/**
 * Contributes a floating Compose overlay inside the Editor screen (e.g., Debug stepping bar).
 */
interface EditorOverlayProvider : ConfigurableExtension {
    fun supports(project: Project, file: File?): Boolean = true

    @Composable
    fun Content(project: Project, file: File?)
}
