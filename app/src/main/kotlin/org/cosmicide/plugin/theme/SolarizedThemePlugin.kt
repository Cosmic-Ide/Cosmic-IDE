/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.theme

import androidx.compose.ui.graphics.Color
import org.cosmicide.core.editor.theme.EditorTheme
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.EditorThemeProvider
import org.cosmicide.plugin.api.CosmicPlugin
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.PluginDescriptor

class SolarizedThemePlugin : CosmicPlugin {
    override fun activate(context: PluginContext) {
        val owner = context.descriptor.id
        context.registerDisposable(
            context.extensions.register(
                point = EditorExtensionPoints.THEME_PROVIDER,
                extension = SolarizedDarkThemeProvider,
                ownerPluginId = owner,
                priority = SolarizedDarkThemeProvider.priority
            )
        )
        context.registerDisposable(
            context.extensions.register(
                point = EditorExtensionPoints.THEME_PROVIDER,
                extension = SolarizedLightThemeProvider,
                ownerPluginId = owner,
                priority = SolarizedLightThemeProvider.priority
            )
        )
    }

    companion object {
        const val PLUGIN_ID = "org.cosmicide.theme.solarized"

        val descriptor = PluginDescriptor(
            id = PLUGIN_ID,
            name = "Solarized themes",
            version = "1.0.0",
            entryClass = SolarizedThemePlugin::class.java.name,
            description = "Solarized dark and light color themes for the code editor.",
            author = "Cosmic IDE",
            capabilities = setOf("editor.theme")
        )
    }
}

object SolarizedDarkThemeProvider : EditorThemeProvider {
    override val id = "org.cosmicide.theme.solarized.dark"
    override val displayName = "Solarized Dark"
    override val description = "Solarized dark color scheme for the code editor."
    override val priority = 100
    override val isDark = true

    override fun createTheme(): EditorTheme = EditorTheme(
        name = "Solarized Dark",
        background = Color(0xFF002B36),
        text = Color(0xFF839496),
        gutterBackground = Color(0xFF073642),
        gutterText = Color(0xFF586E75),
        gutterActiveText = Color(0xFF268BD2),
        currentLineBackground = Color(0x1F073642),
        selectionColor = Color(0x40073642),
        cursorColor = Color(0xFF839496),
        indentGuideColor = Color(0x20839496),
        bracketMatchColor = Color(0x352AA198),
        foldChevronColor = Color(0xFF268BD2)
    )
}

object SolarizedLightThemeProvider : EditorThemeProvider {
    override val id = "org.cosmicide.theme.solarized.light"
    override val displayName = "Solarized Light"
    override val description = "Solarized light color scheme for the code editor."
    override val priority = 100
    override val isDark = false

    override fun createTheme(): EditorTheme = EditorTheme(
        name = "Solarized Light",
        background = Color(0xFFFDF6E3),
        text = Color(0xFF657B83),
        gutterBackground = Color(0xFFEEE8D5),
        gutterText = Color(0xFF93A1A1),
        gutterActiveText = Color(0xFF268BD2),
        currentLineBackground = Color(0x1FEEE8D5),
        selectionColor = Color(0x40EEE8D5),
        cursorColor = Color(0xFF657B83),
        indentGuideColor = Color(0x20657B83),
        bracketMatchColor = Color(0x352AA198),
        foldChevronColor = Color(0xFF268BD2)
    )
}
