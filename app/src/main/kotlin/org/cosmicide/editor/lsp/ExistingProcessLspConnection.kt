/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import org.cosmicide.editor.LspServerConnection
import java.io.InputStream
import java.io.OutputStream

class ExistingProcessLspConnection(
    private val processProvider: () -> Process?
) : LspServerConnection {

    private var process: Process? = null
    private var closed = false

    override fun start() {
        process = processProvider()
            ?: throw IllegalStateException("Language server process is not running")
        closed = false
    }

    override val outputStream: OutputStream
        get() = process?.outputStream
            ?: throw IllegalStateException("Language server process not started")

    override val inputStream: InputStream
        get() = process?.inputStream
            ?: throw IllegalStateException("Language server process not started")

    override val isClosed: Boolean
        get() = closed

    override fun close() {
        if (!closed) {
            closed = true
            val p = process
            process = null
            if (p != null && p.isAlive) {
                val exited = runCatching { p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)
                if (!exited && p.isAlive) {
                    p.destroy()
                    if (runCatching { !p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(true) && p.isAlive) {
                        p.destroyForcibly()
                    }
                }
            }
        }
    }
}
