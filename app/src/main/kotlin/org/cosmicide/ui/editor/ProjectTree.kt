/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.cascade.CascadeDropdownMenu
import org.cosmicide.ui.components.AppDialog
import org.cosmicide.ui.components.EmptyStateView
import org.cosmicide.ui.components.LoadingStateView
import org.cosmicide.ui.components.SearchInputBar
import java.io.File

internal sealed class TreeDialogState {
    data class Create(val parent: File, val type: CreateType) : TreeDialogState()
    data class Rename(val target: File) : TreeDialogState()
    data class Delete(val target: File) : TreeDialogState()

    enum class CreateType(val title: String, val suffix: String = "") {
        KOTLIN_CLASS("Create Kotlin Class", ".kt"),
        JAVA_CLASS("Create Java Class", ".java"),
        FOLDER("Create Folder"),
        FILE("Create File"),
    }
}

@Immutable
private data class TreeRowEntry(
    val file: File,
    val depth: Int,
    val isDirectory: Boolean,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ProjectTreeView(
    rootDir: File,
    onFileClick: (File) -> Unit,
    onExecuteFile: (File) -> Unit,
    activeFile: File? = null,
    onFileCreated: (File) -> Unit = {},
    onFileRenamed: (oldFile: File, newFile: File) -> Unit = { _, _ -> },
    onFileDeleted: (File) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val fileOperations = remember(rootDir.absolutePath) {
        ProjectTreeFileOperations(rootDir)
    }
    var expandedDirs by remember(rootDir.absolutePath) { mutableStateOf(setOf(rootDir)) }
    var showFilter by remember { mutableStateOf(false) }
    var filterQuery by remember { mutableStateOf("") }
    var pendingRevealPath by remember { mutableStateOf<String?>(null) }

    var contextMenuFile by remember { mutableStateOf<File?>(null) }
    var activeDialog by remember { mutableStateOf<TreeDialogState?>(null) }
    var operationError by remember { mutableStateOf<String?>(null) }
    var treeTrigger by remember { mutableIntStateOf(0) }
    var treeItems by remember(rootDir.absolutePath) { mutableStateOf<List<TreeRowEntry>>(emptyList()) }
    var isInitialLoading by remember(rootDir.absolutePath) { mutableStateOf(true) }

    fun <T> runMutation(operation: () -> T, onSuccess: (T) -> Unit = {}) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching(operation)
            }
            result.onSuccess { value ->
                treeTrigger++
                activeDialog = null
                onSuccess(value)
            }.onFailure { failure ->
                operationError = failure.message ?: "Project operation failed"
            }
        }
    }

    val toggleExpand: (File) -> Unit = { dir ->
        if (expandedDirs.contains(dir)) {
            expandedDirs = expandedDirs - dir
        } else {
            scope.launch {
                val toExpand = withContext(Dispatchers.IO) {
                    val acc = mutableSetOf(dir)
                    var current = dir
                    while (true) {
                        val kids = current.listFiles()
                        if (kids != null && kids.size == 1 && kids[0].isDirectory) {
                            current = kids[0]
                            acc.add(current)
                        } else {
                            break
                        }
                    }
                    acc
                }
                expandedDirs = expandedDirs + toExpand
            }
        }
    }

    val revealActiveFile: () -> Unit = {
        activeFile?.let { target ->
            scope.launch {
                val ancestors = withContext(Dispatchers.IO) {
                    val rootCanonical = runCatching { rootDir.canonicalFile }.getOrDefault(rootDir)
                    val acc = mutableSetOf<File>(rootDir)
                    var cursor = target.parentFile
                    while (cursor != null) {
                        acc.add(cursor)
                        if (runCatching { cursor.canonicalFile }.getOrDefault(cursor) == rootCanonical) {
                            break
                        }
                        cursor = cursor.parentFile
                    }
                    acc
                }
                expandedDirs = expandedDirs + ancestors
                pendingRevealPath = target.absolutePath
            }
        }
    }

    LaunchedEffect(rootDir.absolutePath, expandedDirs, filterQuery, treeTrigger) {
        val query = filterQuery.trim()
        val computed = withContext(Dispatchers.IO) {
            if (query.isEmpty()) {
                buildExpandedTree(rootDir, expandedDirs)
            } else {
                buildFilteredTree(rootDir, query)
            }
        }
        treeItems = computed
        isInitialLoading = false

        val reveal = pendingRevealPath
        if (reveal != null) {
            val idx = computed.indexOfFirst { it.file.absolutePath == reveal }
            if (idx >= 0) {
                listState.animateScrollToItem(idx)
            }
            pendingRevealPath = null
        }
    }

    val creationParentDir = remember(activeFile?.absolutePath, rootDir.absolutePath) {
        val parent = activeFile?.parentFile
        if (parent != null && parent.toPath().normalize().startsWith(rootDir.toPath().normalize())) {
            parent
        } else {
            rootDir
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Explorer header action bar (all 48dp touch targets)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            IconButton(
                onClick = {
                    activeDialog = TreeDialogState.Create(creationParentDir, TreeDialogState.CreateType.FILE)
                },
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.NoteAdd,
                    contentDescription = "New File",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = {
                    activeDialog = TreeDialogState.Create(creationParentDir, TreeDialogState.CreateType.FOLDER)
                },
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CreateNewFolder,
                    contentDescription = "New Folder",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (activeFile != null) {
                IconButton(
                    onClick = revealActiveFile,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = "Reveal Active File",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(
                onClick = { expandedDirs = setOf(rootDir) },
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.UnfoldLess,
                    contentDescription = "Collapse All Folders",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = {
                    showFilter = !showFilter
                    if (!showFilter) filterQuery = ""
                },
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FilterList,
                    contentDescription = "Filter Files",
                    tint = if (showFilter || filterQuery.isNotEmpty()) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }

        AnimatedVisibility(visible = showFilter) {
            SearchInputBar(
                query = filterQuery,
                onQueryChange = { filterQuery = it },
                placeholder = "Filter project files…",
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        when {
            isInitialLoading -> {
                LoadingStateView(message = "Loading project files…")
            }

            treeItems.isEmpty() -> {
                EmptyStateView(
                    icon = Icons.Rounded.Folder,
                    title = if (filterQuery.isNotBlank()) "No matching files" else "Empty folder",
                    message = if (filterQuery.isNotBlank()) {
                        "No files or folders match \"$filterQuery\"."
                    } else {
                        "Create a new file or folder to get started."
                    },
                    actionLabel = if (filterQuery.isNotBlank()) "Clear filter" else "New File",
                    onAction = {
                        if (filterQuery.isNotBlank()) {
                            filterQuery = ""
                        } else {
                            activeDialog = TreeDialogState.Create(rootDir, TreeDialogState.CreateType.FILE)
                        }
                    },
                )
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 4.dp, horizontal = 6.dp),
                ) {
                    items(
                        items = treeItems,
                        key = { it.file.absolutePath },
                        contentType = { if (it.isDirectory) "dir" else "file" },
                    ) { entry ->
                        val file = entry.file
                        val isExpanded = expandedDirs.contains(file)
                        val isActive = activeFile != null && file.absolutePath == activeFile.absolutePath

                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(MaterialTheme.shapes.medium)
                                    .combinedClickable(
                                        onClick = {
                                            if (entry.isDirectory) toggleExpand(file) else onFileClick(file)
                                        },
                                        onLongClick = { contextMenuFile = file },
                                    ),
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    Color.Transparent
                                },
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp, horizontal = 10.dp)
                                        .padding(start = (entry.depth * 14).dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (entry.isDirectory) {
                                        Icon(
                                            imageVector = if (isExpanded) {
                                                Icons.Default.KeyboardArrowDown
                                            } else {
                                                Icons.AutoMirrored.Filled.KeyboardArrowRight
                                            },
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    } else {
                                        Spacer(modifier = Modifier.width(18.dp))
                                    }

                                    Spacer(modifier = Modifier.width(6.dp))

                                    val (fileIcon, fileTint) = resolveTreeItemIcon(file, entry.isDirectory, isExpanded)
                                    Icon(
                                        imageVector = fileIcon,
                                        contentDescription = null,
                                        tint = if (isActive) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            fileTint
                                        },
                                        modifier = Modifier.size(20.dp),
                                    )

                                    Spacer(modifier = Modifier.width(10.dp))

                                    Text(
                                        text = file.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isActive) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            if (contextMenuFile == file) {
                                CascadeDropdownMenu(
                                    expanded = true,
                                    onDismissRequest = { contextMenuFile = null },
                                ) {
                                    if (entry.isDirectory) {
                                        DropdownMenuItem(text = { Text("New…") }, children = {
                                            DropdownMenuItem(text = { Text("Kotlin Class") }, onClick = {
                                                activeDialog = TreeDialogState.Create(
                                                    file,
                                                    TreeDialogState.CreateType.KOTLIN_CLASS,
                                                )
                                                contextMenuFile = null
                                            })
                                            DropdownMenuItem(text = { Text("Java Class") }, onClick = {
                                                activeDialog = TreeDialogState.Create(
                                                    file,
                                                    TreeDialogState.CreateType.JAVA_CLASS,
                                                )
                                                contextMenuFile = null
                                            })
                                            HorizontalDivider()
                                            DropdownMenuItem(text = { Text("Folder") }, onClick = {
                                                activeDialog = TreeDialogState.Create(
                                                    file,
                                                    TreeDialogState.CreateType.FOLDER,
                                                )
                                                contextMenuFile = null
                                            })
                                            DropdownMenuItem(text = { Text("File") }, onClick = {
                                                activeDialog = TreeDialogState.Create(
                                                    file,
                                                    TreeDialogState.CreateType.FILE,
                                                )
                                                contextMenuFile = null
                                            })
                                        })
                                    } else {
                                        if (file.extension == "kt" || file.extension == "java") {
                                            DropdownMenuItem(
                                                text = { Text("Execute") },
                                                leadingIcon = {
                                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                                },
                                                onClick = {
                                                    onExecuteFile(file)
                                                    contextMenuFile = null
                                                },
                                            )
                                        }
                                        DropdownMenuItem(text = { Text("Open External") }, onClick = {
                                            runCatching {
                                                val mimeType = MimeTypeMap.getSingleton()
                                                    .getMimeTypeFromExtension(file.extension)
                                                val uri = FileProvider.getUriForFile(
                                                    context,
                                                    "${context.packageName}.fileprovider",
                                                    file,
                                                )
                                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                                    setDataAndType(uri, mimeType)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(Intent.createChooser(intent, "Open with"))
                                            }
                                            contextMenuFile = null
                                        })
                                    }

                                    HorizontalDivider()

                                    DropdownMenuItem(
                                        text = { Text("Rename") },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.DriveFileRenameOutline, contentDescription = null)
                                        },
                                        onClick = {
                                            activeDialog = TreeDialogState.Rename(file)
                                            contextMenuFile = null
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Duplicate") },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                                        },
                                        onClick = {
                                            contextMenuFile = null
                                            runMutation(
                                                operation = { fileOperations.duplicate(file) },
                                                onSuccess = { duplicated ->
                                                    if (duplicated.isFile) {
                                                        onFileCreated(duplicated)
                                                    }
                                                },
                                            )
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text("Delete", color = MaterialTheme.colorScheme.error)
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.Delete,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            activeDialog = TreeDialogState.Delete(file)
                                            contextMenuFile = null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    when (val state = activeDialog) {
        is TreeDialogState.Create -> {
            TreeInputDialog(
                title = state.type.title,
                initialValue = "",
                suffix = state.type.suffix,
                onDismiss = { activeDialog = null },
                onConfirm = { name ->
                    runMutation(
                        operation = {
                            when (state.type) {
                                TreeDialogState.CreateType.KOTLIN_CLASS -> {
                                    val pkg = fileOperations.inferPackageName(state.parent)
                                    fileOperations.createWithTemplate(
                                        parentDirectory = state.parent,
                                        name = name,
                                        suffix = state.type.suffix,
                                        templateContent = ProjectTreeFileOperations.kotlinClassTemplate(name, pkg),
                                    )
                                }
                                TreeDialogState.CreateType.JAVA_CLASS -> {
                                    val pkg = fileOperations.inferPackageName(state.parent)
                                    fileOperations.createWithTemplate(
                                        parentDirectory = state.parent,
                                        name = name,
                                        suffix = state.type.suffix,
                                        templateContent = ProjectTreeFileOperations.javaClassTemplate(name, pkg),
                                    )
                                }
                                else -> fileOperations.create(
                                    parentDirectory = state.parent,
                                    name = name,
                                    suffix = state.type.suffix,
                                    directory = state.type == TreeDialogState.CreateType.FOLDER,
                                )
                            }
                        },
                        onSuccess = { created ->
                            if (state.parent.isDirectory && !expandedDirs.contains(state.parent)) {
                                expandedDirs = expandedDirs + state.parent
                            }
                            if (created.isFile) {
                                onFileCreated(created)
                            }
                        },
                    )
                },
            )
        }

        is TreeDialogState.Rename -> {
            TreeInputDialog(
                title = "Rename",
                initialValue = state.target.name,
                onDismiss = { activeDialog = null },
                onConfirm = { name ->
                    runMutation(
                        operation = { fileOperations.rename(state.target, name) },
                        onSuccess = { renamed ->
                            onFileRenamed(state.target, renamed)
                        },
                    )
                },
            )
        }

        is TreeDialogState.Delete -> {
            AppDialog(
                title = "Delete ${if (state.target.isDirectory) "Folder" else "File"}?",
                icon = Icons.Rounded.DeleteForever,
                onDismissRequest = { activeDialog = null },
                confirmLabel = "Delete",
                destructive = true,
                onConfirm = {
                    val deletedTarget = state.target
                    runMutation(
                        operation = { fileOperations.delete(deletedTarget) },
                        onSuccess = { onFileDeleted(deletedTarget) },
                    )
                },
                dismissLabel = "Cancel",
                onDismissClick = { activeDialog = null },
            ) {
                Text(
                    text = "Are you sure you want to permanently delete \"${state.target.name}\"?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        null -> {}
    }

    operationError?.let { message ->
        AppDialog(
            title = "Project operation failed",
            onDismissRequest = { operationError = null },
            confirmLabel = "OK",
            onConfirm = { operationError = null },
            dismissLabel = null,
            onDismissClick = null,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

private fun buildExpandedTree(rootDir: File, expandedDirs: Set<File>): List<TreeRowEntry> {
    val list = mutableListOf<TreeRowEntry>()
    fun traverse(dir: File, depth: Int) {
        val children = dir.listFiles()
            ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            ?: return
        for (child in children) {
            val isDir = child.isDirectory
            list.add(TreeRowEntry(child, depth, isDir))
            if (isDir && expandedDirs.contains(child)) {
                traverse(child, depth + 1)
            }
        }
    }
    traverse(rootDir, 0)
    return list
}

private val FILTER_IGNORED_DIRS = setOf(".git", ".gradle", "build", ".idea", "node_modules")

private fun buildFilteredTree(rootDir: File, query: String): List<TreeRowEntry> {
    val results = mutableListOf<TreeRowEntry>()
    fun walk(dir: File) {
        if (results.size >= 300) return
        val children = dir.listFiles()
            ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            ?: return
        for (child in children) {
            if (results.size >= 300) return
            val isDir = child.isDirectory
            if (isDir && child.name in FILTER_IGNORED_DIRS) continue
            if (child.name.contains(query, ignoreCase = true)) {
                results.add(TreeRowEntry(child, 0, isDir))
            }
            if (isDir) {
                walk(child)
            }
        }
    }
    walk(rootDir)
    return results
}

@Composable
private fun resolveTreeItemIcon(
    file: File,
    isDirectory: Boolean,
    isExpanded: Boolean,
): Pair<ImageVector, Color> {
    if (isDirectory) {
        return (if (isExpanded) Icons.Rounded.FolderOpen else Icons.Rounded.Folder) to
            MaterialTheme.colorScheme.primary
    }
    return when (file.extension.lowercase()) {
        "kt", "kts", "java", "scala", "py", "rs", "go", "c", "cpp", "h", "hpp", "js", "ts", "tsx", "jsx", "cs", "lua" ->
            Icons.Rounded.Code to MaterialTheme.colorScheme.primary
        "json", "yaml", "yml", "toml", "xml", "html", "css" ->
            Icons.Rounded.DataObject to MaterialTheme.colorScheme.tertiary
        "gradle", "properties", "cfg", "ini", "pro" ->
            Icons.Rounded.Settings to MaterialTheme.colorScheme.secondary
        "sh", "bash", "zsh" ->
            Icons.Rounded.Terminal to MaterialTheme.colorScheme.tertiary
        "png", "jpg", "jpeg", "webp", "svg", "gif", "ico" ->
            Icons.Rounded.Image to MaterialTheme.colorScheme.secondary
        else ->
            Icons.Rounded.Description to MaterialTheme.colorScheme.onSurfaceVariant
    }
}

@Composable
internal fun TreeInputDialog(
    title: String,
    initialValue: String,
    suffix: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    val trimmed = text.trim()
    val validationError = when {
        trimmed.isEmpty() -> null
        trimmed == "." || trimmed == ".." -> "Invalid file name"
        '/' in trimmed || '\\' in trimmed -> "Name cannot contain path separators"
        else -> null
    }
    val canConfirm = trimmed.isNotEmpty() && validationError == null

    AppDialog(
        title = title,
        onDismissRequest = onDismiss,
        confirmLabel = "Confirm",
        confirmEnabled = canConfirm,
        onConfirm = { if (canConfirm) onConfirm(trimmed) },
        dismissLabel = "Cancel",
        onDismissClick = onDismiss,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Name") },
            shape = MaterialTheme.shapes.medium,
            isError = validationError != null,
            supportingText = validationError?.let { { Text(it) } },
            suffix = if (suffix.isNotEmpty()) {
                { Text(suffix) }
            } else {
                null
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
