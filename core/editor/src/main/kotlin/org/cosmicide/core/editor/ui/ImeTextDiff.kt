package org.cosmicide.core.editor.ui

import androidx.compose.ui.text.input.TextFieldValue

internal data class TextFieldEditDiff(
    val replaceStart: Int,
    val replaceEnd: Int,
    val insertedText: String,
)

/**
 * Computes the minimal replaced range and inserted text between [oldValue] and [newValue].
 *
 * Prioritizes the active selection range in [oldValue] when the surrounding prefix and suffix
 * match, and falls back to a selection-capped common-prefix / common-suffix diff so replacing a
 * multi-character selection with shorter or equal-length text is never misclassified as a pure
 * deletion or single-character edit.
 */
internal fun computeTextFieldEditDiff(
    oldValue: TextFieldValue,
    newValue: TextFieldValue,
): TextFieldEditDiff? {
    val oldText = oldValue.text
    val newText = newValue.text
    if (oldText == newText) return null

    if (!oldValue.selection.collapsed) {
        val selStart = oldValue.selection.min.coerceIn(0, oldText.length)
        val selEnd = oldValue.selection.max.coerceIn(selStart, oldText.length)
        val suffixLen = oldText.length - selEnd
        if (newText.length >= selStart + suffixLen &&
            oldText.regionMatches(0, newText, 0, selStart) &&
            oldText.regionMatches(selEnd, newText, newText.length - suffixLen, suffixLen)
        ) {
            return TextFieldEditDiff(
                replaceStart = selStart,
                replaceEnd = selEnd,
                insertedText = newText.substring(selStart, newText.length - suffixLen)
            )
        }
    }

    val oldSelMin = oldValue.selection.min.coerceIn(0, oldText.length)
    val newSelMin = newValue.selection.min.coerceIn(0, newText.length)
    val prefixLimit = minOf(oldText.length, newText.length, oldSelMin, newSelMin)

    var prefix = 0
    while (prefix < prefixLimit && oldText[prefix] == newText[prefix]) {
        prefix++
    }

    var suffix = 0
    val maxSuffix = minOf(oldText.length - prefix, newText.length - prefix)
    while (suffix < maxSuffix &&
        oldText[oldText.length - 1 - suffix] == newText[newText.length - 1 - suffix]
    ) {
        suffix++
    }

    return TextFieldEditDiff(
        replaceStart = prefix,
        replaceEnd = oldText.length - suffix,
        insertedText = newText.substring(prefix, newText.length - suffix)
    )
}
