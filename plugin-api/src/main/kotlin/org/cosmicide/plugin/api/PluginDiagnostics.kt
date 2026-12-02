/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.api

import kotlinx.coroutines.flow.Flow

enum class PluginLogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR
}

data class PluginLogEntry(
    val timestampMillis: Long,
    val pluginId: String,
    val level: PluginLogLevel,
    val message: String,
    val throwableSummary: String? = null
)

data class PluginFaultRecord(
    val timestampMillis: Long,
    val pluginId: String,
    val operation: String,
    val message: String,
    val throwableType: String
)

/**
 * Host diagnostics collector exposing recent per-plugin log entries and isolated extension faults.
 */
interface PluginDiagnosticsService {
    fun recordLog(entry: PluginLogEntry)

    fun recordFault(pluginId: String, operation: String, error: Throwable)

    fun logs(pluginId: String? = null): List<PluginLogEntry>

    fun faults(pluginId: String? = null): List<PluginFaultRecord>

    fun observeLogs(pluginId: String? = null): Flow<List<PluginLogEntry>>

    fun observeFaults(pluginId: String? = null): Flow<List<PluginFaultRecord>>

    fun clear(pluginId: String? = null)

    companion object {
        @JvmField
        val KEY = ServiceKey(
            "org.cosmicide.plugin.diagnostics",
            PluginDiagnosticsService::class.java
        )
    }
}
