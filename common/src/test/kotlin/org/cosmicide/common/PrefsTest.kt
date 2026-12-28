/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.common

import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PrefsTest {

    private lateinit var fakePrefs: InMemorySharedPreferences

    @Before
    fun setUp() {
        fakePrefs = InMemorySharedPreferences()
        Prefs.initForTesting(fakePrefs)
    }

    @After
    fun tearDown() {
        Prefs.resetForTesting()
    }

    @Test
    fun `new preferences have expected defaults`() {
        assertEquals("system", Prefs.themeMode)
        assertTrue(Prefs.dynamicColor)
        assertTrue(Prefs.autoSaveEnabled)
        assertEquals(1000L, Prefs.autoSaveDelayMs)
        assertFalse(Prefs.trimTrailingWhitespaceOnSave)
        assertFalse(Prefs.insertFinalNewlineOnSave)
        assertTrue(Prefs.autoIndent)
        assertTrue(Prefs.codeFolding)
        assertTrue(Prefs.indentGuides)
        assertTrue(Prefs.bracketMatching)
        assertTrue(Prefs.highlightCurrentLine)
        assertFalse(Prefs.relativeLineNumbers)
        assertEquals(1.0f, Prefs.lineSpacingMultiplier, 0.001f)
        assertEquals(0, Prefs.printMarginColumn)
        assertTrue(Prefs.pinchToZoom)
        assertTrue(Prefs.codeAccessoryBarEnabled)
        assertTrue(Prefs.editorShowStatusBar)
    }

    @Test
    fun `new editor preferences persist and clamp bounds`() {
        Prefs.autoSaveDelayMs = 100L
        assertEquals(250L, Prefs.autoSaveDelayMs)
        Prefs.autoSaveDelayMs = 2000L
        assertEquals(2000L, Prefs.autoSaveDelayMs)

        Prefs.trimTrailingWhitespaceOnSave = true
        assertTrue(Prefs.trimTrailingWhitespaceOnSave)
        Prefs.insertFinalNewlineOnSave = true
        assertTrue(Prefs.insertFinalNewlineOnSave)

        Prefs.autoIndent = false
        assertFalse(Prefs.autoIndent)
        Prefs.codeFolding = false
        assertFalse(Prefs.codeFolding)
        Prefs.indentGuides = false
        assertFalse(Prefs.indentGuides)
        Prefs.bracketMatching = false
        assertFalse(Prefs.bracketMatching)
        Prefs.highlightCurrentLine = false
        assertFalse(Prefs.highlightCurrentLine)
        Prefs.relativeLineNumbers = true
        assertTrue(Prefs.relativeLineNumbers)

        Prefs.lineSpacingMultiplier = 1.5f
        assertEquals(1.5f, Prefs.lineSpacingMultiplier, 0.001f)
        Prefs.lineSpacingMultiplier = 5.0f
        assertEquals(2.0f, Prefs.lineSpacingMultiplier, 0.001f)

        Prefs.printMarginColumn = 100
        assertEquals(100, Prefs.printMarginColumn)
        Prefs.printMarginColumn = 999
        assertEquals(200, Prefs.printMarginColumn)

        Prefs.pinchToZoom = false
        assertFalse(Prefs.pinchToZoom)
    }

    @Test
    fun `new preferences persist updates and normalize themeMode`() {
        Prefs.themeMode = "dark"
        assertEquals("dark", Prefs.themeMode)
        assertEquals("dark", fakePrefs.getString(Prefs.KEY_THEME_MODE, null))

        Prefs.themeMode = " LIGHT "
        assertEquals("light", Prefs.themeMode)

        Prefs.themeMode = "unexpected"
        assertEquals("system", Prefs.themeMode)

        Prefs.dynamicColor = false
        assertFalse(Prefs.dynamicColor)

        Prefs.autoSaveEnabled = false
        assertFalse(Prefs.autoSaveEnabled)

        Prefs.codeAccessoryBarEnabled = false
        assertFalse(Prefs.codeAccessoryBarEnabled)

        Prefs.editorShowStatusBar = false
        assertFalse(Prefs.editorShowStatusBar)
    }

    @Test
    fun `existing preferences remain compatible with stored numeric and string types`() {
        assertEquals("auto", Prefs.appTheme)
        assertEquals(4, Prefs.tabSize)
        assertEquals(8f, Prefs.editorFontSize, 0.001f)

        fakePrefs.edit()
            .putString("tab_size", "32")
            .putString("font_size", "14.5")
            .apply()
        assertEquals(16, Prefs.tabSize)
        assertEquals(14.5f, Prefs.editorFontSize, 0.001f)

        fakePrefs.edit()
            .putInt("tab_size", 0)
            .putFloat("font_size", Float.NaN)
            .apply()
        assertEquals(1, Prefs.tabSize)
        assertEquals(8f, Prefs.editorFontSize, 0.001f)
    }

    @Test(expected = IllegalStateException::class)
    fun `accessing preferences before init throws clear IllegalStateException`() {
        Prefs.resetForTesting()
        Prefs.themeMode
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val values = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)

        override fun getString(key: String?, defValue: String?): String? =
            (values[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String?, defValue: Int): Int =
            (values[key] as? Int) ?: defValue

        override fun getLong(key: String?, defValue: Long): Long =
            (values[key] as? Long) ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float =
            (values[key] as? Float) ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (values[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = EditorImpl()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val staged = LinkedHashMap<String, Any?>()
            private var clearRequested = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) staged[key] = value
            }

            override fun putStringSet(
                key: String?,
                values: MutableSet<String>?
            ): SharedPreferences.Editor = apply {
                if (key != null) staged[key] = values?.toSet()
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) staged[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) staged[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) staged[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) staged[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) staged[key] = null
            }

            override fun clear(): SharedPreferences.Editor = apply {
                clearRequested = true
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearRequested) {
                    values.clear()
                }
                for ((k, v) in staged) {
                    if (v == null) values.remove(k) else values[k] = v
                }
            }
        }
    }
}
