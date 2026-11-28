package org.cosmicide.core.editor.layout

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.SpanStyle as ComposeSpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Constraints
import kotlin.math.max

/**
 * Caches measurement metrics for code rendering and layout calculations.
 */
@Immutable
data class LineMetrics(
    val charWidth: Float,
    val lineHeight: Float,
    val baseline: Float,
    val spaceWidth: Float = charWidth,
) {
    companion object {
        fun measure(
            textMeasurer: TextMeasurer,
            textStyle: TextStyle,
            lineSpacingMultiplier: Float = 1.0f,
            lineSpacingExtra: Float = 0f,
            spaceWidthMultiplier: Float = 1.0f,
        ): LineMetrics {
            // Measure sample alphabet to calculate accurate character width
            val sample = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
            val layout = textMeasurer.measure(
                text = sample,
                style = textStyle,
                constraints = Constraints(),
            )
            val charWidth = max(1f, layout.size.width / sample.length.toFloat())
            val naturalLineHeight = max(1f, layout.size.height.toFloat())
            val lineHeight = max(1f, (naturalLineHeight * lineSpacingMultiplier) + lineSpacingExtra)
            val baseline = layout.firstBaseline

            // Measure space width with spaceWidthMultiplier applied
            val spaceSample = "    " // 4 spaces for stable average
            val spaceSpanStyle = if (spaceWidthMultiplier != 1.0f) {
                ComposeSpanStyle(
                    textGeometricTransform = TextGeometricTransform(scaleX = spaceWidthMultiplier)
                )
            } else null

            val spaceLayout = textMeasurer.measure(
                text = buildAnnotatedString {
                    append(spaceSample)
                    spaceSpanStyle?.let { addStyle(it, 0, spaceSample.length) }
                },
                style = textStyle,
                constraints = Constraints()
            )
            val spaceWidth = max(1f, spaceLayout.size.width / spaceSample.length.toFloat())

            return LineMetrics(
                charWidth = charWidth,
                lineHeight = lineHeight,
                baseline = baseline,
                spaceWidth = spaceWidth,
            )
        }
    }
}
