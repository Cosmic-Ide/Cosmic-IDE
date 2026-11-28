/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import org.cosmicide.core.markdown.model.BlockQuoteBlock
import org.cosmicide.core.markdown.model.MarkdownBlock
import org.cosmicide.core.markdown.ui.LocalMarkdownTheme

@Composable
fun MarkdownBlockQuote(
    block: BlockQuoteBlock,
    modifier: Modifier = Modifier,
    renderBlock: @Composable (MarkdownBlock) -> Unit
) {
    val theme = LocalMarkdownTheme.current
    val shape = RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(theme.colors.quoteBackground)
    ) {
        // Vertical accent bar on left
        Box(
            modifier = Modifier
                .width(4.dp)
                .fillMaxHeight()
                .background(theme.colors.quoteBar)
        )

        Spacer(modifier = Modifier.width(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp, horizontal = 4.dp)
        ) {
            block.blocks.forEachIndexed { idx, childBlock ->
                if (idx > 0) {
                    Spacer(modifier = Modifier.height(6.dp))
                }
                renderBlock(childBlock)
            }
        }
    }
}
