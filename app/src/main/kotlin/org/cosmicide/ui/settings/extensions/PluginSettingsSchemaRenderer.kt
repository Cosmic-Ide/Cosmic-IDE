/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.settings.extensions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import org.cosmicide.plugin.api.PluginSettings
import org.cosmicide.ui.PluginSettingSpec
import org.cosmicide.ui.SettingsSchemaProvider
import kotlin.math.roundToInt

/**
 * Renders a declarative [SettingsSchemaProvider] using Cosmic IDE's Material 3 Expressive style,
 * reading and writing directly to the provider's namespaced [PluginSettings].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginSettingsSchemaScreen(
    provider: SettingsSchemaProvider,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(provider.label) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Navigate back"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        PluginSettingsSchemaContent(
            provider = provider,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        )
    }
}

@Composable
fun PluginSettingsSchemaContent(
    provider: SettingsSchemaProvider,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        provider.sections.forEach { section ->
            item(key = "section:${section.title}") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = section.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp, bottom = 6.dp)
                    )
                    section.items.forEachIndexed { index, spec ->
                        PluginSettingSpecRow(
                            spec = spec,
                            settings = provider.settings,
                            index = index,
                            totalCount = section.items.size
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PluginSettingSpecRow(
    spec: PluginSettingSpec,
    settings: PluginSettings,
    index: Int,
    totalCount: Int
) {
    val shapes = ListItemDefaults.segmentedShapes(index, totalCount)
    val colors = ListItemDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    )

    when (spec) {
        is PluginSettingSpec.Toggle -> {
            val checked by remember(spec.key) {
                settings.observeBoolean(spec.key, spec.defaultValue)
            }.collectAsState(initial = settings.getBoolean(spec.key, spec.defaultValue))

            SegmentedListItem(
                onClick = { settings.putBoolean(spec.key, !checked) },
                shapes = shapes,
                colors = colors,
                content = { Text(spec.title, style = MaterialTheme.typography.bodyLarge) },
                supportingContent = spec.summary.takeIf(String::isNotBlank)?.let {
                    { Text(it, style = MaterialTheme.typography.bodySmall) }
                },
                trailingContent = {
                    Switch(
                        checked = checked,
                        onCheckedChange = { settings.putBoolean(spec.key, it) }
                    )
                }
            )
        }

        is PluginSettingSpec.Text -> {
            val current by remember(spec.key) {
                settings.observeString(spec.key, spec.defaultValue)
            }.collectAsState(initial = settings.getString(spec.key, spec.defaultValue))
            var editing by remember { mutableStateOf(false) }

            SegmentedListItem(
                onClick = { editing = true },
                shapes = shapes,
                colors = colors,
                content = { Text(spec.title, style = MaterialTheme.typography.bodyLarge) },
                supportingContent = {
                    val displayValue = when {
                        current.isBlank() -> spec.summary.ifBlank { spec.placeholder.ifBlank { "Not set" } }
                        spec.secret -> "••••••••"
                        else -> current
                    }
                    Text(displayValue, style = MaterialTheme.typography.bodySmall)
                }
            )

            if (editing) {
                var draft by remember(current) { mutableStateOf(current) }
                AlertDialog(
                    onDismissRequest = { editing = false },
                    title = { Text(spec.title) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (spec.summary.isNotBlank()) {
                                Text(spec.summary, style = MaterialTheme.typography.bodyMedium)
                            }
                            OutlinedTextField(
                                value = draft,
                                onValueChange = { draft = it },
                                placeholder = spec.placeholder.takeIf(String::isNotBlank)?.let {
                                    { Text(it) }
                                },
                                visualTransformation = if (spec.secret) {
                                    PasswordVisualTransformation()
                                } else {
                                    VisualTransformation.None
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            settings.putString(spec.key, draft)
                            editing = false
                        }) {
                            Text("Save")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { editing = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }
        }

        is PluginSettingSpec.IntSlider -> {
            val value by remember(spec.key) {
                settings.observeInt(spec.key, spec.defaultValue)
            }.collectAsState(initial = settings.getInt(spec.key, spec.defaultValue))

            SegmentedListItem(
                onClick = {},
                shapes = shapes,
                colors = colors,
                content = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(spec.title, style = MaterialTheme.typography.bodyLarge)
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                text = "$value${spec.unitSuffix}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (spec.summary.isNotBlank()) {
                            Text(spec.summary, style = MaterialTheme.typography.bodySmall)
                        }
                        val steps = ((spec.maxValue - spec.minValue) / spec.step - 1).coerceAtLeast(0)
                        val sliderState = rememberSliderState(
                            value = value.toFloat(),
                            steps = steps,
                            trackRange = spec.minValue.toFloat()..spec.maxValue.toFloat(),
                        )
                        LaunchedEffect(value) { sliderState.value = value.toFloat() }
                        Slider(
                            state = sliderState,
                            onValueChange = { raw ->
                                val snapped = (((raw - spec.minValue) / spec.step).roundToInt() * spec.step + spec.minValue)
                                    .coerceIn(spec.minValue, spec.maxValue)
                                sliderState.value = snapped.toFloat()
                                settings.putInt(spec.key, snapped)
                            },
                        )
                    }
                }
            )
        }

        is PluginSettingSpec.Choice -> {
            val selected by remember(spec.key) {
                settings.observeString(spec.key, spec.defaultValue)
            }.collectAsState(initial = settings.getString(spec.key, spec.defaultValue))
            var picking by remember { mutableStateOf(false) }
            val selectedLabel = spec.options.firstOrNull { it.value == selected }?.label ?: selected

            SegmentedListItem(
                onClick = { picking = true },
                shapes = shapes,
                colors = colors,
                content = { Text(spec.title, style = MaterialTheme.typography.bodyLarge) },
                supportingContent = {
                    val subtitle = if (spec.summary.isNotBlank()) {
                        "$selectedLabel • ${spec.summary}"
                    } else {
                        selectedLabel
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall)
                }
            )

            if (picking) {
                AlertDialog(
                    onDismissRequest = { picking = false },
                    title = { Text(spec.title) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            spec.options.forEach { option ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable {
                                            settings.putString(spec.key, option.value)
                                            picking = false
                                        }
                                        .padding(horizontal = 4.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    RadioButton(
                                        selected = option.value == selected,
                                        onClick = {
                                            settings.putString(spec.key, option.value)
                                            picking = false
                                        }
                                    )
                                    Column {
                                        Text(option.label, style = MaterialTheme.typography.bodyLarge)
                                        if (option.description.isNotBlank()) {
                                            Text(
                                                option.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { picking = false }) {
                            Text("Close")
                        }
                    }
                )
            }
        }
    }
}
