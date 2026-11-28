/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.compile

import android.content.Context
import android.graphics.Typeface
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.cosmicide.core.terminal.ui.TerminalDefaults
import org.cosmicide.core.terminal.ui.TerminalExtraKeysBar
import org.cosmicide.core.terminal.ui.TerminalView
import org.cosmicide.ui.terminal.LocalTerminalFocusObserver
import org.cosmicide.ui.terminal.TerminalController
import org.cosmicide.ui.terminal.createTerminalColorScheme
import java.io.File

@Composable
internal fun CommandTerminal(
    modifier: Modifier = Modifier,
    context: Context,
    workingDirectory: File,
    commandLine: String,
    commandArguments: List<String>? = null,
    colorScheme: ColorScheme,
    currentTextSizeDp: Int,
    terminalTypeface: Typeface,
    onTextSizeChange: (Int) -> Unit,
    onProcessExit: (Int) -> Unit,
    onFailure: (String) -> Unit,
    environmentOverrides: Map<String, String> = emptyMap(),
    sessionHandle: TerminalSessionHandle? = null
) {
    val scope = rememberCoroutineScope()
    val currentOnProcessExit by rememberUpdatedState(onProcessExit)
    val currentOnFailure by rememberUpdatedState(onFailure)
    val currentOnTextSizeChange by rememberUpdatedState(onTextSizeChange)
    val focusObserver = LocalTerminalFocusObserver.current
    val isDark = isSystemInDarkTheme()
    val terminalColorScheme = remember(colorScheme, isDark) {
        createTerminalColorScheme(isDark, colorScheme)
    }

    val controller = remember(
        commandLine,
        commandArguments,
        workingDirectory.absolutePath,
        environmentOverrides
    ) {
        TerminalController(
            context = context.applicationContext,
            commandLine = commandLine,
            commandArguments = commandArguments,
            workingDir = workingDirectory,
            environmentOverrides = environmentOverrides,
            scope = scope,
            initialColorScheme = terminalColorScheme,
            initialTypeface = terminalTypeface,
            initialTextSizeDp = currentTextSizeDp,
            onTitleChanged = {},
            onFailure = { error -> currentOnFailure(error.message.orEmpty()) },
            onProcessExit = { exitCode -> currentOnProcessExit(exitCode) }
        )
    }

    LaunchedEffect(terminalColorScheme, currentTextSizeDp, terminalTypeface) {
        controller.updateAppearance(
            colorScheme = terminalColorScheme,
            textSizeDp = currentTextSizeDp,
            typeface = terminalTypeface
        )
    }

    DisposableEffect(controller, sessionHandle) {
        sessionHandle?.bind(controller)
        onDispose {
            focusObserver(false)
            sessionHandle?.unbind(controller)
            controller.close()
        }
    }

    Column(modifier = modifier) {
        TerminalView(
            state = controller.terminalState,
            onTextSizeChange = { next ->
                currentOnTextSizeChange(
                    next.coerceIn(
                        TerminalDefaults.MIN_TEXT_SIZE_DP,
                        TerminalDefaults.MAX_TEXT_SIZE_DP
                    )
                )
            },
            onFocusChanged = focusObserver,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )

        TerminalExtraKeysBar(
            state = controller.terminalState,
            onInterrupt = { controller.interrupt() },
            modifier = Modifier.padding(vertical = 2.dp)
        )
    }
}

internal class TerminalSessionHandle {
    private var controller: TerminalController? = null

    internal fun bind(controller: TerminalController) {
        this.controller = controller
    }

    internal fun unbind(controller: TerminalController) {
        if (this.controller === controller) this.controller = null
    }

    fun terminate() {
        controller?.terminate()
    }
}
