/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.api

import java.util.concurrent.atomic.AtomicBoolean

fun interface Disposable {
    fun dispose()

    companion object {
        @JvmField
        val NONE = Disposable {}
    }
}

/**
 * Scope that tracks child [Disposable] resources and disposes them in reverse registration order.
 */
interface DisposableScope {
    fun add(disposable: Disposable): Disposable

    fun onDispose(cleanup: () -> Unit): Disposable = add(Disposable(cleanup))
}

/**
 * Thread-safe composite container for managing multiple [Disposable] registrations as one unit.
 * Resources added after [dispose] are disposed immediately.
 */
class CompositeDisposable : Disposable, DisposableScope {
    private val lock = Any()
    private val children = mutableListOf<Disposable>()
    private val disposed = AtomicBoolean(false)

    val isDisposed: Boolean
        get() = disposed.get()

    override fun add(disposable: Disposable): Disposable {
        if (disposable === Disposable.NONE) return disposable
        val childDisposed = AtomicBoolean(false)
        val tracked = object : Disposable {
            override fun dispose() {
                if (childDisposed.compareAndSet(false, true)) {
                    synchronized(lock) { children.remove(this) }
                    disposable.dispose()
                }
            }
        }
        val disposeImmediately = synchronized(lock) {
            if (disposed.get()) {
                true
            } else {
                children += tracked
                false
            }
        }
        if (disposeImmediately) {
            tracked.dispose()
        }
        return tracked
    }

    override fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        val pending = synchronized(lock) {
            children.reversed().also { children.clear() }
        }
        var firstFailure: Throwable? = null
        for (child in pending) {
            runCatching { child.dispose() }.onFailure { error ->
                if (firstFailure == null) {
                    firstFailure = error
                } else {
                    firstFailure.addSuppressed(error)
                }
            }
        }
        firstFailure?.let { throw it }
    }
}
