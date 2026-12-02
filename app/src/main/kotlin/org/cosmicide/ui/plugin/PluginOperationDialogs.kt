/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.plugin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.cosmicide.project.OperationReporter
import org.cosmicide.project.PluginFormField
import org.cosmicide.project.PluginFormFieldType
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectAction
import org.cosmicide.project.ProjectActionProvider
import org.cosmicide.project.ProjectActionRequest
import org.cosmicide.project.ProjectCreationProvider
import org.cosmicide.project.ProjectCreationRequest
import org.cosmicide.ui.components.AppDialog
import org.cosmicide.ui.components.WavyProgressBar
import org.cosmicide.ui.theme.CodeTypography
import org.cosmicide.ui.theme.LocalCosmicSemanticColors
import java.io.File

@Composable
fun ProjectCreationDialog(
    provider: ProjectCreationProvider,
    projectsDirectory: File,
    onDismiss: () -> Unit,
    onProjectCreated: (Project, String) -> Unit,
) {
    PluginOperationSheet(
        title = provider.displayName,
        description = provider.description,
        fields = provider.fields,
        runLabel = provider.actionLabel,
        onDismiss = onDismiss,
    ) { values, reporter ->
        val result = provider.create(
            ProjectCreationRequest(projectsDirectory, values),
            reporter,
        )
        onProjectCreated(result.project, result.message)
        result.message
    }
}

