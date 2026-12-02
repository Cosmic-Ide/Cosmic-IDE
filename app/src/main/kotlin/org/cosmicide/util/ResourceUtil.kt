/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.util

import org.cosmicide.App
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object ResourceUtil {

    fun isRuntimeMissing(): Boolean {
        val context = App.instance.get() ?: return true
        return !context.filesDir.resolve("glibc").exists()
    }

    fun prepareSetupScript(): File {
        val context = checkNotNull(App.instance.get()) { "Application context is unavailable" }
        val filesDir = context.filesDir
        val script = filesDir.resolve("setup.sh")
        copyAssetAtomically(context.assets.open("setup.sh"), script)
        copyAssetAtomically(context.assets.open("alarm-pkg"), filesDir.resolve("alarm-pkg"))
        script.setExecutable(true, true)
        return script
    }

    private fun copyAssetAtomically(inputStream: java.io.InputStream, destination: File) {
        val parent = destination.parentFile ?: error("Destination has no parent directory: $destination")
        parent.mkdirs()
        val temp = File.createTempFile(destination.name, ".tmp", parent)
        try {
            inputStream.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            try {
                Files.move(
                    temp.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temp.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /**
     * Determines whether any essential item (standard resource or toolchain component)
     * is missing, signifying that setup is required.
     */
    fun isEnvironmentIncomplete(): Boolean {
        val context = App.instance.get() ?: return true
        return !context.filesDir.resolve("arch").exists()
    }
}
