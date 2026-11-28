/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.terminal

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.compositionLocalOf
import org.cosmicide.core.terminal.emulator.TerminalKeyEncoder
import org.cosmicide.core.terminal.model.TerminalColorScheme

internal val LocalTerminalFocusObserver = compositionLocalOf<(Boolean) -> Unit> { {} }

internal fun createTerminalColorScheme(
    isDark: Boolean,
    colorScheme: ColorScheme
): TerminalColorScheme = TerminalColorScheme.fromMaterialColorScheme(colorScheme, isDark)

internal fun Int.toTerminalCodePoint(ctrlPressed: Boolean): Int {
    if (!ctrlPressed) return this
    return when (this) {
        in 'a'.code..'z'.code,
        in 'A'.code..'Z'.code,
        '['.code, '3'.code,
        '\\'.code, '4'.code,
        ']'.code, '5'.code,
        '^'.code, '6'.code,
        '_'.code, '7'.code, '/'.code,
        '8'.code, '?'.code -> TerminalKeyEncoder.applyCtrlModifier(this)
        else -> this
    }
}

internal fun Char.controlChar(): String {
    val upper = uppercaseChar()
    return if (upper in 'A'..'Z') {
        TerminalKeyEncoder.applyCtrlModifier(upper.code).toChar().toString()
    } else {
        toString()
    }
}
