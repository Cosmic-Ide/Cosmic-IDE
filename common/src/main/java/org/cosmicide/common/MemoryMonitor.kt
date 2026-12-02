package org.cosmicide.common

import android.os.Handler
import android.os.HandlerThread

class MemoryMonitor(
    private val intervalMs: Long = 5000L,
    private val onMemoryPressureChanged: (MemoryUtils.MemoryPressure) -> Unit
) {
    init {
        require(intervalMs > 0L) { "intervalMs must be positive" }
    }

    private val lock = Any()
    private var monitorThread: HandlerThread? = null
    private var handler: Handler? = null

    @Volatile
    private var lastPressure = MemoryUtils.MemoryPressure.LOW

    @Volatile
    private var running = false

    fun start() {
        synchronized(lock) {
            if (running) return
            running = true

            val thread = HandlerThread("cosmic-memory-monitor").apply { start() }
            val looper = thread.looper
            if (looper == null) {
                thread.quitSafely()
                running = false
                return
            }
            val currentHandler = Handler(looper)
            monitorThread = thread
            handler = currentHandler

            currentHandler.post(object : Runnable {
                override fun run() {
                    if (!running) return

                    val currentPressure = MemoryUtils.memoryPressureLevel
                    if (currentPressure != lastPressure) {
                        lastPressure = currentPressure
                        onMemoryPressureChanged(currentPressure)
                    }

                    synchronized(lock) {
                        if (running && handler === currentHandler) {
                            currentHandler.postDelayed(this, intervalMs)
                        }
                    }
                }
            })
        }
    }

    fun stop() {
        synchronized(lock) {
            running = false
            handler?.removeCallbacksAndMessages(null)
            monitorThread?.quitSafely()
            monitorThread = null
            handler = null
        }
    }

    val currentPressure: MemoryUtils.MemoryPressure
        get() = MemoryUtils.memoryPressureLevel
}
