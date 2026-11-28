package org.cosmicide.exec.linux

import android.content.Context
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Captures and caches the user's login shell environment (from .profile and .bashrc)
 * so that toolchain paths and exported environment variables (e.g. JAVA_HOME, PATH,
 * CARGO_HOME, etc.) are dynamically available to the IDE without hardcoding.
 */
object ShellEnvironment {
    private val cachedEnvironment = AtomicReference<Map<String, String>?>(null)
    private val isLoading = AtomicBoolean(false)

    /**
     * Returns the shell environment variables.
     * If the shell runtime has not yet been extracted, returns an empty map.
     */
    fun get(context: Context): Map<String, String> {
        cachedEnvironment.get()?.let { return it }
        val loaded = load(context)
        if (loaded.isNotEmpty()) {
            cachedEnvironment.compareAndSet(null, loaded)
        }
        return loaded
    }

    /**
     * Returns all directory entries in the shell's PATH that exist on disk.
     */
    fun pathEntries(context: Context): List<File> {
        val runtimeDir = context.filesDir.resolve("arch")
        val path = get(context)["PATH"] ?: return emptyList()
        return path.split(':')
            .filter { it.isNotBlank() }
            .mapNotNull { entry ->
                val direct = File(entry)
                if (direct.isDirectory) {
                    direct
                } else if (entry.startsWith("/")) {
                    val resolved = runtimeDir.resolve(entry.removePrefix("/"))
                    if (resolved.isDirectory) resolved else null
                } else {
                    null
                }
            }
    }

    /**
     * Invalidates the cached environment (e.g. after a tool or plugin installation).
     */
    fun invalidate() {
        cachedEnvironment.set(null)
    }

    private fun load(context: Context): Map<String, String> {
        if (!isLoading.compareAndSet(false, true)) {
            return cachedEnvironment.get() ?: emptyMap()
        }
        return try {
            val runtimeDir = context.filesDir.resolve("arch")
            val bashBinary = runtimeDir.resolve("usr/bin/bash").takeIf { it.exists() }
                ?: runtimeDir.resolve("bin/bash").takeIf { it.exists() }
                ?: return emptyMap()

            if (!bashBinary.canExecute()) return emptyMap()

            val process = LinuxProcessRunner.start(
                context,
                LinuxProcessRunner.Configuration(
                    binary = bashBinary,
                    arguments = listOf("-l", "-i", "-c", "env"),
                    workingDir = context.filesDir,
                    redirectErrorStream = false
                )
            )

            val lines = process.inputStream.bufferedReader().readLines()
            process.waitFor()

            buildMap {
                lines.forEach { line ->
                    val separatorIndex = line.indexOf('=')
                    if (separatorIndex > 0) {
                        val key = line.substring(0, separatorIndex)
                        val value = line.substring(separatorIndex + 1)
                        put(key, value)
                    }
                }
            }
        } catch (_: Throwable) {
            emptyMap()
        } finally {
            isLoading.set(false)
        }
    }
}
