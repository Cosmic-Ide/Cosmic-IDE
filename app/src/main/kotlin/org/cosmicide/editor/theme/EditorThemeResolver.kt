/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.theme

import android.content.Context
import android.graphics.Typeface
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import org.cosmicide.common.Prefs
import org.cosmicide.core.editor.theme.EditorTheme
import org.cosmicide.core.editor.syntax.textmate.toEditorTheme
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.ui.editor.resolveEditorTheme
import org.cosmicide.ui.theme.CodeFontFamily
import org.cosmicide.util.PreferenceKeys

/**
 * Resolves the active [EditorTheme] and [FontFamily] configured in user preferences.
 */
object EditorThemeResolver {

    /**
     * Resolves the configured editor color theme based on preference and system dark/light mode.
     * When auto mode is active and context/colorScheme are provided, it loads darcula.json
     * or QuietLight.tmTheme.json from assets and applies Material You dynamic color transformations.
     */
    fun resolveTheme(
        themeSetting: String = Prefs.editorTheme,
        isDark: Boolean,
        context: Context? = null,
        colorScheme: ColorScheme? = null
    ): EditorTheme {
        if (themeSetting == PreferenceKeys.EDITOR_THEME_AUTO || themeSetting.isEmpty()) {
            if (context != null && colorScheme != null) {
                return resolveEditorTheme(context, colorScheme, isDark)
            }
            return if (isDark) EditorTheme.CosmicDark else EditorTheme.CosmicLight
        }

        val customId = CustomEditorThemeStore.idFromPreference(themeSetting)
        if (customId != null) {
            if (context != null) {
                val custom = CustomEditorThemeStore(context.filesDir).load(customId)
                if (custom != null) return custom.toEditorTheme(isDark)
            }
            return if (isDark) EditorTheme.CosmicDark else EditorTheme.CosmicLight
        }

        val providers = runCatching {
            CosmicPluginHost.enabledExtensions(EditorExtensionPoints.THEME_PROVIDER)
        }.getOrDefault(emptyList())

        for (provider in providers) {
            val theme = runCatching { provider.createTheme() }.getOrNull() ?: continue
            if (theme.name.equals(themeSetting, ignoreCase = true) ||
                provider.displayName.equals(themeSetting, ignoreCase = true) ||
                provider.id.equals(themeSetting, ignoreCase = true)
            ) {
                return theme
            }
        }

        // Direct prebuilt theme fallbacks
        return when {
            themeSetting.equals("One Dark", ignoreCase = true) -> OneDarkThemeProvider.createTheme()
            themeSetting.equals("Nord", ignoreCase = true) -> NordThemeProvider.createTheme()
            themeSetting.equals("Dracula", ignoreCase = true) -> DraculaThemeProvider.createTheme()
            themeSetting.equals("Monokai", ignoreCase = true) -> MonokaiThemeProvider.createTheme()
            themeSetting.equals("Cosmic Dark", ignoreCase = true) -> EditorTheme.CosmicDark
            themeSetting.equals("Cosmic Light", ignoreCase = true) -> EditorTheme.CosmicLight
            else -> if (isDark) EditorTheme.CosmicDark else EditorTheme.CosmicLight
        }
    }

    /**
     * Resolves the configured editor font family from a custom font file path or bundled font.
     */
    fun resolveFontFamily(fontPath: String = Prefs.editorFont): FontFamily {
        if (fontPath.isNotEmpty()) {
            val fontFile = File(fontPath)
            if (fontFile.exists() && fontFile.canRead()) {
                val custom = runCatching {
                    val typeface = Typeface.createFromFile(fontFile)
                    FontFamily(typeface)
                }.getOrNull()
                if (custom != null) {
                    return custom
                }
            }
        }
        return CodeFontFamily
    }
}
