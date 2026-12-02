package org.cosmicide.core.editor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.diagnostic.DiagnosticItem
import org.cosmicide.core.editor.diagnostic.DiagnosticSeverity
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme

/**
 * Native Compose diagnostic tooltip displaying active diagnostic at the cursor,
 * styled as a compact floating card with severity badges and executable quick fix actions.
 */
@Composable
fun DiagnosticTooltip(
    state: EditorState,
    theme: EditorTheme,
    modifier: Modifier = Modifier
) {
    val activeDiagnostic = state.diagnosticManager.activeDiagnostic
    var dismissedItem by remember { mutableStateOf<DiagnosticItem?>(null) }

    androidx.compose.runtime.LaunchedEffect(activeDiagnostic) {
        if (activeDiagnostic == null || activeDiagnostic != dismissedItem) {
            dismissedItem = null
        }
    }

    val isVisible = activeDiagnostic != null &&
        activeDiagnostic != dismissedItem &&
        !state.completionManager.isVisible &&
        !state.hasSelection

    AnimatedVisibility(
        visible = isVisible,
        enter = slideInVertically { it / 2 } + fadeIn(),
        exit = slideOutVertically { it / 2 } + fadeOut(),
        modifier = modifier
    ) {
        if (activeDiagnostic != null) {
            val (badgeLabel, badgeColor) = when (activeDiagnostic.severity) {
                DiagnosticSeverity.Error -> "ERR" to Color(0xFFF38BA8)
                DiagnosticSeverity.Warning -> "WARN" to Color(0xFFFAB387)
                DiagnosticSeverity.Information -> "INFO" to Color(0xFF89B4FA)
                DiagnosticSeverity.Hint -> "HINT" to Color(0xFF9399B2)
            }

            Card(
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = theme.gutterBackground,
                    contentColor = theme.text
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                modifier = Modifier
                    .padding(8.dp)
                    .widthIn(max = 380.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = badgeColor.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = badgeLabel,
                            color = badgeColor,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }

                    Text(
                        text = activeDiagnostic.message,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = theme.text,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    val firstAction = activeDiagnostic.actions.firstOrNull()
                    if (firstAction != null) {
                        Surface(
                            color = Color(0xFFA6E3A1).copy(alpha = 0.2f),
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.clickable { firstAction.apply(state) }
                        ) {
                            Text(
                                text = firstAction.title.take(12),
                                color = Color(0xFFA6E3A1),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = theme.gutterText,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable { dismissedItem = activeDiagnostic }
                            .padding(2.dp)
                    )
                }
            }
        }
    }
}
