/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.session

import android.graphics.Typeface
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.core.terminal.emulator.TerminalEmulator
import org.cosmicide.core.terminal.emulator.TerminalHostListener
import org.cosmicide.core.terminal.model.TerminalColorScheme
import org.cosmicide.core.terminal.ui.TerminalDefaults
import org.cosmicide.core.terminal.ui.TerminalInputSink
import org.cosmicide.core.terminal.ui.TerminalState
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

/**
 * Abstraction over a bidirectional PTY-backed process or stream attached to [TerminalSession].
 */
interface TerminalTransport {
    val inputStream: InputStream
    val outputStream: OutputStream
    fun setTerminalSize(rows: Int, columns: Int)
    fun interrupt(): Boolean
    fun terminate()
    fun waitFor(): Int
    fun close()
}

/**
 * Bridges a [TerminalTransport] PTY stream with [TerminalEmulator] and Compose [TerminalState].
 *
 * Reads PTY bytes on [Dispatchers.IO] with a reusable 32 KiB buffer, coalesces screen dirty
 * notifications via a conflated channel, and serializes outgoing input on an unbounded IO queue.
 */
class TerminalSession(
    private val scope: CoroutineScope,
    initialColorScheme: TerminalColorScheme = TerminalColorScheme.defaultDark(),
    initialTypeface: Typeface? = Typeface.MONOSPACE,
    initialTextSizeDp: Int = 14,
    maxScrollbackRows: Int = TerminalDefaults.DEFAULT_SCROLLBACK_ROWS,
    private val uiDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val startTransport: suspend (rows: Int, columns: Int) -> TerminalTransport,
    private val onTitleChanged: (String) -> Unit = {},
    private val onClipboardCopy: (String) -> Unit = {},
    private val onBell: () -> Unit = {},
    private val onFailure: (Throwable) -> Unit = {},
    private val onProcessExit: (Int) -> Unit = {},
) {
    private val closed = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val terminationRequested = AtomicBoolean(false)
    private val lock = Any()

    private val dirtySignal = Channel<Unit>(Channel.CONFLATED)
    private val writeQueue = Channel<ByteArray>(Channel.UNLIMITED)

    private var transport: TerminalTransport? = null
    private var transportOutput: OutputStream? = null
    private var processJob: Job? = null
    private var writerJob: Job? = null
    private var uiSyncJob: Job? = null

    private var currentRows: Int = 24
    private var currentColumns: Int = 80

    private val hostListener = object : TerminalHostListener {
        override fun writeToPty(data: ByteArray, offset: Int, length: Int) {
            write(data, offset, length)
        }

        override fun onTitleChanged(title: String) {
            scope.launch(uiDispatcher) {
                if (!closed.get()) {
                    this@TerminalSession.onTitleChanged(title)
                }
            }
        }

        override fun onBell() {
            scope.launch(uiDispatcher) {
                if (!closed.get()) {
                    this@TerminalSession.onBell()
                }
            }
        }

        override fun onClipboardCopy(text: String) {
            scope.launch(uiDispatcher) {
                if (!closed.get()) {
                    this@TerminalSession.onClipboardCopy(text)
                }
            }
        }

        override fun onScreenDirty() {
            dirtySignal.trySend(Unit)
        }
    }

    val emulator = TerminalEmulator(
        initialColumns = currentColumns,
        initialRows = currentRows,
        maxScrollbackRows = maxScrollbackRows,
        listener = hostListener,
        colorScheme = initialColorScheme
    )

    private val inputSink = object : TerminalInputSink {
        override fun sendBytes(bytes: ByteArray, offset: Int, length: Int) {
            write(bytes, offset, length)
        }

        override fun onTerminalResize(columns: Int, rows: Int) {
            resize(columns, rows)
        }
    }

    val terminalState = TerminalState(
        emulator = emulator,
        inputSink = inputSink,
        initialColorScheme = initialColorScheme,
        initialTypeface = initialTypeface,
        initialTextSizeDp = initialTextSizeDp
    )

    init {
        uiSyncJob = scope.launch(uiDispatcher) {
            for (@Suppress("UNUSED_VARIABLE") signal in dirtySignal) {
                if (closed.get()) break
                terminalState.invalidateFrame()
                // Throttle only when consecutive dirty signals are already queued
                if (dirtySignal.tryReceive().isSuccess) {
                    delay(8.milliseconds)
                }
            }
        }

        writerJob = scope.launch(ioDispatcher) {
            for (chunk in writeQueue) {
                if (closed.get()) break
                try {
                    synchronized(lock) {
                        transportOutput?.write(chunk)
                        transportOutput?.flush()
                    }
                } catch (e: Exception) {
                    if (!closed.get()) {
                        withContext(uiDispatcher) {
                            onFailure(e)
                        }
                    }
                }
            }
        }
    }

    fun updateAppearance(
        colorScheme: TerminalColorScheme,
        textSizeDp: Int,
        typeface: Typeface
    ) {
        if (closed.get()) return
        terminalState.updateColorScheme(colorScheme)
        terminalState.textSizeDp = textSizeDp
        terminalState.typeface = typeface
    }

    fun resize(columns: Int, rows: Int) {
        if (closed.get()) return
        val cols = columns.coerceAtLeast(4)
        val r = rows.coerceAtLeast(4)
        val sizeChanged = (cols != currentColumns || r != currentRows)
        currentColumns = cols
        currentRows = r

        if (sizeChanged) {
            emulator.resize(cols, r)
            synchronized(lock) {
                transport?.setTerminalSize(r, cols)
            }
        }

        if (started.compareAndSet(false, true)) {
            startProcess(rows = r, columns = cols)
        }
    }

    fun ensureStarted() {
        if (closed.get()) return
        if (started.compareAndSet(false, true)) {
            startProcess(rows = currentRows, columns = currentColumns)
        }
    }

    fun write(data: String) {
        val bytes = data.toByteArray(StandardCharsets.UTF_8)
        write(bytes, 0, bytes.size)
    }

    fun write(data: ByteArray, offset: Int = 0, count: Int = data.size) {
        if (closed.get() || count <= 0) return
        val copy = data.copyOfRange(offset, offset + count)
        writeQueue.trySend(copy)
    }

    fun sendEndOfTextAndInterrupt() {
        write(byteArrayOf(3), 0, 1)
        interrupt()
    }

    fun terminate() {
        terminationRequested.set(true)
        synchronized(lock) {
            transport?.terminate()
        }
    }

    fun interrupt(): Boolean {
        return synchronized(lock) {
            transport?.interrupt() ?: false
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return

        dirtySignal.close()
        writeQueue.close()
        uiSyncJob?.cancel()
        uiSyncJob = null
        writerJob?.cancel()
        writerJob = null
        processJob?.cancel()
        processJob = null

        synchronized(lock) {
            transport?.terminate()
            transport?.close()
            transport = null
            transportOutput = null
        }
    }

    private fun startProcess(rows: Int, columns: Int) {
        if (processJob != null) return

        processJob = scope.launch(ioDispatcher) {
            var startedTransport: TerminalTransport? = null

            try {
                val newTransport = startTransport(rows, columns)
                startedTransport = newTransport

                if (closed.get()) {
                    newTransport.terminate()
                    newTransport.waitFor()
                    newTransport.close()
                    return@launch
                }

                val rejected = synchronized(lock) {
                    if (closed.get()) {
                        true
                    } else {
                        transport = newTransport
                        transportOutput = newTransport.outputStream
                        newTransport.setTerminalSize(currentRows, currentColumns)
                        false
                    }
                }

                if (rejected) {
                    newTransport.terminate()
                    newTransport.waitFor()
                    newTransport.close()
                    return@launch
                }

                if (terminationRequested.get()) newTransport.terminate()

                val input = newTransport.inputStream
                val buffer = ByteArray(32768)

                while (!closed.get()) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    emulator.processBytes(buffer, 0, read)
                }

                val exitCode = newTransport.waitFor()

                synchronized(lock) {
                    if (transport === newTransport) {
                        transport = null
                        transportOutput = null
                    }
                }

                newTransport.close()

                if (!closed.get()) {
                    withContext(uiDispatcher) {
                        onTitleChanged("Exited ($exitCode)")
                        onProcessExit(exitCode)
                    }
                }
            } catch (e: Throwable) {
                if (!closed.get()) {
                    withContext(uiDispatcher) {
                        onFailure(e)
                    }
                }
            } finally {
                startedTransport?.close()
            }
        }
    }
}
