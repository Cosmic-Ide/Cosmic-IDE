/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

class CustomEditorThemeStoreTest {

    @Test
    fun importsListsLoadsAndDeletesThemes() {
        val store = CustomEditorThemeStore(Files.createTempDirectory("cosmic-themes").toFile())

        val installed = store.import(THEME.byteInputStream(), "picked.tmTheme")

        assertEquals("Test Theme", installed.name)
        assertTrue(installed.preferenceValue.startsWith(CustomEditorThemeStore.PREFERENCE_PREFIX))
        assertEquals(installed.preferenceValue, CustomEditorThemeStore.idFromPreference(installed.preferenceValue)?.let {
            CustomEditorThemeStore.PREFERENCE_PREFIX + it
        })
        assertEquals(1, store.list().size)
        assertNotNull(store.load(installed.id))

        assertTrue(store.delete(installed.id))
        assertTrue(store.list().isEmpty())
        assertNull(store.load(installed.id))
    }

    @Test
    fun rejectsInvalidThemesAndConfinesIds() {
        val store = CustomEditorThemeStore(Files.createTempDirectory("cosmic-themes").toFile())

        try {
            store.import("not a theme".byteInputStream())
            fail("Expected invalid theme to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        assertNull(CustomEditorThemeStore.idFromPreference("custom:../../secret"))
        assertNull(store.load("../secret"))
        assertFalse(store.delete("../secret"))
        assertTrue(store.list().isEmpty())
    }

    private companion object {
        const val THEME = """
            {
              "name": "Test Theme",
              "settings": [
                { "settings": { "background": "#101820", "foreground": "#F0F0F0" } },
                { "scope": "keyword", "settings": { "foreground": "#CC7832" } }
              ]
            }
        """
    }
}
