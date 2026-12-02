/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.cosmicide.core.markdown.model.TableAlignment
import org.cosmicide.core.markdown.model.TableBlock
import org.cosmicide.core.markdown.ui.LocalMarkdownTheme

@Composable
fun MarkdownTable(
    table: TableBlock,
    modifier: Modifier = Modifier,
    onUrlClick: ((String) -> Unit)? = null
) {
    val theme = LocalMarkdownTheme.current
    val scrollState = rememberScrollState()
    val columnCount = table.headers.size.coerceAtLeast(
        table.rows.maxOfOrNull { it.size } ?: 0
    )
    if (columnCount == 0) return

    val shape = RoundedCornerShape(8.dp)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val minTableWidth = maxWidth
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .border(width = 1.dp, color = theme.colors.tableBorder, shape = shape)
                .horizontalScroll(scrollState)
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = minTableWidth)
                    .width(IntrinsicSize.Max)
            ) {
            // Table Header Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.colors.tableHeaderBackground)
            ) {
                table.headers.forEachIndexed { colIdx, headerCell ->
                    val alignment = table.alignments.getOrNull(colIdx) ?: TableAlignment.NONE
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = when (alignment) {
                            TableAlignment.CENTER -> Alignment.Center
                            TableAlignment.RIGHT -> Alignment.CenterEnd
                            else -> Alignment.CenterStart
                        }
                    ) {
                        MarkdownInlineText(
                            inlines = headerCell.inlines,
                            style = theme.typography.body.copy(
                                fontWeight = FontWeight.Bold,
                                textAlign = when (alignment) {
                                    TableAlignment.CENTER -> TextAlign.Center
                                    TableAlignment.RIGHT -> TextAlign.Right
                                    else -> TextAlign.Start
                                }
                            ),
                            onUrlClick = onUrlClick
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = theme.colors.tableBorder)

            // Table Data Rows
            table.rows.forEachIndexed { rowIdx, rowCells ->
                val rowBackground = if (rowIdx % 2 == 1) {
                    theme.colors.tableAlternateRowBackground
                } else {
                    androidx.compose.ui.graphics.Color.Transparent
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(rowBackground)
                ) {
                    for (colIdx in 0 until columnCount) {
                        val cell = rowCells.getOrNull(colIdx)
                        val alignment = table.alignments.getOrNull(colIdx) ?: TableAlignment.NONE

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = when (alignment) {
                                TableAlignment.CENTER -> Alignment.Center
                                TableAlignment.RIGHT -> Alignment.CenterEnd
                                else -> Alignment.CenterStart
                            }
                        ) {
                            if (cell != null) {
                                MarkdownInlineText(
                                    inlines = cell.inlines,
                                    style = theme.typography.body.copy(
                                        textAlign = when (alignment) {
                                            TableAlignment.CENTER -> TextAlign.Center
                                            TableAlignment.RIGHT -> TextAlign.Right
                                            else -> TextAlign.Start
                                        }
                                    ),
                                    onUrlClick = onUrlClick
                                )
                            } else {
                                Text(text = "", style = theme.typography.body)
                            }
                        }
                    }
                }

                if (rowIdx < table.rows.lastIndex) {
                    HorizontalDivider(thickness = 0.5.dp, color = theme.colors.tableBorder.copy(alpha = 0.5f))
                }
            }
        }
        }
    }
}
