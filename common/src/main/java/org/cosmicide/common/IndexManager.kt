package org.cosmicide.common

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object IndexManager {

    @Volatile
    private var store: DiskIndexStore? = null
    private val cache = BlockCache(maxBlocks = 512)
    private val activeSegments = ConcurrentHashMap<String, DiskIndexSegment>()

    private fun requireStore(): DiskIndexStore = checkNotNull(store) {
        "IndexManager.init(context) must be called before using IndexManager"
    }

    fun init(context: Context) {
        val cacheDir = context.cacheDir.resolve("index-cache").apply { mkdirs() }
        store = DiskIndexStore(cacheDir)
    }

    internal fun initForTesting(storeDir: File) {
        shutdown()
        storeDir.mkdirs()
        store = DiskIndexStore(storeDir)
    }

    fun getOrBuildIndex(
        projectKey: String,
        indexType: String,
        builder: () -> ByteArray
    ): DiskIndexSegment {
        val currentStore = requireStore()
        val key = "$projectKey:$indexType"
        return activeSegments.computeIfAbsent(key) {
            currentStore.getOrCreateSegment(key, builder)
        }
    }

    fun readCached(key: String, blockOffset: Long, blockLength: Int): ByteArray {
        val cacheKey = "$key:$blockOffset:$blockLength"
        return cache.getOrLoad(cacheKey) {
            activeSegments[key]?.readBlock(blockOffset, blockLength)
                ?: throw IllegalStateException("Index segment not loaded: $key")
        }
    }

    fun invalidateProject(projectKey: String) {
        val prefix = "$projectKey:"
        activeSegments.keys.filter { it.startsWith(prefix) }.forEach { key ->
            activeSegments.remove(key)?.close()
            store?.invalidate(key)
        }
        cache.invalidatePrefix(prefix)
    }

    fun invalidateAll() {
        val iterator = activeSegments.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            iterator.remove()
            entry.value.close()
        }
        cache.clear()
        store?.clear()
    }

    fun shutdown() {
        val iterator = activeSegments.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            iterator.remove()
            entry.value.close()
        }
        cache.clear()
    }
}
