/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.emulator

enum class CursorShape {
    BLOCK,
    UNDERLINE,
    BAR
}

data class CursorStyle(
    val shape: CursorShape = CursorShape.BLOCK,
    val blinking: Boolean = true
) {
    companion object {
        fun fromDecscusr(param: Int): CursorStyle = when (param) {
            0, 1 -> CursorStyle(CursorShape.BLOCK, blinking = true)
            2 -> CursorStyle(CursorShape.BLOCK, blinking = false)
            3 -> CursorStyle(CursorShape.UNDERLINE, blinking = true)
            4 -> CursorStyle(CursorShape.UNDERLINE, blinking = false)
            5 -> CursorStyle(CursorShape.BAR, blinking = true)
            6 -> CursorStyle(CursorShape.BAR, blinking = false)
            else -> CursorStyle(CursorShape.BLOCK, blinking = true)
        }
    }
}
