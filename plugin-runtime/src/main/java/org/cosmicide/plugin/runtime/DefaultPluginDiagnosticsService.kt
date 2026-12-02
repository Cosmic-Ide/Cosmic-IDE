/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.runtime

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import org.cosmicide.plugin.api.PluginDiagnosticsService
import org.cosmicide.plugin.api.PluginFaultRecord
import org.cosmicide.plugin.api.PluginLogEntry

/**
 * Bounded, thread-safe in-memory implementation of [PluginDiagnosticsService].
 */
class DefaultPluginDiagnosticsService(
    private val maxLogs: Int = DEFAULT_MAX_LOGS,
    private val maxFaults: Int = DEFAULT_MAX_FAULTS
) : PluginDiagnosticsService {
    private val lock = Any()
    private val logEntries = ArrayDeque<PluginLogEntry>()
    private val faultRecords = ArrayDeque<PluginFaultRecord>()

    private val logsFlow = MutableStateFlow<List<PluginLogEntry>>(emptyList())
    private val faultsFlow = MutableStateFlow<List<PluginFaultRecord>>(emptyList())

    override fun recordLog(entry: PluginLogEntry) {
        synchronized(lock) {
            if (logEntries.size >= maxLogs) {
                logEntries.removeFirst()
            }
            logEntries.addLast(entry)
            logsFlow.value = logEntries.toList()
        }
    }

    override fun recordFault(pluginId: String, operation: String, error: Throwable) {
        val record = PluginFaultRecord(
            timestampMillis = System.currentTimeMillis(),
            pluginId = pluginId,
            operation = operation,
            message = error.message ?: error::class.java.simpleName,
            throwableType = error::class.java.name
        )
        synchronized(lock) {
            if (faultRecords.size >= maxFaults) {
                faultRecords.removeFirst()
            }
            faultRecords.addLast(record)
            faultsFlow.value = faultRecords.toList()
        }
    }

    override fun logs(pluginId: String?): List<PluginLogEntry> {
        val snapshot = logsFlow.value
        return if (pluginId == null) snapshot else snapshot.filter { it.pluginId == pluginId }
    }

    override fun faults(pluginId: String?): List<PluginFaultRecord> {
        val snapshot = faultsFlow.value
        return if (pluginId == null) snapshot else snapshot.filter { it.pluginId == pluginId }
    }

    override fun observeLogs(pluginId: String?): Flow<List<PluginLogEntry>> {
        return if (pluginId == null) {
            logsFlow.asStateFlow()
        } else {
            logsFlow.map { list -> list.filter { it.pluginId == pluginId } }
        }
    }

    override fun observeFaults(pluginId: String?): Flow<List<PluginFaultRecord>> {
        return if (pluginId == null) {
            faultsFlow.asStateFlow()
        } else {
            faultsFlow.map { list -> list.filter { it.pluginId == pluginId } }
        }
    }

    override fun clear(pluginId: String?) {
        synchronized(lock) {
            if (pluginId == null) {
                logEntries.clear()
                faultRecords.clear()
            } else {
                logEntries.removeAll { it.pluginId == pluginId }
                faultRecords.removeAll { it.pluginId == pluginId }
            }
            logsFlow.value = logEntries.toList()
            faultsFlow.value = faultRecords.toList()
        }
    }

    companion object {
        const val DEFAULT_MAX_LOGS = 500
        const val DEFAULT_MAX_FAULTS = 200
    }
}
