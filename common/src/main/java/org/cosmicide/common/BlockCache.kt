package org.cosmicide.common

import java.util.LinkedHashMap

class BlockCache(private val maxBlocks: Int = 256) {

    init {
        require(maxBlocks > 0) { "maxBlocks must be positive" }
    }

    private val cache = object : LinkedHashMap<String, ByteArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean {
            return size > maxBlocks
        }
    }

    fun getOrLoad(key: String, loader: () -> ByteArray): ByteArray {
        synchronized(cache) {
            cache[key]?.let { return it }
        }

        val data = loader()
        synchronized(cache) {
            cache[key] = data
        }
        return data
    }

    fun invalidate(key: String) {
        synchronized(cache) {
            cache.remove(key)
        }
    }

    fun invalidatePrefix(prefix: String) {
        synchronized(cache) {
            val iterator = cache.keys.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().startsWith(prefix)) {
                    iterator.remove()
                }
            }
        }
    }

    fun clear() {
        synchronized(cache) {
            cache.clear()
        }
    }

    val size: Int
        get() = synchronized(cache) { cache.size }
}
