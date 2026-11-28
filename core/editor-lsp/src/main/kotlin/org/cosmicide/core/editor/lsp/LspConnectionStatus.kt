/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.lsp

/**
 * Represents the connection and initialization lifecycle of a Language Server Protocol integration.
 */
sealed interface LspConnectionStatus {
    /**
     * No active Language Server connection.
     */
    data object Disconnected : LspConnectionStatus

    /**
     * Language Server is currently launching or initializing asynchronously.
     */
    data class Connecting(val message: String? = null) : LspConnectionStatus

    /**
     * Language Server is initialized and ready for requests.
     */
    data object Connected : LspConnectionStatus

    /**
     * Language Server encountered a connection or initialization failure.
     */
    data class Error(val throwable: Throwable, val message: String? = throwable.localizedMessage) : LspConnectionStatus
}

/**
 * A no-op implementation of [LspServerClient] used when LSP is disconnected or initializing.
 */
object NoOpLspServerClient : LspServerClient
