/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.cosmicide.core.markdown.ui.MarkdownTheme
import org.cosmicide.core.markdown.ui.MarkdownView
import java.io.File

/**
 * Public plugin-facing wrapper around Cosmic IDE's built-in `:core:markdown` renderer pipeline,
 * configured with Material 3 dynamic color tokens.
 */
@Composable
fun PluginMarkdownView(
    content: String,
    modifier: Modifier = Modifier,
    showCodeLineNumbers: Boolean = false,
    baseDir: File? = null,
    rootDir: File? = null,
    onUrlClick: ((String) -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val baseTheme = MarkdownTheme.default()
    val dynamicTheme = baseTheme.copy(
        colors = baseTheme.colors.copy(
            link = colorScheme.primary,
            quoteBar = colorScheme.primary,
            codeBackground = colorScheme.surfaceContainerLowest,
            codeText = colorScheme.primary
        )
    )
    SelectionContainer(modifier = modifier) {
        MarkdownView(
            content = content,
            theme = dynamicTheme,
            showCodeLineNumbers = showCodeLineNumbers,
            baseDir = baseDir,
            rootDir = rootDir,
            onUrlClick = onUrlClick
        )
    }
}
