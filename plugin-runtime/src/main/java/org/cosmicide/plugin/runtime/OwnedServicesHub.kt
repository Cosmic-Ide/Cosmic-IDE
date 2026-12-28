/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 */
package org.cosmicide.plugin.runtime

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.OwnedServices
import org.cosmicide.plugin.api.PluginDescriptor
import org.cosmicide.plugin.api.ServiceKey
import org.cosmicide.plugin.api.ServiceLease
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hub managing inter-plugin owned service publications, leases, and versioned visibility.
 */
internal class OwnedServicesHub {
    private val lock = Any()

    private class PublishedEntry<T : Any>(
        val key: ServiceKey<T>,
        @Volatile var publisherId: String,
        @Volatile var publisherVersion: String,
        @Volatile var instance: T?,
        @Volatile var token: Any = Any(),
        val versionFlow: MutableStateFlow<Long> = MutableStateFlow(0L)
    )

    private val publications = ConcurrentHashMap<ServiceKey<*>, PublishedEntry<*>>()

    fun forContext(consumerDescriptor: PluginDescriptor): ContextOwnedServices {
        return ContextOwnedServices(consumerDescriptor)
    }

    inner class ContextOwnedServices(
        private val consumer: PluginDescriptor
    ) : OwnedServices {
        private val contextClosed = AtomicBoolean(false)
        private val contextPublications = mutableListOf<Disposable>()

        fun close() {
            if (contextClosed.compareAndSet(false, true)) {
                val toDispose = synchronized(lock) {
                    val list = contextPublications.reversed().toList()
                    contextPublications.clear()
                    list
                }
                toDispose.forEach { it.dispose() }
            }
        }

        override fun <T : Any> publish(key: ServiceKey<T>, instance: T): Disposable {
            check(!contextClosed.get()) { "Plugin context is closed: ${consumer.id}" }
            require(key.type.isInstance(instance)) {
                "Service instance ${instance::class.java.name} is not an instance of ${key.type.name}"
            }

            val token = Any()
            val disposable: Disposable
            synchronized(lock) {
                check(!contextClosed.get()) { "Plugin context is closed: ${consumer.id}" }
                @Suppress("UNCHECKED_CAST")
                val existing = publications[key] as? PublishedEntry<T>
                if (existing != null && existing.instance != null) {
                    throw IllegalStateException(
                        "Owned service '${key.name}' is already published by plugin '${existing.publisherId}'"
                    )
                }

                val entry = existing ?: PublishedEntry(
                    key = key,
                    publisherId = consumer.id,
                    publisherVersion = consumer.version,
                    instance = instance,
                    token = token
                ).also { publications[key] = it }

                entry.publisherId = consumer.id
                entry.publisherVersion = consumer.version
                entry.instance = instance
                entry.token = token
                entry.versionFlow.value = entry.versionFlow.value + 1

                disposable = Disposable {
                    synchronized(lock) {
                        if (entry.token === token) {
                            entry.instance = null
                            entry.versionFlow.value = entry.versionFlow.value + 1
                            publications.remove(key, entry)
                        }
                    }
                }
                contextPublications += disposable
            }

            return disposable
        }

        override fun <T : Any> lease(key: ServiceKey<T>): ServiceLease<T>? {
            if (contextClosed.get()) return null
            @Suppress("UNCHECKED_CAST")
            val entry = publications[key] as? PublishedEntry<T> ?: return null
            val currentToken = entry.token
            if (entry.instance == null) return null
            if (!isVisible(entry.publisherId, entry.publisherVersion)) return null
            return LeaseImpl(entry, currentToken, contextClosed)
        }

        override fun <T : Any> observe(key: ServiceKey<T>): Flow<ServiceLease<T>?> {
            val entry = synchronized(lock) {
                @Suppress("UNCHECKED_CAST")
                (publications.getOrPut(key) {
                    PublishedEntry(
                        key = key,
                        publisherId = "",
                        publisherVersion = "",
                        instance = null
                    )
                } as PublishedEntry<T>)
            }

            return entry.versionFlow.asStateFlow().map {
                if (contextClosed.get()) return@map null
                val currentToken = entry.token
                if (entry.instance == null) return@map null
                if (!isVisible(entry.publisherId, entry.publisherVersion)) return@map null
                LeaseImpl(entry, currentToken, contextClosed)
            }
        }

        private fun isVisible(publisherId: String, publisherVersion: String): Boolean {
            if (publisherId == consumer.id) return true
            val dependency = consumer.dependencies.firstOrNull { it.id == publisherId } ?: return false
            val minVersion = dependency.minVersion
            if (minVersion != null) {
                if (!SemVer.atLeast(publisherVersion, minVersion)) {
                    return false
                }
            }
            return true
        }
    }

    private class LeaseImpl<T : Any>(
        private val entry: PublishedEntry<T>,
        private val expectedToken: Any,
        private val consumerClosed: AtomicBoolean
    ) : ServiceLease<T> {
        override fun get(): T? {
            if (consumerClosed.get()) return null
            if (entry.token !== expectedToken) return null
            return entry.instance
        }
    }
}
