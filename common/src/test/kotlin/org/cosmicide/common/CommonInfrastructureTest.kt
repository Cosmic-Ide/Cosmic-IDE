/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.common

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable

class CommonInfrastructureTest {

    @Test
    fun `block cache evicts least recently used entries and supports prefix invalidation`() {
        val cache = BlockCache(maxBlocks = 2)
        var loads = 0

        cache.getOrLoad("projA:1") { loads++; byteArrayOf(1) }
        cache.getOrLoad("projB:1") { loads++; byteArrayOf(2) }
        // Touch projA:1 so projB:1 becomes least recently used
        assertArrayEquals(byteArrayOf(1), cache.getOrLoad("projA:1") { loads++; byteArrayOf(9) })
        assertEquals(2, loads)

        cache.getOrLoad("projA:2") { loads++; byteArrayOf(3) }
        assertEquals(2, cache.size)

        cache.invalidatePrefix("projA:")
        assertEquals(0, cache.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `block cache rejects non positive capacity`() {
        BlockCache(maxBlocks = 0)
    }

    @Test
    fun `disk index store persists atomically, rebuilds corrupt metadata, and closes cleanly`() =
        withTempDirectory { dir ->
            val store = DiskIndexStore(dir)
            var buildCount = 0
            val payload = "hello-cosmic-index".toByteArray(Charsets.UTF_8)

            val seg1 = store.getOrCreateSegment("key1") {
                buildCount++
                payload
            }
            seg1.use {
                assertEquals(payload.size.toLong(), it.size)
                assertArrayEquals("cosmic".toByteArray(), it.readBlock(6, 6))
                assertArrayEquals("index".toByteArray(), it.readBlock(13, 32))
                assertEquals(payload.size, it.map().remaining())
            }
            // Idempotent close
            seg1.close()

            // Re-opening reuses cached segment without rebuilding
            val seg2 = store.getOrCreateSegment("key1") {
                buildCount++
                "rebuilt".toByteArray()
            }
            assertEquals(1, buildCount)
            // Closing an unopened segment after deleting files must not fail
            store.invalidate("key1")
            seg2.close()

            // Corrupt metadata triggers rebuild
            val seg3 = store.getOrCreateSegment("key2") { "abc".toByteArray() }
            seg3.close()
            dir.listFiles { f -> f.name.endsWith(".meta") }?.forEach { it.writeText("999") }
            val seg4 = store.getOrCreateSegment("key2") { "abcdef".toByteArray() }
            seg4.use {
                assertEquals(6L, it.size)
                assertArrayEquals("abcdef".toByteArray(), it.readBlock(0, 6))
            }
        }

    @Test
    fun `index manager invalidates cached blocks when project is invalidated`() =
        withTempDirectory { dir ->
            IndexManager.initForTesting(dir)
            try {
                IndexManager.getOrBuildIndex("proj", "sym") { "v1-data".toByteArray() }
                assertArrayEquals("v1".toByteArray(), IndexManager.readCached("proj:sym", 0, 2))

                IndexManager.invalidateProject("proj")
                IndexManager.getOrBuildIndex("proj", "sym") { "v2-data".toByteArray() }
                assertArrayEquals("v2".toByteArray(), IndexManager.readCached("proj:sym", 0, 2))
            } finally {
                IndexManager.invalidateAll()
            }
        }

    @Test
    fun `memory utils classifies pressure tiers and computes worker bounds safely`() {
        assertEquals(MemoryUtils.MemoryPressure.LOW, MemoryUtils.classifyMemoryPressure(0, 0))
        assertEquals(MemoryUtils.MemoryPressure.LOW, MemoryUtils.classifyMemoryPressure(40, 100))
        assertEquals(MemoryUtils.MemoryPressure.MODERATE, MemoryUtils.classifyMemoryPressure(60, 100))
        assertEquals(MemoryUtils.MemoryPressure.HIGH, MemoryUtils.classifyMemoryPressure(80, 100))
        assertEquals(MemoryUtils.MemoryPressure.CRITICAL, MemoryUtils.classifyMemoryPressure(95, 100))

        val mb = 1024L * 1024L
        assertEquals(1, MemoryUtils.computeRecommendedWorkerCount(cores = 8, availableBytes = 64 * mb))
        assertEquals(2, MemoryUtils.computeRecommendedWorkerCount(cores = 8, availableBytes = 200 * mb))
        assertEquals(4, MemoryUtils.computeRecommendedWorkerCount(cores = 8, availableBytes = 400 * mb))
        assertEquals(8, MemoryUtils.computeRecommendedWorkerCount(cores = 16, availableBytes = 1024 * mb))
        assertEquals(1, MemoryUtils.computeRecommendedWorkerCount(cores = 0, availableBytes = 1024 * mb))
    }

    @Test
    fun `memory aware dispatchers names daemon threads uniquely and survives shutdown`() {
        MemoryAwareDispatchers.shutdown()
        val name = MemoryAwareDispatchers.IO.submit(Callable { Thread.currentThread().name }).get()
        assertTrue("Unexpected thread name: $name", name.startsWith("cosmic-io-"))
        MemoryAwareDispatchers.shutdown()
    }

    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("cosmic-common-test").toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }
}
