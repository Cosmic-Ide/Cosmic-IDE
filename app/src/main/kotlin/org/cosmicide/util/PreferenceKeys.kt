/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.util

import org.cosmicide.common.Prefs

object PreferenceKeys {

    // Appearance & IDE
    const val THEME_MODE = Prefs.KEY_THEME_MODE
    const val DYNAMIC_COLOR = Prefs.KEY_DYNAMIC_COLOR
    const val AUTO_SAVE_ENABLED = Prefs.KEY_AUTO_SAVE_ENABLED
    const val AUTO_SAVE_DELAY_MS = Prefs.KEY_AUTO_SAVE_DELAY_MS
    const val TRIM_TRAILING_WHITESPACE = Prefs.KEY_TRIM_TRAILING_WHITESPACE
    const val INSERT_FINAL_NEWLINE = Prefs.KEY_INSERT_FINAL_NEWLINE
    const val CODE_ACCESSORY_BAR_ENABLED = Prefs.KEY_CODE_ACCESSORY_BAR_ENABLED
    const val EDITOR_SHOW_STATUS_BAR = Prefs.KEY_EDITOR_SHOW_STATUS_BAR

    // Editor
    const val EDITOR_FONT_SIZE = "font_size"
    const val EDITOR_TAB_SIZE = "tab_size"
    const val EDITOR_USE_SPACES = "use_spaces"
    const val EDITOR_LIGATURES_ENABLE = "font_ligatures"
    const val EDITOR_WORDWRAP_ENABLE = "word_wrap"
    const val EDITOR_SCROLLBAR_SHOW = "scrollbar"
    const val EDITOR_HW_ENABLE = "hardware_acceleration"
    const val EDITOR_NON_PRINTABLE_SYMBOLS_SHOW = "non_printable_characters"
    const val EDITOR_LINE_NUMBERS_SHOW = "line_numbers"
    const val EDITOR_FONT = "editor_font"
    const val BRACKET_PAIR_AUTOCOMPLETE = "bracket_pair_autocomplete"
    const val QUICK_DELETE = "quick_delete"
    const val STICKY_SCROLL = "sticky_scroll"
    const val SHOW_MINIMAP = "minimap"
    const val EDITOR_THEME = "editor_theme"
    const val EDITOR_THEME_AUTO = "auto"
    const val EDITOR_AUTO_INDENT = Prefs.KEY_AUTO_INDENT
    const val EDITOR_CODE_FOLDING = Prefs.KEY_CODE_FOLDING
    const val EDITOR_INDENT_GUIDES = Prefs.KEY_INDENT_GUIDES
    const val EDITOR_BRACKET_MATCHING = Prefs.KEY_BRACKET_MATCHING
    const val EDITOR_HIGHLIGHT_CURRENT_LINE = Prefs.KEY_HIGHLIGHT_CURRENT_LINE
    const val EDITOR_RELATIVE_LINE_NUMBERS = Prefs.KEY_RELATIVE_LINE_NUMBERS
    const val EDITOR_LINE_SPACING = Prefs.KEY_LINE_SPACING
    const val EDITOR_PRINT_MARGIN_COLUMN = Prefs.KEY_PRINT_MARGIN_COLUMN
    const val EDITOR_PINCH_TO_ZOOM = Prefs.KEY_PINCH_TO_ZOOM

    const val PLUGIN_REPOSITORY = "plugin_repository"
    const val CUSTOM_LSP_CONFIGURATIONS = "custom_lsp_configurations"
    const val CUSTOM_PROJECT_TYPES = "custom_project_types"

    const val EXTENSION_ENABLED_PREFIX = "extension_enabled."

    const val BACKUP_TO_FS = "backup_to_fs"

}
