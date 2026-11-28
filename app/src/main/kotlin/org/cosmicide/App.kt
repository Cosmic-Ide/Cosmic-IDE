/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide

import android.app.Application
import android.os.Build
import org.cosmicide.common.Analytics
import org.cosmicide.common.IndexManager
import org.cosmicide.common.MemoryMonitor
import org.cosmicide.common.MemoryUtils
import org.cosmicide.common.Prefs
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.plugin.api.hook.HookManager
import org.cosmicide.util.FileUtil
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.ref.WeakReference
import java.time.ZonedDateTime
import java.util.Locale
import java.util.TimeZone

class App : Application() {

    private lateinit var memoryMonitor: MemoryMonitor

    companion object {

        /**
         * The application instance.
         */
        @JvmStatic
        lateinit var instance: WeakReference<App>
    }

    override fun onCreate() {
        super.onCreate()

        if (FileUtil.isInitialized.not()) return

        Analytics.init(this@App)

        Analytics.logEvent(
            "user_metrics",
            "name" to Prefs.clientName,
            "theme" to Prefs.appTheme,
            "language" to Locale.getDefault().language,
            "timezone" to TimeZone.getDefault().id,
            "sdk" to (Build.VERSION.SDK_INT.toString() + " (" + Build.SUPPORTED_ABIS.joinToString(", ") + ")"),
            "device" to (Build.DEVICE + " " + Build.DEVICE + " " + Build.PRODUCT),
            "fingerprint" to Build.FINGERPRINT,
            "hardware" to Build.HARDWARE,
            "version" to BuildConfig.VERSION_NAME + if (BuildConfig.GIT_COMMIT.isNotEmpty()) " (${BuildConfig.GIT_COMMIT})" else "",
        )
        Analytics.logEvent(
            "app_start",
            "time" to ZonedDateTime.now().toString(),
        )

        instance = WeakReference(this)
        HookManager.context = WeakReference(this)

        IndexManager.init(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            HiddenApiBypass.addHiddenApiExemptions()
        }

        CosmicPluginHost.init(this)

        memoryMonitor = MemoryMonitor(intervalMs = 5000L) { pressure ->
            if (pressure == MemoryUtils.MemoryPressure.CRITICAL) {
                android.util.Log.w("App", "Critical memory pressure: throttling LSP servers")
            }
        }
        memoryMonitor.start()

        Analytics.setAnalyticsCollectionEnabled(Prefs.analyticsEnabled)

        try {
            android.system.Os.chmod(applicationInfo.dataDir, 448 /* 0700 */)
        } catch (_: Throwable) {
        }
    }

    override fun onTerminate() {
        super.onTerminate()
        if (::memoryMonitor.isInitialized) {
            memoryMonitor.stop()
        }
        org.cosmicide.editor.lsp.LspSessionManager.closeAllSessions()
        IndexManager.shutdown()
    }
}
