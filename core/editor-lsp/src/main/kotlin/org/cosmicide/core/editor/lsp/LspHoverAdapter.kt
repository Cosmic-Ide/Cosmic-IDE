package org.cosmicide.core.editor.lsp

import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.eclipse.lsp4j.Hover

data class HoverInfo(
    val position: TextPosition,
    val range: TextRange?,
    val content: String,
    val isMarkdown: Boolean = true
)

object LspHoverAdapter {
    fun toHoverInfo(hover: Hover, requestPosition: TextPosition): HoverInfo? {
        val contents = hover.contents ?: return null
        val rawText = when {
            contents.isLeft -> {
                contents.left.orEmpty().joinToString("\n\n") { either ->
                    if (either.isLeft) either.left.orEmpty()
                    else either.right?.value.orEmpty()
                }
            }
            contents.isRight -> contents.right?.value.orEmpty()
            else -> ""
        }.trim()

        if (rawText.isEmpty()) return null

        val range = hover.range?.let {
            TextRange(
                TextPosition(it.start.line, it.start.character),
                TextPosition(it.end.line, it.end.character)
            )
        }

        return HoverInfo(
            position = requestPosition,
            range = range,
            content = rawText,
            isMarkdown = true
        )
    }
}
