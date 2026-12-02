package org.cosmicide.core.editor.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.span.SpanStyle

@Immutable
data class EditorTheme(
    val name: String,
    val background: Color,
    val text: Color,
    val gutterBackground: Color,
    val gutterText: Color,
    val gutterActiveText: Color,
    val currentLineBackground: Color,
    val selectionColor: Color,
    val cursorColor: Color,
    val indentGuideColor: Color,
    val bracketMatchColor: Color,
    val foldChevronColor: Color,
    val textStyle: TextStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 14.sp
    ),
    /** TextMate scope selectors mapped to the styles supplied by the active theme. */
    val syntaxStyles: Map<String, SpanStyle> = emptyMap()
) {
    companion object {
        val CosmicDark = EditorTheme(
            name = "Cosmic Dark",
            background = Color(0xFF1E1E2E),
            text = Color(0xFFCDD6F4),
            gutterBackground = Color(0xFF181825),
            gutterText = Color(0xFF6C7086),
            gutterActiveText = Color(0xFFCBA6F7),
            currentLineBackground = Color(0x1FFFFFFF),
            selectionColor = Color(0x40B4BEFE),
            cursorColor = Color(0xFFF5E0DC),
            indentGuideColor = Color(0x20CDD6F4),
            bracketMatchColor = Color(0x35CBA6F7),
            foldChevronColor = Color(0xFF89B4FA),
            textStyle = TextStyle(
                color = Color(0xFFCDD6F4),
                fontFamily = FontFamily.Monospace,
                fontSize = 14.sp
            )
        )

        val CosmicLight = EditorTheme(
            name = "Cosmic Light",
            background = Color(0xFFEFF1F5),
            text = Color(0xFF4C4F69),
            gutterBackground = Color(0xFFE6E9EF),
            gutterText = Color(0xFF9CA0B0),
            gutterActiveText = Color(0xFF8839EF),
            currentLineBackground = Color(0x0F000000),
            selectionColor = Color(0x301E66F5),
            cursorColor = Color(0xFFD20F39),
            indentGuideColor = Color(0x154C4F69),
            bracketMatchColor = Color(0x258839EF),
            foldChevronColor = Color(0xFF1E66F5),
            textStyle = TextStyle(
                color = Color(0xFF4C4F69),
                fontFamily = FontFamily.Monospace,
                fontSize = 14.sp
            )
        )
    }
}
