/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.runtime

import android.content.ContextWrapper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.cosmicide.plugin.api.CosmicPlugin
import org.cosmicide.plugin.api.DefaultExtensionRegistry
import org.cosmicide.plugin.api.DefaultServiceRegistry
import org.cosmicide.plugin.api.ExtensionPoint
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.PluginDependency
import org.cosmicide.plugin.api.PluginDescriptor
import org.cosmicide.plugin.api.PluginLogLevel
import org.cosmicide.plugin.api.PluginLogger
import org.cosmicide.plugin.api.PluginState
import org.cosmicide.plugin.api.ServiceKey
import org.cosmicide.plugin.api.observeTopic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginRuntimeUpgradesTest {

    private val point = ExtensionPoint("test.live", String::class.java)
    private val serviceKey = ServiceKey("org.example.service", String::class.java)

    private val silentLogger = object : PluginLogger {
        override fun debug(message: String) = Unit
        override fun info(message: String) = Unit
        override fun warn(message: String, throwable: Throwable?) = Unit
        override fun error(message: String, throwable: Throwable?) = Unit
    }

    @Test
    fun `DefaultPluginContext extensions observe delegates to live registry`() = runBlocking {
        val registry = DefaultExtensionRegistry()
        val descriptor = PluginDescriptor("org.example.obs", "Obs", "1.0.0", "ObsPlugin")
        val context = DefaultPluginContext(descriptor, registry, DefaultServiceRegistry(), silentLogger)

        val liveFlow = context.extensions.observe(point)
        assertEquals(emptyList<String>(), liveFlow.first())

        registry.register(point, "first", "org.example.other")
        assertEquals(listOf("first"), liveFlow.first())

        context.extensions.register(point, "second", descriptor.id)
        assertEquals(setOf("first", "second"), liveFlow.first().toSet())
    }

    @Test
    fun `OwnedServicesHub observe survives republish and invalidates on consumer close`() = runBlocking {
        val hub = OwnedServicesHub()
        val pubDesc = PluginDescriptor("org.example.pub", "Pub", "1.0.0", "Pub")
        val conDesc = PluginDescriptor(
            "org.example.con",
            "Con",
            "1.0.0",
            "Con",
            dependencies = listOf(PluginDependency("org.example.pub"))
        )

        val publisher = hub.forContext(pubDesc)
        val consumer = hub.forContext(conDesc)
        val observed = consumer.observe(serviceKey)

        assertNull(observed.first())

        val firstPub = publisher.publish(serviceKey, "v1")
        val firstLease = observed.first()
        assertEquals("v1", firstLease?.get())

        firstPub.dispose()
        assertNull(firstLease?.get())
        assertNull(observed.first())

        // Republishing must still notify the same observer flow.
        publisher.publish(serviceKey, "v2")
        val secondLease = observed.first()
        assertEquals("v2", secondLease?.get())

        // Closing the consumer must invalidate its observed lease even while publisher stays alive.
        consumer.close()
        assertNull(secondLease?.get())
        assertNull(observed.first())
    }

    @Test
    fun `DefaultPluginEvents isolates distinct string topics`() = runBlocking {
        val events = DefaultPluginEvents()
        val topicA = events.observeTopic<String>("topic.a")
        val topicB = events.observeTopic<String>("topic.b")

        events.emit("topic.a", "alpha")
        events.emit("topic.b", "beta")

        assertEquals("alpha", topicA.first())
        assertEquals("beta", topicB.first())
    }

    @Test
    fun `DefaultPluginSettings supports full types remove clear and headless fallback`() {
        val settings = DefaultPluginSettings(ContextWrapper(null), "org.example.headless")
        settings.putString("s", "hello")
        settings.putBoolean("b", true)
        settings.putInt("i", 42)
        settings.putLong("l", 1234567890123L)
        settings.putFloat("f", 2.5f)
        settings.putStringSet("set", setOf("a", "b"))

        assertTrue(settings.contains("s"))
        assertEquals("hello", settings.getString("s"))
        assertTrue(settings.getBoolean("b"))
        assertEquals(42, settings.getInt("i"))
        assertEquals(1234567890123L, settings.getLong("l"))
        assertEquals(2.5f, settings.getFloat("f"), 0.001f)
        assertEquals(setOf("a", "b"), settings.getStringSet("set"))

        settings.remove("s")
        assertFalse(settings.contains("s"))
        assertEquals("fallback", settings.getString("s", "fallback"))

        settings.clear()
        assertTrue(settings.keys().isEmpty())
    }

    @Test
    fun `PluginRuntimeController supports enable disable and reload lifecycle`() {
        val registry = DefaultExtensionRegistry()
        val controller = PluginRuntimeController(registry)
        var activations = 0
        var deactivations = 0
        val desc = PluginDescriptor("org.example.toggle", "Toggle", "1.0.0", "Toggle", enabledByDefault = false)

        controller.register(
            PluginRuntimeController.Candidate(
                descriptor = desc,
                origin = "test",
                create = {
                    object : CosmicPlugin {
                        override fun activate(context: PluginContext) {
                            activations++
                            context.extensions.register(point, "v$activations", desc.id)
                        }

                        override fun deactivate() {
                            deactivations++
                        }
                    }
                },
                context = { DefaultPluginContext(desc, registry, DefaultServiceRegistry(), silentLogger) }
            )
        )

        // Initially disabled by manifest default.
        controller.load(desc.id)
        assertEquals(PluginState.DISABLED, controller.plugins.single().state)
        assertEquals(0, activations)

        // Runtime enable overrides enabledByDefault.
        controller.enable(desc.id)
        assertEquals(PluginState.ACTIVE, controller.plugins.single().state)
        assertEquals(listOf("v1"), registry.extensions(point))

        // Reload cleanly deactivates & re-activates.
        controller.reload(desc.id)
        assertEquals(PluginState.ACTIVE, controller.plugins.single().state)
        assertEquals(2, activations)
        assertEquals(1, deactivations)
        assertEquals(listOf("v2"), registry.extensions(point))

        // Disable unloads and keeps disabled on subsequent load.
        controller.disable(desc.id)
        assertEquals(PluginState.DISABLED, controller.plugins.single().state)
        assertTrue(registry.extensions(point).isEmpty())
        controller.load(desc.id)
        assertEquals(PluginState.DISABLED, controller.plugins.single().state)
        assertEquals(2, activations)
    }

    @Test
    fun `DefaultPluginDiagnosticsService and SafeExtensionExecutor capture logs and faults`() {
        val diagnostics = DefaultPluginDiagnosticsService(maxLogs = 2, maxFaults = 2)
        val logger = AndroidPluginLogger("org.example.diag", diagnostics)
        logger.info("first")
        logger.warn("second")
        logger.error("third", IllegalStateException("boom"))

        val logs = diagnostics.logs("org.example.diag")
        assertEquals(2, logs.size)
        assertEquals(PluginLogLevel.WARN, logs[0].level)
        assertEquals(PluginLogLevel.ERROR, logs[1].level)
        assertNotNull(logs[1].throwableSummary)

        val result = SafeExtensionExecutor.run(
            pluginId = "org.example.diag",
            operation = "editor.actions",
            diagnostics = diagnostics,
            fallback = "safe"
        ) {
            error("plugin crash")
        }
        assertEquals("safe", result)
        assertEquals(1, diagnostics.faults("org.example.diag").size)
        assertEquals("editor.actions", diagnostics.faults("org.example.diag").single().operation)
    }
}
