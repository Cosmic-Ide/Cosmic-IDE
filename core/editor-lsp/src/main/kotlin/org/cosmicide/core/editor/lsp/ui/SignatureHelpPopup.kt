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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.lsp.LspEditorCoordinator
import org.cosmicide.core.editor.lsp.SignatureHelpInfo
import org.cosmicide.core.editor.theme.EditorTheme

/**
 * Native floating signature help popup displaying active function signature,
 * highlighting the active parameter, and displaying parameter documentation.
 */
@Composable
fun SignatureHelpPopup(
    coordinator: LspEditorCoordinator,
    theme: EditorTheme,
    modifier: Modifier = Modifier
) {
    val helpInfo: SignatureHelpInfo? = coordinator.activeSignatureHelp
    val isVisible = helpInfo != null &&
        helpInfo.signatures.isNotEmpty() &&
        !coordinator.state.hasSelection

    AnimatedVisibility(
        visible = isVisible,
        enter = slideInVertically { -it / 2 } + fadeIn(),
        exit = slideOutVertically { -it / 2 } + fadeOut(),
        modifier = modifier
    ) {
        if (helpInfo != null && helpInfo.signatures.isNotEmpty()) {
            val activeSig = helpInfo.signatures.getOrNull(helpInfo.activeSignature)
                ?: helpInfo.signatures.first()
            val activeParamIdx = helpInfo.activeParameter
            val activeParam = activeSig.parameters.getOrNull(activeParamIdx)

            Card(
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(
                    containerColor = theme.gutterBackground,
                    contentColor = theme.text
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                modifier = Modifier
                    .padding(8.dp)
                    .widthIn(max = 440.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            color = Color(0xFFA6E3A1).copy(alpha = 0.2f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "PARAMS",
                                color = Color(0xFFA6E3A1),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }

                        IconButton(
                            onClick = { coordinator.dismissSignatureHelp() },
                            modifier = Modifier.size(20.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close signature help",
                                tint = theme.text.copy(alpha = 0.5f),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    // Format signature with highlighted active parameter
                    val annotatedSignature = buildAnnotatedString {
                        val label = activeSig.label
                        val paramLabel = activeParam?.label
                        if (!paramLabel.isNullOrEmpty() && label.contains(paramLabel)) {
                            val startIdx = label.indexOf(paramLabel)
                            val endIdx = startIdx + paramLabel.length
                            append(label.substring(0, startIdx))
                            withStyle(
                                SpanStyle(
                                    color = Color(0xFF89B4FA),
                                    fontWeight = FontWeight.Bold
                                )
                            ) {
                                append(paramLabel)
                            }
                            append(label.substring(endIdx))
                        } else {
                            append(label)
                        }
                    }

                    Text(
                        text = annotatedSignature,
                        color = theme.text,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 16.sp
                    )

                    // Optional active parameter documentation
                    val paramDoc = activeParam?.documentation ?: activeSig.documentation
                    if (!paramDoc.isNullOrEmpty()) {
                        Text(
                            text = paramDoc.take(150),
                            color = theme.text.copy(alpha = 0.75f),
                            fontSize = 11.sp,
                            lineHeight = 14.sp
                        )
                    }
                }
            }
        }
    }
}
