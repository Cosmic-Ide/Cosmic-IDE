package org.cosmicide.ui.settings.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FormatPaint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import kotlinx.coroutines.launch
import me.saket.cascade.CascadeDropdownMenu
import org.cosmicide.plugin.PluginRepositoryEntry
import org.cosmicide.plugin.api.PluginHandle
import org.cosmicide.plugin.api.PluginSetupAction
import org.cosmicide.plugin.getMarketplaceWebUrl
import org.cosmicide.plugin.getPluginWebUrl
import org.cosmicide.ui.plugin.DeeplinkInstallRequest
import org.cosmicide.ui.plugin.PluginDeeplinkInstallDialog
import org.cosmicide.util.CustomTabUtil
import java.util.Locale

@Composable
internal fun PluginMarketplaceSection(
    repository: ExtensionsSettingsRepository,
    refreshVersion: Int,
    onChanged: () -> Unit,
    onRunSetupInTerminal: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val installed = remember(refreshVersion) {
        repository.installedPlugins().associateBy { it.descriptor.id }
    }
    var available by remember { mutableStateOf<List<PluginRepositoryEntry>?>(null) }
    val context = LocalContext.current
    val toolbarColor = MaterialTheme.colorScheme.surface.toArgb()
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var showInstalledOnly by remember { mutableStateOf(false) }
    var filterOnlyUpdates by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var operatingPluginId by remember { mutableStateOf<String?>(null) }
    var selectedPlugin by remember { mutableStateOf<PluginRepositoryEntry?>(null) }
    var pendingSetup by remember { mutableStateOf<PendingPluginSetup?>(null) }
    var pendingUninstall by remember { mutableStateOf<PluginRepositoryEntry?>(null) }
    var editRepository by remember { mutableStateOf(false) }
    var showLicenseDialog by remember { mutableStateOf(false) }
    var manualLicenseInput by remember { mutableStateOf("") }
    var activeDeeplinkRequest by remember { mutableStateOf<DeeplinkInstallRequest?>(null) }

    val categories = remember(available) {
        available.orEmpty().map { it.category }.filter { it.isNotBlank() }.distinct().sorted()
    }

    fun refresh() {
        available = null
        errorMessage = null
        scope.launch {
            runCatching { repository.availablePlugins() }
                .onSuccess { available = it }
                .onFailure {
                    available = emptyList()
                    errorMessage = it.message ?: "Could not load the plugin repository"
                }
        }
    }

    fun install(plugin: PluginRepositoryEntry) {
        operatingPluginId = plugin.id
        errorMessage = null
        scope.launch {
            runCatching { repository.installPlugin(plugin) }
                .onSuccess { result ->
                    if (result.setupActions.isNotEmpty()) {
                        pendingSetup = PendingPluginSetup(plugin.name, result.setupActions)
                    }
                    onChanged()
                }
                .onFailure {
                    errorMessage = it.message ?: "Could not install ${plugin.name}"
                }
            operatingPluginId = null
        }
    }

    fun uninstall(plugin: PluginRepositoryEntry) {
        operatingPluginId = plugin.id
        errorMessage = null
        scope.launch {
            runCatching { repository.uninstallPlugin(plugin.id) }
                .onSuccess {
                    selectedPlugin = null
                    onChanged()
                }
                .onFailure {
                    errorMessage = it.message ?: "Could not uninstall ${plugin.name}"
                }
            operatingPluginId = null
        }
    }

    LaunchedEffect(refreshVersion, repository.pluginRepository()) {
        refresh()
    }

    val normalizedQuery = query.trim()
    val visiblePlugins = available.orEmpty().filter { plugin ->
        val isInstalled = plugin.id in installed
        val matchesFilter = when {
            showInstalledOnly && filterOnlyUpdates -> {
                val inst = installed[plugin.id]
                inst != null && (inst.descriptor.version != plugin.version)
            }
            showInstalledOnly -> isInstalled
            else -> true
        }
        val matchesCategory = showInstalledOnly || selectedCategory == null ||
            plugin.category.equals(selectedCategory, ignoreCase = true)
        val matchesQuery = normalizedQuery.isEmpty() || listOf(
            plugin.name,
            plugin.author,
            plugin.id,
            plugin.category,
            plugin.shortDescription,
            plugin.detailedDescription
        ).any { it.contains(normalizedQuery, ignoreCase = true) }

        matchesFilter && matchesCategory && matchesQuery
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Unified Expressive Search Bar
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            shape = MaterialTheme.shapes.extraExtraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            "Search extensions…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    androidx.compose.foundation.text.BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary)
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { query = "" },
                        modifier = Modifier.size(36.dp),
                        shapes = IconButtonDefaults.shapes()
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Box {
                    var menuExpanded by remember { mutableStateOf(false) }
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(36.dp),
                        shapes = IconButtonDefaults.shapes()
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "Marketplace options",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    CascadeDropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Refresh marketplace",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            enabled = available != null,
                            onClick = {
                                menuExpanded = false
                                refresh()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Open web store",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                val webUrl = getMarketplaceWebUrl(repository.pluginRepository())
                                CustomTabUtil.openUrl(context, webUrl, toolbarColor)
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Install via license key",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Key,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                showLicenseDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Marketplace repository",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Settings,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                editRepository = true
                            }
                        )
                    }
                }
            }
        }

        // Streamlined Single-Row Filter Strip
        val installedCount = available.orEmpty().count { it.id in installed }
        val updateCount = available.orEmpty().count { plugin ->
            val inst = installed[plugin.id]
            inst != null && (inst.descriptor.version != plugin.version)
        }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                FilterChip(
                    selected = !showInstalledOnly && selectedCategory == null,
                    onClick = {
                        showInstalledOnly = false
                        filterOnlyUpdates = false
                        selectedCategory = null
                    },
                    shapes = FilterChipDefaults.shapes(),
                    label = { Text("All", style = MaterialTheme.typography.labelMedium) }
                )
            }
            item {
                FilterChip(
                    selected = showInstalledOnly && !filterOnlyUpdates,
                    onClick = {
                        showInstalledOnly = !showInstalledOnly || filterOnlyUpdates
                        filterOnlyUpdates = false
                        selectedCategory = null
                    },
                    shapes = FilterChipDefaults.shapes(),
                    leadingIcon = {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                    },
                    label = {
                        Text(
                            if (installedCount > 0) "Installed ($installedCount)" else "Installed",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                )
            }
            if (updateCount > 0) {
                item {
                    FilterChip(
                        selected = showInstalledOnly && filterOnlyUpdates,
                        onClick = {
                            showInstalledOnly = true
                            filterOnlyUpdates = true
                            selectedCategory = null
                        },
                        shapes = FilterChipDefaults.shapes(),
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = {
                            Text(
                                "Updates ($updateCount)",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    )
                }
            }
            items(categories) { cat ->
                FilterChip(
                    selected = !showInstalledOnly && selectedCategory.equals(cat, ignoreCase = true),
                    onClick = {
                        showInstalledOnly = false
                        filterOnlyUpdates = false
                        selectedCategory = if (selectedCategory.equals(cat, ignoreCase = true)) null else cat
                    },
                    shapes = FilterChipDefaults.shapes(),
                    label = { Text(cat, style = MaterialTheme.typography.labelMedium) }
                )
            }
        }

        when {
            available == null -> MarketplaceLoading()
            errorMessage != null && available.orEmpty().isEmpty() -> MarketplaceError(
                message = errorMessage.orEmpty(),
                onRetry = ::refresh
            )

            visiblePlugins.isEmpty() -> MarketplaceEmpty(
                title = when {
                    query.isNotBlank() -> "No matching extensions"
                    showInstalledOnly && filterOnlyUpdates -> "All extensions up to date"
                    showInstalledOnly -> "No extensions installed"
                    else -> "No extensions published"
                },
                message = when {
                    query.isNotBlank() -> "Try searching with different keywords or clear the search query."
                    showInstalledOnly && filterOnlyUpdates -> "Every installed extension is running its latest version."
                    showInstalledOnly -> "Browse the Explore tab to find language servers, themes, and tools."
                    else -> "No extensions are currently published in this marketplace repository."
                },
                actionLabel = when {
                    query.isNotBlank() -> "Clear search"
                    showInstalledOnly && !filterOnlyUpdates -> "Discover extensions"
                    else -> null
                },
                onAction = when {
                    query.isNotBlank() -> {
                        { query = "" }
                    }
                    showInstalledOnly && !filterOnlyUpdates -> {
                        {
                            showInstalledOnly = false
                            selectedCategory = null
                        }
                    }
                    else -> null
                }
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                errorMessage?.let { message ->
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                        ) {
                            Text(
                                text = message,
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
                itemsIndexed(visiblePlugins, key = { _, plugin -> plugin.id }) { index, plugin ->
                    PluginSegmentedItem(
                        plugin = plugin,
                        index = index,
                        totalCount = visiblePlugins.size,
                        installedPlugin = installed[plugin.id],
                        isOperating = operatingPluginId == plugin.id,
                        onInstall = { install(plugin) },
                        onClick = { selectedPlugin = plugin }
                    )
                }
            }
        }
    }

    selectedPlugin?.let { plugin ->
        PluginDetailsSheet(
            plugin = plugin,
            installedPlugin = installed[plugin.id],
            installedMap = installed,
            repositoryUrl = repository.pluginRepository(),
            operating = operatingPluginId == plugin.id,
            onDismiss = { selectedPlugin = null },
            onInstall = { install(plugin) },
            onUninstall = { pendingUninstall = plugin },
            onEnterLicense = { showLicenseDialog = true },
            onRunSetup = installed[plugin.id]?.setupActions
                ?.takeIf(List<PluginSetupAction>::isNotEmpty)
                ?.let { actions ->
                    { pendingSetup = PendingPluginSetup(plugin.name, actions) }
                }
        )
    }

    pendingUninstall?.let { plugin ->
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { Text("Uninstall ${plugin.name}?") },
            text = {
                Text(
                    "The extension and its downloaded runtime files will be removed from Cosmic IDE.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            shape = MaterialTheme.shapes.extraLarge,
            confirmButton = {
                Button(
                    onClick = {
                        pendingUninstall = null
                        uninstall(plugin)
                    },
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Uninstall")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingUninstall = null },
                    shapes = ButtonDefaults.shapes()
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    pendingSetup?.let { setup ->
        PluginSetupDialog(
            setup = setup,
            onDismiss = { pendingSetup = null },
            onRunSetupInTerminal = onRunSetupInTerminal
        )
    }

    if (editRepository) {
        PluginRepositoryDialog(
            currentRepository = repository.pluginRepository(),
            onDismiss = { editRepository = false },
            onSave = {
                repository.setPluginRepository(it)
                editRepository = false
                refresh()
            }
        )
    }

    if (showLicenseDialog) {
        AlertDialog(
            onDismissRequest = { showLicenseDialog = false },
            title = { Text("Install via License Key") },
            shape = MaterialTheme.shapes.extraLarge,
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Enter the license key obtained from the marketplace web store to install a paid or private extension.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = manualLicenseInput,
                        onValueChange = { manualLicenseInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("License Key") },
                        singleLine = true,
                        placeholder = { Text("e.g. LIC-xxxx-xxxx") },
                        shape = MaterialTheme.shapes.medium
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = manualLicenseInput.isNotBlank(),
                    shapes = ButtonDefaults.shapes(),
                    onClick = {
                        val key = manualLicenseInput.trim()
                        showLicenseDialog = false
                        manualLicenseInput = ""
                        activeDeeplinkRequest = DeeplinkInstallRequest(
                            licenseKey = key,
                            token = "",
                            marketplaceUrl = repository.pluginRepository()
                        )
                    }
                ) { Text("Install") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showLicenseDialog = false },
                    shapes = ButtonDefaults.shapes()
                ) { Text("Cancel") }
            }
        )
    }

    activeDeeplinkRequest?.let { req ->
        PluginDeeplinkInstallDialog(
            request = req,
            marketplace = repository.marketplace(),
            onDismiss = {
                activeDeeplinkRequest = null
                onChanged()
                refresh()
            },
            onRunSetupInTerminal = onRunSetupInTerminal
        )
    }
}

private fun isPluginPaid(plugin: PluginRepositoryEntry): Boolean {
    return plugin.price >= 0.50 &&
        plugin.formattedPrice != "$0.00" &&
        !plugin.formattedPrice.equals("Free", ignoreCase = true)
}

@Composable
private fun PluginSegmentedItem(
    plugin: PluginRepositoryEntry,
    index: Int,
    totalCount: Int,
    installedPlugin: PluginHandle?,
    isOperating: Boolean,
    onInstall: () -> Unit,
    onClick: () -> Unit
) {
    val hasUpdate = installedPlugin != null &&
            (installedPlugin.descriptor.version != plugin.version)
    val isPaid = isPluginPaid(plugin)

    SegmentedListItem(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shapes = ListItemDefaults.segmentedShapes(index, totalCount),
        colors = ListItemDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        leadingContent = {
            PluginBadge(
                name = plugin.name,
                category = plugin.category,
                size = 46.dp
            )
        },
        supportingContent = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = buildString {
                        append(plugin.author.ifBlank { "Community" })
                        if (plugin.category.isNotBlank()) {
                            append(" • ")
                            append(plugin.category)
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (plugin.shortDescription.isNotBlank()) {
                    Text(
                        text = plugin.shortDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                when {
                    installedPlugin != null -> {
                        if (hasUpdate) {
                            FilledTonalButton(
                                onClick = onInstall,
                                enabled = !isOperating,
                                modifier = Modifier.height(32.dp),
                                shapes = ButtonDefaults.shapes(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                            ) {
                                if (isOperating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.5.dp
                                    )
                                } else {
                                    Text(
                                        "Update",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        } else {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                shape = MaterialTheme.shapes.extraLarge
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(12.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "Installed",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                    isPaid -> {
                        Surface(
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = plugin.formattedPrice,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    else -> {
                        FilledTonalButton(
                            onClick = onInstall,
                            enabled = !isOperating,
                            modifier = Modifier.height(32.dp),
                            shapes = ButtonDefaults.shapes(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            if (isOperating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.5.dp
                                )
                            } else {
                                Text(
                                    "Get",
                                    style = MaterialTheme.typography.labelMediumEmphasized
                                )
                            }
                        }
                    }
                }
            }
        }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = plugin.name,
                style = MaterialTheme.typography.titleMediumEmphasized,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (plugin.isOfficial) {
                Icon(
                    Icons.Rounded.Shield,
                    contentDescription = "Official extension",
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
internal fun PluginBadge(
    name: String,
    category: String,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp
) {
    val norm = category.trim().lowercase()
    val (icon, containerColor, contentColor) = when {
        norm.contains("mobile") || norm.contains("platform") || norm.contains("flutter") || norm.contains("android") ->
            Triple(Icons.Rounded.PhoneAndroid, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        norm.contains("lang") || norm.contains("syntax") || norm.contains("lsp") || norm.contains("code") ->
            Triple(Icons.Rounded.Code, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        norm.contains("theme") || norm.contains("ui") || norm.contains("icon") || norm.contains("style") ->
            Triple(Icons.Rounded.Palette, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        norm.contains("build") || norm.contains("tool") || norm.contains("git") ->
            Triple(Icons.Rounded.Build, MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.primary)
        norm.contains("format") || norm.contains("view") || norm.contains("lint") ->
            Triple(Icons.Rounded.FormatPaint, MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.secondary)
        norm.contains("terminal") || norm.contains("shell") || norm.contains("exec") ->
            Triple(Icons.Rounded.Terminal, MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
        else ->
            Triple(Icons.Rounded.Extension, MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f), MaterialTheme.colorScheme.primary)
    }

    val shape = MaterialTheme.shapes.large

    Surface(
        modifier = modifier
            .size(size)
            .clip(shape),
        shape = shape,
        color = containerColor,
        contentColor = contentColor
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Icon(
                icon,
                contentDescription = if (name.isNotBlank()) "$name icon" else null,
                tint = contentColor,
                modifier = Modifier.size(size * 0.52f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginDetailsSheet(
    plugin: PluginRepositoryEntry,
    installedPlugin: PluginHandle?,
    installedMap: Map<String, PluginHandle>,
    repositoryUrl: String,
    operating: Boolean,
    onDismiss: () -> Unit,
    onInstall: () -> Unit,
    onUninstall: () -> Unit,
    onEnterLicense: () -> Unit,
    onRunSetup: (() -> Unit)?,
    onOpenSettings: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val toolbarColor = MaterialTheme.colorScheme.surface.toArgb()
    val webPluginUrl = getPluginWebUrl(repositoryUrl, plugin.id)
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    val hasUpdate = installedPlugin != null &&
            (installedPlugin.descriptor.version != plugin.version)
    var copiedId by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            // Mobile Hero Header Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PluginBadge(
                    name = plugin.name,
                    category = plugin.category,
                    size = 52.dp
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = plugin.name,
                            style = MaterialTheme.typography.titleLargeEmphasized,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (plugin.isOfficial) {
                            Icon(
                                Icons.Rounded.Shield,
                                contentDescription = "Official extension",
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Text(
                        text = "by ${plugin.author.ifBlank { "Community" }} · v${plugin.version}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    shapes = IconButtonDefaults.shapes()
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close")
                }
            }

            // Balanced 3-Item Stat Strip (Optimized for Mobile Width)
            val isPaid = isPluginPaid(plugin)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatItem(
                        label = "DOWNLOADS",
                        value = if (plugin.downloadsCount > 0) formatDownloads(plugin.downloadsCount) else "—",
                        modifier = Modifier.weight(1f)
                    )
                    VerticalDivider(modifier = Modifier.height(22.dp))
                    StatItem(
                        label = "CATEGORY",
                        value = plugin.category.ifBlank { "Tool" },
                        modifier = Modifier.weight(1.3f)
                    )
                    VerticalDivider(modifier = Modifier.height(22.dp))
                    StatItem(
                        label = "PRICE",
                        value = if (isPaid) plugin.formattedPrice else "Free",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Primary Mobile Action CTA Bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (installedPlugin != null) {
                    if (hasUpdate) {
                        Button(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            enabled = !operating,
                            onClick = onInstall,
                            shapes = ButtonDefaults.shapes()
                        ) {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            OperationContent(operating = operating, label = "Update to v${plugin.version}")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onRunSetup != null) {
                            FilledTonalButton(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp),
                                onClick = onRunSetup,
                                shapes = ButtonDefaults.shapes()
                            ) {
                                Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Setup")
                            }
                        }

                        if (onOpenSettings != null) {
                            FilledTonalButton(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp),
                                onClick = onOpenSettings,
                                shapes = ButtonDefaults.shapes()
                            ) {
                                Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Settings")
                            }
                        }

                        OutlinedButton(
                            modifier = if (onRunSetup != null || onOpenSettings != null) Modifier.weight(1f) else Modifier.fillMaxWidth(),
                            enabled = !operating,
                            onClick = onUninstall,
                            shapes = ButtonDefaults.shapes(),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text("Uninstall")
                        }
                    }
                } else {
                    // Not installed
                    if (isPaid) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                modifier = Modifier
                                    .weight(1.3f)
                                    .height(48.dp),
                                onClick = {
                                    CustomTabUtil.openUrl(context, webPluginUrl, toolbarColor)
                                },
                                shapes = ButtonDefaults.shapes()
                            ) {
                                Icon(
                                    Icons.Rounded.ShoppingCart,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Buy (${plugin.formattedPrice})")
                            }

                            OutlinedButton(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                onClick = {
                                    onDismiss()
                                    onEnterLicense()
                                },
                                shapes = ButtonDefaults.shapes()
                            ) {
                                Icon(
                                    Icons.Rounded.Key,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("License")
                            }
                        }
                    } else {
                        Button(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            enabled = !operating,
                            onClick = onInstall,
                            shapes = ButtonDefaults.shapes()
                        ) {
                            Icon(
                                Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            OperationContent(operating = operating, label = "Install Extension")
                        }
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            // Scrollable Content Stream (Overview, Dependencies, Specs, Links)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Short description highlight
                if (plugin.shortDescription.isNotBlank()) {
                    Text(
                        text = plugin.shortDescription,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Markdown Detailed Description
                if (plugin.detailedDescription.isNotBlank()) {
                    Markdown(
                        content = plugin.detailedDescription,
                        typography = markdownTypography(
                            h1 = MaterialTheme.typography.titleLargeEmphasized.copy(fontWeight = FontWeight.ExtraBold),
                            h2 = MaterialTheme.typography.titleLargeEmphasized.copy(fontWeight = FontWeight.Bold),
                            h3 = MaterialTheme.typography.titleMediumEmphasized.copy(fontWeight = FontWeight.Bold),
                            h4 = MaterialTheme.typography.titleSmallEmphasized.copy(fontWeight = FontWeight.Bold),
                            h5 = MaterialTheme.typography.headlineLargeEmphasized.copy(fontWeight = FontWeight.Bold),
                            h6 = MaterialTheme.typography.headlineMediumEmphasized.copy(fontWeight = FontWeight.Bold),
                            text = MaterialTheme.typography.bodyMedium,
                            code = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            inlineCode = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = TextUnit.Unspecified
                            ),
                            quote = MaterialTheme.typography.bodyMedium.plus(SpanStyle(fontStyle = FontStyle.Italic)),
                            paragraph = MaterialTheme.typography.bodyMedium,
                            ordered = MaterialTheme.typography.bodyMedium,
                            bullet = MaterialTheme.typography.bodyMedium,
                            list = MaterialTheme.typography.bodyMedium,
                            textLink = TextLinkStyles(
                                style = MaterialTheme.typography.bodyMediumEmphasized.copy(
                                    textDecoration = TextDecoration.Underline
                                ).toSpanStyle()
                            ),
                            table = MaterialTheme.typography.bodyMedium
                        )
                    )
                }

                // Declared Capabilities (if any)
                if (plugin.capabilities.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Capabilities",
                            style = MaterialTheme.typography.titleSmallEmphasized,
                            fontWeight = FontWeight.SemiBold
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(plugin.capabilities) { cap ->
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                                ) {
                                    Text(
                                        text = cap,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                }

                // Dependencies (if any)
                if (plugin.dependencies.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Dependencies",
                            style = MaterialTheme.typography.titleSmallEmphasized,
                            fontWeight = FontWeight.SemiBold
                        )
                        plugin.dependencies.forEachIndexed { depIndex, dep ->
                            val isDepInstalled = dep.id in installedMap
                            SegmentedListItem(
                                onClick = {},
                                shapes = ListItemDefaults.segmentedShapes(depIndex, plugin.dependencies.size),
                                colors = ListItemDefaults.colors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                leadingContent = {
                                    Icon(
                                        if (isDepInstalled) Icons.Rounded.CheckCircle else Icons.Rounded.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = if (isDepInstalled) MaterialTheme.colorScheme.primary else if (dep.optional) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        text = buildString {
                                            if (dep.minVersion.isNotBlank()) append(">= ${dep.minVersion} · ")
                                            append(if (dep.optional) "Optional" else "Required")
                                            append(if (isDepInstalled) " · Installed" else " · Not installed")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            ) {
                                Text(
                                    text = dep.id,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                // Information & Resource Links
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Information",
                        style = MaterialTheme.typography.titleSmallEmphasized,
                        fontWeight = FontWeight.SemiBold
                    )
                    SegmentedListItem(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(plugin.id))
                            copiedId = true
                        },
                        shapes = ListItemDefaults.segmentedShapes(0, 1),
                        colors = ListItemDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        supportingContent = {
                            Text(
                                text = plugin.id,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        },
                        trailingContent = {
                            Icon(
                                if (copiedId) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = "Copy ID",
                                modifier = Modifier.size(16.dp),
                                tint = if (copiedId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    ) {
                        Text("Extension ID", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }

                // Links
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            CustomTabUtil.openUrl(context, webPluginUrl, toolbarColor)
                        },
                        shapes = ButtonDefaults.shapes()
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Web Store")
                    }

                    if (plugin.source.isNotBlank()) {
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                CustomTabUtil.openUrl(context, plugin.source, toolbarColor)
                            },
                            shapes = ButtonDefaults.shapes()
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Source")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMediumEmphasized,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun OperationContent(operating: Boolean, label: String) {
    if (operating) {
        CircularProgressIndicator(
            modifier = Modifier
                .padding(end = 8.dp)
                .size(16.dp),
            strokeWidth = 2.dp
        )
    }
    Text(
        if (operating) {
            if (label.contains("Update")) "Updating…" else "Installing…"
        } else {
            label
        }
    )
}

@Composable
private fun MarketplaceLoading() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(36.dp),
                strokeWidth = 3.dp
            )
            Text(
                "Connecting to marketplace…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MarketplaceError(message: String, onRetry: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.Extension,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
            Text(
                "Failed to Load Marketplace",
                style = MaterialTheme.typography.titleMediumEmphasized,
                fontWeight = FontWeight.Bold
            )
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onRetry,
                shapes = ButtonDefaults.shapes()
            ) {
                Text("Try Again")
            }
        }
    }
}

@Composable
private fun MarketplaceEmpty(
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.Extension,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMediumEmphasized,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(6.dp))
                FilledTonalButton(
                    onClick = onAction,
                    shapes = ButtonDefaults.shapes()
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

private fun formatDownloads(count: Int): String {
    return when {
        count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
        count >= 1_000 -> String.format(Locale.US, "%.1fk", count / 1_000.0)
        else -> count.toString()
    }
}

@Composable
private fun PluginSetupDialog(
    setup: PendingPluginSetup,
    onDismiss: () -> Unit,
    onRunSetupInTerminal: (String) -> Unit
) {
    val singleAction = setup.actions.singleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set up ${setup.pluginName}") },
        modifier = Modifier.fillMaxWidth(0.85f),
        shape = MaterialTheme.shapes.extraLarge,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Setup actions open in an interactive terminal.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                setup.actions.forEach { action ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (setup.actions.size > 1) {
                            Text(action.label, style = MaterialTheme.typography.titleSmallEmphasized)
                        }
                        if (action.description.isNotBlank()) {
                            Text(
                                action.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (setup.actions.size > 1) {
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                shapes = ButtonDefaults.shapes(),
                                onClick = {
                                    onDismiss()
                                    onRunSetupInTerminal(action.command)
                                }
                            ) {
                                Text(action.label)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (singleAction != null) {
                Button(
                    shapes = ButtonDefaults.shapes(),
                    onClick = {
                        onDismiss()
                        onRunSetupInTerminal(singleAction.command)
                    }
                ) { Text(singleAction.label) }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shapes = ButtonDefaults.shapes()
            ) { Text("Later") }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    )
}

private data class PendingPluginSetup(
    val pluginName: String,
    val actions: List<PluginSetupAction>
)

@Composable
private fun PluginRepositoryDialog(
    currentRepository: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var value by remember(currentRepository) { mutableStateOf(currentRepository) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Marketplace Repository") },
        shape = MaterialTheme.shapes.extraLarge,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Enter the URL for the plugin repository index JSON.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("HTTPS Index URL") },
                    minLines = 2,
                    shape = MaterialTheme.shapes.medium
                )
            }
        },
        confirmButton = {
            Button(
                enabled = value.isNotBlank(),
                shapes = ButtonDefaults.shapes(),
                onClick = { onSave(value.trim()) }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shapes = ButtonDefaults.shapes()
            ) { Text("Cancel") }
        }
    )
}
