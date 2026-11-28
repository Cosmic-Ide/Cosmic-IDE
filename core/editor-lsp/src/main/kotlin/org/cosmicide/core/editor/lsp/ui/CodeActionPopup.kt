/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.lsp.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.cosmicide.core.editor.lsp.LspEditorCoordinator
import org.cosmicide.core.editor.theme.EditorTheme
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.jsonrpc.messages.Either

/**
 * Mobile-friendly Symbol & Code Actions popup.
 *
 * Appears upon long-clicking a symbol in the editor, presenting immediate "Definition"
 * and "References" navigation along with available LSP refactorings, quick fixes, and source actions.
 */
@Composable
fun CodeActionPopup(
    coordinator: LspEditorCoordinator,
    theme: EditorTheme,
    modifier: Modifier = Modifier
) {
    val isVisible = coordinator.isCodeActionPopupVisible

    AnimatedVisibility(
        visible = isVisible,
        enter = slideInVertically { it / 2 } + fadeIn(),
        exit = slideOutVertically { it / 2 } + fadeOut(),
        modifier = modifier
    ) {
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(
                containerColor = theme.gutterBackground,
                contentColor = theme.text
            ),
            border = BorderStroke(1.dp, theme.text.copy(alpha = 0.2f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
            modifier = Modifier
                .padding(12.dp)
                .widthIn(min = 280.dp, max = 440.dp)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val symbolName = coordinator.codeActionSymbolName

                // Header with icon, symbol title, and close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = Color(0xFFFAB387).copy(alpha = 0.2f),
                            shape = CircleShape
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoFixHigh,
                                contentDescription = "Symbol Actions",
                                tint = Color(0xFFFAB387),
                                modifier = Modifier
                                    .padding(6.dp)
                                    .size(16.dp)
                            )
                        }
                        Column {
                            Text(
                                text = if (!symbolName.isNullOrBlank()) symbolName else "Code Actions",
                                color = theme.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = if (!symbolName.isNullOrBlank()) FontFamily.Monospace else FontFamily.Default,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!symbolName.isNullOrBlank()) {
                                Text(
                                    text = "Symbol Actions",
                                    color = theme.gutterText,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = { coordinator.dismissCodeActions() },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close actions",
                            tint = theme.text.copy(alpha = 0.6f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Quick Navigation Actions: Definition, References, Rename
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Definition action button
                    Surface(
                        color = theme.selectionColor.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                coordinator.dismissCodeActions()
                                coordinator.scope.launch {
                                    coordinator.goToDefinition()
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = "Definition",
                                tint = theme.text,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Definition",
                                color = theme.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // References action button
                    Surface(
                        color = theme.selectionColor.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                coordinator.dismissCodeActions()
                                coordinator.scope.launch {
                                    coordinator.findReferences()
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "References",
                                tint = theme.text,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "References",
                                color = theme.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // Rename action button
                    Surface(
                        color = theme.selectionColor.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                coordinator.dismissCodeActions()
                                coordinator.promptRename()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "Rename",
                                tint = theme.text,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Rename",
                                color = theme.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                HorizontalDivider(color = theme.selectionColor.copy(alpha = 0.2f), thickness = 0.5.dp)

                if (coordinator.isLoadingCodeActions) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFFFAB387)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Finding actions...",
                            color = theme.text.copy(alpha = 0.7f),
                            fontSize = 12.sp
                        )
                    }
                } else if (coordinator.availableCodeActions.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No code actions available at symbol",
                            color = theme.text.copy(alpha = 0.6f),
                            fontSize = 12.sp
                        )
                    }
                } else {
                    val scrollState = rememberScrollState()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .verticalScroll(scrollState),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        coordinator.availableCodeActions.forEach { either ->
                            CodeActionItemRow(
                                item = either,
                                theme = theme,
                                onClick = {
                                    coordinator.dismissCodeActions()
                                    coordinator.scope.launch {
                                        coordinator.applyCodeAction(either)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeActionItemRow(
    item: Either<Command, CodeAction>,
    theme: EditorTheme,
    onClick: () -> Unit
) {
    val title: String
    val kind: String?
    val isPreferred: Boolean

    if (item.isRight) {
        val action = item.right
        title = action.title
        kind = action.kind
        isPreferred = action.isPreferred == true
    } else {
        val cmd = item.left
        title = cmd.title
        kind = "command"
        isPreferred = false
    }

    val (badgeColor, badgeText) = when {
        kind == null -> Color(0xFF9399B2) to "Action"
        kind.startsWith("quickfix") -> Color(0xFFF38BA8) to "Quick Fix"
        kind.startsWith("refactor.extract") -> Color(0xFF89B4FA) to "Extract"
        kind.startsWith("refactor.inline") -> Color(0xFF89B4FA) to "Inline"
        kind.startsWith("refactor.rewrite") -> Color(0xFF89B4FA) to "Rewrite"
        kind.startsWith("refactor") -> Color(0xFF89B4FA) to "Refactor"
        kind.startsWith("source.organizeImports") -> Color(0xFFA6E3A1) to "Imports"
        kind.startsWith("source") -> Color(0xFFA6E3A1) to "Source"
        else -> Color(0xFF9399B2) to kind.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                color = badgeColor.copy(alpha = 0.2f),
                shape = RoundedCornerShape(4.dp)
            ) {
                Text(
                    text = badgeText,
                    color = badgeColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            Text(
                text = title,
                color = theme.text,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (isPreferred) {
            Surface(
                color = Color(0xFFFAB387).copy(alpha = 0.2f),
                shape = CircleShape
            ) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = "Preferred Action",
                    tint = Color(0xFFFAB387),
                    modifier = Modifier
                        .padding(4.dp)
                        .size(12.dp)
                )
            }
        }
    }
}
