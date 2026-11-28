/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.emulator

/**
 * Incremental UTF-8 byte stream decoder capable of resuming across read buffer boundaries.
 * Rejects overlong encodings and UTF-16 surrogates per RFC 3629, emitting `U+FFFD` on errors.
 */
class Utf8Decoder {
    @PublishedApi internal var codePoint: Int = 0
    @PublishedApi internal var remainingBytes: Int = 0
    @PublishedApi internal var minCodePoint: Int = 0

    fun reset() {
        codePoint = 0
        remainingBytes = 0
        minCodePoint = 0
    }

    inline fun decode(
        bytes: ByteArray,
        offset: Int,
        length: Int,
        onCodePoint: (Int) -> Unit
    ) {
        val end = offset + length
        var i = offset
        while (i < end) {
            val b = bytes[i].toInt() and 0xFF
            i++

            if (remainingBytes == 0) {
                when {
                    b < 0x80 -> onCodePoint(b)
                    b in 0xC2..0xDF -> {
                        codePoint = b and 0x1F
                        remainingBytes = 1
                        minCodePoint = 0x80
                    }

                    b in 0xE0..0xEF -> {
                        codePoint = b and 0x0F
                        remainingBytes = 2
                        minCodePoint = 0x800
                    }

                    b in 0xF0..0xF4 -> {
                        codePoint = b and 0x07
                        remainingBytes = 3
                        minCodePoint = 0x10000
                    }

                    else -> onCodePoint(REPLACEMENT_CHAR)
                }
            } else {
                if ((b and 0xC0) == 0x80) {
                    codePoint = (codePoint shl 6) or (b and 0x3F)
                    remainingBytes--
                    if (remainingBytes == 0) {
                        val cp = codePoint
                        val minCp = minCodePoint
                        codePoint = 0
                        minCodePoint = 0
                        if (cp < minCp || cp > 0x10FFFF || cp in 0xD800..0xDFFF) {
                            onCodePoint(REPLACEMENT_CHAR)
                        } else {
                            onCodePoint(cp)
                        }
                    }
                } else {
                    // Invalid continuation byte: emit replacement, then re-process this byte
                    codePoint = 0
                    remainingBytes = 0
                    minCodePoint = 0
                    onCodePoint(REPLACEMENT_CHAR)
                    i--
                }
            }
        }
    }

    companion object {
        const val REPLACEMENT_CHAR = 0xFFFD
    }
}
