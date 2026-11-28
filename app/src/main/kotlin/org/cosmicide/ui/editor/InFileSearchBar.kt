/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState

@Composable
fun InFileSearchBar(
    editorState: EditorState?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var showReplace by remember { mutableStateOf(false) }

    var caseSensitive by remember { mutableStateOf(false) }
    var wholeWord by remember { mutableStateOf(false) }
    var isRegex by remember { mutableStateOf(false) }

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
        currentIndex = index
    }

    fun executeSearch() {
        if (editorState == null || query.isEmpty()) {
            matches = emptyList()
            currentIndex = -1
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
            matches = found
            if (found.isNotEmpty()) {
                selectMatch(0)
            } else {
                currentIndex = -1
            }
        } catch (_: Throwable) {
            matches = emptyList()
            currentIndex = -1
        }
    }

    LaunchedEffect(query, caseSensitive, wholeWord, isRegex, editorState?.contentVersion) {
        executeSearch()
    }

    LaunchedEffect(Unit) {
        try {
            focusRequester.requestFocus()
        } catch (_: Throwable) {}
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            // Main search row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )

                TextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    placeholder = {
                        Text(
                            text = "Find in file...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    },
                    singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = MaterialTheme.colorScheme.primary
                    ),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = {
                        if (matches.isNotEmpty()) {
                            val nextIndex = (currentIndex + 1) % matches.size
                            selectMatch(nextIndex)
                        }
                    })
                )

                // Match count badge
                if (query.isNotEmpty()) {
                    val countLabel = if (matches.isNotEmpty()) {
                        "${if (currentIndex >= 0) currentIndex + 1 else 0}/${matches.size}"
                    } else {
                        "0/0"
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (matches.isNotEmpty()) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = countLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (matches.isNotEmpty()) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                // Prev match button
                IconButton(
                    onClick = {
                        if (matches.isNotEmpty()) {
                            val prevIndex = if (currentIndex - 1 < 0) matches.lastIndex else currentIndex - 1
                            selectMatch(prevIndex)
                        }
                    },
                    enabled = matches.isNotEmpty(),
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowUp,
                        contentDescription = "Previous Match",
                        tint = if (matches.isNotEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Next match button
                IconButton(
                    onClick = {
                        if (matches.isNotEmpty()) {
                            val nextIndex = (currentIndex + 1) % matches.size
                            selectMatch(nextIndex)
                        }
                    },
                    enabled = matches.isNotEmpty(),
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Next Match",
                        tint = if (matches.isNotEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Toggle replace row button
                IconButton(
                    onClick = { showReplace = !showReplace },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FindReplace,
                        contentDescription = "Toggle Replace",
                        tint = if (showReplace) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Dismiss button
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Options filter chips row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, bottom = if (showReplace) 4.dp else 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = caseSensitive,
                    onClick = { caseSensitive = !caseSensitive },
                    label = { Text("Aa", fontWeight = FontWeight.Bold, fontSize = 11.sp) },
                    shape = RoundedCornerShape(6.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier.height(26.dp)
                )
                FilterChip(
                    selected = wholeWord,
                    onClick = { wholeWord = !wholeWord },
                    label = { Text("Word", fontWeight = FontWeight.SemiBold, fontSize = 11.sp) },
                    shape = RoundedCornerShape(6.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier.height(26.dp)
                )
                FilterChip(
                    selected = isRegex,
                    onClick = { isRegex = !isRegex },
                    label = { Text("Regex", fontWeight = FontWeight.SemiBold, fontSize = 11.sp) },
                    shape = RoundedCornerShape(6.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier.height(26.dp)
                )
            }

            // Expandable replace row
            AnimatedVisibility(visible = showReplace) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextField(
                        value = replaceText,
                        onValueChange = { replaceText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(
                                text = "Replace with...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            )
                        },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = MaterialTheme.colorScheme.primary
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            if (editorState != null && currentIndex in matches.indices) {
                                val matchRange = matches[currentIndex]
                                val startPos = editorState.buffer.offsetToPosition(matchRange.first)
                                val endPos = editorState.buffer.offsetToPosition(matchRange.last + 1)
                                editorState.buffer.replace(TextRange(startPos, endPos), replaceText)
                            }
                        })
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
                        shape = ButtonDefaults.textShape
                    ) {
                        Text(
                            text = "Replace",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Spacer(modifier = Modifier.width(2.dp))

                    TextButton(
                        onClick = {
                            if (editorState != null && matches.isNotEmpty()) {
                                val text = editorState.buffer.getText()
                                val pattern = when {
                                    isRegex -> query
                                    wholeWord -> "\\b${Regex.escape(query)}\\b"
                                    else -> Regex.escape(query)
                                }
                                val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                                val newText = Regex(pattern, options).replace(text, replaceText)
                                editorState.buffer.setText(newText)
                            }
                        },
                        enabled = matches.isNotEmpty(),
                        shape = ButtonDefaults.textShape
                    ) {
                        Text(
                            text = "All",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
