/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.cosmicide.core.markdown.model.*
import org.cosmicide.core.markdown.parser.MarkdownParser
import org.cosmicide.core.markdown.ui.components.MarkdownBlockQuote
import org.cosmicide.core.markdown.ui.components.MarkdownCodeBlock
import org.cosmicide.core.markdown.ui.components.MarkdownInlineText
import org.cosmicide.core.markdown.ui.components.MarkdownList
import org.cosmicide.core.markdown.ui.components.MarkdownTable

/**
 * Top-level Composable for rendering Markdown content efficiently in Jetpack Compose.
 *
 * @param content The raw Markdown string.
 * @param modifier Composable modifier.
 * @param theme Markdown color and typography styling configuration.
 * @param showCodeLineNumbers Whether to render line numbers in code blocks.
 * @param onUrlClick Callback invoked when a link within the Markdown document is tapped.
 */
@Composable
fun MarkdownView(
    content: String,
    modifier: Modifier = Modifier,
    theme: MarkdownTheme = MarkdownTheme.default(),
    showCodeLineNumbers: Boolean = false,
    onUrlClick: ((String) -> Unit)? = null
) {
    val document = remember(content) { MarkdownParser.parse(content) }
    MarkdownView(
        document = document,
        modifier = modifier,
        theme = theme,
        showCodeLineNumbers = showCodeLineNumbers,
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
    onUrlClick: ((String) -> Unit)? = null
) {
    CompositionLocalProvider(LocalMarkdownTheme provides theme) {
        Column(modifier = modifier.fillMaxWidth()) {
            document.blocks.forEachIndexed { index, block ->
                RenderMarkdownBlock(
                    block = block,
                    showCodeLineNumbers = showCodeLineNumbers,
                    onUrlClick = onUrlClick
                )
                if (index < document.blocks.lastIndex) {
                    val bottomSpacing = when (block) {
                        is HeadingBlock -> 8.dp
                        is HorizontalRuleBlock -> 12.dp
                        is CodeFenceBlock -> 10.dp
                        is TableBlock -> 10.dp
                        else -> 6.dp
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
            MarkdownInlineText(
                inlines = block.inlines,
                style = style,
                onUrlClick = onUrlClick
            )
        }
        is ParagraphBlock -> {
            MarkdownInlineText(
                inlines = block.inlines,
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
    }
}
