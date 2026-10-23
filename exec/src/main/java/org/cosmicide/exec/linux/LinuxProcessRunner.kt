package org.cosmicide.exec.linux

import android.content.Context
import org.cosmicide.util.repairJdkExecutablePermissions
import java.io.File
import java.io.RandomAccessFile
import java.lang.reflect.Field
import java.nio.ByteBuffer
import java.nio.ByteOrder

object LinuxProcessRunner {

    private const val JSTAT_SAMPLE_INTERVAL_MS = 1000
    private const val EXECUTABLE_IDENTITY_ENV = "COSMIC_EXECUTABLE"

    data class Configuration(
        val binary: File,
        val arguments: List<String>,
        val workingDir: File,
        val environmentOverrides: Map<String, String> = emptyMap(),
        val pathEntries: List<File> = emptyList(),
        val redirectErrorStream: Boolean = true,
        val setup: Boolean = false,
        val usePty: Boolean = false,
        val loadShellStartupFiles: Boolean = usePty,
        val terminalRows: Int = 24,
        val terminalColumns: Int = 80
    )

    private data class WrappedCommand(
        val command: List<String>, val executableIdentity: String
    )

    private data class GlibcRuntime(
        val appDir: File,
        val glibcPath: String,
        val customLinker: String,
        val staticLoader: String,
        val combinedPreload: String
    )

    /**
     * Spawns an arbitrary GNU/Linux binary inside the custom glibc environment layer.
     */
    fun start(context: Context, config: Configuration): Process {
        return createProcessBuilder(context, config).start()
    }

    /**
     * Spawns a process with PTY support for interactive terminal I/O
     * Uses the exec module native PTY implementation to fork/exec and attach the child process.
     */
    fun startWithPty(context: Context, config: Configuration): PtyProcess {
        if (!config.usePty) {
            throw IllegalArgumentException("Configuration must have usePty=true")
        }

        val runtime = prepareGlibcRuntime(context, config.setup)
        val environment = buildMap {
            putCommonGlibcEnvironment(runtime)
            put("PATH", buildPath(runtime, config.binary, config.pathEntries))
            put("TERM", "xterm-256color")
            putAll(config.environmentOverrides)

            // ld-linux resolves the initial executable before libpath_redirect is
            // loaded, so virtual /usr and /lib entries are useless here. Normalize
            // them to the physical app-private root while retaining mandatory
            // runtime directories.
            put("LD_LIBRARY_PATH", runtime.normalizeLibraryPath(get("LD_LIBRARY_PATH")))
        }
        val wrappedCommand = runtime.wrapCommand(
            binary = config.binary,
            arguments = config.arguments,
            inheritedLibraryPath = environment.getValue("LD_LIBRARY_PATH")
        )
        val launchEnvironment = environment + mapOf(
            // The initial process is launched through ld-linux directly, before
            // exec_wrap can intercept anything. Preserve the real executable
            // identity for /proc/self/exe and AT_EXECFN virtualization.
            EXECUTABLE_IDENTITY_ENV to wrappedCommand.executableIdentity
        )

        // IMPORTANT: config.workingDir is passed to the native layer for chdir().
        val pty = PtyTerminal.allocateAndSpawn(
            workingDir = config.workingDir,
            executable = File(wrappedCommand.command[0]),
            arguments = wrappedCommand.command.drop(1),
            environment = launchEnvironment
        )

        pty.setWindowSize(config.terminalRows, config.terminalColumns)
        return PtyProcess.create(pty)
    }

    fun toolchainPathEntries(
        context: Context, jdkDir: File, setup: Boolean = false
    ): List<File> {
        val runtimeRoot = runtimeDir(context, setup)
        return listOf(
            jdkDir.resolve("bin"),
            context.filesDir.resolve("jdtls/bin"),
            runtimeRoot.resolve("bin"),
            runtimeRoot.resolve("usr/bin")
        ).filter { it.exists() }
    }

