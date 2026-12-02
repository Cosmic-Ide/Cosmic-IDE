/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.runtime

import org.cosmicide.plugin.api.PluginDiagnosticsService

/**
 * Fault-isolation helper for executing third-party plugin extension callbacks without crashing the host.
 * Rethrows fatal [VirtualMachineError] and [ThreadDeath] errors while recording recoverable failures
 * into [PluginDiagnosticsService].
 */
object SafeExtensionExecutor {
    inline fun <T> run(
        pluginId: String,
        operation: String,
        diagnostics: PluginDiagnosticsService? = null,
        fallback: T,
        block: () -> T
    ): T {
        return try {
            block()
        } catch (error: Throwable) {
            if (error is VirtualMachineError || error is ThreadDeath) throw error
            error.printStackTrace()
            diagnostics?.recordFault(pluginId, operation, error)
            fallback
        }
    }

    suspend inline fun <T> runSuspend(
        pluginId: String,
        operation: String,
        diagnostics: PluginDiagnosticsService? = null,
        fallback: T,
        crossinline block: suspend () -> T
    ): T {
        return try {
            block()
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            if (error is VirtualMachineError || error is ThreadDeath) throw error
            error.printStackTrace()
            diagnostics?.recordFault(pluginId, operation, error)
            fallback
        }
    }
}
