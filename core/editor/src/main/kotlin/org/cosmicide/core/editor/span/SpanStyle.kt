package org.cosmicide.core.editor.span

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

enum class SquiggleStyle {
    None,
    Wave,
    Solid,
    Dotted
}

@Immutable
data class SpanStyle(
    val color: Color = Color.Unspecified,
    val backgroundColor: Color = Color.Transparent,
    val fontWeight: FontWeight? = null,
    val fontStyle: FontStyle? = null,
    val textDecoration: TextDecoration? = null,
    val squiggleColor: Color = Color.Unspecified,
    val squiggleStyle: SquiggleStyle = SquiggleStyle.None
) {
    companion object {
        val Default = SpanStyle()
    }
}
