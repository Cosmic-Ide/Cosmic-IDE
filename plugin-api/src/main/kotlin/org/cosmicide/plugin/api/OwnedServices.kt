/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.api

import kotlinx.coroutines.flow.Flow

/**
 * Handle representing a leased owned service.
 * Calling [get] returns the instance if currently available and active, or null if withdrawn or closed.
 */
interface ServiceLease<T : Any> {
    fun get(): T?
}

/**
 * Service hub for inter-plugin service sharing.
 *
 * Plugins can publish services under a [ServiceKey] to be consumed by dependent plugins.
 * Consumers see publications from themselves and direct declared dependencies whose version
 * constraints match.
 */
interface OwnedServices {

    /**
     * Publishes a service under [key].
     *
     * Throws [IllegalStateException] if a live publication under this key already exists globally.
     * The returned [Disposable] withdraws the service when disposed.
     */
    fun <T : Any> publish(key: ServiceKey<T>, instance: T): Disposable

    /**
     * Obtains a lease for the service identified by [key], if published and visible.
     */
    fun <T : Any> lease(key: ServiceKey<T>): ServiceLease<T>?

    /**
     * Cold flow observing availability of the service under [key].
     * Emits null when absent/withdrawn, or a [ServiceLease] when available.
     */
    fun <T : Any> observe(key: ServiceKey<T>): Flow<ServiceLease<T>?>

    companion object {
        @JvmField
        val KEY = ServiceKey("org.cosmicide.plugin.ownedServices", OwnedServices::class.java)
    }
}
