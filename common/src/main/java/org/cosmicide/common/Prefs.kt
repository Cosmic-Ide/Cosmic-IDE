/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.common

import android.content.Context
import android.content.SharedPreferences
import android.os.Build

/**
 * A utility object to access shared preferences easily.
 */
object Prefs {

    const val KEY_THEME_MODE = "theme_mode"
    const val KEY_DYNAMIC_COLOR = "dynamic_color"
    const val KEY_AUTO_SAVE_ENABLED = "auto_save_enabled"
    const val KEY_AUTO_SAVE_DELAY_MS = "auto_save_delay_ms"
    const val KEY_TRIM_TRAILING_WHITESPACE = "trim_trailing_whitespace_on_save"
    const val KEY_INSERT_FINAL_NEWLINE = "insert_final_newline_on_save"
    const val KEY_AUTO_INDENT = "editor_auto_indent"
    const val KEY_CODE_FOLDING = "editor_code_folding"
    const val KEY_INDENT_GUIDES = "editor_indent_guides"
    const val KEY_BRACKET_MATCHING = "editor_bracket_matching"
    const val KEY_HIGHLIGHT_CURRENT_LINE = "editor_highlight_current_line"
    const val KEY_RELATIVE_LINE_NUMBERS = "editor_relative_line_numbers"
    const val KEY_LINE_SPACING = "editor_line_spacing"
    const val KEY_PRINT_MARGIN_COLUMN = "editor_print_margin_column"
    const val KEY_PINCH_TO_ZOOM = "editor_pinch_to_zoom"
    const val KEY_CODE_ACCESSORY_BAR_ENABLED = "code_accessory_bar_enabled"
    const val KEY_EDITOR_SHOW_STATUS_BAR = "editor_show_status_bar"

    const val THEME_MODE_SYSTEM = "system"
    const val THEME_MODE_LIGHT = "light"
    const val THEME_MODE_DARK = "dark"

    @Volatile
    private var sharedPreferences: SharedPreferences? = null

    private val prefs: SharedPreferences
        get() = checkNotNull(sharedPreferences) {
            "Prefs.init(context) must be called before accessing preferences"
        }

    /**
     * Initializes shared preferences.
     * @param context The context of the application.
     */
    fun init(context: Context) {
        val appContext = context.applicationContext ?: context
        sharedPreferences =
            appContext.getSharedPreferences(appContext.packageName + "_preferences", Context.MODE_PRIVATE)
    }

    internal fun initForTesting(preferences: SharedPreferences) {
        sharedPreferences = preferences
    }

    internal fun resetForTesting() {
        sharedPreferences = null
    }

    val appTheme: String
        get() = prefs.getString("app_theme", "auto") ?: "auto"

    var themeMode: String
        get() = normalizeThemeMode(prefs.getString(KEY_THEME_MODE, THEME_MODE_SYSTEM))
        set(value) {
            prefs.edit().putString(KEY_THEME_MODE, normalizeThemeMode(value)).apply()
        }

