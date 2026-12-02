/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.cosmicide.core.markdown.model.*
import org.cosmicide.core.markdown.parser.MarkdownParser
import org.cosmicide.core.markdown.ui.components.MarkdownBlockQuote
import org.cosmicide.core.markdown.ui.components.MarkdownCodeBlock
import org.cosmicide.core.markdown.ui.components.MarkdownList
import org.cosmicide.core.markdown.ui.components.MarkdownRichContent
import org.cosmicide.core.markdown.ui.components.MarkdownTable
import java.io.File

/**
 * Top-level Composable for rendering Markdown content efficiently in Jetpack Compose.
 *
 * @param content The raw Markdown string.
 * @param modifier Composable modifier.
 * @param theme Markdown color and typography styling configuration.
 * @param showCodeLineNumbers Whether to render line numbers in code blocks.
 * @param baseDir Optional directory of the rendered Markdown file for resolving relative images.
 * @param rootDir Optional project/root directory used to confine resolved local image paths.
 * @param onUrlClick Callback invoked when a link within the Markdown document is tapped.
 */
@Composable
fun MarkdownView(
    content: String,
    modifier: Modifier = Modifier,
    theme: MarkdownTheme = MarkdownTheme.default(),
    showCodeLineNumbers: Boolean = false,
    baseDir: File? = null,
    rootDir: File? = null,
    onUrlClick: ((String) -> Unit)? = null
) {
    val document = remember(content) { MarkdownParser.parse(content) }
    MarkdownView(
        document = document,
        modifier = modifier,
        theme = theme,
        showCodeLineNumbers = showCodeLineNumbers,
        baseDir = baseDir,
        rootDir = rootDir,
        onUrlClick = onUrlClick
    )
}

/**
 * Renders a pre-parsed [MarkdownDocument] AST.
 */
@Composable
fun MarkdownView(
    document: MarkdownDocument,
    modifier: Modifier = Modifier,
    theme: MarkdownTheme = MarkdownTheme.default(),
    showCodeLineNumbers: Boolean = false,
    baseDir: File? = null,
    rootDir: File? = null,
    onUrlClick: ((String) -> Unit)? = null
) {
    CompositionLocalProvider(
        LocalMarkdownTheme provides theme,
        LocalMarkdownBaseDir provides baseDir,
        LocalMarkdownRootDir provides rootDir
    ) {
        Column(modifier = modifier.fillMaxWidth()) {
            document.blocks.forEachIndexed { index, block ->
                if (index > 0 && block is HeadingBlock) {
                    val topSpacing = when (block.level) {
                        1, 2 -> 14.dp
                        else -> 8.dp
                    }
                    Spacer(modifier = Modifier.height(topSpacing))
                }
                RenderMarkdownBlock(
                    block = block,
                    showCodeLineNumbers = showCodeLineNumbers,
                    onUrlClick = onUrlClick
                )
                if (index < document.blocks.lastIndex) {
                    val bottomSpacing = when (block) {
                        is HeadingBlock -> if (block.level <= 2) 8.dp else 6.dp
                        is HorizontalRuleBlock -> 14.dp
                        is CodeFenceBlock -> 12.dp
                        is TableBlock -> 12.dp
                        is ListBlock -> 10.dp
                        is DetailsBlock -> 10.dp
                        else -> 8.dp
                    }
                    Spacer(modifier = Modifier.height(bottomSpacing))
                }
            }
        }
    }
}

@Composable
internal fun RenderMarkdownBlock(
    block: MarkdownBlock,
    showCodeLineNumbers: Boolean,
    onUrlClick: ((String) -> Unit)?
) {
    val theme = LocalMarkdownTheme.current

    when (block) {
        is HeadingBlock -> {
            val style = when (block.level) {
                1 -> theme.typography.h1
                2 -> theme.typography.h2
                3 -> theme.typography.h3
                4 -> theme.typography.h4
                5 -> theme.typography.h5
                else -> theme.typography.h6
            }
            MarkdownRichContent(
                inlines = block.inlines,
                modifier = Modifier.fillMaxWidth(),
                style = style,
                onUrlClick = onUrlClick
            )
        }
        is ParagraphBlock -> {
            MarkdownRichContent(
                inlines = block.inlines,
                modifier = Modifier.fillMaxWidth(),
                style = theme.typography.body,
                onUrlClick = onUrlClick
            )
        }
        is CodeFenceBlock -> {
            MarkdownCodeBlock(
                code = block.code,
                language = block.language,
                showLineNumbers = showCodeLineNumbers
            )
        }
        is TableBlock -> {
            MarkdownTable(
                table = block,
                onUrlClick = onUrlClick
            )
        }
        is BlockQuoteBlock -> {
            MarkdownBlockQuote(block = block) { child ->
                RenderMarkdownBlock(
                    block = child,
                    showCodeLineNumbers = showCodeLineNumbers,
                    onUrlClick = onUrlClick
                )
            }
        }
        is ListBlock -> {
            MarkdownList(
                list = block,
                onUrlClick = onUrlClick
            ) { child ->
                RenderMarkdownBlock(
                    block = child,
                    showCodeLineNumbers = showCodeLineNumbers,
                    onUrlClick = onUrlClick
                )
            }
        }
        is HorizontalRuleBlock -> {
            HorizontalDivider(
                thickness = 1.dp,
                color = theme.colors.divider,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        is ListItemBlock -> {
            org.cosmicide.core.markdown.ui.components.MarkdownListItem(
                item = block,
                isOrdered = false,
                number = 1,
                onUrlClick = onUrlClick
            ) { child ->
                RenderMarkdownBlock(
                    block = child,
                    showCodeLineNumbers = showCodeLineNumbers,
                    onUrlClick = onUrlClick
                )
            }
        }
        is DetailsBlock -> {
            var expanded by remember(block) { mutableStateOf(false) }
            val shape = RoundedCornerShape(8.dp)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = shape,
                color = theme.colors.quoteBackground.copy(alpha = 0.55f)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .clickable { expanded = !expanded }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (expanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowRight,
                            contentDescription = null,
                            tint = theme.colors.heading,
                            modifier = Modifier.size(18.dp)
                        )
                        MarkdownRichContent(
                            inlines = block.summary,
                            modifier = Modifier.weight(1f),
                            style = theme.typography.body.copy(fontWeight = FontWeight.SemiBold),
                            onUrlClick = onUrlClick
                        )
                    }
                    AnimatedVisibility(visible = expanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 12.dp, bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            block.blocks.forEach { child ->
                                RenderMarkdownBlock(
                                    block = child,
                                    showCodeLineNumbers = showCodeLineNumbers,
                                    onUrlClick = onUrlClick
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
