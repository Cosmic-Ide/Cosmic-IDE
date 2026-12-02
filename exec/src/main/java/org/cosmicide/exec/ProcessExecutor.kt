package org.cosmicide.exec

import android.content.Context
import org.cosmicide.exec.linux.LinuxProcessRunner
import java.io.File

/**
 * Simplified process execution utility that wraps LinuxProcessRunner
 * for common use cases like running gradlew, java commands, etc.
 */
object ProcessExecutor {

    /**
     * Starts a command with the standard Cosmic toolchain environment and returns the live process.
     *
     * Use this for long-running or bidirectional protocols where the caller needs direct access
     * to stdin/stdout instead of the one-way executeCommand callback.
     */
    fun startCommand(
        context: Context,
        command: String,
        args: List<String> = emptyList(),
        workingDir: File,
        redirectErrorStream: Boolean = true,
        environmentOverrides: Map<String, String> = emptyMap()
    ): Process {
        val appContext = context.applicationContext ?: context
        val archRoot = appContext.filesDir.resolve("arch")
        val shell = LinuxProcessRunner.resolveDefaultShell(archRoot)

        val (binary, finalArgs) = resolveCommand(command, args, shell)

        val runnerConfig = LinuxProcessRunner.Configuration(
            binary = binary,
            arguments = finalArgs,
            workingDir = workingDir,
            environmentOverrides = environmentOverrides,
            redirectErrorStream = redirectErrorStream
        )

        return LinuxProcessRunner.start(appContext, runnerConfig)
    }

    internal fun resolveCommand(
        command: String,
        args: List<String>,
        shell: File
    ): Pair<File, List<String>> {
        val commandFile = File(command)
        return if (commandFile.isAbsolute && commandFile.isFile) {
            commandFile to args
        } else if (
            command == shell.name ||
            command == "bash" ||
            command == "sh" ||
            command == shell.absolutePath
        ) {
            shell to args
        } else {
            shell to (listOf("-l", "+m", "-c", """exec "$@"""", "_", command) + args)
        }
    }
}
