/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.theme.EditorTheme
import java.io.File

@Immutable
data class MarkdownColors(
    val text: Color,
    val heading: Color,
    val link: Color,
    val codeBackground: Color,
    val codeText: Color,
    val quoteBar: Color,
    val quoteBackground: Color,
    val tableBorder: Color,
    val tableHeaderBackground: Color,
    val tableAlternateRowBackground: Color,
    val divider: Color
)

@Immutable
data class MarkdownTypography(
    val h1: TextStyle,
    val h2: TextStyle,
    val h3: TextStyle,
    val h4: TextStyle,
    val h5: TextStyle,
    val h6: TextStyle,
    val body: TextStyle,
    val code: TextStyle,
    val quote: TextStyle
)

@Immutable
data class MarkdownTheme(
    val colors: MarkdownColors,
    val typography: MarkdownTypography,
    val editorTheme: EditorTheme = EditorTheme.CosmicDark
) {
    companion object {
        @Composable
        fun default(editorTheme: EditorTheme = EditorTheme.CosmicDark): MarkdownTheme {
            val colorScheme = MaterialTheme.colorScheme
            val typography = MaterialTheme.typography

            val colors = MarkdownColors(
                text = colorScheme.onSurface,
                heading = colorScheme.onSurface,
                link = Color(0xFF89B4FA),
                codeBackground = editorTheme.selectionColor.copy(alpha = 0.3f),
                codeText = editorTheme.cursorColor,
                quoteBar = Color(0xFF89B4FA),
                quoteBackground = colorScheme.surfaceVariant.copy(alpha = 0.4f),
                tableBorder = colorScheme.outlineVariant.copy(alpha = 0.5f),
                tableHeaderBackground = colorScheme.surfaceVariant.copy(alpha = 0.6f),
                tableAlternateRowBackground = colorScheme.surfaceVariant.copy(alpha = 0.2f),
                divider = colorScheme.outlineVariant.copy(alpha = 0.3f)
            )

            val textTypography = MarkdownTypography(
                h1 = typography.headlineMedium.copy(fontWeight = FontWeight.Bold, color = colors.heading, fontSize = 24.sp),
                h2 = typography.titleLarge.copy(fontWeight = FontWeight.Bold, color = colors.heading, fontSize = 20.sp),
                h3 = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, color = colors.heading, fontSize = 17.sp),
                h4 = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, color = colors.heading, fontSize = 15.sp),
                h5 = typography.bodyLarge.copy(fontWeight = FontWeight.Bold, color = colors.heading, fontSize = 14.sp),
                h6 = typography.bodyMedium.copy(fontWeight = FontWeight.Bold, color = colors.heading, fontSize = 13.sp),
                body = typography.bodyMedium.copy(color = colors.text, fontSize = 13.5.sp, lineHeight = 20.sp),
                code = typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp),
                quote = typography.bodyMedium.copy(fontStyle = FontStyle.Italic, color = colors.text.copy(alpha = 0.85f), lineHeight = 19.sp)
            )

            return MarkdownTheme(colors = colors, typography = textTypography, editorTheme = editorTheme)
        }
    }
}

val LocalMarkdownTheme = staticCompositionLocalOf<MarkdownTheme> {
    error("No MarkdownTheme provided")
}

val LocalMarkdownBaseDir = staticCompositionLocalOf<File?> { null }
val LocalMarkdownRootDir = staticCompositionLocalOf<File?> { null }
