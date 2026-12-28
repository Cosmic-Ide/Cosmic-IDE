/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.editor.lsp.LspDocumentSymbolItem
import org.cosmicide.editor.lsp.LspNavigationService
import org.cosmicide.editor.lsp.LspSessionManager
import org.cosmicide.project.Project
import org.cosmicide.ui.components.CommandModalItem
import org.cosmicide.ui.components.CommandModalDialog
import org.cosmicide.ui.components.ConnectedToggleGroup
import org.cosmicide.ui.components.ToggleOption
import org.cosmicide.ui.theme.CodeTypography
import org.eclipse.lsp4j.SymbolKind
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DocumentBreadcrumbBar(
    project: Project,
    file: File,
    editorState: EditorState?,
    modifier: Modifier = Modifier,
) {
    var symbols by remember(file.absolutePath) { mutableStateOf<List<LspDocumentSymbolItem>>(emptyList()) }
    val cursorPosition = editorState?.cursorPosition ?: TextPosition.Zero
    val cursorLine = cursorPosition.line
    val cursorColumn = cursorPosition.column
    var showOutlineDialog by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    suspend fun refreshSymbols() {
        val session = LspSessionManager.getSessionAsync(project, file) ?: return
        val queried = LspNavigationService.queryDocumentSymbols(session, file)
        if (queried.isNotEmpty()) {
            symbols = queried
        }
    }

    LaunchedEffect(file.absolutePath) {
        delay(300.milliseconds)
        refreshSymbols()
    }

    LaunchedEffect(editorState?.contentVersion) {
        delay(1000.milliseconds)
        refreshSymbols()
    }

    val enclosingPath = remember(symbols, cursorLine, cursorColumn) {
        findEnclosingSymbolPath(symbols, cursorLine, cursorColumn)
    }

    fun jumpToSymbol(symbol: LspDocumentSymbolItem) {
        if (editorState == null) return
        val targetLine = symbol.selectionRange.start.line.coerceIn(0, (editorState.buffer.lineCount - 1).coerceAtLeast(0))
        val targetCol = symbol.selectionRange.start.character.coerceIn(0, editorState.buffer.getLineLength(targetLine))
        editorState.setCursor(TextPosition(targetLine, targetCol))
        editorState.scrollToPosition(TextPosition(targetLine, targetCol), center = true)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )

                enclosingPath.forEach { sym ->
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(horizontal = 2.dp)
                            .size(14.dp),
                        tint = MaterialTheme.colorScheme.outline,
                    )
                    Row(
                        modifier = Modifier
                            .clickable { jumpToSymbol(sym) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SymbolKindIcon(
                            kind = sym.kind,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = sym.name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }

            IconButton(
                onClick = {
                    showOutlineDialog = true
                    if (symbols.isEmpty()) {
                        coroutineScope.launch {
                            refreshSymbols()
                        }
                    }
                },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.List,
                    contentDescription = "Document Outline",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showOutlineDialog) {
        DocumentOutlineDialog(
            fileName = file.name,
            symbols = symbols,
            onSelectSymbol = { sym ->
                jumpToSymbol(sym)
                showOutlineDialog = false
            },
            onDismissRequest = { showOutlineDialog = false },
        )
    }
}

@Composable
fun DocumentOutlineActionButton(
    project: Project,
    file: File,
    editorState: EditorState?,
    modifier: Modifier = Modifier,
) {
    var symbols by remember(file.absolutePath) { mutableStateOf<List<LspDocumentSymbolItem>>(emptyList()) }
    var showOutlineDialog by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    suspend fun refreshSymbols() {
        val session = LspSessionManager.getSessionAsync(project, file) ?: return
        val queried = LspNavigationService.queryDocumentSymbols(session, file)
        if (queried.isNotEmpty()) {
            symbols = queried
        }
    }

    LaunchedEffect(file.absolutePath) {
        delay(300.milliseconds)
        refreshSymbols()
    }

    LaunchedEffect(editorState?.contentVersion) {
        delay(1000.milliseconds)
        refreshSymbols()
    }

    IconButton(
        onClick = {
            showOutlineDialog = true
            if (symbols.isEmpty()) {
                coroutineScope.launch {
                    refreshSymbols()
                }
            }
        },
        modifier = modifier.size(26.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.List,
            contentDescription = "Document Outline",
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (showOutlineDialog) {
        DocumentOutlineDialog(
            fileName = file.name,
            symbols = symbols,
            onSelectSymbol = { sym ->
                if (editorState != null) {
                    val targetLine = sym.selectionRange.start.line.coerceIn(0, (editorState.buffer.lineCount - 1).coerceAtLeast(0))
                    val targetCol = sym.selectionRange.start.character.coerceIn(0, editorState.buffer.getLineLength(targetLine))
                    editorState.setCursor(TextPosition(targetLine, targetCol))
                    editorState.scrollToPosition(TextPosition(targetLine, targetCol), center = true)
                }
                showOutlineDialog = false
            },
            onDismissRequest = { showOutlineDialog = false },
        )
    }
}

fun findEnclosingSymbolPath(
    symbols: List<LspDocumentSymbolItem>,
    line: Int,
    character: Int,
): List<LspDocumentSymbolItem> {
    for (sym in symbols) {
        val start = sym.range.start
        val end = sym.range.end
        val inRange = when {
            line < start.line || line > end.line -> false
            line == start.line && character < start.character -> false
            line == end.line && character > end.character -> false
            else -> true
        }
        if (inRange) {
            val childPath = findEnclosingSymbolPath(sym.children, line, character)
            return listOf(sym) + childPath
        }
    }
    return emptyList()
}

enum class SymbolFilterGroup(val label: String) {
    ALL("All"),
    CLASSES("Classes"),
    METHODS("Methods"),
    FIELDS("Fields"),
}

private fun SymbolKind.matchesFilter(group: SymbolFilterGroup): Boolean = when (group) {
    SymbolFilterGroup.ALL -> true
    SymbolFilterGroup.CLASSES -> when (this) {
        SymbolKind.Class, SymbolKind.Interface, SymbolKind.Struct, SymbolKind.Enum -> true
        else -> false
    }
    SymbolFilterGroup.METHODS -> when (this) {
        SymbolKind.Function, SymbolKind.Method, SymbolKind.Constructor -> true
        else -> false
    }
    SymbolFilterGroup.FIELDS -> when (this) {
        SymbolKind.Field, SymbolKind.Property, SymbolKind.Variable, SymbolKind.Constant, SymbolKind.EnumMember -> true
        else -> false
    }
}

@Immutable
data class OutlineEntry(
    val item: LspDocumentSymbolItem,
    val depth: Int,
    val containerName: String? = null,
)

private fun LspDocumentSymbolItem.flattenHierarchy(
    depth: Int = 0,
    containerName: String? = null,
): List<OutlineEntry> {
    val list = mutableListOf(OutlineEntry(this, depth, containerName))
    children.forEach { child ->
        list.addAll(child.flattenHierarchy(depth + 1, this.name))
    }
    return list
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DocumentOutlineDialog(
    fileName: String,
    symbols: List<LspDocumentSymbolItem>,
    onSelectSymbol: (LspDocumentSymbolItem) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var searchFilter by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf(SymbolFilterGroup.ALL) }
    var sortAlphabetically by remember { mutableStateOf(false) }

    val flattened = remember(symbols) {
        symbols.flatMap { it.flattenHierarchy() }
    }

    val classCount = remember(flattened) {
        flattened.count { it.item.kind.matchesFilter(SymbolFilterGroup.CLASSES) }
    }
    val methodCount = remember(flattened) {
        flattened.count { it.item.kind.matchesFilter(SymbolFilterGroup.METHODS) }
    }
    val fieldCount = remember(flattened) {
        flattened.count { it.item.kind.matchesFilter(SymbolFilterGroup.FIELDS) }
    }

    val filterOptions = remember(flattened.size, classCount, methodCount, fieldCount) {
        buildList {
            add(ToggleOption(SymbolFilterGroup.ALL, "All (${flattened.size})"))
            if (classCount > 0) add(ToggleOption(SymbolFilterGroup.CLASSES, "Classes ($classCount)"))
            if (methodCount > 0) add(ToggleOption(SymbolFilterGroup.METHODS, "Methods ($methodCount)"))
            if (fieldCount > 0) add(ToggleOption(SymbolFilterGroup.FIELDS, "Fields ($fieldCount)"))
        }
    }

    val filtered = remember(flattened, searchFilter, selectedGroup, sortAlphabetically) {
        val query = searchFilter.trim()
        val base = flattened.filter { entry ->
            entry.item.kind.matchesFilter(selectedGroup) &&
                (query.isEmpty() || entry.item.name.contains(query, ignoreCase = true))
        }
        if (sortAlphabetically) {
            base.sortedBy { it.item.name.lowercase() }
        } else {
            base
        }
    }

    val isSearching = searchFilter.isNotBlank() || sortAlphabetically
    val entryById = remember(filtered, isSearching) {
        filtered.associateBy { entry ->
            "${entry.item.name}:${entry.item.range.start.line}:${entry.item.range.start.character}:${entry.depth}"
        }
    }

    val modalItems = remember(entryById, isSearching) {
        entryById.map { (id, entry) ->
            CommandModalItem(
                id = id,
                title = entry.item.name,
                category = if (isSearching) entry.containerName else null,
                subtitle = entry.item.detail?.takeIf { it.isNotBlank() },
                trailingText = "Ln ${entry.item.selectionRange.start.line + 1}",
                indentLevel = if (isSearching) 0 else entry.depth,
            )
        }
    }

    CommandModalDialog(
        query = searchFilter,
        onQueryChange = { searchFilter = it },
        placeholder = "Filter symbols in $fileName…",
        items = modalItems,
        onSelect = { selected ->
            entryById[selected.id]?.let { onSelectSymbol(it.item) }
        },
        onDismissRequest = onDismissRequest,
        emptyTitle = if (symbols.isEmpty()) "No symbols available" else "No matching symbols",
        emptyMessage = if (symbols.isEmpty()) {
            "The language server has not indexed symbols for this file."
        } else {
            "No symbols match the current filter or scope."
        },
        filterBar = {
            filterOptions.forEach { option ->
                val selected = selectedGroup == option.value
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clickable { selectedGroup = option.value }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Text(
                text = if (sortAlphabetically) "A–Z" else "Line",
                style = CodeTypography.tabularLabelSmall,
                color = if (sortAlphabetically) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clickable { sortAlphabetically = !sortAlphabetically }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        },
        leadingBadge = { item ->
            val kind = entryById[item.id]?.item?.kind ?: SymbolKind.Variable
            SymbolKindIcon(
                kind = kind,
                modifier = Modifier.size(16.dp),
            )
        },
    )
}
