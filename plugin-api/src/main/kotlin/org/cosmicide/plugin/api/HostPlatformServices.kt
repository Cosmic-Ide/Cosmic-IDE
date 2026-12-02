/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.api

import android.content.Context
import java.io.File

/**
 * Core Android platform service keys owned by `:plugin-api` so `:plugin-runtime` does not depend on `:ide-api`.
 */
object HostPlatformServices {
    @JvmField
    val APPLICATION_CONTEXT = ServiceKey(
        "android.applicationContext",
        Context::class.java
    )

    @JvmField
    val PLUGIN_DIRECTORY = ServiceKey(
        "android.pluginDirectory",
        File::class.java
    )
}
