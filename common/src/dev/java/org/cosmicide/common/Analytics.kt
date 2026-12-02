/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.common

import android.content.Context
import android.os.Bundle

object Analytics {

    @Volatile
    private var isAnalyticsCollectionEnabled = true

    @JvmStatic
    fun init(@Suppress("UNUSED_PARAMETER") context: Context) {
    }

    fun logEvent(
        @Suppress("UNUSED_PARAMETER") event: String,
        @Suppress("UNUSED_PARAMETER") value: Any
    ) {
        if (!isAnalyticsCollectionEnabled) return
    }

    fun logEvent(
        @Suppress("UNUSED_PARAMETER") event: String,
        @Suppress("UNUSED_PARAMETER") bundle: Bundle
    ) {
        if (!isAnalyticsCollectionEnabled) return
    }

    @JvmStatic
    fun logEvent(
        @Suppress("UNUSED_PARAMETER") event: String,
        @Suppress("UNUSED_PARAMETER") vararg pairs: Pair<String, String>
    ) {
        if (!isAnalyticsCollectionEnabled) return
    }

    @JvmStatic
    fun setAnalyticsCollectionEnabled(enabled: Boolean) {
        isAnalyticsCollectionEnabled = enabled
    }
}
