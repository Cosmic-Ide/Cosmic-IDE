package org.cosmicide.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.IntegrationInstructions
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rosemoe.sora.widget.CodeEditor
import kotlinx.coroutines.delay
import org.cosmicide.editor.lsp.LspNavTarget
import org.cosmicide.editor.lsp.LspNavigationService
import org.cosmicide.editor.lsp.LspProjects
import org.cosmicide.editor.lsp.LspWorkspaceSymbolItem
import org.cosmicide.project.Project
import org.eclipse.lsp4j.SymbolKind
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun WorkspaceSymbolSearchView(
    project: Project,
    activeEditor: CodeEditor?,
    onNavigate: (LspNavTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<LspWorkspaceSymbolItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }

    val lspEditor = remember(activeEditor, project.root.absolutePath) {
        LspProjects.findActiveEditor(activeEditor)
    }

    LaunchedEffect(query, lspEditor) {
        if (lspEditor == null) {
            results = emptyList()
            isLoading = false
            return@LaunchedEffect
        }
        val trimmed = query.trim()
        delay(if (trimmed.isEmpty()) 100.milliseconds else 250.milliseconds)
        isLoading = true
        try {
            results = LspNavigationService.queryWorkspaceSymbols(lspEditor, trimmed)
        } catch (_: Throwable) {
            results = emptyList()
        } finally {
            isLoading = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
    ) {
        TextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            placeholder = {
                Text(
                    text = "Search workspace symbols...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "Search",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = "Clear",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f),
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent
            )
        )

        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 40.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
            }
            results.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 40.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Text(
                        text = if (query.trim().isEmpty()) {
                            "No workspace symbols reported by language server"
                        } else {
                            "No symbols found matching \"$query\""
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(
                        items = results,
                        key = { "${it.target.locationKey}#${it.name}" },
                        contentType = { it.kind.name }
                    ) { item ->
                        WorkspaceSymbolRow(
                            item = item,
                            onClick = { onNavigate(item.target) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun WorkspaceSymbolRow(
    item: LspWorkspaceSymbolItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SymbolKindBadge(kind = item.kind)
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val locationDesc = remember(item.containerName, item.target.fileName, item.target.lineNumber) {
                buildString {
                    if (!item.containerName.isNullOrBlank()) {
                        append(item.containerName)
                        append(" • ")
                    }
                    append(item.target.fileName)
                    append(":")
                    append(item.target.lineNumber)
                }
            }
            Text(
                text = locationDesc,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
fun symbolKindColor(kind: SymbolKind): Color {
    return when (kind) {
        SymbolKind.Class, SymbolKind.Struct -> MaterialTheme.colorScheme.primary
        SymbolKind.Interface -> MaterialTheme.colorScheme.primary
        SymbolKind.Function, SymbolKind.Method, SymbolKind.Constructor -> MaterialTheme.colorScheme.tertiary
        SymbolKind.Variable, SymbolKind.Field, SymbolKind.Property -> MaterialTheme.colorScheme.secondary
        SymbolKind.Constant -> MaterialTheme.colorScheme.error
        SymbolKind.Enum, SymbolKind.EnumMember -> MaterialTheme.colorScheme.tertiary
        SymbolKind.Package, SymbolKind.Namespace, SymbolKind.Module -> MaterialTheme.colorScheme.outline
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

@Composable
fun SymbolKindIcon(
    kind: SymbolKind,
    modifier: Modifier = Modifier,
    tint: Color = symbolKindColor(kind)
) {
    val icon = when (kind) {
        SymbolKind.Function, SymbolKind.Method, SymbolKind.Constructor -> Icons.Rounded.Functions
        SymbolKind.Class, SymbolKind.Struct -> Icons.Rounded.Code
        SymbolKind.Interface -> Icons.Rounded.IntegrationInstructions
        SymbolKind.Variable, SymbolKind.Field, SymbolKind.Property -> Icons.Rounded.DataObject
        SymbolKind.Constant -> Icons.Rounded.Key
        SymbolKind.Enum, SymbolKind.EnumMember -> Icons.AutoMirrored.Rounded.FormatListBulleted
        SymbolKind.Package, SymbolKind.Namespace, SymbolKind.Module -> Icons.Default.Folder
        else -> Icons.Rounded.Category
    }
    Icon(
        imageVector = icon,
        contentDescription = kind.name,
        modifier = modifier,
        tint = tint
    )
}

@Composable
fun SymbolKindBadge(
    kind: SymbolKind,
    modifier: Modifier = Modifier
) {
    val containerColor = when (kind) {
        SymbolKind.Class, SymbolKind.Struct -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        SymbolKind.Interface -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        SymbolKind.Function, SymbolKind.Method, SymbolKind.Constructor -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f)
        SymbolKind.Variable, SymbolKind.Field, SymbolKind.Property -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
        SymbolKind.Constant -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
        SymbolKind.Enum, SymbolKind.EnumMember -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
        SymbolKind.Package, SymbolKind.Namespace, SymbolKind.Module -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = symbolKindColor(kind)

    Surface(
        modifier = modifier.size(24.dp),
        shape = RoundedCornerShape(6.dp),
        color = containerColor
    ) {
        Box(contentAlignment = Alignment.Center) {
            SymbolKindIcon(
                kind = kind,
                modifier = Modifier.size(15.dp),
                tint = contentColor
            )
        }
    }
}
