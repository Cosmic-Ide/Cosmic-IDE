/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class TerminalSessionTest {

    private class FakeTransport : TerminalTransport {
        val ptyToEmulatorSink = PipedOutputStream()
        override val inputStream = PipedInputStream(ptyToEmulatorSink)

        val receivedInput = ByteArrayOutputStream()
        val firstWriteLatch = CountDownLatch(1)
        override val outputStream = object : java.io.OutputStream() {
            override fun write(b: Int) {
                synchronized(receivedInput) { receivedInput.write(b) }
                firstWriteLatch.countDown()
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                synchronized(receivedInput) { receivedInput.write(b, off, len) }
                firstWriteLatch.countDown()
            }
        }

        val resizeHistory = mutableListOf<Pair<Int, Int>>()
        val interrupted = AtomicBoolean(false)
        val terminated = AtomicBoolean(false)
        val closed = AtomicBoolean(false)
        private val exitLatch = CountDownLatch(1)
        private var exitCode = 0

        override fun setTerminalSize(rows: Int, columns: Int) {
            synchronized(resizeHistory) {
                resizeHistory.add(rows to columns)
            }
        }

        override fun interrupt(): Boolean {
            interrupted.set(true)
            return true
        }

        override fun terminate() {
            terminated.set(true)
            runCatching { ptyToEmulatorSink.close() }
        }

        fun finishWith(code: Int) {
            exitCode = code
            runCatching { ptyToEmulatorSink.close() }
            exitLatch.countDown()
        }

        override fun waitFor(): Int {
            exitLatch.await(5, TimeUnit.SECONDS)
            return exitCode
        }

        override fun close() {
            closed.set(true)
            runCatching { ptyToEmulatorSink.close() }
            runCatching { inputStream.close() }
            exitLatch.countDown()
        }
    }

    @Test
    fun `session bridges transport output, input, resize, and exit lifecycle`() {
        val uiExecutor = Executors.newSingleThreadExecutor()
        val uiDispatcher = uiExecutor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        val transport = FakeTransport()
        val startedSize = AtomicInteger(0)
        val exitCodeLatch = CountDownLatch(1)
        val observedExitCode = AtomicInteger(-1)
        val titles = mutableListOf<String>()

        val session = TerminalSession(
            scope = scope,
            initialTypeface = null,
            uiDispatcher = uiDispatcher,
            ioDispatcher = Dispatchers.IO,
            startTransport = { rows, cols ->
                startedSize.set(rows * 1000 + cols)
                transport
            },
            onTitleChanged = { synchronized(titles) { titles.add(it) } },
            onProcessExit = { code ->
                observedExitCode.set(code)
                exitCodeLatch.countDown()
            }
        )

        try {
            session.resize(columns = 60, rows = 20)
            // Poll briefly for transport startup
            val deadline = System.currentTimeMillis() + 3000
            while (transport.resizeHistory.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            assertEquals(20_060, startedSize.get())
            assertTrue(transport.resizeHistory.contains(20 to 60))

            // Write user input through TerminalState -> inputSink -> session -> transport
            session.terminalState.sendText("ls -la\n")
            assertTrue(transport.firstWriteLatch.await(3, TimeUnit.SECONDS))
            val sent = synchronized(transport.receivedInput) {
                transport.receivedInput.toByteArray().toString(Charsets.UTF_8)
            }
            assertEquals("ls -la\n", sent)

            // Stream PTY output -> emulator
            transport.ptyToEmulatorSink.write("hello terminal\r\n".toByteArray())
            transport.ptyToEmulatorSink.flush()

            // Resize forwards to both emulator and transport
            session.resize(columns = 80, rows = 25)
            assertEquals(80, session.emulator.columns)
            assertEquals(25, session.emulator.rows)
            assertTrue(transport.resizeHistory.contains(25 to 80))

            // Interrupt forwards cleanly
            assertTrue(session.interrupt())
            assertTrue(transport.interrupted.get())

            // Finish transport and assert exit callback
            transport.finishWith(42)
            assertTrue(exitCodeLatch.await(3, TimeUnit.SECONDS))
            assertEquals(42, observedExitCode.get())
            assertTrue(transport.closed.get())
            assertTrue(synchronized(titles) { titles.contains("Exited (42)") })
        } finally {
            session.close()
            scope.cancel()
            uiExecutor.shutdownNow()
        }
    }
}
