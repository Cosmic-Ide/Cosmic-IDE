/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ModernPluginApiContractsTest {

    @Test
    fun `composite disposable disposes in reverse order and rejects double disposal`() {
        val order = mutableListOf<String>()
        val composite = CompositeDisposable()
        val first = composite.onDispose { order += "first" }
        composite.onDispose { order += "second" }
        composite.onDispose { order += "third" }

        first.dispose()
        assertEquals(listOf("first"), order)

        composite.dispose()
        assertTrue(composite.isDisposed)
        assertEquals(listOf("first", "third", "second"), order)

        // Adding after dispose immediately disposes the added resource.
        var lateDisposed = false
        composite.onDispose { lateDisposed = true }
        assertTrue(lateDisposed)
    }

    @Test
    fun `plugin capability helpers check manifest declarations`() {
        val context = object : PluginContext {
            override val descriptor = PluginDescriptor(
                id = "org.example.cap",
                name = "Cap",
                version = "1.0.0",
                entryClass = "org.example.CapPlugin",
                capabilities = setOf(PluginCapabilities.COMMANDS_REGISTER)
            )
            override val extensions = DefaultExtensionRegistry()
            override val services = DefaultServiceRegistry()
            override val logger = object : PluginLogger {
                override fun debug(message: String) = Unit
                override fun info(message: String) = Unit
                override fun warn(message: String, throwable: Throwable?) = Unit
                override fun error(message: String, throwable: Throwable?) = Unit
            }
            override fun registerDisposable(disposable: Disposable): Disposable = disposable
        }

        assertTrue(context.hasCapability(PluginCapabilities.COMMANDS_REGISTER))
        assertFalse(context.hasCapability(PluginCapabilities.WORKSPACE_WRITE))
        context.requireCapability(PluginCapabilities.COMMANDS_REGISTER)
        val failure = assertFails<MissingPluginCapabilityException> {
            context.requireCapability(PluginCapabilities.WORKSPACE_WRITE)
        }
        assertEquals("org.example.cap", failure.pluginId)
        assertEquals(PluginCapabilities.WORKSPACE_WRITE, failure.capability)
    }

    @Test
    fun `plugin storage confines relative paths and rejects traversal`() {
        val root = Files.createTempDirectory("cosmic-plugin-storage").toFile()
        try {
            val storage = object : PluginStorage {
                override val dataDir: File = root.resolve("data").apply { mkdirs() }
                override val cacheDir: File = root.resolve("cache").apply { mkdirs() }
            }

            val ok = storage.resolveData("nested/state.json")
            assertTrue(ok.toPath().startsWith(storage.dataDir.canonicalFile.toPath()))

            for (bad in listOf("", " ", "..", "../escape", "nested/../../escape", "/etc/passwd", "a\\b")) {
                assertFails<IllegalArgumentException> {
                    storage.resolveData(bad)
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `plugin builder validates id and invokes deactivation hook`() {
        assertFails<IllegalArgumentException> { plugin("   ") }
        var deactivated = false
        val built = plugin("org.example.demo", onDeactivate = { deactivated = true })
        built.deactivate()
        assertTrue(deactivated)
    }
}
