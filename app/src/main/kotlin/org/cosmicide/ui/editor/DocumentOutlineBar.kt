package org.cosmicide.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Toc
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.cosmicide.editor.lsp.LspDocumentSymbolItem
import org.cosmicide.editor.lsp.LspNavigationService
import org.cosmicide.editor.lsp.LspProjects
import org.eclipse.lsp4j.SymbolKind
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun DocumentBreadcrumbBar(
    file: File,
    editor: CodeEditor,
    modifier: Modifier = Modifier
) {
    var symbols by remember(file.absolutePath) { mutableStateOf<List<LspDocumentSymbolItem>>(emptyList()) }
    var cursorLine by remember { mutableIntStateOf(editor.cursor.leftLine) }
    var cursorColumn by remember { mutableIntStateOf(editor.cursor.leftColumn) }
    var showOutlineDialog by remember { mutableStateOf(false) }

    val lspEditor = remember(editor, file.absolutePath) {
        LspProjects.findActiveEditor(editor)
    }

    suspend fun refreshSymbols() {
        val currentLsp = lspEditor ?: LspProjects.findActiveEditor(editor) ?: return
        val queried = LspNavigationService.queryDocumentSymbols(currentLsp)
        if (queried.isNotEmpty()) {
            symbols = queried
        }
    }

    LaunchedEffect(file.absolutePath, lspEditor) {
        delay(300.milliseconds)
        refreshSymbols()
    }

    DisposableEffect(editor) {
        val selectionReceipt = editor.subscribeAlways<SelectionChangeEvent> { event ->
            cursorLine = event.left.line
            cursorColumn = event.left.column
        }
        val contentReceipt = editor.subscribeAlways<ContentChangeEvent> {
            editor.postDelayed({
                val currentLsp = lspEditor ?: LspProjects.findActiveEditor(editor) ?: return@postDelayed
                currentLsp.coroutineScope.launchIfActive {
                    val queried = LspNavigationService.queryDocumentSymbols(currentLsp)
                    if (queried.isNotEmpty()) {
                        symbols = queried
                    }
                }
            }, 1000)
        }

        onDispose {
            selectionReceipt.unsubscribe()
            contentReceipt.unsubscribe()
        }
    }

    val enclosingPath = remember(symbols, cursorLine, cursorColumn) {
        findEnclosingSymbolPath(symbols, cursorLine, cursorColumn)
    }

    fun jumpToSymbol(symbol: LspDocumentSymbolItem) {
        val targetLine = symbol.selectionRange.start.line.coerceIn(0, (editor.lineCount - 1).coerceAtLeast(0))
        val targetCol = symbol.selectionRange.start.character.coerceIn(0, editor.text.getColumnCount(targetLine))
        editor.setSelection(targetLine, targetCol, true)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )

                enclosingPath.forEach { sym ->
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(horizontal = 2.dp)
                            .size(14.dp),
                        tint = MaterialTheme.colorScheme.outline
                    )
                    Row(
                        modifier = Modifier
                            .clickable { jumpToSymbol(sym) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SymbolKindIcon(
                            kind = sym.kind,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = sym.name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }

            IconButton(
                onClick = {
                    showOutlineDialog = true
                    val currentLsp = lspEditor ?: LspProjects.findActiveEditor(editor)
                    if (currentLsp != null && symbols.isEmpty()) {
                        currentLsp.coroutineScope.launchIfActive {
                            refreshSymbols()
                        }
                    }
                },
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Toc,
                    contentDescription = "Document Outline",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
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
            onDismissRequest = { showOutlineDialog = false }
        )
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchIfActive(block: suspend () -> Unit) {
    kotlinx.coroutines.CoroutineScope(coroutineContext).launch(kotlinx.coroutines.Dispatchers.IO) {
        try {
            block()
        } catch (_: Throwable) {
        }
    }
}

fun findEnclosingSymbolPath(
    symbols: List<LspDocumentSymbolItem>,
    line: Int,
    character: Int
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
    FIELDS("Fields")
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
    val containerName: String? = null
)

private fun LspDocumentSymbolItem.flattenHierarchy(
    depth: Int = 0,
    containerName: String? = null
): List<OutlineEntry> {
    val list = mutableListOf(OutlineEntry(this, depth, containerName))
    children.forEach { child ->
        list.addAll(child.flattenHierarchy(depth + 1, this.name))
    }
    return list
}



private fun buildHighlightedName(
    text: String,
    query: String,
    highlightColor: Color
): AnnotatedString {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return AnnotatedString(text)
    val index = text.indexOf(trimmed, ignoreCase = true)
    if (index < 0) return AnnotatedString(text)

    return buildAnnotatedString {
        if (index > 0) {
            append(text.substring(0, index))
        }
        withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.Bold)) {
            append(text.substring(index, index + trimmed.length))
        }
        if (index + trimmed.length < text.length) {
            append(text.substring(index + trimmed.length))
        }
    }
}

@Composable
private fun ScopeFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun DocumentOutlineDialog(
    fileName: String,
    symbols: List<LspDocumentSymbolItem>,
    onSelectSymbol: (LspDocumentSymbolItem) -> Unit,
    onDismissRequest: () -> Unit
) {
    var searchFilter by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf(SymbolFilterGroup.ALL) }
    var sortAlphabetically by remember { mutableStateOf(false) }

    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(120.milliseconds)
        runCatching { focusRequester.requestFocus() }
    }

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

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest
                )
                .padding(top = 4.dp, start = 8.dp, end = 8.dp, bottom = 8.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 440.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 4.dp,
                shadowElevation = 14.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Header & Search Input
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        TextField(
                            value = searchFilter,
                            onValueChange = { searchFilter = it },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester),
                            placeholder = {
                                Text(
                                    text = "Filter symbols in $fileName...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = {
                                if (searchFilter.isNotEmpty()) {
                                    IconButton(
                                        onClick = { searchFilter = "" },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Clear,
                                            contentDescription = "Clear",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Medium
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    if (filtered.isNotEmpty()) {
                                        onSelectSymbol(filtered.first().item)
                                    }
                                }
                            ),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                disabledIndicatorColor = Color.Transparent
                            )
                        )

                        IconButton(
                            onClick = onDismissRequest,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                        thickness = 0.5.dp
                    )

                    // Scope & Sort Filter Toolbar Strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ScopeFilterChip(
                                label = "All (${flattened.size})",
                                selected = selectedGroup == SymbolFilterGroup.ALL,
                                onClick = { selectedGroup = SymbolFilterGroup.ALL }
                            )
                            if (classCount > 0) {
                                ScopeFilterChip(
                                    label = "Classes ($classCount)",
                                    selected = selectedGroup == SymbolFilterGroup.CLASSES,
                                    onClick = { selectedGroup = SymbolFilterGroup.CLASSES }
                                )
                            }
                            if (methodCount > 0) {
                                ScopeFilterChip(
                                    label = "Methods ($methodCount)",
                                    selected = selectedGroup == SymbolFilterGroup.METHODS,
                                    onClick = { selectedGroup = SymbolFilterGroup.METHODS }
                                )
                            }
                            if (fieldCount > 0) {
                                ScopeFilterChip(
                                    label = "Fields ($fieldCount)",
                                    selected = selectedGroup == SymbolFilterGroup.FIELDS,
                                    onClick = { selectedGroup = SymbolFilterGroup.FIELDS }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (sortAlphabetically) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
                            contentColor = if (sortAlphabetically) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { sortAlphabetically = !sortAlphabetically }
                        ) {
                            Text(
                                text = if (sortAlphabetically) "A-Z" else "Ln",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                        thickness = 0.5.dp
                    )

                    // Results List or Empty State
                    if (filtered.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (symbols.isEmpty()) Icons.AutoMirrored.Filled.Toc else Icons.Default.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(32.dp),
                                    tint = MaterialTheme.colorScheme.outlineVariant
                                )
                                Text(
                                    text = if (symbols.isEmpty()) "No symbols available" else "No matching symbols",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (symbols.isEmpty()) {
                                        "The language server has not indexed symbols for this file."
                                    } else {
                                        "No symbols match the current filter or scope."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            val isSearching = searchFilter.isNotBlank() || sortAlphabetically
                            items(
                                items = filtered,
                                key = { "${it.item.name}:${it.item.range.start.line}:${it.item.range.start.character}:${it.depth}" },
                                contentType = { it.item.kind.name }
                            ) { entry ->
                                OutlineEntryRow(
                                    entry = entry,
                                    isSearching = isSearching,
                                    searchFilter = searchFilter,
                                    onSelectSymbol = onSelectSymbol
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OutlineEntryRow(
    entry: OutlineEntry,
    isSearching: Boolean,
    searchFilter: String,
    onSelectSymbol: (LspDocumentSymbolItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val indentPadding = if (!isSearching) (entry.depth * 14).dp else 0.dp
    val primaryColor = MaterialTheme.colorScheme.primary

    val highlightedName = remember(entry.item.name, searchFilter, primaryColor) {
        buildHighlightedName(
            text = entry.item.name,
            query = searchFilter,
            highlightColor = primaryColor
        )
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable { onSelectSymbol(entry.item) },
        color = Color.Transparent,
        shape = RoundedCornerShape(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 8.dp + indentPadding,
                    end = 8.dp,
                    top = 6.dp,
                    bottom = 6.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SymbolKindBadge(kind = entry.item.kind)

            Spacer(modifier = Modifier.width(8.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isSearching && !entry.containerName.isNullOrBlank()) {
                        Text(
                            text = "${entry.containerName} › ",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            maxLines = 1
                        )
                    }

                    Text(
                        text = highlightedName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                entry.item.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = "Ln ${entry.item.selectionRange.start.line + 1}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
