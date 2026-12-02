package org.cosmicide.common

import java.lang.Runtime.getRuntime

object MemoryUtils {

    val maxMemory: Long
        get() = getRuntime().maxMemory()

    val totalMemory: Long
        get() = getRuntime().totalMemory()

    val freeMemory: Long
        get() = getRuntime().freeMemory()

    val usedMemory: Long
        get() = (totalMemory - freeMemory).coerceAtLeast(0L)

    val availableMemory: Long
        get() = (maxMemory - usedMemory).coerceAtLeast(0L)

    val memoryPressureLevel: MemoryPressure
        get() = classifyMemoryPressure(usedMemory, maxMemory)

    fun recommendedWorkerCount(): Int {
        val cores = getRuntime().availableProcessors().coerceAtLeast(1)
        return computeRecommendedWorkerCount(cores, availableMemory)
    }

    fun recommendedIOThreads(): Int {
        val workers = recommendedWorkerCount()
        return maxOf(workers, 2)
    }

    fun isLowMemory(): Boolean = memoryPressureLevel.ordinal >= MemoryPressure.HIGH.ordinal

    internal fun classifyMemoryPressure(usedBytes: Long, maxBytes: Long): MemoryPressure {
        if (maxBytes <= 0L) return MemoryPressure.LOW
        val usageRatio = usedBytes.coerceAtLeast(0L).toFloat() / maxBytes.toFloat()
        return when {
            usageRatio > 0.9f -> MemoryPressure.CRITICAL
            usageRatio > 0.75f -> MemoryPressure.HIGH
            usageRatio > 0.5f -> MemoryPressure.MODERATE
            else -> MemoryPressure.LOW
        }
    }

    internal fun computeRecommendedWorkerCount(cores: Int, availableBytes: Long): Int {
        val safeCores = cores.coerceAtLeast(1)
        val memMb = availableBytes.coerceAtLeast(0L) / (1024L * 1024L)
        return when {
            memMb < 128L -> 1
            memMb < 256L -> minOf(2, safeCores)
            memMb < 512L -> minOf(4, safeCores)
            else -> minOf(safeCores, 8)
        }
    }

    enum class MemoryPressure {
        LOW,
        MODERATE,
        HIGH,
        CRITICAL
    }
}
