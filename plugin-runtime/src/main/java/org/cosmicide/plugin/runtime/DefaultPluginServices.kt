/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.runtime

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.cosmicide.plugin.api.PluginEvents
import org.cosmicide.plugin.api.PluginSettings
import org.cosmicide.plugin.api.PluginStorage
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Implementation of [PluginEvents] with isolated per-class and per-topic flows.
 */
class DefaultPluginEvents : PluginEvents {
    private val flows = ConcurrentHashMap<Class<*>, MutableSharedFlow<Any>>()
    private val topicFlows = ConcurrentHashMap<String, MutableSharedFlow<Any>>()

    private fun getOrCreateFlow(eventClass: Class<*>): MutableSharedFlow<Any> {
        return flows.getOrPut(eventClass) {
            MutableSharedFlow(
                replay = 0,
                extraBufferCapacity = 64,
                onBufferOverflow = BufferOverflow.DROP_OLDEST
            )
        }
    }

    private fun getOrCreateTopicFlow(topic: String): MutableSharedFlow<Any> {
        return topicFlows.getOrPut(topic) {
            MutableSharedFlow(
                replay = 0,
                extraBufferCapacity = 64,
                onBufferOverflow = BufferOverflow.DROP_OLDEST
            )
        }
    }

    override fun <T : Any> emit(eventClass: Class<T>, event: T) {
        getOrCreateFlow(eventClass).tryEmit(event)
    }

    override fun <T : Any> observe(eventClass: Class<T>): Flow<T> {
        @Suppress("UNCHECKED_CAST")
        return getOrCreateFlow(eventClass).asSharedFlow() as Flow<T>
    }

    override fun emit(topic: String, event: Any) {
        getOrCreateTopicFlow(topic).tryEmit(event)
    }

    override fun observe(topic: String): Flow<Any> {
        return getOrCreateTopicFlow(topic).asSharedFlow()
    }
}

/**
 * Namespaced implementation of [PluginSettings] backed by [SharedPreferences] with an in-memory
 * fallback for headless/test contexts.
 */
class DefaultPluginSettings(
    context: Context,
    pluginId: String
) : PluginSettings {
    private val prefs: SharedPreferences? = try {
        context.getSharedPreferences("plugin_settings_$pluginId", Context.MODE_PRIVATE)
    } catch (_: Exception) {
        null
    }

    private val memoryStore = ConcurrentHashMap<String, Any>()
    private val stringFlows = ConcurrentHashMap<String, MutableStateFlow<String>>()
    private val booleanFlows = ConcurrentHashMap<String, MutableStateFlow<Boolean>>()
    private val intFlows = ConcurrentHashMap<String, MutableStateFlow<Int>>()

    override fun getString(key: String, default: String): String =
        prefs?.getString(key, default) ?: (memoryStore[key] as? String) ?: default

    override fun putString(key: String, value: String) {
        if (prefs != null) {
            prefs.edit().putString(key, value).apply()
        } else {
            memoryStore[key] = value
        }
        stringFlows[key]?.value = value
    }

    override fun getBoolean(key: String, default: Boolean): Boolean =
        prefs?.getBoolean(key, default) ?: (memoryStore[key] as? Boolean) ?: default

    override fun putBoolean(key: String, value: Boolean) {
        if (prefs != null) {
            prefs.edit().putBoolean(key, value).apply()
        } else {
            memoryStore[key] = value
        }
        booleanFlows[key]?.value = value
    }

    override fun getInt(key: String, default: Int): Int =
        prefs?.getInt(key, default) ?: (memoryStore[key] as? Int) ?: default

    override fun putInt(key: String, value: Int) {
        if (prefs != null) {
            prefs.edit().putInt(key, value).apply()
        } else {
            memoryStore[key] = value
        }
        intFlows[key]?.value = value
    }

    override fun getLong(key: String, default: Long): Long =
        prefs?.getLong(key, default) ?: (memoryStore[key] as? Long) ?: default

    override fun putLong(key: String, value: Long) {
        if (prefs != null) {
            prefs.edit().putLong(key, value).apply()
        } else {
            memoryStore[key] = value
        }
    }

    override fun getFloat(key: String, default: Float): Float =
        prefs?.getFloat(key, default) ?: (memoryStore[key] as? Float) ?: default

    override fun putFloat(key: String, value: Float) {
        if (prefs != null) {
            prefs.edit().putFloat(key, value).apply()
        } else {
            memoryStore[key] = value
        }
    }

    override fun getStringSet(key: String, default: Set<String>): Set<String> {
        val stored = prefs?.getStringSet(key, null)
            ?: @Suppress("UNCHECKED_CAST") (memoryStore[key] as? Set<String>)
        return stored?.toSet() ?: default
    }

    override fun putStringSet(key: String, value: Set<String>) {
        val copy = value.toSet()
        if (prefs != null) {
            prefs.edit().putStringSet(key, copy).apply()
        } else {
            memoryStore[key] = copy
        }
    }

    override fun contains(key: String): Boolean =
        prefs?.contains(key) ?: memoryStore.containsKey(key)

    override fun remove(key: String) {
        if (prefs != null) {
            prefs.edit().remove(key).apply()
        } else {
            memoryStore.remove(key)
        }
        stringFlows[key]?.value = ""
        booleanFlows[key]?.value = false
        intFlows[key]?.value = 0
    }

    override fun clear() {
        if (prefs != null) {
            prefs.edit().clear().apply()
        } else {
            memoryStore.clear()
        }
        stringFlows.values.forEach { it.value = "" }
        booleanFlows.values.forEach { it.value = false }
        intFlows.values.forEach { it.value = 0 }
    }

    override fun keys(): Set<String> =
        prefs?.all?.keys?.toSet() ?: memoryStore.keys.toSet()

    override fun observeString(key: String, default: String): Flow<String> {
        val flow = stringFlows.getOrPut(key) { MutableStateFlow(getString(key, default)) }
        return flow.asStateFlow()
    }

    override fun observeBoolean(key: String, default: Boolean): Flow<Boolean> {
        val flow = booleanFlows.getOrPut(key) { MutableStateFlow(getBoolean(key, default)) }
        return flow.asStateFlow()
    }

    override fun observeInt(key: String, default: Int): Flow<Int> {
        val flow = intFlows.getOrPut(key) { MutableStateFlow(getInt(key, default)) }
        return flow.asStateFlow()
    }
}

/**
 * Isolated implementation of [PluginStorage].
 */
class DefaultPluginStorage(
    context: Context,
    pluginId: String
) : PluginStorage {
    private val safeId: String = run {
        require(pluginId.isNotBlank() && pluginId != "." && pluginId != ".." && !pluginId.contains("..")) {
            "Invalid plugin storage id: $pluginId"
        }
        pluginId.replace(Regex("[^A-Za-z0-9_.-]"), "_").also {
            require(it.isNotBlank() && it != "." && it != ".." && !it.startsWith(".")) {
                "Invalid sanitized plugin storage id: $it"
            }
        }
    }

    override val dataDir: File = resolveConfinedDir(context.filesDir, "plugin_data")

    override val cacheDir: File = resolveConfinedDir(context.cacheDir, "plugin_cache")

    private fun resolveConfinedDir(rootDir: File?, subdir: String): File {
        val root = checkNotNull(rootDir) { "Storage root is unavailable for plugin $safeId" }
        val base = File(root, subdir).canonicalFile
        val target = File(base, safeId).canonicalFile
        require(target.toPath().startsWith(base.toPath()) && target != base) {
            "Plugin storage directory escapes root: $safeId"
        }
        return target.also { runCatching { it.mkdirs() } }
    }
}