    fun toolchainEnvironment(jdkDir: File, runtimeDir: File): Map<String, String> {
        repairJdkExecutablePermissions(jdkDir)
        return buildMap {
            if (!jdkDir.absolutePath.endsWith("system")) {
                put("JAVA_HOME", jdkDir.absolutePath)
            } else {
                val javaHome = runtimeDir.resolve("usr/lib/jvm").listFiles()
                    ?.firstOrNull { it.name.startsWith("java-") }?.absolutePath

                if (javaHome != null)
                    put("JAVA_HOME", javaHome)
            }
        }
    }

    fun parseCommandLine(commandLine: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var escaping = false
        var tokenStarted = false

        commandLine.forEach { char ->
            when {
                escaping -> {
                    current.append(char)
                    escaping = false
                    tokenStarted = true
                }

                char == '\\' -> {
                    escaping = true
                    tokenStarted = true
                }

                quote != null -> {
                    if (char == quote) {
                        quote = null
                    } else {
                        current.append(char)
                    }
                }

                char == '\'' || char == '"' -> {
                    quote = char
                    tokenStarted = true
                }

                char.isWhitespace() -> {
                    if (tokenStarted) {
                        result.add(current.toString())
                        current.clear()
                        tokenStarted = false
                    }
                }

                else -> {
                    current.append(char)
                    tokenStarted = true
                }
            }
        }

        if (escaping) current.append('\\')
        if (quote != null) {
            throw IllegalArgumentException("Unclosed quote in command")
        }
        if (tokenStarted) result.add(current.toString())

        return result
    }

    fun resolveExecutable(commandName: String, workingDir: File, pathEntries: List<File>): File {
        val commandFile = File(commandName)

        if (commandFile.isAbsolute) return commandFile

        if (commandName.contains(File.separatorChar)) {
            return workingDir.resolve(commandName).canonicalFile
        }

        return pathEntries.plus(File("/system/bin")).asSequence().map { it.resolve(commandName) }
            .firstOrNull { it.isFile }
            ?: throw IllegalArgumentException("Command not found: $commandName")
    }

    fun startJstatGcSampler(
        context: Context, jdkDir: File, option: String = "-gccause", pid: Int, workingDir: File
    ): Process {
        return startJstatSampler(
            context = context, jdkDir = jdkDir, option = option, pid = pid, workingDir = workingDir
        )
    }

    fun startJstatClassSampler(
        context: Context, jdkDir: File, pid: Int, workingDir: File
    ): Process {
        return startJstatSampler(
            context = context,
            jdkDir = jdkDir,
            option = "-class",
            pid = pid,
            workingDir = workingDir
        )
    }

    private fun startJstatSampler(
        context: Context, jdkDir: File, option: String, pid: Int, workingDir: File
    ): Process {
        return start(
            context = context, config = Configuration(
                binary = jdkDir.resolve("bin/jstat"),
                arguments = listOf(
                    "-J-Djava.io.tmpdir=${context.cacheDir.absolutePath}",
                    option,
                    pid.toString(),
                    JSTAT_SAMPLE_INTERVAL_MS.toString()
                ),
                workingDir = workingDir,
                environmentOverrides = if (jdkDir.name.equals("system")) emptyMap() else mapOf("JAVA_HOME" to jdkDir.absolutePath)
            )
        )
    }

    private fun createProcessBuilder(context: Context, config: Configuration): ProcessBuilder {
        val runtime = prepareGlibcRuntime(context, config.setup)
        val launchEnvironment = buildMap {
            putCommonGlibcEnvironment(runtime)
            put("PATH", buildPath(runtime, config.binary, config.pathEntries))

            // Keep caller overrides late so special tool invocations can replace
            // JAVA_HOME, LD_LIBRARY_PATH, PATH, DNS_TRACE, etc.
            putAll(config.environmentOverrides)
            put("LD_LIBRARY_PATH", runtime.normalizeLibraryPath(get("LD_LIBRARY_PATH")))
        }
        val wrappedCommand = runtime.wrapCommand(
            binary = config.binary,
            arguments = config.arguments,
            inheritedLibraryPath = launchEnvironment.getValue("LD_LIBRARY_PATH")
        )

        return ProcessBuilder(wrappedCommand.command).apply {
            directory(config.workingDir)
            redirectErrorStream(config.redirectErrorStream)

            environment().apply {
                clear()
                putAll(launchEnvironment)

                // This is internal launch metadata, not a caller-facing switch.
                put(EXECUTABLE_IDENTITY_ENV, wrappedCommand.executableIdentity)
            }
        }
    }

