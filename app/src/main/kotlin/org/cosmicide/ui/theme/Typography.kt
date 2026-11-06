package org.cosmicide.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
 * IDE code and monospace font family using bundled Noto Sans Mono and Fira Code.
 */
val CodeFontFamily = FontFamily(
    Font(R.font.noto_sans_mono, weight = FontWeight.Normal),
    Font(R.font.firacode_medium, weight = FontWeight.Medium),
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
