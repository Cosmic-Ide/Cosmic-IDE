/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.lsp

import org.cosmicide.core.editor.completion.CompletionItem
import org.cosmicide.core.editor.completion.CompletionItemKind
import org.cosmicide.core.editor.completion.SnippetTabstop
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.eclipse.lsp4j.CompletionItemTag
import org.eclipse.lsp4j.InsertTextFormat
import org.eclipse.lsp4j.CompletionItem as LspCompletionItem
import org.eclipse.lsp4j.CompletionItemKind as LspCompletionItemKind

/**
 * Maps LSP [LspCompletionItem]s to native editor [CompletionItem]s,
 * capturing parameter details, signatures, return types, origins, snippets, deprecations, and docs,
 * and wiring rich insertion logic (range edits, snippet placeholder resolution, auto-imports).
 */
object LspCompletionAdapter {

    fun toCompletionItem(
        lspItem: LspCompletionItem,
        itemDefaults: org.eclipse.lsp4j.CompletionItemDefaults? = null,
        onExecuteCommand: ((org.eclipse.lsp4j.Command) -> Unit)? = null
    ): CompletionItem {
        val kind = mapKind(lspItem.kind)
        val doc = lspItem.documentation?.let {
            if (it.isLeft) it.left else it.right?.value
        }
        val textEdit = lspItem.textEdit
        val insert = lspItem.insertText
            ?: textEdit?.let {
                if (it.isLeft) it.left.newText
                else if (it.isRight) it.right.newText
                else null
            }
            ?: lspItem.label

        val isDeprecated = lspItem.deprecated == true ||
                lspItem.tags?.contains(CompletionItemTag.Deprecated) == true
        val format = lspItem.insertTextFormat ?: itemDefaults?.insertTextFormat ?: InsertTextFormat.PlainText
        val isSnippet = format == InsertTextFormat.Snippet
        val isPreselected = lspItem.preselect == true

        // Extract signature (parameter list), origin module, and return type
        val labelDetail = lspItem.labelDetails?.detail?.trim()
        val labelDesc = lspItem.labelDetails?.description?.trim()
        val rawDetail = lspItem.detail?.trim()

        val isCallable = kind == CompletionItemKind.Method ||
                kind == CompletionItemKind.Function ||
                kind == CompletionItemKind.Constructor ||
                (!labelDetail.isNullOrEmpty() && labelDetail.startsWith("("))

        val signature = when {
            !labelDetail.isNullOrEmpty() -> labelDetail
            !rawDetail.isNullOrEmpty() && rawDetail.contains("(") -> {
                val open = rawDetail.indexOf("(")
                val close = rawDetail.lastIndexOf(")")
                if (close > open) rawDetail.substring(open, close + 1) else null
            }
            else -> null
        }

        val returnType = when {
            !rawDetail.isNullOrEmpty() && rawDetail.contains("->") -> {
                rawDetail.substringAfter("->").trim()
            }
            !rawDetail.isNullOrEmpty() && rawDetail.startsWith(":") -> {
                rawDetail.removePrefix(":").trim()
            }
            isCallable -> labelDesc
            else -> null
        }

        val originModule = when {
            !labelDesc.isNullOrEmpty() && labelDesc != returnType -> labelDesc
            !isCallable -> labelDesc
            else -> null
        }

        val onInsert: (EditorState, CompletionItem) -> Unit = { state, item ->
            val raw = (item.rawLspItem as? LspCompletionItem) ?: lspItem
            val edit = raw.textEdit

            // 1. Determine replacement range (from item textEdit or list itemDefaults)
            val replaceRange = when {
                edit != null && edit.isLeft -> {
                    val range = edit.left.range
                    TextRange(
                        TextPosition(range.start.line, range.start.character),
                        TextPosition(range.end.line, range.end.character)
                    )
                }
                edit != null && edit.isRight -> {
                    val range = edit.right.replace ?: edit.right.insert
                    TextRange(
                        TextPosition(range.start.line, range.start.character),
                        TextPosition(range.end.line, range.end.character)
                    )
                }
                itemDefaults?.editRange != null -> {
                    val dRange = itemDefaults.editRange
                    if (dRange.isLeft) {
                        val range = dRange.left
                        TextRange(
                            TextPosition(range.start.line, range.start.character),
                            TextPosition(range.end.line, range.end.character)
                        )
                    } else if (dRange.isRight) {
                        val range = dRange.right.replace ?: dRange.right.insert
                        TextRange(
                            TextPosition(range.start.line, range.start.character),
                            TextPosition(range.end.line, range.end.character)
                        )
                    } else {
                        val anchor = state.completionManager.anchorPosition ?: state.cursorPosition
                        val cursor = state.cursorPosition
                        val startCol = anchor.column.coerceAtMost(cursor.column)
                        TextRange(TextPosition(cursor.line, startCol), cursor)
                    }
                }
                else -> {
                    val anchor = state.completionManager.anchorPosition ?: state.cursorPosition
                    val cursor = state.cursorPosition
                    val startCol = anchor.column.coerceAtMost(cursor.column)
                    TextRange(TextPosition(cursor.line, startCol), cursor)
                }
            }

            // 2. Determine text to insert and cursor offset
            val currentFormat = raw.insertTextFormat ?: itemDefaults?.insertTextFormat ?: InsertTextFormat.PlainText
            val isSnip = currentFormat == InsertTextFormat.Snippet
            val rawInsert = raw.insertText
                ?: edit?.let {
                    if (it.isLeft) it.left.newText
                    else if (it.isRight) it.right.newText
                    else null
                }
                ?: raw.label

            var tabstops: List<SnippetTabstop> = emptyList()
            var exitOffset: Int
            var (cleanInsert, cursorOffset) = if (isSnip) {
                val parsed = LspSnippetParser.parse(rawInsert)
                tabstops = parsed.tabstops
                exitOffset = parsed.exitOffset
                parsed.cleanText to parsed.cursorOffset
            } else {
                exitOffset = rawInsert.length
                rawInsert to rawInsert.length
            }

            // If the item is a callable (method/function/constructor) and does not already include
            // parentheses, check if parentheses should be appended and cursor positioned inside.
            if (isCallable && !cleanInsert.contains('(')) {
                val lineText = if (replaceRange.end.line in 0 until state.buffer.lineCount) {
                    state.buffer.getLine(replaceRange.end.line)
                } else ""
                val textAfter = if (replaceRange.end.column < lineText.length) {
                    lineText.substring(replaceRange.end.column).trimStart()
                } else ""
                val alreadyHasOpenParen = textAfter.startsWith("(")

                if (!alreadyHasOpenParen) {
                    val hasParams = !signature.isNullOrBlank() &&
                            signature.trim() != "()" &&
                            signature.trim() != "( )"
                    cleanInsert += "()"
                    if (hasParams || signature.isNullOrBlank()) {
                        cursorOffset = cleanInsert.length - 1 // inside parentheses: name(|)
                        tabstops = listOf(SnippetTabstop(1, cursorOffset, cursorOffset))
                        exitOffset = cleanInsert.length
                    } else {
                        cursorOffset = cleanInsert.length // after parentheses: name()|
                        exitOffset = cleanInsert.length
                    }
                }
            }

            // 3. Apply primary text replacement
            state.buffer.replace(replaceRange, cleanInsert)

            val insertedPrefix = cleanInsert.take(cursorOffset)
            val newlineCount = insertedPrefix.count { it == '\n' }
            var newCursorLine = replaceRange.start.line + newlineCount
            val lastNewlineIdx = insertedPrefix.lastIndexOf('\n')
            val newCursorCol = if (lastNewlineIdx >= 0) {
                cursorOffset - lastNewlineIdx - 1
            } else {
                replaceRange.start.column + cursorOffset
            }

            // 4. Apply additionalTextEdits (auto-imports, etc.)
            var snippetStartLine = replaceRange.start.line
            val additionalEdits = raw.additionalTextEdits.orEmpty()
            if (additionalEdits.isNotEmpty()) {
                val sorted = additionalEdits.sortedByDescending {
                    it.range.start.line * 100000 + it.range.start.character
                }
                for (adEdit in sorted) {
                    val editRange = TextRange(
                        TextPosition(adEdit.range.start.line, adEdit.range.start.character),
                        TextPosition(adEdit.range.end.line, adEdit.range.end.character)
                    )
                    state.buffer.replace(editRange, adEdit.newText)
                    val linesAdded = adEdit.newText.count { it == '\n' } - (adEdit.range.end.line - adEdit.range.start.line)
                    if (adEdit.range.end.line <= newCursorLine) {
                        newCursorLine += linesAdded
                    }
                    if (adEdit.range.end.line <= snippetStartLine) {
                        snippetStartLine += linesAdded
                    }
                }
            }

            if (tabstops.isNotEmpty()) {
                val baseOffset = state.buffer.positionToOffset(
                    TextPosition(snippetStartLine, replaceRange.start.column)
                )
                state.snippetSessionManager.startSession(
                    baseOffset = baseOffset,
                    snippetLength = cleanInsert.length,
                    relativeTabstops = tabstops,
                    relativeExitOffset = exitOffset
                )
            } else {
                state.snippetSessionManager.cancel()
                state.setCursor(TextPosition(newCursorLine, newCursorCol))
            }

            // 5. Execute LSP Command attached to completion item if present
            raw.command?.let { cmd ->
                onExecuteCommand?.invoke(cmd)
            }
        }

        return CompletionItem(
            label = lspItem.label,
            kind = kind,
            detail = lspItem.detail,
            signature = signature,
            returnType = returnType,
            originModule = originModule,
            isDeprecated = isDeprecated,
            isPreselected = isPreselected,
            isSnippet = isSnippet,
            documentation = doc,
            insertText = insert,
            filterText = lspItem.filterText,
            sortText = lspItem.sortText,
            rawLspItem = lspItem,
            onInsert = onInsert
        )
    }

