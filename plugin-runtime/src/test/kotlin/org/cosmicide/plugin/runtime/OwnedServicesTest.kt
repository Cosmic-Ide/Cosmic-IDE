/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 */
package org.cosmicide.plugin.runtime

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.cosmicide.plugin.api.DefaultExtensionRegistry
import org.cosmicide.plugin.api.DefaultServiceRegistry
import org.cosmicide.plugin.api.PluginDependency
import org.cosmicide.plugin.api.PluginDescriptor
import org.cosmicide.plugin.api.PluginEvents
import org.cosmicide.plugin.api.ServiceKey
import org.cosmicide.plugin.api.getService
import org.cosmicide.plugin.api.isPluginActive
import org.cosmicide.plugin.api.leaseService
import org.cosmicide.plugin.api.observeService
import org.cosmicide.plugin.api.observeTopic
import org.cosmicide.plugin.api.publishService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnedServicesTest {

    interface GreetingService {
        fun greet(name: String): String
    }

    private val GREETING_KEY = ServiceKey("org.example.greeting", GreetingService::class.java)

    private fun descriptor(id: String, version: String = "1.0.0", vararg deps: PluginDependency) =
        PluginDescriptor(
            id = id,
            name = id,
            version = version,
            entryClass = "org.example.Test",
            dependencies = deps.toList()
        )

    @Test
    fun `dependent plugin can lease service published by dependency`() {
        val hub = OwnedServicesHub()
        val descA = descriptor("org.example.a", "1.2.0")
        val descB = descriptor("org.example.b", "1.0.0", PluginDependency("org.example.a", "1.0.0"))
        val descC = descriptor("org.example.c", "1.0.0") // No dependency

        val contextA = hub.forContext(descA)
        val contextB = hub.forContext(descB)
        val contextC = hub.forContext(descC)

        val service = object : GreetingService {
            override fun greet(name: String) = "Hello, $name!"
        }

        val pub = contextA.publish(GREETING_KEY, service)

        // Consumer with dependency can lease
        val leaseB = contextB.lease(GREETING_KEY)
        assertNotNull(leaseB)
        assertEquals("Hello, World!", leaseB?.get()?.greet("World"))

        // Consumer without dependency cannot see it
        val leaseC = contextC.lease(GREETING_KEY)
        assertNull(leaseC)

        // After withdrawal, lease returns null
        pub.dispose()
        assertNull(leaseB?.get())
    }

    @Test
    fun `version constraint mismatch prevents service visibility`() {
        val hub = OwnedServicesHub()
        val descA = descriptor("org.example.a", "1.0.0")
        val descB = descriptor("org.example.b", "1.0.0", PluginDependency("org.example.a", minVersion = "2.0.0"))

        val contextA = hub.forContext(descA)
        val contextB = hub.forContext(descB)

        contextA.publish(GREETING_KEY, object : GreetingService {
            override fun greet(name: String) = "Hi $name"
        })

        assertNull(contextB.lease(GREETING_KEY))
    }

    @Test
    fun `duplicate live publication throws IllegalStateException`() {
        val hub = OwnedServicesHub()
        val desc1 = descriptor("org.example.p1")
        val desc2 = descriptor("org.example.p2")

        val c1 = hub.forContext(desc1)
        val c2 = hub.forContext(desc2)

        val service = object : GreetingService {
            override fun greet(name: String) = name
        }

        c1.publish(GREETING_KEY, service)
        assertThrows(IllegalStateException::class.java) {
            c2.publish(GREETING_KEY, service)
        }
    }

    @Test
    fun `topic-based events deliver messages across plugins`() = runBlocking {
        val events: PluginEvents = DefaultPluginEvents()
        val flow = events.observeTopic<Map<String, String>>("plugin.sync")

        events.emit("plugin.sync", mapOf("status" to "synced", "plugin" to "dart"))

        val received = flow.first()
        assertEquals("synced", received["status"])
        assertEquals("dart", received["plugin"])
    }

    @Test
    fun `layered service registry reflects parent and local overrides`() {
        val parent = DefaultServiceRegistry()
        val key1 = ServiceKey("key1", String::class.java)
        val key2 = ServiceKey("key2", String::class.java)

        parent.register(key1, "parent-val1")
        parent.register(key2, "parent-val2")

        val layered = LayeredServiceRegistry(parent)
        assertEquals("parent-val1", layered.get(key1))
        assertEquals("parent-val2", layered.get(key2))

        layered.register(key1, "local-override")
        assertEquals("local-override", layered.get(key1))
        assertEquals("parent-val2", layered.get(key2))

        // New parent service is immediately visible in layered
        val key3 = ServiceKey("key3", String::class.java)
        parent.register(key3, "parent-val3")
        assertEquals("parent-val3", layered.get(key3))
    }
}
