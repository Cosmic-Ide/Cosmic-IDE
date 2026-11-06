package org.cosmicide.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.view.ActionMode
import android.view.KeyEvent
import android.view.MenuItem
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.view.TerminalView
import com.termux.view.textselection.TextSelectionCursorController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cosmicide.exec.linux.LinuxProcessRunner
import org.cosmicide.exec.linux.PtyProcess
import org.cosmicide.plugin.api.hook.Hook
import org.cosmicide.plugin.api.hook.HookManager
import top.canyie.pine.Pine
import java.io.File
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal class TerminalController(
    private val context: Context,
    private val commandLine: String,
    private val commandArguments: List<String>? = null,
    private val workingDir: File,
    private val setup: Boolean = false,
    private val environmentOverrides: Map<String, String> = emptyMap(),
    private val terminalView: TerminalView,
    private val modifierLatch: TerminalModifierLatch,
    private val scope: CoroutineScope,
    private val onTitleChanged: (String) -> Unit,
    private val onFailure: (Throwable) -> Unit,
    private val onProcessExit: (Int) -> Unit
) {
    private val closed = AtomicBoolean(false)
    private val terminationRequested = AtomicBoolean(false)
    private val lock = Any()
    private val terminalOutput = PtyTerminalOutput()

    private var process: PtyProcess? = null
    private var processOutput: OutputStream? = null
    private var processJob: Job? = null
    private var geometry: TerminalGeometry? = null
    private var emulator: TerminalEmulator? = null

    init {
        registerController(this)
    }

    fun startOrResize(textSizeDp: Int, typeface: Typeface) {
        if (closed.get()) return

        terminalView.applyTerminalAppearance(textSizeDp, typeface)

        val currentEmulator = emulator
        val nextGeometry = terminalView.calculateGeometry(textSizeDp, typeface)
            ?: if (currentEmulator == null) terminalView.fallbackGeometry(
                textSizeDp,
                typeface
            ) else return

        if (currentEmulator == null) {
            val createdEmulator = TerminalEmulator(
                terminalOutput,
                nextGeometry.columns,
                nextGeometry.rows,
                nextGeometry.cellWidthPixels,
                nextGeometry.cellHeightPixels,
                TerminalTranscriptRows,
                null
            )

            geometry = nextGeometry
            emulator = createdEmulator
            terminalView.mEmulator = createdEmulator
            terminalView.invalidate()

            startProcess(nextGeometry)
            return
        }

        if (geometry != nextGeometry) {
            geometry = nextGeometry

            currentEmulator.resize(
                nextGeometry.columns,
                nextGeometry.rows,
                nextGeometry.cellWidthPixels,
                nextGeometry.cellHeightPixels
            )

            process?.setTerminalSize(nextGeometry.rows, nextGeometry.columns)
            terminalView.invalidate()
        }
    }

    fun handleKeyEvent(keyCode: Int, event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false

        val ctrlDown = event.isCtrlPressed || modifierLatch.ctrl
        val altDown = event.isAltPressed || modifierLatch.alt

        val handled = handleKeyCode(
            keyCode = keyCode,
            ctrlPressed = ctrlDown,
            altPressed = altDown,
            shiftPressed = event.isShiftPressed
        )

        if (handled) {
            clearModifierLatch(ctrlDown, altDown)
            return true
        }

        val codePoint = event.unicodeChar
        if (codePoint <= 0) return false

        writeTerminalCodePoint(
            prependEscape = altDown,
            codePoint = codePoint.toTerminalCodePoint(ctrlDown)
        )

        clearModifierLatch(ctrlDown, altDown)
        return true
    }

    fun handleKeyCode(
        keyCode: Int,
        ctrlPressed: Boolean = false,
        altPressed: Boolean = false,
        shiftPressed: Boolean = false
    ): Boolean {
        val keyMod = (if (ctrlPressed) KeyHandler.KEYMOD_CTRL else 0) or
                (if (altPressed) KeyHandler.KEYMOD_ALT else 0) or
                (if (shiftPressed) KeyHandler.KEYMOD_SHIFT else 0)

        val code = KeyHandler.getCode(
            keyCode,
            keyMod,
            emulator?.isCursorKeysApplicationMode ?: false,
            emulator?.isKeypadApplicationMode ?: false
        )

        if (code != null) {
            write(code)
            return true
        }

        return false
    }

    fun writeTerminalCodePoint(prependEscape: Boolean, codePoint: Int) {
        if (prependEscape) write(Escape)

        if (codePoint in 0..31 || codePoint == 127) {
            write(byteArrayOf(codePoint.toByte()), 0, 1)
        } else {
            write(String(Character.toChars(codePoint)))
        }
    }

    fun write(data: String) {
        val bytes = data.toByteArray(StandardCharsets.UTF_8)
        write(bytes, 0, bytes.size)
    }

    fun write(data: ByteArray, offset: Int, count: Int) {
        if (closed.get()) return

        try {
            synchronized(lock) {
                processOutput?.write(data, offset, count)
                processOutput?.flush()
            }
        } catch (e: Exception) {
            if (!closed.get()) onFailure(e)
        }
    }

    fun terminate() {
        terminationRequested.set(true)
        process?.terminate()
    }

    fun interrupt(): Boolean {
        return process?.interrupt() ?: false
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return

        unregisterController(this)

        processJob?.cancel()
        processJob = null

        synchronized(lock) {
            process?.terminate()
            process?.close()
            process = null
            processOutput = null
        }
    }

    private fun clearModifierLatch(ctrlDown: Boolean, altDown: Boolean) {
        if (!ctrlDown && !altDown) return
        modifierLatch.ctrl = false
        modifierLatch.alt = false
    }

    private fun startProcess(initialGeometry: TerminalGeometry) {
        if (processJob != null) return

        processJob = scope.launch(Dispatchers.IO) {
            var startedProcess: PtyProcess? = null

            try {
                val config = createTerminalConfig(
                    context = context,
                    commandLine = commandLine,
                    commandArguments = commandArguments,
                    workingDir = workingDir,
                    setup = setup,
                    environmentOverrides = environmentOverrides,
                    rows = initialGeometry.rows,
                    columns = initialGeometry.columns
                )

                val newProcess = LinuxProcessRunner.startWithPty(context, config)
                startedProcess = newProcess

                if (closed.get()) {
                    newProcess.terminate()
                    newProcess.waitFor()
                    newProcess.close()
                    return@launch
                }

                val rejected = synchronized(lock) {
                    if (closed.get()) {
                        true
                    } else {
                        process = newProcess
                        processOutput = newProcess.getOutputStream()
                        false
                    }
                }

                if (rejected) {
                    newProcess.terminate()
                    newProcess.waitFor()
                    newProcess.close()
                    return@launch
                }

                if (terminationRequested.get()) newProcess.terminate()

                val input = newProcess.getInputStream()
                val buffer = ByteArray(8192)

                while (!closed.get()) {
                    val read = input.read(buffer)
                    if (read <= 0) break

                    val chunk = buffer.copyOf(read)

                    withContext(Dispatchers.Main.immediate) {
                        emulator?.append(chunk, chunk.size)
                        terminalView.onScreenUpdated()
                    }
                }

                val exitCode = newProcess.waitFor()

                synchronized(lock) {
                    if (process === newProcess) {
                        process = null
                        processOutput = null
                    }
                }

                newProcess.close()

                if (!closed.get()) {
                    withContext(Dispatchers.Main.immediate) {
                        onTitleChanged("Exited ($exitCode)")
                        onProcessExit(exitCode)
                    }
                }
            } catch (e: Throwable) {
                if (!closed.get()) {
                    withContext(Dispatchers.Main.immediate) {
                        onFailure(e)
                    }
                }
            } finally {
                startedProcess?.close()
            }
        }
    }

    private inner class PtyTerminalOutput : TerminalOutput() {
        override fun write(data: ByteArray, offset: Int, count: Int) {
            this@TerminalController.write(data, offset, count)
        }

        override fun titleChanged(oldTitle: String?, newTitle: String?) {
            onTitleChanged(newTitle.orEmpty())
        }

        override fun onCopyTextToClipboard(text: String?) {
            val clipboard =
                context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

            clipboard.setPrimaryClip(ClipData.newPlainText("Terminal", text.orEmpty()))
        }

        override fun onPasteTextFromClipboard() {
            val clipboard =
                context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

            val text = clipboard.primaryClip
                ?.getItemAt(0)
                ?.coerceToText(context)
                ?.toString()

            if (!text.isNullOrEmpty()) {
                write(text)
            }
        }

        override fun onBell() = Unit

        override fun onColorsChanged() {
            terminalView.onScreenUpdated()
        }
    }

    companion object {
        private val hooksInstalled = AtomicBoolean(false)
        private val controllers = Collections.synchronizedMap(
            IdentityHashMap<TerminalView, TerminalController>()
        )

        private fun registerController(controller: TerminalController) {
            controllers[controller.terminalView] = controller
            installHooksOnce()
        }

        private fun unregisterController(controller: TerminalController) {
            synchronized(controllers) {
                if (controllers[controller.terminalView] === controller) {
                    controllers.remove(controller.terminalView)
                }
            }
        }

        private fun controllerFor(view: TerminalView): TerminalController? {
            return controllers[view]
        }

        private fun installHooksOnce() {
            if (!hooksInstalled.compareAndSet(false, true)) return

            try {
                installTerminalInputHooks()
                installSelectionMenuHook()
            } catch (error: Throwable) {
                hooksInstalled.set(false)
                android.util.Log.e("TerminalController", "Failed to install terminal hooks", error)
            }
        }

        private fun installTerminalInputHooks() {
            val inputCodePointMethod = TerminalView::class.java.declaredMethods.firstOrNull {
                it.name == "inputCodePoint"
            } ?: return

            HookManager.registerHook(object : Hook(
                method = "inputCodePoint",
                argTypes = inputCodePointMethod.parameterTypes,
                type = TerminalView::class.java
            ) {
                override fun before(param: Pine.CallFrame) {
                    val view = param.thisObject as? TerminalView ?: return
                    if (view.mTermSession != null) return

                    val controller = controllerFor(view) ?: return
                    val (codePoint, ctrlDown, altDown) = if (param.args.size == 3) {
                        val cp = param.args[0] as Int
                        val ctrl = (param.args[1] as Boolean) || view.mClient.readControlKey()
                        val alt = (param.args[2] as Boolean) || view.mClient.readAltKey()
                        Triple(cp, ctrl, alt)
                    } else if (param.args.size == 4) {
                        val cp = param.args[1] as Int
                        val ctrl = (param.args[2] as Boolean) || view.mClient.readControlKey()
                        val alt = (param.args[3] as Boolean) || view.mClient.readAltKey()
                        Triple(cp, ctrl, alt)
                    } else {
                        return
                    }

                    controller.writeTerminalCodePoint(
                        prependEscape = altDown,
                        codePoint = codePoint.toTerminalCodePoint(ctrlDown)
                    )

                    param.result = null
                }
            })

            val handleKeyCodeMethod = TerminalView::class.java.declaredMethods.firstOrNull {
                it.name == "handleKeyCode" && it.parameterTypes.size == 2
            }
            if (handleKeyCodeMethod != null) {
                HookManager.registerHook(object : Hook(
                    method = "handleKeyCode",
                    argTypes = handleKeyCodeMethod.parameterTypes,
                    type = TerminalView::class.java
                ) {
                    override fun before(param: Pine.CallFrame) {
                        val view = param.thisObject as? TerminalView ?: return
                        if (view.mTermSession != null) return

                        val controller = controllerFor(view) ?: return
                        val keyCode = param.args[0] as Int
                        val keyMod = param.args[1] as Int
                        val term = view.mEmulator

                        if (term == null) {
                            param.result = false
                            return
                        }

                        term.setCursorBlinkState(true)

                        val code = KeyHandler.getCode(
                            keyCode,
                            keyMod,
                            term.isCursorKeysApplicationMode,
                            term.isKeypadApplicationMode
                        )

                        if (code == null) {
                            param.result = false
                            return
                        }

                        controller.write(code)
                        param.result = true
                    }
                })
            }
        }

        private fun installSelectionMenuHook() {
            val controllerClass = TextSelectionCursorController::class.java
            val getSelectedTextMethod = try {
                controllerClass.getDeclaredMethod("getSelectedText").apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                null
            }
            val getSelectorsMethod = try {
                controllerClass.getDeclaredMethod("getSelectors", IntArray::class.java).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                null
            }
            val terminalViewField = try {
                controllerClass.getDeclaredField("terminalView").apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
                null
            } ?: return

            fun outerController(callbackObject: Any): Any? {
                return try {
                    val field = callbackObject.javaClass.getDeclaredField("this$0").apply {
                        isAccessible = true
                    }
                    field.get(callbackObject)
                } catch (_: Throwable) {
                    null
                }
            }

            fun selectedText(selectionController: Any, view: TerminalView): String {
                if (getSelectedTextMethod != null) {
                    try {
                        val text = getSelectedTextMethod.invoke(selectionController) as? String
                        if (!text.isNullOrEmpty()) return text
                    } catch (_: Throwable) {
                    }
                }
                if (getSelectorsMethod != null) {
                    try {
                        val selectors = IntArray(4)
                        getSelectorsMethod.invoke(selectionController, selectors)
                        val emulator = view.mEmulator ?: return ""
                        val selY1 = selectors[0]
                        val selY2 = selectors[1]
                        val selX1 = selectors[2]
                        val selX2 = selectors[3]
                        return emulator.getSelectedText(selX1, selY1, selX2, selY2)?.trim() ?: ""
                    } catch (_: Throwable) {
                    }
                }
                return ""
            }

            val targetClassNames = listOf(
                "com.termux.view.textselection.TextSelectionCursorController$1",
                "com.termux.view.textselection.TextSelectionCursorController$2"
            )

            for (className in targetClassNames) {
                try {
                    val targetClass = Class.forName(className)
                    HookManager.registerHook(object : Hook(
                        method = "onActionItemClicked",
                        argTypes = arrayOf(ActionMode::class.java, MenuItem::class.java),
                        type = targetClass
                    ) {
                        override fun before(param: Pine.CallFrame) {
                            val thisObj = param.thisObject ?: return
                            val selectionController = outerController(thisObj) ?: return
                            val view = terminalViewField.get(selectionController) as? TerminalView
                                ?: return
                            val controller = controllerFor(view) ?: return
                            val item = param.args[1] as MenuItem

                            when (item.itemId) {
                                1 -> {
                                    controller.terminalOutput.onCopyTextToClipboard(
                                        selectedText(selectionController, view)
                                    )
                                    view.stopTextSelectionMode()
                                    param.result = true
                                }

                                2 -> {
                                    view.stopTextSelectionMode()
                                    controller.terminalOutput.onPasteTextFromClipboard()
                                    param.result = true
                                }
                            }
                        }
                    })
                } catch (_: Throwable) {
                }
            }
        }
    }
}

private fun createTerminalConfig(
    context: Context,
    commandLine: String,
    commandArguments: List<String>? = null,
    workingDir: File,
    setup: Boolean,
    environmentOverrides: Map<String, String> = emptyMap(),
    rows: Int,
    columns: Int
): LinuxProcessRunner.Configuration {
    val commandParts = if (commandArguments == null) {
        LinuxProcessRunner.parseCommandLine(commandLine)
    } else {
        listOf(commandLine) + commandArguments
    }
    if (commandParts.isEmpty()) {
        throw IllegalArgumentException("No command provided")
    }

    val pathEntries = LinuxProcessRunner.getPathEntries(
        LinuxProcessRunner.runtimeDir(context, setup)
    )

    val binary = LinuxProcessRunner.resolveExecutable(
        commandName = commandParts.first(),
        workingDir = workingDir,
        pathEntries = pathEntries
    )

    return LinuxProcessRunner.Configuration(
        binary = binary,
        arguments = commandParts.drop(1),
        workingDir = workingDir,
        setup = setup,
        environmentOverrides = environmentOverrides,
        pathEntries = pathEntries,
        usePty = true,
        terminalRows = rows,
        terminalColumns = columns
    )
}
