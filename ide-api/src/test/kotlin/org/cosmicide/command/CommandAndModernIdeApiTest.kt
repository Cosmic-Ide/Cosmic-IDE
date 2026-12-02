/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.command

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.treesitter.TreeSitterLanguageRegistry
import org.cosmicide.editor.EditorCodeAction
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.registerTreeSitterGrammar
import org.cosmicide.editor.subscribeEditorSession
import org.cosmicide.plugin.api.CompositeDisposable
import org.cosmicide.plugin.api.DefaultExtensionRegistry
import org.cosmicide.plugin.api.DefaultServiceRegistry
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.MutableExtensionRegistry
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.PluginDescriptor
import org.cosmicide.plugin.api.PluginLogger
import org.cosmicide.plugin.api.PluginSettings
import org.cosmicide.plugin.api.ServiceRegistry
import org.cosmicide.project.Language
import org.cosmicide.project.Project
import org.cosmicide.project.RunConfiguration
import org.cosmicide.ui.PluginSettingSpec
import org.cosmicide.ui.StatusBarContext
import org.cosmicide.ui.StatusBarItem
import org.cosmicide.ui.UiExtensionPoints
import org.cosmicide.ui.registerSettingsSchema
import org.cosmicide.ui.registerStaticStatusBarItem
import org.cosmicide.vcs.VcsHunkKind
import org.cosmicide.vcs.VcsLineHunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CommandAndModernIdeApiTest {

    private class FakeSettings : PluginSettings {
        private val map = mutableMapOf<String, Any>()
        override fun getString(key: String, default: String): String = map[key] as? String ?: default
        override fun putString(key: String, value: String) { map[key] = value }
        override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
        override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { map[key] = value }
        override fun observeString(key: String, default: String): Flow<String> = MutableStateFlow(getString(key, default))
        override fun observeBoolean(key: String, default: Boolean): Flow<Boolean> = MutableStateFlow(getBoolean(key, default))
        override fun observeInt(key: String, default: Int): Flow<Int> = MutableStateFlow(getInt(key, default))
    }

    private class FakeContext : PluginContext {
        override val descriptor = PluginDescriptor("org.example.ide", "Example IDE Plugin", "1.0.0", "ExamplePlugin")
        override val extensions: MutableExtensionRegistry = DefaultExtensionRegistry()
        override val services: ServiceRegistry = DefaultServiceRegistry().apply {
            register(PluginSettings.KEY, FakeSettings())
        }
        override val logger = object : PluginLogger {
            override fun debug(message: String) = Unit
            override fun info(message: String) = Unit
            override fun warn(message: String, throwable: Throwable?) = Unit
            override fun error(message: String, throwable: Throwable?) = Unit
        }
        val disposables = CompositeDisposable()
        override fun registerDisposable(disposable: Disposable): Disposable = disposables.add(disposable)
    }

    @Test
    fun `registerCommand contributes command and cleans up on dispose`() = runBlocking {
        val context = FakeContext()
        var executed = false
        val disposable = context.registerCommand(
            id = "example.format",
            title = "Example Format",
            category = "Formatting"
        ) {
            executed = true
        }

        val providers = context.extensions.extensions(CommandExtensionPoints.COMMAND_PROVIDER)
        assertEquals(1, providers.size)
        val cmdContext = object : IdeCommandContext {
            override val project: Project? = null
            override val activeFile: File? = null
            override val activeEditor: EditorState? = null
        }
        val command = providers.single().commands(cmdContext).single()
        assertEquals("example.format", command.id)
        command.execute(cmdContext)
        assertTrue(executed)

        disposable.dispose()
        assertTrue(context.extensions.extensions(CommandExtensionPoints.COMMAND_PROVIDER).isEmpty())
    }

    @Test
    fun `status bar and settings schema DSLs register valid contracts`() = runBlocking {
        val context = FakeContext()
        context.registerStaticStatusBarItem(id = "example.status") {
            StatusBarItem(id = "example.status.pill", text = "Ready")
        }
        context.registerSettingsSchema(label = "Example Settings") {
            section("General") {
                add(PluginSettingSpec.Toggle("enabled", "Enable feature", defaultValue = true))
                add(PluginSettingSpec.IntSlider("indent", "Indent", defaultValue = 4, minValue = 2, maxValue = 8))
            }
        }

        val statusProvider = context.extensions.extensions(UiExtensionPoints.STATUS_BAR_ITEM).single()
        val item = statusProvider.observeItem(StatusBarContext(Project(File("."), Language.Empty), null)).first()
        assertEquals("Ready", item?.text)

        val schemaProvider = context.extensions.extensions(UiExtensionPoints.SETTINGS_SCHEMA).single()
        assertEquals("Example Settings", schemaProvider.label)
        assertEquals(2, schemaProvider.sections.single().items.size)
    }

    @Test
    fun `registerTreeSitterGrammar cleans up TreeSitterLanguageRegistry on dispose`() {
        val context = FakeContext()
        val disposable = context.registerTreeSitterGrammar(
            id = "example.ts",
            displayName = "Example TS",
            languageId = "examplelang",
            highlightQuery = "(identifier) @variable",
            fileExtensions = arrayOf("exl")
        )
        assertEquals("(identifier) @variable", TreeSitterLanguageRegistry.getHighlightQuery("examplelang"))

        disposable.dispose()
        assertNull(TreeSitterLanguageRegistry.getHighlightQuery("examplelang"))
        assertTrue(context.extensions.extensions(EditorExtensionPoints.TREE_SITTER_PROVIDER).isEmpty())
    }

    @Test
    fun `editor session subscriber and contract validators enforce invariants`() {
        val context = FakeContext()
        context.subscribeEditorSession { _, _, _, _ -> }
        assertEquals(1, context.extensions.extensions(EditorExtensionPoints.SESSION_SUBSCRIBER).size)

        val action = EditorCodeAction(id = "fix.import", title = "Add import")
        assertEquals("Add import", action.title)

        val hunk = VcsLineHunk(startLine = 3, endLine = 5, kind = VcsHunkKind.MODIFIED)
        assertEquals(VcsHunkKind.MODIFIED, hunk.kind)

        val runConfig = RunConfiguration(id = "app.run", name = "Run App", command = "./gradlew run")
        assertEquals("Run App", runConfig.name)
    }
}
