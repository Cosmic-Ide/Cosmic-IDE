/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui

import androidx.compose.runtime.staticCompositionLocalOf
import java.io.File

/**
 * Navigation and host actions exposed to Compose UI contributed by [PluginScreenProvider] and
 * [SettingsUiProvider] without referencing `:app` classes.
 */
interface PluginScreenScope {
    fun navigateBack()

    fun navigateToPluginScreen(screenId: String, args: Map<String, String> = emptyMap()) = Unit

    fun openFile(file: File, line: Int = 0, column: Int = 0) = Unit
}

val LocalPluginScreenScope = staticCompositionLocalOf<PluginScreenScope?> { null }
