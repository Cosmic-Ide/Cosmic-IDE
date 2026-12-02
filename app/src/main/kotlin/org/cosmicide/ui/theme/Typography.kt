/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.cosmicide.R

/**
 * Primary UI font family using Noto Sans variable font, with full weight coverage
 * and seamless fallback to system sans-serif.
 */
val NotoSansFamily = FontFamily(
    Font(R.font.noto_sans, weight = FontWeight.Light),
    Font(R.font.noto_sans, weight = FontWeight.Normal),
    Font(R.font.noto_sans, weight = FontWeight.Medium),
    Font(R.font.noto_sans, weight = FontWeight.SemiBold),
    Font(R.font.noto_sans, weight = FontWeight.Bold),
    Font(R.font.noto_sans, weight = FontWeight.ExtraBold),
)

/**
 * IDE code and monospace font family using bundled Fira Code across weights for crisp,
 * uniform rendering and ligature support.
 */
val CodeFontFamily = FontFamily(
    Font(R.font.firacode_medium, weight = FontWeight.Normal),
    Font(R.font.firacode_medium, weight = FontWeight.Medium),
    Font(R.font.firacode_medium, weight = FontWeight.SemiBold),
    Font(R.font.firacode_medium, weight = FontWeight.Bold),
)

val AppFontFamily = NotoSansFamily

/**
 * Material 3 Expressive Typography scale for Cosmic IDE configured with [AppFontFamily].
 */
//val Typography = run {
//    val base = Typography(fontFamily = AppFontFamily)
//    base.copy(
//        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
//        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
//        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
//    )
//}
val Typography = Typography()

/**
 * Monospace and tabular-numeral text styles for code snippets, line numbers,
 * status bar readouts, and counters so numeric updates stay optically aligned.
 */
@Immutable
object CodeTypography {
    val codeLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = "tnum",
    )

    val codeMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum",
    )

    val codeSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    )

    val tabularLabelLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum",
    )

    val tabularLabelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    )

    val tabularLabelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = "tnum",
    )
}
