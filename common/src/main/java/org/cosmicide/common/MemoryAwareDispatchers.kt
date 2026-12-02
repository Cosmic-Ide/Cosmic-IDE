package org.cosmicide.common

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

object MemoryAwareDispatchers {

    private val lock = Any()
    private val threadCounter = AtomicInteger(1)

    @Volatile
    private var ioExecutor: ExecutorService? = null

    val IO: ExecutorService
        get() {
            val existing = ioExecutor
            if (existing != null && !existing.isShutdown) return existing
            return synchronized(lock) {
                val current = ioExecutor
                if (current != null && !current.isShutdown) {
                    current
                } else {
                    val threadCount = MemoryUtils.recommendedIOThreads()
                    Executors.newFixedThreadPool(threadCount) { runnable ->
                        Thread(runnable, "cosmic-io-${threadCounter.getAndIncrement()}").apply {
                            isDaemon = true
                            priority = Thread.NORM_PRIORITY - 1
                        }
                    }.also { ioExecutor = it }
                }
            }
        }

    fun shutdown() {
        synchronized(lock) {
            ioExecutor?.shutdownNow()
            ioExecutor = null
        }
    }
}
