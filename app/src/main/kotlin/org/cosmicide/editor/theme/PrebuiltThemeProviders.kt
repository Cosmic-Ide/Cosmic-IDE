/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.theme

import androidx.compose.ui.graphics.Color
import org.cosmicide.core.editor.theme.EditorTheme
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.EditorThemeProvider
import org.cosmicide.plugin.api.MutableExtensionRegistry
import org.cosmicide.plugin.api.PluginIds

fun registerBuiltinThemeProviders(registry: MutableExtensionRegistry) {
    listOf(
        OneDarkThemeProvider, NordThemeProvider, DraculaThemeProvider, MonokaiThemeProvider
    ).forEach { provider ->
        registry.register(
            point = EditorExtensionPoints.THEME_PROVIDER,
            extension = provider,
            ownerPluginId = PluginIds.CORE,
            priority = provider.priority
        )
    }
}

object OneDarkThemeProvider : EditorThemeProvider {
    override val id = "org.cosmicide.editor.theme.one-dark"
    override val displayName = "One Dark"
    override val description = "Atom One Dark color scheme for the code editor."
    override val isDark = true
    override val canDisable = false

    override fun createTheme(): EditorTheme = EditorTheme(
        name = "One Dark",
        background = Color(0xFF282C34),
        text = Color(0xFFABB2BF),
        gutterBackground = Color(0xFF21252B),
        gutterText = Color(0xFF5C6370),
        gutterActiveText = Color(0xFFC678DD),
        currentLineBackground = Color(0x1F2C313C),
        selectionColor = Color(0x403E4451),
        cursorColor = Color(0xFF528BFF),
        indentGuideColor = Color(0x20ABB2BF),
        bracketMatchColor = Color(0x3561AFEF),
        foldChevronColor = Color(0xFF61AFEF)
    )
}

object NordThemeProvider : EditorThemeProvider {
    override val id = "org.cosmicide.editor.theme.nord"
    override val displayName = "Nord"
    override val description = "An arctic, north-bluish clean and elegant color scheme."
    override val isDark = true
    override val canDisable = false

    override fun createTheme(): EditorTheme = EditorTheme(
        name = "Nord",
        background = Color(0xFF2E3440),
        text = Color(0xFFD8DEE9),
        gutterBackground = Color(0xFF242933),
        gutterText = Color(0xFF4C566A),
        gutterActiveText = Color(0xFF88C0D0),
        currentLineBackground = Color(0x1F3B4252),
        selectionColor = Color(0x40434C5E),
        cursorColor = Color(0xFF88C0D0),
        indentGuideColor = Color(0x20D8DEE9),
        bracketMatchColor = Color(0x3588C0D0),
        foldChevronColor = Color(0xFF81A1C1)
    )
}

object DraculaThemeProvider : EditorThemeProvider {
    override val id = "org.cosmicide.editor.theme.dracula"
    override val displayName = "Dracula"
    override val description = "A dark theme for vampires."
    override val isDark = true
    override val canDisable = false

    override fun createTheme(): EditorTheme = EditorTheme(
        name = "Dracula",
        background = Color(0xFF282A36),
        text = Color(0xFFF8F8F2),
        gutterBackground = Color(0xFF21222C),
        gutterText = Color(0xFF6272A4),
        gutterActiveText = Color(0xFFFF79C6),
        currentLineBackground = Color(0x1F44475A),
        selectionColor = Color(0x4044475A),
        cursorColor = Color(0xFFF8F8F2),
        indentGuideColor = Color(0x20F8F8F2),
        bracketMatchColor = Color(0x35BD93F9),
        foldChevronColor = Color(0xFFBD93F9)
    )
}

object MonokaiThemeProvider : EditorThemeProvider {
    override val id = "org.cosmicide.editor.theme.monokai"
    override val displayName = "Monokai"
    override val description = "Classic Monokai theme with vibrant colors."
    override val isDark = true
    override val canDisable = false

    override fun createTheme(): EditorTheme = EditorTheme(
        name = "Monokai",
        background = Color(0xFF272822),
        text = Color(0xFFF8F8F2),
        gutterBackground = Color(0xFF1E1F1C),
        gutterText = Color(0xFF75715E),
        gutterActiveText = Color(0xFFA6E22E),
        currentLineBackground = Color(0x1F3E3D32),
        selectionColor = Color(0x4049483E),
        cursorColor = Color(0xFFF8F8F0),
        indentGuideColor = Color(0x20F8F8F2),
        bracketMatchColor = Color(0x35FD971F),
        foldChevronColor = Color(0xFF66D9EF)
    )
}
