/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.model

import androidx.compose.runtime.Immutable

/**
 * Root container for parsed Markdown document.
 */
@Immutable
data class MarkdownDocument(
    val blocks: List<MarkdownBlock>
)

/**
 * Represents a top-level block-level Markdown element.
 */
sealed interface MarkdownBlock

@Immutable
data class HeadingBlock(
    val level: Int,
    val inlines: List<MarkdownInline>
) : MarkdownBlock {
    init {
        require(level in 1..6) { "Heading level must be between 1 and 6, was $level" }
    }
}

@Immutable
data class ParagraphBlock(
    val inlines: List<MarkdownInline>
) : MarkdownBlock

@Immutable
data class CodeFenceBlock(
    val code: String,
    val language: String? = null
) : MarkdownBlock

@Immutable
data class BlockQuoteBlock(
    val blocks: List<MarkdownBlock>
) : MarkdownBlock

@Immutable
data class ListBlock(
    val items: List<ListItemBlock>,
    val isOrdered: Boolean = false,
    val startNumber: Int = 1
) : MarkdownBlock

@Immutable
data class ListItemBlock(
    val inlines: List<MarkdownInline>,
    val isTask: Boolean = false,
    val isChecked: Boolean = false,
    val childBlocks: List<MarkdownBlock> = emptyList()
) : MarkdownBlock

enum class TableAlignment {
    LEFT,
    CENTER,
    RIGHT,
    NONE
}

@Immutable
data class TableBlock(
    val headers: List<TableCell>,
    val alignments: List<TableAlignment>,
    val rows: List<List<TableCell>>
) : MarkdownBlock

@Immutable
data class TableCell(
    val inlines: List<MarkdownInline>
)

object HorizontalRuleBlock : MarkdownBlock

/**
 * Represents inline Markdown formatting inside blocks.
 */
sealed interface MarkdownInline

@Immutable
data class TextInline(val text: String) : MarkdownInline

@Immutable
data class BoldInline(val children: List<MarkdownInline>) : MarkdownInline

@Immutable
data class ItalicInline(val children: List<MarkdownInline>) : MarkdownInline

@Immutable
data class BoldItalicInline(val children: List<MarkdownInline>) : MarkdownInline

@Immutable
data class StrikeThroughInline(val children: List<MarkdownInline>) : MarkdownInline

@Immutable
data class CodeInline(val code: String) : MarkdownInline

@Immutable
data class LinkInline(
    val children: List<MarkdownInline>,
    val url: String,
    val title: String? = null
) : MarkdownInline

@Immutable
data class ImageInline(
    val altText: String,
    val url: String,
    val title: String? = null,
    val widthDp: Int? = null,
    val heightDp: Int? = null,
) : MarkdownInline

@Immutable
data class DetailsBlock(
    val summary: List<MarkdownInline>,
    val blocks: List<MarkdownBlock>,
) : MarkdownBlock