@Composable
fun ProjectActionDialog(
    provider: ProjectActionProvider,
    action: ProjectAction,
    project: Project,
    onDismiss: () -> Unit,
    onCompleted: (String, Boolean) -> Unit,
) {
    PluginOperationDialog(
        title = action.label,
        description = action.description,
        fields = action.fields,
        runLabel = "Run",
        onDismiss = onDismiss,
    ) { values, reporter ->
        val result = provider.execute(
            ProjectActionRequest(project, action.id, values),
            reporter,
        )
        onCompleted(result.message, result.refreshProject)
        result.message
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PluginOperationSheet(
    title: String,
    description: String,
    fields: List<PluginFormField>,
    runLabel: String,
    onDismiss: () -> Unit,
    operation: suspend (Map<String, String>, OperationReporter) -> String,
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    val scope = rememberCoroutineScope()
    val contentScrollState = rememberScrollState()
    val outputScrollState = rememberScrollState()
    val semanticColors = LocalCosmicSemanticColors.current

    var values by remember(fields) {
        mutableStateOf(fields.associate { it.id to it.defaultValue })
    }
    var output by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf<Float?>(null) }
    var isRunning by remember { mutableStateOf(false) }
    var completedMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var operationJob by remember { mutableStateOf<Job?>(null) }

    val isValid = fields
        .filter(PluginFormField::required)
        .all { values[it.id].orEmpty().isNotBlank() }

    LaunchedEffect(output) {
        outputScrollState.scrollTo(outputScrollState.maxValue)
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isRunning) onDismiss() },
        sheetState = sheetState,
        sheetMaxWidth = 640.dp,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmallEmphasized,
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .verticalScroll(contentScrollState),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (description.isNotBlank()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                fields.forEach { field ->
                    PluginField(
                        field = field,
                        value = values[field.id].orEmpty(),
                        enabled = !isRunning,
                        onValueChange = { value ->
                            values = values + (field.id to value)
                        },
                    )
                }

                if (isRunning) {
                    val currentProgress = progress
                    WavyProgressBar(
                        progress = currentProgress?.let { p -> { p } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                errorMessage?.let { message ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                completedMessage?.let { message ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = semanticColors.successContainer,
                        contentColor = semanticColors.onSuccessContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                if (output.isNotEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        SelectionContainer {
                            Text(
                                text = output,
                                modifier = Modifier
                                    .heightIn(min = 120.dp, max = 260.dp)
                                    .verticalScroll(outputScrollState)
                                    .padding(12.dp),
                                style = CodeTypography.codeSmall,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        if (isRunning) {
                            operationJob?.cancel()
                            isRunning = false
                        } else {
                            onDismiss()
                        }
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(if (isRunning) "Cancel" else "Dismiss")
                }

                if (completedMessage != null) {
                    Button(
                        onClick = onDismiss,
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text("Close")
                    }
                } else {
                    Button(
                        enabled = isValid && !isRunning,
                        onClick = {
                            output = ""
                            errorMessage = null
                            progress = null
                            isRunning = true
                            operationJob = scope.launch {
                                try {
                                    completedMessage = operation(
                                        values,
                                        OperationReporter { update ->
                                            scope.launch {
                                                progress = update.progress ?: progress
                                                if (update.message.isNotEmpty()) {
                                                    output = (output + update.message)
                                                        .takeLast(MAX_VISIBLE_OUTPUT_CHARS)
                                                }
                                            }
                                        },
                                    )
                                } catch (_: CancellationException) {
                                    // Cancellation is user initiated.
                                } catch (error: Throwable) {
                                    errorMessage = error.message ?: "Operation failed"
                                } finally {
                                    isRunning = false
                                }
                            }
                        },
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        if (isRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(runLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginOperationDialog(
    title: String,
    description: String,
    fields: List<PluginFormField>,
    runLabel: String,
    onDismiss: () -> Unit,
    operation: suspend (Map<String, String>, OperationReporter) -> String,
) {
    val scope = rememberCoroutineScope()
    val outputScrollState = rememberScrollState()
    val semanticColors = LocalCosmicSemanticColors.current
    var values by remember(fields) {
        mutableStateOf(fields.associate { it.id to it.defaultValue })
    }
    var output by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf<Float?>(null) }
    var isRunning by remember { mutableStateOf(false) }
    var completedMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var operationJob by remember { mutableStateOf<Job?>(null) }

    val visibleFields = fields.filter { field ->
        field.visible && field.visibleWhen.all { (dependentFieldId, requiredValue) ->
            values[dependentFieldId].orEmpty() == requiredValue
        }
    }
    val isValid = visibleFields.filter { it.required }.all { values[it.id].orEmpty().isNotBlank() }

    LaunchedEffect(output) {
        outputScrollState.scrollTo(outputScrollState.maxValue)
    }

    AppDialog(
        title = title,
        onDismissRequest = onDismiss,
        dismissible = !isRunning,
        confirmLabel = if (completedMessage != null) "Close" else runLabel,
        confirmEnabled = completedMessage != null || (isValid && !isRunning),
        onConfirm = {
            if (completedMessage != null) {
                onDismiss()
            } else {
                output = ""
                errorMessage = null
                progress = null
                isRunning = true
                operationJob = scope.launch {
                    try {
                        completedMessage = operation(
                            values,
                            OperationReporter { update ->
                                scope.launch {
                                    progress = update.progress ?: progress
                                    if (update.message.isNotEmpty()) {
                                        output = (output + update.message)
                                            .takeLast(MAX_VISIBLE_OUTPUT_CHARS)
                                    }
                                }
                            },
                        )
                    } catch (_: CancellationException) {
                        // Cancellation is user initiated.
                    } catch (error: Throwable) {
                        errorMessage = error.message ?: "Operation failed"
                    } finally {
                        isRunning = false
                    }
                }
            }
        },
        dismissLabel = "Cancel",
        onDismissClick = {
            if (isRunning) {
                operationJob?.cancel()
                isRunning = false
            } else {
                onDismiss()
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (description.isNotBlank()) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            visibleFields.forEach { field ->
                PluginField(
                    field = field,
                    value = values[field.id].orEmpty(),
                    enabled = !isRunning,
                    onValueChange = { value -> values = values + (field.id to value) },
                )
            }

            if (isRunning) {
                val currentProgress = progress
                WavyProgressBar(
                    progress = currentProgress?.let { p -> { p } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            errorMessage?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            completedMessage?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = semanticColors.success,
                )
            }

            if (output.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    SelectionContainer {
                        Text(
                            text = output,
                            modifier = Modifier
                                .heightIn(min = 120.dp, max = 260.dp)
                                .verticalScroll(outputScrollState)
                                .padding(10.dp),
                            style = CodeTypography.codeSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginField(
    field: PluginFormField,
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
) {
    if (field.type == PluginFormFieldType.CHOICE) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(field.label, style = MaterialTheme.typography.labelLarge)
            field.options.forEach { option ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(MaterialTheme.shapes.small)
                        .clickable(enabled = enabled, role = Role.RadioButton) {
                            onValueChange(option.value)
                        }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = value == option.value,
                        onClick = null,
                        enabled = enabled,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(option.label, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (field.description.isNotBlank()) {
                Text(
                    field.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    if (field.type == PluginFormFieldType.BOOLEAN) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.small)
                .clickable(enabled = enabled, role = Role.Switch) {
                    onValueChange((!value.toBoolean()).toString())
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(field.label, style = MaterialTheme.typography.bodyLarge)
                if (field.description.isNotBlank()) {
                    Text(
                        field.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(
                checked = value.toBoolean(),
                onCheckedChange = { onValueChange(it.toString()) },
                enabled = enabled,
            )
        }
        return
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        singleLine = true,
        label = { Text(field.label) },
        placeholder = field.placeholder.takeIf { it.isNotBlank() }?.let { { Text(it) } },
        supportingText = field.description.takeIf { it.isNotBlank() }?.let { { Text(it) } },
        visualTransformation = if (field.type == PluginFormFieldType.PASSWORD) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
    )
}

private const val MAX_VISIBLE_OUTPUT_CHARS = 32_000
