/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.markdown.model.ListBlock
import org.cosmicide.core.markdown.model.ListItemBlock
import org.cosmicide.core.markdown.model.MarkdownBlock
import org.cosmicide.core.markdown.ui.LocalMarkdownTheme

@Composable
fun MarkdownList(
    list: ListBlock,
    modifier: Modifier = Modifier,
    onUrlClick: ((String) -> Unit)? = null,
    renderBlock: @Composable (MarkdownBlock) -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        list.items.forEachIndexed { index, item ->
            val number = list.startNumber + index
            MarkdownListItem(
                item = item,
                isOrdered = list.isOrdered,
                number = number,
                onUrlClick = onUrlClick,
                renderBlock = renderBlock
            )
            if (index < list.items.lastIndex) {
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }
}

@Composable
fun MarkdownListItem(
    item: ListItemBlock,
    isOrdered: Boolean,
    number: Int,
    modifier: Modifier = Modifier,
    onUrlClick: ((String) -> Unit)? = null,
    renderBlock: @Composable (MarkdownBlock) -> Unit
) {
    val theme = LocalMarkdownTheme.current

    Row(
        verticalAlignment = Alignment.Top,
        modifier = modifier.fillMaxWidth()
    ) {
        if (item.isTask) {
            Checkbox(
                checked = item.isChecked,
                onCheckedChange = null,
                enabled = false,
                colors = CheckboxDefaults.colors(
                    disabledCheckedColor = theme.colors.quoteBar,
                    disabledUncheckedColor = theme.colors.text.copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .size(20.dp)
                    .padding(top = 2.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        } else if (isOrdered) {
            Text(
                text = "$number.",
                style = theme.typography.body.copy(color = theme.colors.text.copy(alpha = 0.7f)),
                fontSize = 13.5.sp,
                modifier = Modifier.padding(end = 6.dp)
            )
        } else {
            Text(
                text = "•",
                style = theme.typography.body.copy(color = theme.colors.text.copy(alpha = 0.7f)),
                fontSize = 15.sp,
                modifier = Modifier.padding(start = 2.dp, end = 8.dp)
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            MarkdownRichContent(
                inlines = item.inlines,
                style = theme.typography.body,
                onUrlClick = onUrlClick,
                modifier = Modifier.fillMaxWidth()
            )

            if (item.childBlocks.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    item.childBlocks.forEach { child ->
                        renderBlock(child)
                    }
                }
            }
        }
    }
}
