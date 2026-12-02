package org.cosmicide.core.editor.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImeTextDiffTest {

    @Test
    fun testReplaceSelectedWordWithSingleChar() {
        val oldVal = TextFieldValue(
            text = "int k_lg(int k, int n)",
            selection = TextRange(4, 8)
        )
        val newVal = TextFieldValue(
            text = "int x(int k, int n)",
            selection = TextRange(5, 5)
        )

        val diff = computeTextFieldEditDiff(oldVal, newVal)
        assertEquals(TextFieldEditDiff(replaceStart = 4, replaceEnd = 8, insertedText = "x"), diff)
    }

    @Test
    fun testReplaceSelectedWordWithEqualLengthText() {
        val oldVal = TextFieldValue(
            text = "int k_lg(int k, int n)",
            selection = TextRange(4, 8)
        )
        val newVal = TextFieldValue(
            text = "int abcd(int k, int n)",
            selection = TextRange(8, 8)
        )

        val diff = computeTextFieldEditDiff(oldVal, newVal)
        assertEquals(TextFieldEditDiff(replaceStart = 4, replaceEnd = 8, insertedText = "abcd"), diff)
    }

    @Test
    fun testDeleteSelectedWordWithBackspace() {
        val oldVal = TextFieldValue(
            text = "int k_lg(int k, int n)",
            selection = TextRange(4, 8)
        )
        val newVal = TextFieldValue(
            text = "int (int k, int n)",
            selection = TextRange(4, 4)
        )

        val diff = computeTextFieldEditDiff(oldVal, newVal)
        assertEquals(TextFieldEditDiff(replaceStart = 4, replaceEnd = 8, insertedText = ""), diff)
    }

    @Test
    fun testReplaceSelectedWordWithLongerText() {
        val oldVal = TextFieldValue(
            text = "int k_lg(int k, int n)",
            selection = TextRange(4, 8)
        )
        val newVal = TextFieldValue(
            text = "int compute_log(int k, int n)",
            selection = TextRange(15, 15)
        )

        val diff = computeTextFieldEditDiff(oldVal, newVal)
        assertEquals(
            TextFieldEditDiff(replaceStart = 4, replaceEnd = 8, insertedText = "compute_log"),
            diff
        )
    }

    @Test
    fun testSingleCharInsertAndBackspaceInDuplicateChars() {
        val oldVal = TextFieldValue(
            text = "aaa",
            selection = TextRange(1, 1)
        )

        val backspaceVal = TextFieldValue(
            text = "aa",
            selection = TextRange(0, 0)
        )
        assertEquals(
            TextFieldEditDiff(replaceStart = 0, replaceEnd = 1, insertedText = ""),
            computeTextFieldEditDiff(oldVal, backspaceVal)
        )

        val forwardDeleteVal = TextFieldValue(
            text = "aa",
            selection = TextRange(1, 1)
        )
        assertEquals(
            TextFieldEditDiff(replaceStart = 1, replaceEnd = 2, insertedText = ""),
            computeTextFieldEditDiff(oldVal, forwardDeleteVal)
        )

        val insertVal = TextFieldValue(
            text = "aaaa",
            selection = TextRange(2, 2)
        )
        assertEquals(
            TextFieldEditDiff(replaceStart = 1, replaceEnd = 1, insertedText = "a"),
            computeTextFieldEditDiff(oldVal, insertVal)
        )
    }

    @Test
    fun testNoChangeReturnsNull() {
        val oldVal = TextFieldValue(
            text = "int k_lg(int k, int n)",
            selection = TextRange(4, 8)
        )
        val newVal = TextFieldValue(
            text = "int k_lg(int k, int n)",
            selection = TextRange(5, 5)
        )
        assertNull(computeTextFieldEditDiff(oldVal, newVal))
    }
}