    fun mapKind(lspKind: LspCompletionItemKind?): CompletionItemKind {
        return when (lspKind) {
            LspCompletionItemKind.Method -> CompletionItemKind.Method
            LspCompletionItemKind.Function -> CompletionItemKind.Function
            LspCompletionItemKind.Constructor -> CompletionItemKind.Constructor
            LspCompletionItemKind.Field -> CompletionItemKind.Field
            LspCompletionItemKind.Variable -> CompletionItemKind.Variable
            LspCompletionItemKind.Class -> CompletionItemKind.Class
            LspCompletionItemKind.Interface -> CompletionItemKind.Interface
            LspCompletionItemKind.Module -> CompletionItemKind.Module
            LspCompletionItemKind.Property -> CompletionItemKind.Property
            LspCompletionItemKind.Unit -> CompletionItemKind.Unit
            LspCompletionItemKind.Value -> CompletionItemKind.Value
            LspCompletionItemKind.Enum -> CompletionItemKind.Enum
            LspCompletionItemKind.Keyword -> CompletionItemKind.Keyword
            LspCompletionItemKind.Snippet -> CompletionItemKind.Snippet
            LspCompletionItemKind.Color -> CompletionItemKind.Color
            LspCompletionItemKind.File -> CompletionItemKind.File
            LspCompletionItemKind.Reference -> CompletionItemKind.Reference
            LspCompletionItemKind.Folder -> CompletionItemKind.Folder
            LspCompletionItemKind.EnumMember -> CompletionItemKind.EnumMember
            LspCompletionItemKind.Constant -> CompletionItemKind.Constant
            LspCompletionItemKind.Struct -> CompletionItemKind.Struct
            LspCompletionItemKind.Event -> CompletionItemKind.Event
            LspCompletionItemKind.Operator -> CompletionItemKind.Operator
            LspCompletionItemKind.TypeParameter -> CompletionItemKind.TypeParameter
            else -> CompletionItemKind.Text
        }
    }
}
