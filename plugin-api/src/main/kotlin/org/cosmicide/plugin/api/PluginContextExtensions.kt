/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.api

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Registers a contribution under this plugin's id and tracks its disposable for cleanup. */
fun <T : Any> PluginContext.register(
    point: ExtensionPoint<T>,
    extension: T,
    priority: Int = 0
): Disposable = registerDisposable(extensions.register(point, extension, descriptor.id, priority))

/** Tracks synchronous cleanup using the context's disposal policy. Returns a handle for early cleanup. */
fun PluginContext.onDispose(cleanup: () -> Unit): Disposable =
    registerDisposable(Disposable(cleanup))

/**
 * Launches cooperative work in the host-provided lifecycle scope, inheriting its dispatcher and Job.
 * No detached fallback is created: throws [IllegalStateException] if the service is unavailable
 * (for example, on an older host or after context close). Cancellation does not interrupt blocking
 * code. Coroutine finalizers must tolerate registered resources already being disposed.
 */
fun PluginContext.launch(block: suspend CoroutineScope.() -> Unit): Job =
    services.require(PluginCoroutineScope.KEY).scope.launch(block = block)

/** Event bus for this plugin context. */
val PluginContext.events: PluginEvents
    get() = services.require(PluginEvents.KEY)

/** Namespaced key-value settings for this plugin context. */
val PluginContext.settings: PluginSettings
    get() = services.require(PluginSettings.KEY)

/** Isolated data and cache directories for this plugin context. */
val PluginContext.storage: PluginStorage
    get() = services.require(PluginStorage.KEY)

/** Owned services hub for inter-plugin service sharing. */
val PluginContext.ownedServices: OwnedServices?
    get() = services.get(OwnedServices.KEY)

/**
 * Publishes a service under [key] using [OwnedServices].
 * Automatically tracks the registration for cleanup when the plugin context closes.
 */
fun <T : Any> PluginContext.publishService(key: ServiceKey<T>, instance: T): Disposable {
    val owned = services.require(OwnedServices.KEY)
    val disposable = owned.publish(key, instance)
    return registerDisposable(disposable)
}

/**
 * Obtains a lease for an owned service published by a declared dependency.
 */
fun <T : Any> PluginContext.leaseService(key: ServiceKey<T>): ServiceLease<T>? =
    ownedServices?.lease(key)

/**
 * Gets the current active instance of an owned service, or null if unavailable.
 */
fun <T : Any> PluginContext.getService(key: ServiceKey<T>): T? =
    leaseService(key)?.get()

/**
 * Observes availability of an owned service as a cold Flow.
 */
fun <T : Any> PluginContext.observeService(key: ServiceKey<T>): Flow<T?> =
    ownedServices?.observe(key)?.map { it?.get() } ?: emptyFlow()

/**
 * Checks if a specific plugin is currently loaded and active.
 */
fun PluginContext.isPluginActive(pluginId: String): Boolean {
    val manager = services.get(PluginManager.KEY) ?: return false
    return manager.plugins.any { it.descriptor.id == pluginId && it.state == PluginState.ACTIVE }
}

/**
 * Returns the plugin handle for [pluginId], or null if not discovered.
 */
fun PluginContext.getPlugin(pluginId: String): PluginHandle? {
    val manager = services.get(PluginManager.KEY) ?: return null
    return manager.plugins.firstOrNull { it.descriptor.id == pluginId }
}

/**
 * Returns true if this plugin's manifest declares [capability].
 */
fun PluginContext.hasCapability(capability: String): Boolean =
    capability in descriptor.capabilities

/**
 * Verifies this plugin declared [capability], throwing [MissingPluginCapabilityException] otherwise.
 */
fun PluginContext.requireCapability(capability: String) {
    if (!hasCapability(capability)) {
        throw MissingPluginCapabilityException(descriptor.id, capability)
    }
}

/** Optional host diagnostics service for structured plugin logs and fault records. */
val PluginContext.diagnostics: PluginDiagnosticsService?
    get() = services.get(PluginDiagnosticsService.KEY)