    private fun GlibcRuntime.wrapCommand(
        binary: File, arguments: List<String>, inheritedLibraryPath: String
    ): WrappedCommand {
        val target = binary.absoluteFile
        return if (target.isElfFile()) {
            val isStatic = !target.hasElfProgramInterpreter()
            val loader = if (isStatic) staticLoader else customLinker
            linkerCommand(target, arguments, inheritedLibraryPath, loader)
        } else {
            linkerCommand(
                defaultShell(),
                listOf(target.absolutePath) + arguments,
                inheritedLibraryPath,
                customLinker
            )
        }
    }

    private fun GlibcRuntime.linkerCommand(
        program: File, arguments: List<String>, inheritedLibraryPath: String, loader: String
    ): WrappedCommand {
        val programPath = program.canonicalOrAbsolutePath()
        val loaderLibraryPath = loaderLibraryPath(program, inheritedLibraryPath)

        return WrappedCommand(
            command = buildList {
                add(loader)
                add("--argv0")
                add(programPath)
                add("--library-path")
                add(loaderLibraryPath)
                add("--preload")
                add(combinedPreload)
                add(programPath)
                addAll(arguments)
            }, executableIdentity = programPath
        )
    }

    private fun buildPath(runtime: GlibcRuntime, binary: File, extraEntries: List<File>): String {
        return buildList {
            binary.parentFile?.let(::add)
            addAll(extraEntries)
            val root = File(runtime.glibcPath)
            add(root.resolve("bin"))
            add(root.resolve("usr/bin"))
            add(File("/system/bin"))
        }.filter { it.exists() }.distinctBy { it.absolutePath }
            .joinToString(":") { it.absolutePath }
    }

    private fun GlibcRuntime.defaultShell(): File {
        val root = File(glibcPath)

        // Try to resolve from /etc/passwd first
        val passwdFile = root.resolve("etc/passwd")
        if (passwdFile.exists()) {
            runCatching {
                passwdFile.readLines().forEach { line ->
                    if (line.isBlank() || line.startsWith("#")) return@forEach
                    val parts = line.split(":")
                    if (parts.size >= 7) {
                        val shellPath = parts[6].trim()
                        if (shellPath.isNotBlank() && shellPath != "/sbin/nologin" && shellPath != "/bin/false") {
                            val resolved = if (shellPath.startsWith("/")) {
                                root.resolve(shellPath.removePrefix("/"))
                            } else {
                                root.resolve(shellPath)
                            }
                            if (resolved.exists()) return resolved
                        }
                    }
                }
            }
        }

        // Try first entry in /etc/shells
        val shellsFile = root.resolve("etc/shells")
        if (shellsFile.exists()) {
            runCatching {
                shellsFile.readLines().forEach { line ->
                    val shellPath = line.trim()
                    if (shellPath.isEmpty() || shellPath.startsWith("#")) return@forEach
                    val resolved = if (shellPath.startsWith("/")) {
                        root.resolve(shellPath.removePrefix("/"))
                    } else {
                        root.resolve(shellPath)
                    }
                    if (resolved.exists()) return resolved
                }
            }
        }

        // Fallback
        return root.resolve("bin/bash")
    }

