/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.runtime

import org.cosmicide.plugin.api.DefaultServiceRegistry
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.MutableServiceRegistry
import org.cosmicide.plugin.api.ServiceKey
import org.cosmicide.plugin.api.ServiceRegistry

/**
 * A read-through service registry combining local overrides with live host service lookups.
 */
class LayeredServiceRegistry(
    private val parent: ServiceRegistry
) : MutableServiceRegistry {
    private val local = DefaultServiceRegistry()

    override fun <T : Any> register(key: ServiceKey<T>, instance: T): Disposable =
        local.register(key, instance)

    override fun unregister(key: ServiceKey<*>) =
        local.unregister(key)

    override fun <T : Any> get(key: ServiceKey<T>): T? =
        local.get(key) ?: parent.get(key)

    override fun copy(): MutableServiceRegistry =
        LayeredServiceRegistry(parent).also {
            it.local.services.putAll(local.services)
        }
}
