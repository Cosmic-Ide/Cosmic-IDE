/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.theme

import org.cosmicide.core.editor.syntax.textmate.TextMateTheme
import org.cosmicide.core.editor.syntax.textmate.TextMateThemeParser
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.UUID

/**
 * Stores user-provided TextMate themes inside app-private storage.
 *
 * Imported files receive generated ids so a picked file name can never influence the destination
 * path. Preference values use [PREFERENCE_PREFIX] to distinguish them from built-in theme names.
 */
class CustomEditorThemeStore(private val filesDir: File) {

    data class InstalledTheme(val id: String, val name: String) {
        val preferenceValue: String get() = PREFERENCE_PREFIX + id
    }

    private val directory: File
        get() = filesDir.resolve(DIRECTORY)

    fun list(): List<InstalledTheme> {
        val files = directory.listFiles { file ->
            file.isFile && ID_PATTERN.matches(file.nameWithoutExtension) &&
                file.extension in SUPPORTED_EXTENSIONS
        } ?: return emptyList()

        return files.mapNotNull { file ->
            val name = runCatching {
                file.inputStream().use { input -> TextMateThemeParser.parse(input).name }
            }.getOrNull() ?: return@mapNotNull null
            InstalledTheme(file.nameWithoutExtension, name)
        }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    fun load(id: String): TextMateTheme? {
        val file = fileFor(id) ?: return null
        return runCatching {
            file.inputStream().use { input -> TextMateThemeParser.parse(input) }
        }.getOrNull()
    }

    fun import(inputStream: InputStream, fallbackName: String = "Custom Theme"): InstalledTheme {
        val bytes = TextMateThemeParser.readBytes(inputStream)
        val theme = TextMateThemeParser.parse(bytes, fallbackName)

        directory.mkdirs()
        val id = UUID.randomUUID().toString()
        val extension = if (looksLikeXml(bytes)) PLIST_EXTENSION else JSON_EXTENSION
        val temporary = File(directory, "$id.tmp")
        val destination = File(directory, "$id.$extension")

        try {
            temporary.outputStream().use { it.write(bytes) }
            check(temporary.renameTo(destination)) { "Could not save the selected theme" }
        } catch (error: Throwable) {
            temporary.delete()
            throw error
        }

        return InstalledTheme(id, theme.name)
    }

    fun delete(id: String): Boolean = fileFor(id)?.delete() ?: false

    private fun fileFor(id: String): File? {
        if (!ID_PATTERN.matches(id)) return null
        return SUPPORTED_EXTENSIONS
            .map { extension -> File(directory, "$id.$extension") }
            .firstOrNull { it.isFile }
    }

    private fun looksLikeXml(bytes: ByteArray): Boolean {
        val prefix = String(bytes.copyOf(minOf(bytes.size, 256)), Charsets.UTF_8)
        return prefix.trimStart().removePrefix("\uFEFF").trimStart().startsWith("<")
    }

    companion object {
        const val PREFERENCE_PREFIX = "custom:"
        private const val DIRECTORY = "editor-themes"
        private const val JSON_EXTENSION = "json"
        private const val PLIST_EXTENSION = "tmTheme"
        private val SUPPORTED_EXTENSIONS = setOf(JSON_EXTENSION, PLIST_EXTENSION)
        private val ID_PATTERN = Regex(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}",
        )

        fun idFromPreference(value: String): String? =
            value.takeIf { it.startsWith(PREFERENCE_PREFIX) }
                ?.removePrefix(PREFERENCE_PREFIX)
                ?.takeIf(ID_PATTERN::matches)
    }
}
