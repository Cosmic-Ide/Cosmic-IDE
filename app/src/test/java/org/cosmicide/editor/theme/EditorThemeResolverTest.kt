/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.theme

import org.cosmicide.core.editor.theme.EditorTheme
import org.cosmicide.ui.theme.CodeFontFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class EditorThemeResolverTest {

    @Test
    fun `auto theme matches system dark and light modes`() {
        val darkTheme = EditorThemeResolver.resolveTheme("auto", isDark = true)
        assertEquals("Cosmic Dark", darkTheme.name)

        val lightTheme = EditorThemeResolver.resolveTheme("auto", isDark = false)
        assertEquals("Cosmic Light", lightTheme.name)
    }

    @Test
    fun `resolves prebuilt themes correctly by name`() {
        val oneDark = EditorThemeResolver.resolveTheme("One Dark", isDark = false)
        assertEquals("One Dark", oneDark.name)

        val nord = EditorThemeResolver.resolveTheme("Nord", isDark = false)
        assertEquals("Nord", nord.name)

        val dracula = EditorThemeResolver.resolveTheme("Dracula", isDark = false)
        assertEquals("Dracula", dracula.name)

        val monokai = EditorThemeResolver.resolveTheme("Monokai", isDark = false)
        assertEquals("Monokai", monokai.name)
    }

    @Test
    fun `falls back gracefully for unknown themes`() {
        val fallbackDark = EditorThemeResolver.resolveTheme("UnknownThemeXYZ", isDark = true)
        assertEquals("Cosmic Dark", fallbackDark.name)

        val fallbackLight = EditorThemeResolver.resolveTheme("UnknownThemeXYZ", isDark = false)
        assertEquals("Cosmic Light", fallbackLight.name)
    }

    @Test
    fun `resolves bundled font when path is empty or invalid`() {
        val bundledFont = EditorThemeResolver.resolveFontFamily("")
        assertEquals(CodeFontFamily, bundledFont)

        val invalidPathFont = EditorThemeResolver.resolveFontFamily("/path/to/non/existent/font.ttf")
        assertEquals(CodeFontFamily, invalidPathFont)
    }

    @Test
    fun `resolves syntax colors correctly for dark and light palettes`() {
        val darkPalette = org.cosmicide.ui.editor.resolveSyntaxColors(isDark = true)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFCC8242), darkPalette.keyword)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF6A8759), darkPalette.string)

        val lightPalette = org.cosmicide.ui.editor.resolveSyntaxColors(isDark = false)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF4B8ECD), lightPalette.keyword)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF448C27), lightPalette.string)
    }

    @Test
    fun `parseHexColor correctly converts hex strings`() {
        val fallback = androidx.compose.ui.graphics.Color.Red
        val color6 = org.cosmicide.ui.editor.parseHexColor("#212121", fallback)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF212121), color6)

        val color8 = org.cosmicide.ui.editor.parseHexColor("#80FF0000", fallback)
        assertEquals(androidx.compose.ui.graphics.Color(0x80FF0000), color8)

        val invalid = org.cosmicide.ui.editor.parseHexColor("not_a_color", fallback)
        assertEquals(fallback, invalid)
    }
}
