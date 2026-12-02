package org.cosmicide.exec.linux

import android.content.Context
import org.cosmicide.util.resolveConfined
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Captures and caches the user's login shell environment (from .profile and .bashrc)
 * so that toolchain paths and exported environment variables (e.g. JAVA_HOME, PATH,
 * CARGO_HOME, etc.) are dynamically available to the IDE without hardcoding.
 */
object ShellEnvironment {
    private const val LOAD_TIMEOUT_SECONDS = 10L

    private val cachedEnvironment = AtomicReference<Map<String, String>?>(null)
    private val loadLock = Any()

    /**
     * Returns the shell environment variables.
     * If the shell runtime has not yet been extracted, returns an empty map.
     */
    fun get(context: Context): Map<String, String> {
        cachedEnvironment.get()?.let { return it }
        synchronized(loadLock) {
            cachedEnvironment.get()?.let { return it }
            val loaded = load(context)
            if (loaded.isNotEmpty()) {
                cachedEnvironment.set(loaded)
            }
            return loaded
        }
    }

    /**
     * Returns all directory entries in the shell's PATH that exist on disk.
     */
    fun pathEntries(context: Context): List<File> {
        val runtimeDir = context.filesDir.resolve("arch")
        return resolvePathEntries(get(context)["PATH"], runtimeDir)
    }

    /**
     * Invalidates the cached environment (e.g. after a tool or plugin installation).
     */
    fun invalidate() {
        cachedEnvironment.set(null)
    }

    internal fun parseEnvironmentLines(lines: Sequence<String>): Map<String, String> = buildMap {
        lines.forEach { line ->
            val separatorIndex = line.indexOf('=')
            if (separatorIndex > 0) {
                val key = line.substring(0, separatorIndex)
                val value = line.substring(separatorIndex + 1)
                put(key, value)
            }
        }
    }

    internal fun resolvePathEntries(pathValue: String?, runtimeDir: File): List<File> {
        val path = pathValue ?: return emptyList()
        return path.split(':')
            .filter { it.isNotBlank() }
            .mapNotNull { entry ->
                val direct = File(entry)
                if (direct.isDirectory) {
                    direct
                } else if (entry.startsWith("/")) {
                    val resolved = resolveConfined(
                        baseDir = runtimeDir,
                        relativePath = entry.removePrefix("/"),
                        allowBaseDir = true
                    )
                    if (resolved != null && resolved.isDirectory) resolved else null
                } else {
                    null
                }
            }
            .distinctBy { it.canonicalFile }
    }

    private fun load(context: Context): Map<String, String> {
        var process: Process? = null
        return try {
            val appContext = context.applicationContext ?: context
            val runtimeDir = appContext.filesDir.resolve("arch")
            val bashBinary = runtimeDir.resolve("usr/bin/bash").takeIf { it.isFile }
                ?: runtimeDir.resolve("bin/bash").takeIf { it.isFile }
                ?: return emptyMap()

            if (!bashBinary.canExecute()) return emptyMap()

            val started = LinuxProcessRunner.start(
                appContext,
                LinuxProcessRunner.Configuration(
                    binary = bashBinary,
                    arguments = listOf("-l", "-i", "-c", "env"),
                    workingDir = appContext.filesDir,
                    redirectErrorStream = false
                )
            )
            process = started

            runCatching { started.outputStream.close() }

            // Drain stderr asynchronously so noisy shell init scripts cannot fill the pipe and deadlock.
            val stderrDrain = Thread(
                {
                    runCatching {
                        started.errorStream.use { err ->
                            val buffer = ByteArray(1024)
                            while (err.read(buffer) != -1) {
                                // discard
                            }
                        }
                    }
                },
                "cosmic-shell-env-stderr"
            ).apply {
                isDaemon = true
                start()
            }

            val envMap = started.inputStream.bufferedReader().use { reader ->
                parseEnvironmentLines(reader.lineSequence())
            }

            val finished = started.waitFor(LOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                started.destroyForcibly()
                return emptyMap()
            }
            runCatching { stderrDrain.join(250L) }
            envMap
        } catch (_: Throwable) {
            emptyMap()
        } finally {
            process?.let { proc ->
                if (proc.isAlive) {
                    proc.destroyForcibly()
                }
                runCatching { proc.inputStream.close() }
                runCatching { proc.errorStream.close() }
                runCatching { proc.outputStream.close() }
            }
        }
    }
}
