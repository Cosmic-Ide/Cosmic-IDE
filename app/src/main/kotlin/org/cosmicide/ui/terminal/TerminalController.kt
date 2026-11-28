/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import kotlinx.coroutines.CoroutineScope
import org.cosmicide.core.terminal.model.TerminalColorScheme
import org.cosmicide.core.terminal.session.TerminalSession
import org.cosmicide.core.terminal.session.TerminalTransport
import org.cosmicide.core.terminal.ui.TerminalDefaults
import org.cosmicide.core.terminal.ui.TerminalState
import org.cosmicide.exec.linux.LinuxProcessRunner
import org.cosmicide.exec.linux.PtyProcess
import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal class TerminalController(
    private val context: Context,
    private val commandLine: String,
    private val commandArguments: List<String>? = null,
    private val workingDir: File,
    private val setup: Boolean = false,
    private val environmentOverrides: Map<String, String> = emptyMap(),
    scope: CoroutineScope,
    initialColorScheme: TerminalColorScheme,
    initialTypeface: Typeface,
    initialTextSizeDp: Int,
    onTitleChanged: (String) -> Unit,
    onFailure: (Throwable) -> Unit,
    onProcessExit: (Int) -> Unit,
) {
    val session = TerminalSession(
        scope = scope,
        initialColorScheme = initialColorScheme,
        initialTypeface = initialTypeface,
        initialTextSizeDp = initialTextSizeDp,
        maxScrollbackRows = TerminalDefaults.DEFAULT_SCROLLBACK_ROWS,
        startTransport = { rows, columns ->
            val config = createTerminalConfig(
                context = context,
                commandLine = commandLine,
                commandArguments = commandArguments,
                workingDir = workingDir,
                setup = setup,
                environmentOverrides = environmentOverrides,
                rows = rows,
                columns = columns,
            )
            PtyTerminalTransport(LinuxProcessRunner.startWithPty(context, config))
        },
        onTitleChanged = onTitleChanged,
        onClipboardCopy = { text ->
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Terminal", text))
        },
        onFailure = onFailure,
        onProcessExit = onProcessExit,
    )

    val terminalState: TerminalState
        get() = session.terminalState

    fun updateAppearance(
        colorScheme: TerminalColorScheme,
        textSizeDp: Int,
        typeface: Typeface,
    ) = session.updateAppearance(colorScheme, textSizeDp, typeface)

    fun terminate() = session.terminate()

    fun interrupt(): Boolean = session.interrupt()

    fun close() = session.close()
}

private class PtyTerminalTransport(
    private val process: PtyProcess,
) : TerminalTransport {
    override val inputStream: InputStream = process.getInputStream()
    override val outputStream: OutputStream = process.getOutputStream()

    override fun setTerminalSize(rows: Int, columns: Int) {
        process.setTerminalSize(rows, columns)
    }

    override fun interrupt(): Boolean = process.interrupt()

    override fun terminate() {
        process.terminate()
    }

    override fun waitFor(): Int = process.waitFor()

    override fun close() {
        process.close()
    }
}

private fun createTerminalConfig(
    context: Context,
    commandLine: String,
    commandArguments: List<String>? = null,
    workingDir: File,
    setup: Boolean,
    environmentOverrides: Map<String, String> = emptyMap(),
    rows: Int,
    columns: Int,
): LinuxProcessRunner.Configuration {
    val commandParts = if (commandArguments == null) {
        LinuxProcessRunner.parseCommandLine(commandLine)
    } else {
        listOf(commandLine) + commandArguments
    }
    if (commandParts.isEmpty()) {
        throw IllegalArgumentException("No command provided")
    }

    val pathEntries = LinuxProcessRunner.getPathEntries(
        LinuxProcessRunner.runtimeDir(context, setup)
    )

    val binary = LinuxProcessRunner.resolveExecutable(
        commandName = commandParts.first(),
        workingDir = workingDir,
        pathEntries = pathEntries
    )

    return LinuxProcessRunner.Configuration(
        binary = binary,
        arguments = commandParts.drop(1),
        workingDir = workingDir,
        setup = setup,
        environmentOverrides = environmentOverrides,
        pathEntries = pathEntries,
        usePty = true,
        terminalRows = rows,
        terminalColumns = columns
    )
}