    var dynamicColor: Boolean
        get() = prefs.getBoolean(KEY_DYNAMIC_COLOR, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, value).apply()
        }

    var autoSaveEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SAVE_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_SAVE_ENABLED, value).apply()
        }

    var autoSaveDelayMs: Long
        get() = prefs.getLong(KEY_AUTO_SAVE_DELAY_MS, 1000L).coerceIn(250L, 30_000L)
        set(value) {
            prefs.edit().putLong(KEY_AUTO_SAVE_DELAY_MS, value.coerceIn(250L, 30_000L)).apply()
        }

    var trimTrailingWhitespaceOnSave: Boolean
        get() = prefs.getBoolean(KEY_TRIM_TRAILING_WHITESPACE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_TRIM_TRAILING_WHITESPACE, value).apply()
        }

    var insertFinalNewlineOnSave: Boolean
        get() = prefs.getBoolean(KEY_INSERT_FINAL_NEWLINE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_INSERT_FINAL_NEWLINE, value).apply()
        }

    var autoIndent: Boolean
        get() = prefs.getBoolean(KEY_AUTO_INDENT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_INDENT, value).apply()
        }

    var codeFolding: Boolean
        get() = prefs.getBoolean(KEY_CODE_FOLDING, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CODE_FOLDING, value).apply()
        }

    var indentGuides: Boolean
        get() = prefs.getBoolean(KEY_INDENT_GUIDES, true)
        set(value) {
            prefs.edit().putBoolean(KEY_INDENT_GUIDES, value).apply()
        }

    var bracketMatching: Boolean
        get() = prefs.getBoolean(KEY_BRACKET_MATCHING, true)
        set(value) {
            prefs.edit().putBoolean(KEY_BRACKET_MATCHING, value).apply()
        }

    var highlightCurrentLine: Boolean
        get() = prefs.getBoolean(KEY_HIGHLIGHT_CURRENT_LINE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_HIGHLIGHT_CURRENT_LINE, value).apply()
        }

    var relativeLineNumbers: Boolean
        get() = prefs.getBoolean(KEY_RELATIVE_LINE_NUMBERS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_RELATIVE_LINE_NUMBERS, value).apply()
        }

    var lineSpacingMultiplier: Float
        get() = prefs.getFloat(KEY_LINE_SPACING, 1.0f)
            .takeIf(Float::isFinite)
            ?.coerceIn(1.0f, 2.0f) ?: 1.0f
        set(value) {
            prefs.edit().putFloat(KEY_LINE_SPACING, value.coerceIn(1.0f, 2.0f)).apply()
        }

    var printMarginColumn: Int
        get() = prefs.getInt(KEY_PRINT_MARGIN_COLUMN, 0).coerceIn(0, 200)
        set(value) {
            prefs.edit().putInt(KEY_PRINT_MARGIN_COLUMN, value.coerceIn(0, 200)).apply()
        }

    var pinchToZoom: Boolean
        get() = prefs.getBoolean(KEY_PINCH_TO_ZOOM, true)
        set(value) {
            prefs.edit().putBoolean(KEY_PINCH_TO_ZOOM, value).apply()
        }

    var codeAccessoryBarEnabled: Boolean
        get() = prefs.getBoolean(KEY_CODE_ACCESSORY_BAR_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CODE_ACCESSORY_BAR_ENABLED, value).apply()
        }

    var editorShowStatusBar: Boolean
        get() = prefs.getBoolean(KEY_EDITOR_SHOW_STATUS_BAR, true)
        set(value) {
            prefs.edit().putBoolean(KEY_EDITOR_SHOW_STATUS_BAR, value).apply()
        }

    val stickyScroll: Boolean
        get() = prefs.getBoolean("sticky_scroll", false)

    val useLigatures: Boolean
        get() = prefs.getBoolean("font_ligatures", true)

    val wordWrap: Boolean
        get() = prefs.getBoolean("word_wrap", false)

    val scrollbarEnabled: Boolean
        get() = prefs.getBoolean("scrollbar", true)

    val minimap: Boolean
        get() = prefs.getBoolean("minimap", false)

    val hardwareAcceleration: Boolean
        get() = prefs.getBoolean("hardware_acceleration", true)

    val nonPrintableCharacters: Boolean
        get() = prefs.getBoolean("non_printable_characters", false)

    val lineNumbers: Boolean
        get() = prefs.getBoolean("line_numbers", true)

    val useSpaces: Boolean
        get() = prefs.getBoolean("use_spaces", false)

    val tabSize: Int
        get() = when (val value = prefs.all["tab_size"]) {
            is Number -> value.toInt()
            is String -> value.toIntOrNull()
            else -> null
        }?.coerceIn(1, 16) ?: 4

    val bracketPairAutocomplete: Boolean
        get() = prefs.getBoolean("bracket_pair_autocomplete", true)

    val quickDelete: Boolean
        get() = prefs.getBoolean("quick_delete", false)

    val analyticsEnabled: Boolean
        get() = prefs.getBoolean("analytics_preference", true)

    val editorFont: String
        get() = prefs.getString("editor_font", "") ?: ""

    val editorTheme: String
        get() = prefs.getString("editor_theme", "auto") ?: "auto"

    val pluginRepository: String
        get() = prefs.getString(
            "plugin_repository",
            "https://plugins.ide.invokevirtual.org/api/plugins",
        ) ?: "https://plugins.ide.invokevirtual.org/api/plugins"

    val editorFontSize: Float
        get() {
            val value = when (val stored = prefs.all["font_size"]) {
                is Number -> stored.toFloat()
                is String -> stored.trim().toFloatOrNull()
                else -> null
            }
            return value?.takeIf(Float::isFinite)?.coerceIn(4f, 32f) ?: 8f
        }

    val clientName: String
        get() = prefs.getString("client_name", null)?.replace(" ", "") ?: Build.ID ?: "unknown"

    val isCustomComposeEditor: Boolean
        get() = true
}

internal fun normalizeThemeMode(value: String?): String = when (value?.trim()?.lowercase()) {
    Prefs.THEME_MODE_LIGHT -> Prefs.THEME_MODE_LIGHT
    Prefs.THEME_MODE_DARK -> Prefs.THEME_MODE_DARK
    else -> Prefs.THEME_MODE_SYSTEM
}

internal fun parseIntPreference(value: String?, default: Int): Int =
    value?.trim()?.toIntOrNull() ?: default

internal fun parseBoundedFloatPreference(
    value: String?,
    default: Float,
    minimum: Float,
    maximum: Float
): Float {
    require(minimum <= maximum) { "Minimum must not exceed maximum" }
    val parsed = value?.trim()?.toFloatOrNull()?.takeIf(Float::isFinite) ?: return default
    return parsed.coerceIn(minimum, maximum)
}
