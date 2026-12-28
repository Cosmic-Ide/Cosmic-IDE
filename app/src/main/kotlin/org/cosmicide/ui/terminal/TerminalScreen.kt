/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.terminal

import android.content.Context
import android.graphics.Typeface
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.CoroutineScope
import org.cosmicide.R
import org.cosmicide.core.terminal.model.TerminalColorScheme
import org.cosmicide.core.terminal.ui.TerminalDefaults
import org.cosmicide.core.terminal.ui.TerminalExtraKeysBar
import org.cosmicide.core.terminal.ui.TerminalView
import org.cosmicide.ui.theme.LocalDarkTheme
import java.io.File

@Composable
fun TerminalScreen(
    onNavigateBack: () -> Unit,
    initialCommand: String = "bash -l +m",
    workingDir: File? = null,
    setup: Boolean = false,
    initialTitle: String? = null,
    showCompletionOnSuccess: Boolean = false,
    terminalTextSizeDp: Int = 14,
    terminalFontResId: Int = R.font.firacode_medium,
    onProcessExit: (Int) -> Unit = {},
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val colorScheme = MaterialTheme.colorScheme
    val isDark = LocalDarkTheme.current
    val terminalColorScheme = remember(colorScheme, isDark) {
        createTerminalColorScheme(isDark, colorScheme)
    }

    val terminalWorkingDir = remember(workingDir) { workingDir ?: appContext.filesDir }
    val terminalTypeface = remember(context, terminalFontResId) {
        ResourcesCompat.getFont(context, terminalFontResId) ?: Typeface.MONOSPACE
    }

    var currentTextSizeDp by rememberSaveable(terminalTextSizeDp) {
        mutableIntStateOf(
            terminalTextSizeDp.coerceIn(
                TerminalDefaults.MIN_TEXT_SIZE_DP,
                TerminalDefaults.MAX_TEXT_SIZE_DP,
            ),
        )
    }
    val fallbackTitle = initialTitle?.takeIf { it.isNotBlank() } ?: initialCommand
    var nextSessionId by remember { mutableIntStateOf(2) }
    var setupCompleted by remember { mutableStateOf(false) }

    fun createSession(id: Int): TerminalUiSession {
        return createTerminalUiSession(
            id = id,
            controllerContext = appContext,
            commandLine = initialCommand,
            fallbackTitle = fallbackTitle,
            workingDir = terminalWorkingDir,
            setup = setup,
            typeface = terminalTypeface,
            textSizeDp = currentTextSizeDp,
            colorScheme = terminalColorScheme,
            scope = scope,
            onProcessExit = { exitCode ->
                if (showCompletionOnSuccess && exitCode == 0) {
                    setupCompleted = true
                }
                onProcessExit(exitCode)
            },
        )
    }

    val sessions = remember {
        mutableStateListOf(createSession(id = 1))
    }
    var activeSessionId by remember { mutableIntStateOf(1) }

    val activeSession = sessions.firstOrNull { it.id == activeSessionId }
        ?: sessions.firstOrNull()

    fun addSession() {
        val session = createSession(nextSessionId++)
        sessions.add(session)
        activeSessionId = session.id
    }

    fun closeSession(session: TerminalUiSession) {
        val removedIndex = sessions.indexOf(session)
        val wasActive = session.id == activeSessionId

        session.controller.close()
        sessions.remove(session)

        if (sessions.isEmpty()) {
            onNavigateBack()
            return
        }

        if (wasActive) {
            activeSessionId = sessions[
                removedIndex.coerceIn(0, sessions.lastIndex),
            ].id
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            sessions.forEach { it.controller.close() }
        }
    }

    LaunchedEffect(terminalColorScheme, currentTextSizeDp, terminalTypeface) {
        sessions.forEach { session ->
            session.controller.updateAppearance(
                colorScheme = terminalColorScheme,
                textSizeDp = currentTextSizeDp,
                typeface = terminalTypeface,
            )
        }
    }

    Scaffold(
        topBar = {
            Column {
                TerminalTopBar(
                    title = activeSession?.displayTitle ?: fallbackTitle,
                    sessionCount = sessions.size,
                    colorScheme = colorScheme,
                    onNavigateBack = onNavigateBack,
                    onAddSession = ::addSession,
                )

                TerminalSessionSwitcher(
                    sessions = sessions,
                    activeSessionId = activeSession?.id,
                    onSelect = { activeSessionId = it.id },
                    onClose = ::closeSession,
                )
            }
        },
        bottomBar = {
            TerminalExtraKeysBar(
                state = activeSession?.controller?.terminalState,
                onInterrupt = { activeSession?.controller?.interrupt() },
                modifier = Modifier
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(2.dp),
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (setupCompleted) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Installation finished. You can go back now.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = onNavigateBack) {
                            Text("Go Back")
                        }
                    }
                }
            }
            if (activeSession != null) {
                key(activeSession.id) {
                    TerminalView(
                        state = activeSession.controller.terminalState,
                        requestFocusOnMount = true,
                        onTextSizeChange = { nextSize ->
                            currentTextSizeDp = nextSize.coerceIn(
                                TerminalDefaults.MIN_TEXT_SIZE_DP,
                                TerminalDefaults.MAX_TEXT_SIZE_DP,
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(8.dp, 8.dp, 8.dp, 2.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TerminalTopBar(
    title: String,
    sessionCount: Int,
    colorScheme: ColorScheme,
    onNavigateBack: () -> Unit,
    onAddSession: () -> Unit,
) {
    TopAppBar(
        title = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$sessionCount terminal ${if (sessionCount == 1) "session" else "sessions"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        navigationIcon = {
            IconButton(
                onClick = onNavigateBack,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                )
            }
        },
        actions = {
            IconButton(
                onClick = onAddSession,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "New terminal session",
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = colorScheme.surfaceContainer,
        ),
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TerminalSessionSwitcher(
    sessions: List<TerminalUiSession>,
    activeSessionId: Int?,
    onSelect: (TerminalUiSession) -> Unit,
    onClose: (TerminalUiSession) -> Unit,
) {
    val scrollState = rememberScrollState()

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(scrollState)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            sessions.forEachIndexed { index, session ->
                val selected = session.id == activeSessionId

                Surface(
                    color = if (selected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    shape = MaterialTheme.shapes.large,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { onSelect(session) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .widthIn(min = 76.dp, max = 180.dp),
                            contentPadding = PaddingValues(start = 12.dp, end = 4.dp),
                            shapes = ButtonDefaults.shapes(),
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = if (selected) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            ),
                        ) {
                            Text(
                                text = "${index + 1}  ${session.displayTitle}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }

                        IconButton(
                            onClick = { onClose(session) },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close session ${index + 1}",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private class TerminalUiSession(
    val id: Int,
    val fallbackTitle: String,
) {
    var title by mutableStateOf(fallbackTitle)
    var startupError by mutableStateOf<String?>(null)

    lateinit var controller: TerminalController

    val displayTitle: String
        get() = startupError ?: title.ifBlank { fallbackTitle }
}

private fun createTerminalUiSession(
    id: Int,
    controllerContext: Context,
    commandLine: String,
    fallbackTitle: String,
    workingDir: File,
    setup: Boolean,
    typeface: Typeface,
    textSizeDp: Int,
    colorScheme: TerminalColorScheme,
    scope: CoroutineScope,
    onProcessExit: (Int) -> Unit,
): TerminalUiSession {
    val session = TerminalUiSession(id, fallbackTitle)

    val controller = TerminalController(
        context = controllerContext,
        commandLine = commandLine,
        workingDir = workingDir,
        setup = setup,
        scope = scope,
        initialColorScheme = colorScheme,
        initialTypeface = typeface,
        initialTextSizeDp = textSizeDp,
        onTitleChanged = { newTitle ->
            session.startupError = null
            session.title = newTitle.ifBlank { fallbackTitle }
        },
        onFailure = { error ->
            session.startupError = "Terminal fault: ${error.message.orEmpty()}"
        },
        onProcessExit = onProcessExit,
    )

    session.controller = controller
    return session
}