    internal fun File.isElfFile(): Boolean {
        return try {
            inputStream().use { input ->
                val magic = ByteArray(4)
                input.read(magic) == 4 &&
                        magic[0] == 0x7F.toByte() &&
                        magic[1] == 'E'.code.toByte() &&
                        magic[2] == 'L'.code.toByte() &&
                        magic[3] == 'F'.code.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }

    internal fun File.hasElfProgramInterpreter(): Boolean {
        return try {
            RandomAccessFile(this, "r").use { file ->
                fun read(offset: Long, size: Int): ByteBuffer {
                    require(offset >= 0 && size >= 0 && offset + size <= file.length())
                    val bytes = ByteArray(size)
                    file.seek(offset)
                    file.readFully(bytes)
                    return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                }

                val ident = read(0, 16)
                if (ident.get(0) != 0x7F.toByte() || ident.get(1) != 'E'.code.toByte() ||
                    ident.get(2) != 'L'.code.toByte() || ident.get(3) != 'F'.code.toByte() ||
                    ident.get(4) != ELF_CLASS_64 || ident.get(5) != ELF_DATA_LSB
                ) return false

                val header = read(0, ELF64_HEADER_SIZE)
                val programHeaderOffset = header.getLong(32)
                val programHeaderEntrySize = header.getShort(54).toInt() and 0xFFFF
                val programHeaderCount = header.getShort(56).toInt() and 0xFFFF
                if (programHeaderEntrySize < ELF64_PROGRAM_HEADER_SIZE || programHeaderCount == 0) {
                    return false
                }

                for (index in 0 until programHeaderCount) {
                    val offset = programHeaderOffset + index.toLong() * programHeaderEntrySize
                    val headerEntry = read(offset, ELF64_PROGRAM_HEADER_SIZE)
                    val type = headerEntry.getInt(0)
                    if (type == ELF_PT_INTERP) {
                        return true
                    }
                }
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun File.canonicalOrAbsolutePath(): String {
        return try {
            canonicalPath
        } catch (_: Exception) {
            absolutePath
        }
    }

    private fun prepareGlibcRuntime(context: Context, setup: Boolean): GlibcRuntime {
        val glibcRoot = File(
            runtimeDir(context, setup).absolutePath.replaceFirst(
                "/data/user/0/",
                "/data/data/"
            )
        )
        val homeDir = glibcRoot.resolve("home").apply { mkdirs() }
        ensureBashStartupBridge(homeDir)
        val glibcPath = glibcRoot.absolutePath
        val nativeLibDir = context.applicationInfo.nativeLibraryDir

        val rootPathRedirect = glibcRoot.resolve("usr/lib/libpath_redirect.so")
        val pathRedirect = if (rootPathRedirect.exists()) {
            rootPathRedirect.absolutePath
        } else {
            "$nativeLibDir/libpath_redirect.so"
        }
        val nssWrapper = glibcRoot.resolve("lib/libnss_wrapper.so").absolutePath
        val staticLoader = "$nativeLibDir/libstatic_loader.so"

        return GlibcRuntime(
            appDir = glibcRoot,
            glibcPath = glibcPath,
            customLinker = "$nativeLibDir/libld_linux.so",
            staticLoader = staticLoader,
            combinedPreload = listOfNotNull(
                pathRedirect, if (setup) nssWrapper else null
            ).joinToString(":")
        )
    }

    private fun runtimeDir(context: Context, setup: Boolean): File {
        return context.filesDir.resolve(if (setup) "glibc" else "arch")
    }

    private fun ensureBashStartupBridge(homeDir: File) {
        val bashProfile = homeDir.resolve(".bash_profile")
        val bashLogin = homeDir.resolve(".bash_login")

        // Bash login shells read only the first existing file from:
        // .bash_profile, .bash_login, .profile. Create the conventional bridge
        // only when the user has not already supplied a Bash-specific login file.
        if (bashProfile.exists() || bashLogin.exists()) return

        bashProfile.writeTextIfChanged(
            $$"""
            # Generated by Cosmic IDE.
            # Keep login-shell environment in .profile and interactive setup in .bashrc.
            if [ -r "$HOME/.profile" ]; then
                . "$HOME/.profile"
            fi

            if [ -r "$HOME/.bashrc" ]; then
                . "$HOME/.bashrc"
            fi
            """.trimIndent() + "\n"
        )
    }

    private fun File.writeTextIfChanged(content: String) {
        parentFile?.mkdirs()

        val oldContent = try {
            if (isFile) readText() else null
        } catch (_: Exception) {
            null
        }

        if (oldContent != content) {
            writeText(content)
        }
    }


    /**
     * Converts virtual Linux library paths to their physical app-private paths.
     * Mandatory runtime directories are appended so a caller-provided
     * LD_LIBRARY_PATH cannot accidentally hide libc, libstdc++, or GCC helpers.
     */
    private fun GlibcRuntime.normalizeLibraryPath(value: String?): String {
        return buildList {
            value.orEmpty().split(':').filter { it.isNotBlank() }
            addAll(linkLibraryDirs().map { it.absolutePath })
        }.distinct().joinToString(":")
    }

    /**
     * The preload layer cannot participate in dependency lookup for the initial
     * ELF. Translate its DT_RUNPATH/DT_RPATH entries and feed them directly to
     * ld-linux through --library-path.
     */
    private fun loaderLibraryPath(
        program: File, inheritedLibraryPath: String
    ): String {
        val origin = program.parentFile?.canonicalOrAbsolutePath().orEmpty()
        val embedded = program.readElfDynamicSearchPath().flatMap { pathList ->
            pathList.split(':').filter { it.isNotBlank() }
        }.map { entry ->
            entry.replace($$"${ORIGIN}", origin).replace($$"$ORIGIN", origin)
        }

        return (inheritedLibraryPath.split(':').filter { it.isNotBlank() } + embedded).distinct()
            .joinToString(":")
    }

    /**
     * Reads DT_RUNPATH (preferred) or DT_RPATH from a little-endian ELF64 file.
     * Cosmic currently supports aarch64 only, so rejecting other ELF layouts is
     * deliberate rather than silently mis-parsing them.
     */
    private fun File.readElfDynamicSearchPath(): List<String> {
        data class LoadSegment(
            val fileOffset: Long, val virtualAddress: Long, val fileSize: Long
        )

        return try {
            RandomAccessFile(this, "r").use { file ->
                fun read(offset: Long, size: Int): ByteBuffer {
                    require(offset >= 0 && size >= 0 && offset + size <= file.length())
                    val bytes = ByteArray(size)
                    file.seek(offset)
                    file.readFully(bytes)
                    return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                }

                val ident = read(0, 16)
                if (ident.get(0) != 0x7F.toByte() || ident.get(1) != 'E'.code.toByte() || ident.get(
                        2
                    ) != 'L'.code.toByte() || ident.get(3) != 'F'.code.toByte() || ident.get(4) != ELF_CLASS_64 || ident.get(
                        5
                    ) != ELF_DATA_LSB
                ) return emptyList()

                val header = read(0, ELF64_HEADER_SIZE)
                val programHeaderOffset = header.getLong(32)
                val programHeaderEntrySize = header.getShort(54).toInt() and 0xFFFF
                val programHeaderCount = header.getShort(56).toInt() and 0xFFFF
                if (programHeaderEntrySize < ELF64_PROGRAM_HEADER_SIZE || programHeaderCount == 0) {
                    return emptyList()
                }

                val loadSegments = mutableListOf<LoadSegment>()
                var dynamicOffset = -1L
                var dynamicSize = 0L
                repeat(programHeaderCount) { index ->
                    val offset = programHeaderOffset + index.toLong() * programHeaderEntrySize
                    val headerEntry = read(offset, ELF64_PROGRAM_HEADER_SIZE)
                    val type = headerEntry.getInt(0)
                    val fileOffset = headerEntry.getLong(8)
                    val virtualAddress = headerEntry.getLong(16)
                    val fileSize = headerEntry.getLong(32)
                    when (type) {
                        ELF_PT_LOAD -> loadSegments += LoadSegment(
                            fileOffset = fileOffset,
                            virtualAddress = virtualAddress,
                            fileSize = fileSize
                        )

                        ELF_PT_DYNAMIC -> {
                            dynamicOffset = fileOffset
                            dynamicSize = fileSize
                        }
                    }
                }
                if (dynamicOffset < 0 || dynamicSize < ELF64_DYNAMIC_ENTRY_SIZE) return emptyList()

                var stringTableAddress = -1L
                var stringTableSize = 0L
                var runPathOffset = -1L
                var rPathOffset = -1L
                val entryCount =
                    (dynamicSize / ELF64_DYNAMIC_ENTRY_SIZE).coerceAtMost(MAX_DYNAMIC_ENTRIES.toLong())
                        .toInt()
                for (index in 0 until entryCount) {
                    val entry = read(
                        dynamicOffset + index.toLong() * ELF64_DYNAMIC_ENTRY_SIZE,
                        ELF64_DYNAMIC_ENTRY_SIZE
                    )
                    val tag = entry.getLong(0)
                    val value = entry.getLong(8)
                    when (tag) {
                        ELF_DT_NULL -> break
                        ELF_DT_STRTAB -> stringTableAddress = value
                        ELF_DT_STRSZ -> stringTableSize = value
                        ELF_DT_RPATH -> rPathOffset = value
                        ELF_DT_RUNPATH -> runPathOffset = value
                    }
                }

                val selectedOffset = if (runPathOffset >= 0) runPathOffset else rPathOffset
                if (stringTableAddress < 0 || stringTableSize <= 0 || selectedOffset < 0) {
                    return emptyList()
                }

                val segment = loadSegments.firstOrNull { segment ->
                    stringTableAddress >= segment.virtualAddress && stringTableAddress < segment.virtualAddress + segment.fileSize
                } ?: return emptyList()
                val tableFileOffset =
                    segment.fileOffset + (stringTableAddress - segment.virtualAddress)
                if (selectedOffset >= stringTableSize) return emptyList()

                val maxLength =
                    (stringTableSize - selectedOffset).coerceAtMost(MAX_DYNAMIC_STRING_BYTES.toLong())
                        .toInt()
                val bytes = read(tableFileOffset + selectedOffset, maxLength).array()
                val length = bytes.indexOf(0).let { if (it >= 0) it else bytes.size }
                listOf(bytes.copyOf(length).toString(Charsets.UTF_8))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun GlibcRuntime.linkLibraryDirs(): List<File> {
        val glibcRoot = File(glibcPath)

        return listOf(
            glibcRoot.resolve("lib"),
            glibcRoot.resolve("usr/lib"),
            glibcRoot
        ).filter { it.exists() }
    }

    private fun MutableMap<String, String>.putCommonGlibcEnvironment(runtime: GlibcRuntime) {
        put(
            "LD_LIBRARY_PATH", runtime.linkLibraryDirs().joinToString(":") { it.absolutePath })
        put("LD_PRELOAD", runtime.combinedPreload)

        put("HOME", runtime.appDir.resolve("home").absolutePath)
        put("SHELL", runtime.defaultShell().absolutePath)

        val certFile = File(runtime.appDir, "etc/ssl/certs/ca-certificates.crt")
        val effectiveCert = if (certFile.exists()) {
            certFile
        } else {
            File(
                runtime.appDir.parentFile,
                "glibc/etc/ssl/certs/ca-certificates.crt"
            ).takeIf { it.exists() }
        }
        if (effectiveCert != null) {
            put("SSL_CERT_FILE", effectiveCert.absolutePath)
            put("CURL_CA_BUNDLE", effectiveCert.absolutePath)
        }

        put("RES_OPTIONS", "attempts:1 timeout:1")

        // The app-private glibc runtime never has a booted systemd as PID 1.
        // Avoid systemd package hooks probing Android's restricted /proc and
        // attempting to contact a non-existent system manager.
        put("SYSTEMD_OFFLINE", "1")
        put("SYSTEMD_IGNORE_CHROOT", "1")

        put("APP_FILES_DIR", runtime.appDir.absolutePath)
        put("GLIBC_LINKER", runtime.customLinker)
        put("STATIC_LOADER", runtime.staticLoader)

        val tmpDir = runtime.appDir.resolve("tmp").absolutePath

        put("TMPDIR", tmpDir)
        put("TEMP", tmpDir)
        put("TMP", tmpDir)
    }

    fun getResidentMemoryKb(pid: Int): Long {
        return try {
            val fields = File("/proc/$pid/statm").readText().split(' ')
            val residentPages = fields.getOrNull(1)?.toLongOrNull() ?: return 0L
            residentPages * PAGE_SIZE_BYTES / BYTES_PER_KB
        } catch (_: Exception) {
            0L
        }
    }

    fun getJvmPid(process: Process): Int {
        return getJvmPidCandidates(process).firstOrNull() ?: -1
    }

    fun getBestProcessMemoryPid(process: Process): Int {
        return getRuntimePidCandidates(process).firstOrNull() ?: -1
    }

    fun getRuntimePidCandidates(process: Process): List<Int> {
        val launcherPid = getNativePid(process)
        if (launcherPid == -1) return emptyList()

        val descendants = findDescendantPids(launcherPid)
        return buildList {
            addAll(jvmPidCandidates(launcherPid, descendants))
            addAll(descendants)
            add(launcherPid)
        }.distinct()
    }

    fun getJvmPidCandidates(process: Process): List<Int> {
        val launcherPid = getNativePid(process)
        if (launcherPid == -1) return emptyList()

        return jvmPidCandidates(launcherPid, findDescendantPids(launcherPid))
    }

    fun getNativePid(process: Process): Int {
        return try {
            val field: Field = (process as Any).javaClass.getDeclaredField("pid").apply {
                isAccessible = true
            }
            field.get(process) as Int
        } catch (_: Exception) {
            -1
        }
    }

    private fun findDescendantPids(rootPid: Int): List<Int> {
        val result = mutableListOf<Int>()
        val queue = ArrayDeque<Int>()
        val seen = mutableSetOf(rootPid)

        queue.add(rootPid)
        while (queue.isNotEmpty()) {
            val parentPid = queue.removeFirst()
            childPidsOf(parentPid).forEach { childPid ->
                if (seen.add(childPid)) {
                    result.add(childPid)
                    queue.add(childPid)
                }
            }
        }

        return result
    }

    private fun childPidsOf(pid: Int): List<Int> {
        val directChildren = try {
            File("/proc/$pid/task/$pid/children").readText().trim().split(Regex("\\s+"))
                .mapNotNull { it.toIntOrNull() }
        } catch (_: Exception) {
            emptyList()
        }

        if (directChildren.isNotEmpty()) return directChildren

        return try {
            File("/proc").listFiles()?.mapNotNull { it.name.toIntOrNull() }
                ?.filter { childPid -> getParentPid(childPid) == pid }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun getParentPid(pid: Int): Int? {
        return try {
            File("/proc/$pid/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("PPid:") }?.substringAfter(':')?.trim()
                    ?.toIntOrNull()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun jvmPidCandidates(launcherPid: Int, descendants: List<Int>): List<Int> {
        return buildList {
            addAll(descendants.filter { isJvmProcess(it) })
            if (isJvmProcess(launcherPid)) add(launcherPid)
        }.distinct()
    }

    private fun isJvmProcess(pid: Int): Boolean {
        val commandName = try {
            File("/proc/$pid/comm").readText().trim()
        } catch (_: Exception) {
            ""
        }
        if (commandName == "java") return true

        val executableName = try {
            File("/proc/$pid/exe").canonicalFile.name
        } catch (_: Exception) {
            ""
        }
        if (executableName == "java") return true

        val command = readCommandLine(pid).firstOrNull().orEmpty()
        return command == "java" || command.endsWith("/bin/java") || hasLoadedJvm(pid)
    }

    private fun readCommandLine(pid: Int): List<String> {
        return try {
            File("/proc/$pid/cmdline").readText().split('\u0000').filter { it.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun hasLoadedJvm(pid: Int): Boolean {
        return try {
            File("/proc/$pid/maps").useLines { lines ->
                lines.any { line -> line.contains("libjvm.so") }
            }
        } catch (_: Exception) {
            false
        }
    }

    private const val ELF_CLASS_64: Byte = 2
    private const val ELF_DATA_LSB: Byte = 1
    private const val ELF64_HEADER_SIZE = 64
    private const val ELF64_PROGRAM_HEADER_SIZE = 56
    private const val ELF64_DYNAMIC_ENTRY_SIZE = 16
    private const val ELF_PT_LOAD = 1
    private const val ELF_PT_DYNAMIC = 2
    private const val ELF_PT_INTERP = 3
    private const val ELF_DT_NULL = 0L
    private const val ELF_DT_STRTAB = 5L
    private const val ELF_DT_STRSZ = 10L
    private const val ELF_DT_RPATH = 15L
    private const val ELF_DT_RUNPATH = 29L
    private const val MAX_DYNAMIC_ENTRIES = 16_384
    private const val MAX_DYNAMIC_STRING_BYTES = 1 shl 20

    private const val PAGE_SIZE_BYTES = 4096L
    private const val BYTES_PER_KB = 1024L
}
