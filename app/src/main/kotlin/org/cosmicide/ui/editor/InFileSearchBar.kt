/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.ui.theme.CodeTypography
import org.cosmicide.ui.theme.LocalReducedMotion

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun InFileSearchBar(
    editorState: EditorState?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    val reducedMotion = LocalReducedMotion.current
    var query by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var showReplace by remember { mutableStateOf(false) }

    var caseSensitive by remember { mutableStateOf(false) }
    var wholeWord by remember { mutableStateOf(false) }
    var isRegex by remember { mutableStateOf(false) }
    var regexError by remember { mutableStateOf<String?>(null) }

    var matches by remember { mutableStateOf<List<IntRange>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(-1) }

    val focusRequester = remember { FocusRequester() }

    fun selectMatch(index: Int) {
        if (editorState == null || index !in matches.indices) return
        val matchRange = matches[index]
        val startPos = editorState.buffer.offsetToPosition(matchRange.first)
        val endPos = editorState.buffer.offsetToPosition(matchRange.last + 1)
        editorState.selection = TextRange(startPos, endPos)
        editorState.cursorPosition = endPos
        editorState.scrollToPosition(startPos, center = true)
        currentIndex = index
    }

    fun executeSearch() {
        if (editorState == null || query.isEmpty()) {
            matches = emptyList()
            currentIndex = -1
            regexError = null
            return
        }

        val text = editorState.buffer.getText()
        try {
            val pattern = when {
                isRegex -> query
                wholeWord -> "\\b${Regex.escape(query)}\\b"
                else -> Regex.escape(query)
            }
            val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            val regex = Regex(pattern, options)
            val found = regex.findAll(text).map { it.range }.toList()
            regexError = null
            matches = found
            if (found.isNotEmpty()) {
                selectMatch(0)
            } else {
                currentIndex = -1
            }
        } catch (t: Throwable) {
            regexError = t.message ?: "Invalid regex"
            matches = emptyList()
            currentIndex = -1
        }
    }

    LaunchedEffect(query, caseSensitive, wholeWord, isRegex, editorState?.contentVersion) {
        executeSearch()
    }

    LaunchedEffect(visible) {
        if (visible) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val spatialSpec = MaterialTheme.motionScheme.fastSpatialSpec<androidx.compose.ui.unit.IntSize>()
    val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reducedMotion) {
            EnterTransition.None
        } else {
            expandVertically(animationSpec = spatialSpec) + fadeIn(animationSpec = effectsSpec)
        },
        exit = if (reducedMotion) {
            ExitTransition.None
        } else {
            shrinkVertically(animationSpec = spatialSpec) + fadeOut(animationSpec = effectsSpec)
        },
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            shape = MaterialTheme.shapes.largeIncreased,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )

                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester),
                        placeholder = {
                            Text(
                                text = "Find in file…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = MaterialTheme.colorScheme.primary,
                        ),
                        textStyle = CodeTypography.codeMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(
                            onNext = {
                                if (matches.isNotEmpty()) {
                                    val nextIndex = (currentIndex + 1) % matches.size
                                    selectMatch(nextIndex)
                                }
                            },
                        ),
                    )

                    if (query.isNotEmpty()) {
                        val hasMatches = matches.isNotEmpty()
                        val countLabel = if (hasMatches) {
                            "${if (currentIndex >= 0) currentIndex + 1 else 0}/${matches.size}"
                        } else {
                            "0/0"
                        }
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (hasMatches) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                            contentColor = if (hasMatches) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            },
                            modifier = Modifier.padding(horizontal = 4.dp),
                        ) {
                            Text(
                                text = countLabel,
                                style = CodeTypography.tabularLabelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            if (matches.isNotEmpty()) {
                                val prevIndex = if (currentIndex - 1 < 0) matches.lastIndex else currentIndex - 1
                                selectMatch(prevIndex)
                            }
                        },
                        enabled = matches.isNotEmpty(),
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowUp,
                            contentDescription = "Previous Match",
                        )
                    }

                    IconButton(
                        onClick = {
                            if (matches.isNotEmpty()) {
                                val nextIndex = (currentIndex + 1) % matches.size
                                selectMatch(nextIndex)
                            }
                        },
                        enabled = matches.isNotEmpty(),
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Next Match",
                        )
                    }

                    IconButton(
                        onClick = { showReplace = !showReplace },
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = Icons.Default.FindReplace,
                            contentDescription = "Toggle Replace",
                            tint = if (showReplace) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                regexError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }

                // Filter toggles with 48dp accessible touch targets
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = caseSensitive,
                        onClick = { caseSensitive = !caseSensitive },
                        shapes = FilterChipDefaults.shapes(),
                        label = { Text("Aa", fontWeight = FontWeight.Bold) },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                    FilterChip(
                        selected = wholeWord,
                        onClick = { wholeWord = !wholeWord },
                        shapes = FilterChipDefaults.shapes(),
                        label = { Text("Word") },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                    FilterChip(
                        selected = isRegex,
                        onClick = { isRegex = !isRegex },
                        shapes = FilterChipDefaults.shapes(),
                        label = { Text("Regex") },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                }

                AnimatedVisibility(
                    visible = showReplace,
                    enter = if (reducedMotion) {
                        EnterTransition.None
                    } else {
                        expandVertically(animationSpec = spatialSpec) + fadeIn(animationSpec = effectsSpec)
                    },
                    exit = if (reducedMotion) {
                        ExitTransition.None
                    } else {
                        shrinkVertically(animationSpec = spatialSpec) + fadeOut(animationSpec = effectsSpec)
                    },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextField(
                            value = replaceText,
                            onValueChange = { replaceText = it },
                            modifier = Modifier.weight(1f),
                            placeholder = {
                                Text(
                                    text = "Replace with…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                cursorColor = MaterialTheme.colorScheme.primary,
                            ),
                            textStyle = CodeTypography.codeMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (editorState != null && currentIndex in matches.indices) {
                                        val matchRange = matches[currentIndex]
                                        val startPos = editorState.buffer.offsetToPosition(matchRange.first)
                                        val endPos = editorState.buffer.offsetToPosition(matchRange.last + 1)
                                        editorState.buffer.replace(TextRange(startPos, endPos), replaceText)
                                    }
                                },
                            ),
                        )

                        Spacer(modifier = Modifier.width(4.dp))

                        TextButton(
                            onClick = {
                                if (editorState != null && currentIndex in matches.indices) {
                                    val matchRange = matches[currentIndex]
                                    val startPos = editorState.buffer.offsetToPosition(matchRange.first)
                                    val endPos = editorState.buffer.offsetToPosition(matchRange.last + 1)
                                    editorState.buffer.replace(TextRange(startPos, endPos), replaceText)
                                }
                            },
                            enabled = matches.isNotEmpty(),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text("Replace")
                        }

                        TextButton(
                            onClick = {
                                if (editorState != null && matches.isNotEmpty()) {
                                    runCatching {
                                        val text = editorState.buffer.getText()
                                        val pattern = when {
                                            isRegex -> query
                                            wholeWord -> "\\b${Regex.escape(query)}\\b"
                                            else -> Regex.escape(query)
                                        }
                                        val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                                        val replacement = if (isRegex) replaceText else Regex.escapeReplacement(replaceText)
                                        val newText = Regex(pattern, options).replace(text, replacement)
                                        editorState.buffer.setText(newText)
                                        regexError = null
                                    }.onFailure { err ->
                                        regexError = err.message ?: "Replace failed"
                                    }
                                }
                            },
                            enabled = matches.isNotEmpty(),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text("All")
                        }
                    }
                }
            }
        }
    }
}
