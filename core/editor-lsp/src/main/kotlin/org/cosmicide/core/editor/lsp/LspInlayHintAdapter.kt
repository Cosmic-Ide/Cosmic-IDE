package org.cosmicide.core.editor.lsp

import org.cosmicide.core.editor.inlay.InlayHintItem
import org.cosmicide.core.editor.inlay.InlayHintKind
import org.cosmicide.core.editor.model.TextPosition
import org.eclipse.lsp4j.InlayHint
import org.eclipse.lsp4j.InlayHintKind as LspInlayHintKind

object LspInlayHintAdapter {
    fun toInlayHintItem(hint: InlayHint): InlayHintItem {
        val line = hint.position?.line ?: 0
        val column = hint.position?.character ?: 0
        val label = when {
            hint.label == null -> ""
            hint.label.isLeft -> hint.label.left.orEmpty()
            hint.label.isRight -> hint.label.right.orEmpty().joinToString("") { it.value.orEmpty() }
            else -> ""
        }
        val kind = when (hint.kind) {
            LspInlayHintKind.Type -> InlayHintKind.Type
            LspInlayHintKind.Parameter -> InlayHintKind.Parameter
            else -> InlayHintKind.Other
        }
        val tooltip = hint.tooltip?.let {
            when {
                it.isLeft -> it.left
                it.isRight -> it.right?.value
                else -> null
            }
        }
        return InlayHintItem(
            position = TextPosition(line, column),
            label = label,
            kind = kind,
            tooltip = tooltip,
            paddingLeft = hint.paddingLeft ?: false,
            paddingRight = hint.paddingRight ?: false
        )
    }
}
