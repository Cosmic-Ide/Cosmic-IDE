/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import org.cosmicide.core.editor.theme.EditorTheme
import java.io.InputStream

private val gson = Gson()

fun resolveTheme(context: Context, colorScheme: ColorScheme, fileName: String): InputStream {
    val theme = context.assets.open("textmate/$fileName")
    return applyAttributes(theme, colorScheme)
}

@Suppress("UNCHECKED_CAST")
fun applyAttributes(stream: InputStream, colorScheme: ColorScheme): InputStream {
    val contents = stream.bufferedReader().readText()

    val json = gson.fromJson(contents, Map::class.java).toMutableMap()

    ((json["settings"]!! as List<Map<String, Any>>)[0]["settings"]!! as MutableMap<String, String>).let { settings ->
        settings["background"] =
            colorScheme.surfaceContainer.hexString()
        settings["foreground"] =
            colorScheme.onSecondaryContainer.hexString()
        settings["blockLineColor"] =
            colorScheme.primary.hexString()
        settings["lineHighlight"] =
            colorScheme.primaryContainer.hexString()
        settings["selection"] =
            colorScheme.secondaryContainer.hexString()
        settings["caret"] =
            colorScheme.primary.hexString()
    }

    json["colors"] = mapOf(
        "minimap.background" to colorScheme.surfaceContainerHigh.hexString(),
        "minimap.selectionHighlight" to colorScheme.primaryContainer.hexString(),
        "minimap.errorHighlight" to colorScheme.error.hexString()
    )

    return gson.toJson(json).byteInputStream()
}

/**
 * Loads textmate/darcula.json (dark) or textmate/QuietLight.tmTheme.json (light)
 * from assets and applies Material You dynamic color transformations.
 */
fun resolveEditorTheme(
    context: Context,
    colorScheme: ColorScheme,
    isDark: Boolean
): EditorTheme {
    val fileName = if (isDark) "darcula.json" else "QuietLight.tmTheme.json"
    val themeStream = runCatching { resolveTheme(context, colorScheme, fileName) }.getOrNull()
        ?: return if (isDark) EditorTheme.CosmicDark else EditorTheme.CosmicLight

    val contents = themeStream.bufferedReader().readText()
    val json = gson.fromJson(contents, Map::class.java)
    val globalSettings = (json["settings"] as? List<*>)
        ?.firstOrNull()
        ?.let { it as? Map<*, *> }
        ?.get("settings") as? Map<*, *>

    fun setting(name: String): String? = globalSettings?.get(name) as? String

    val background = parseHexColor(setting("background"), colorScheme.surfaceContainer)
    val foreground = parseHexColor(setting("foreground"), colorScheme.onSecondaryContainer)
    val caret = parseHexColor(setting("caret"), colorScheme.primary)
    val selection = parseHexColor(setting("selection"), colorScheme.secondaryContainer.copy(alpha = 0.5f))
    val lineHighlight = parseHexColor(setting("lineHighlight"), colorScheme.primaryContainer.copy(alpha = 0.25f))
    val blockLineColor = parseHexColor(setting("blockLineColor"), colorScheme.primary.copy(alpha = 0.25f))

    val gutterBackground = if (isDark) colorScheme.surfaceContainerLow else colorScheme.surfaceContainerHigh
    val gutterText = colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    val gutterActiveText = colorScheme.primary

    return EditorTheme(
        name = if (isDark) "Darcula (Material You)" else "Quiet Light (Material You)",
        background = background,
        text = foreground,
        gutterBackground = gutterBackground,
        gutterText = gutterText,
        gutterActiveText = gutterActiveText,
        currentLineBackground = lineHighlight,
        selectionColor = selection,
        cursorColor = caret,
        indentGuideColor = colorScheme.outlineVariant.copy(alpha = 0.45f),
        bracketMatchColor = colorScheme.primaryContainer,
        foldChevronColor = colorScheme.primary,
        textStyle = TextStyle(
            color = foreground,
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp
        )
    )
}

data class SyntaxColorPalette(
    val keyword: Color,
    val string: Color,
    val comment: Color,
    val number: Color,
    val function: Color,
    val type: Color
)

fun resolveSyntaxColors(isDark: Boolean): SyntaxColorPalette {
    return if (isDark) {
        // Darcula token palette
        SyntaxColorPalette(
            keyword = Color(0xFFCC8242), // Darcula orange
            string = Color(0xFF6A8759),  // Darcula green
            comment = Color(0xFF707070), // Darcula muted grey
            number = Color(0xFF7A9EC2),  // Darcula cyan
            function = Color(0xFFFFC66D),// Darcula gold
            type = Color(0xFFA9B7C6)     // Darcula light grey
        )
    } else {
        // Quiet Light token palette
        SyntaxColorPalette(
            keyword = Color(0xFF4B8ECD),
            string = Color(0xFF448C27),
            comment = Color(0xFFAAAAAA),
            number = Color(0xFF7A3E9D),
            function = Color(0xFFAA3731),
            type = Color(0xFF7A3E9D)
        )
    }
}

fun parseHexColor(hex: String?, fallback: Color): Color {
    if (hex.isNullOrBlank()) return fallback
    return runCatching {
        val cleanHex = hex.trim().removePrefix("#")
        val colorLong = cleanHex.toLong(16)
        when (cleanHex.length) {
            6 -> Color(colorLong or 0x00000000FF000000L)
            8 -> Color(colorLong)
            else -> fallback
        }
    }.getOrDefault(fallback)
}

private fun Color.hexString(): String {
    val hex = String.format("#%06X", 0xFFFFFF and toArgb())
    return hex
}
