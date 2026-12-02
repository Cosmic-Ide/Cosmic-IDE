/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.runtime

import android.util.Log
import org.cosmicide.plugin.api.PluginDiagnosticsService
import org.cosmicide.plugin.api.PluginLogEntry
import org.cosmicide.plugin.api.PluginLogLevel
import org.cosmicide.plugin.api.PluginLogger

class AndroidPluginLogger(
    private val pluginId: String,
    private val diagnostics: PluginDiagnosticsService? = null
) : PluginLogger {

    private val tag = "CosmicPlugin:$pluginId"

    override fun debug(message: String) {
        record(PluginLogLevel.DEBUG, message, null)
        runCatching { Log.d(tag, message) }
    }

    override fun info(message: String) {
        record(PluginLogLevel.INFO, message, null)
        runCatching { Log.i(tag, message) }
    }

    override fun warn(message: String, throwable: Throwable?) {
        throwable?.printStackTrace()
        record(PluginLogLevel.WARN, message, throwable)
        runCatching { Log.w(tag, message, throwable) }
    }

    override fun error(message: String, throwable: Throwable?) {
        throwable?.printStackTrace()
        record(PluginLogLevel.ERROR, message, throwable)
        runCatching { Log.e(tag, message, throwable) }
    }

    private fun record(level: PluginLogLevel, message: String, throwable: Throwable?) {
        diagnostics?.recordLog(
            PluginLogEntry(
                timestampMillis = System.currentTimeMillis(),
                pluginId = pluginId,
                level = level,
                message = message,
                throwableSummary = throwable?.let { "${it::class.java.simpleName}: ${it.message.orEmpty()}" }
            )
        )
    }
}
