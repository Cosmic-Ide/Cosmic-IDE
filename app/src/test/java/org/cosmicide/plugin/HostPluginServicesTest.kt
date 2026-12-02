/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.cosmicide.command.CommandExtensionPoints
import org.cosmicide.command.IdeCommand
import org.cosmicide.command.IdeCommandContext
import org.cosmicide.command.IdeCommandProvider
import org.cosmicide.core.editor.key.KeyShortcut
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.syntax.textmate.GrammarRule
import org.cosmicide.core.editor.syntax.textmate.TextMateGrammar
import org.cosmicide.core.editor.syntax.textmate.TextMateGrammarRegistry
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.editor.TextMateGrammarProvider
import org.cosmicide.plugin.api.DefaultExtensionRegistry
import org.cosmicide.plugin.git.GitFileStatus
import org.cosmicide.plugin.git.GitStatus
import org.cosmicide.plugin.git.toVcsRepositoryStatus
import org.cosmicide.plugin.runtime.DefaultPluginDiagnosticsService
import org.cosmicide.project.Language
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectExtensionPoints
import org.cosmicide.project.RunConfiguration
import org.cosmicide.project.RunConfigurationProvider
import org.cosmicide.ui.NotificationSeverity
import org.cosmicide.ui.QuickPickItem
import org.cosmicide.vcs.VcsFileChangeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class HostPluginServicesTest {

    private val emptyContext = object : IdeCommandContext {
        override val project: Project? = null
        override val activeFile: File? = null
        override val activeEditor: EditorState? = null
    }

    @Test
    fun `HostCommandRegistryService ranks matches isolates faults and executes commands`() = runBlocking {
        val registry = DefaultExtensionRegistry()
        val diagnostics = DefaultPluginDiagnosticsService()
        var ran = false

        registry.register(
            CommandExtensionPoints.COMMAND_PROVIDER,
            object : IdeCommandProvider {
                override val id = "broken.provider"
                override fun commands(context: IdeCommandContext): List<IdeCommand> {
                    error("provider boom")
                }
            },
            ownerPluginId = "org.example.broken"
        )
        registry.register(
            CommandExtensionPoints.COMMAND_PROVIDER,
            object : IdeCommandProvider {
                override val id = "good.provider"
                override fun commands(context: IdeCommandContext): List<IdeCommand> = listOf(
                    IdeCommand(
                        id = "git.pull",
                        title = "Git: Pull",
                        category = "Git"
                    ) { ran = true },
                    IdeCommand(
                        id = "editor.format",
                        title = "Format Document",
                        category = "Editor",
                        shortcut = KeyShortcut.ctrlShift(androidx.compose.ui.input.key.Key.F)
                    ) {}
                )
            },
            ownerPluginId = "org.example.good"
        )

        val service = HostCommandRegistryService(registry, diagnostics = diagnostics)
        val matches = service.search("git pull", emptyContext)
        assertEquals(listOf("git.pull"), matches.map { it.id })
        assertTrue(diagnostics.faults("org.example.broken").isNotEmpty())

        assertNotNull(service.findByShortcut(KeyShortcut.ctrlShift(androidx.compose.ui.input.key.Key.F), emptyContext))
        assertTrue(service.execute("git.pull", emptyContext))
        assertTrue(ran)
        assertFalse(service.execute("does.not.exist", emptyContext))
    }

    @Test
    fun `HostWorkspaceService confines reads writes and resolves within project root`() = runBlocking {
        val root = Files.createTempDirectory("cosmic-workspace-test").toFile()
        val outside = Files.createTempFile("cosmic-outside", ".txt").toFile()
        try {
            val project = Project(root, Language.Empty)
            val workspace = HostWorkspaceService()
            workspace.updateSession(project, null, emptyList())

            val inside = workspace.resolveProjectFile(project, "src/Main.kt")
            assertNotNull(inside)
            assertNull(workspace.resolveProjectFile(project, "../escape.kt"))
            assertNull(workspace.resolveProjectFile(project, "/etc/passwd"))

            assertTrue(workspace.writeFile(inside!!, "fun main() {}").isSuccess)
            assertEquals("fun main() {}", workspace.readFile(inside).getOrThrow())

            assertTrue(workspace.readFile(outside).isFailure)
            assertTrue(workspace.writeFile(outside, "nope").isFailure)

            val found = workspace.findFiles(project, nameContains = "main", extensions = setOf("kt"))
            assertEquals(listOf(inside.canonicalFile), found.map { it.canonicalFile })
        } finally {
            root.deleteRecursively()
            outside.delete()
        }
    }

    @Test
    fun `HostUserInteractionService delivers notifications and resolves interactive prompts`() = runBlocking {
        val ui = HostUserInteractionService()
        ui.notify("Saved", NotificationSeverity.SUCCESS)
        // Confirm prompt completes cleanly when host resolves deferred.
        val deferred = async { ui.confirm("Delete?", "Remove file", destructive = true) }
        val active = ui.activePrompt.first { it != null } as PendingPluginPrompt.Confirm
        assertEquals("Delete?", active.title)
        active.response.complete(true)
        assertTrue(deferred.await())

        val pickDeferred = async {
            ui.showQuickPick("Pick", listOf(QuickPickItem("a", "Alpha")))
        }
        val pickPrompt = ui.activePrompt.first { it != null } as PendingPluginPrompt.QuickPick
        pickPrompt.response.complete(pickPrompt.items.single())
        assertEquals("a", pickDeferred.await()?.id)

        // Concurrent prompts serialize cleanly without hanging earlier callers.
        val first = async { ui.confirm("First", "One") }
        val second = async { ui.confirm("Second", "Two") }
        val p1 = ui.activePrompt.first { it != null } as PendingPluginPrompt.Confirm
        assertEquals("First", p1.title)
        p1.response.complete(true)
        assertTrue(first.await())

        val p2 = ui.activePrompt.first { it is PendingPluginPrompt.Confirm && it.title == "Second" } as PendingPluginPrompt.Confirm
        p2.response.complete(false)
        assertFalse(second.await())
    }

    @Test
    fun `GitStatus converts cleanly into VcsRepositoryStatus`() {
        val gitStatus = GitStatus(
            branch = "main",
            tracking = "origin/main",
            ahead = 2,
            behind = 1,
            staged = listOf(GitFileStatus("src/A.kt", 'A', ' ')),
            unstaged = listOf(GitFileStatus("src/B.kt", ' ', 'M')),
            untracked = listOf(GitFileStatus("README.tmp", '?', '?'))
        )
        val vcs = gitStatus.toVcsRepositoryStatus()
        assertEquals("main", vcs.branch)
        assertEquals(2, vcs.ahead)
        assertEquals(1, vcs.behind)
        assertEquals(3, vcs.changedCount)
        assertEquals(VcsFileChangeKind.ADDED, vcs.files["src/A.kt"]?.changeKind)
        assertTrue(vcs.files["src/A.kt"]?.staged == true)
        assertEquals(VcsFileChangeKind.MODIFIED, vcs.files["src/B.kt"]?.changeKind)
        assertEquals(VcsFileChangeKind.UNTRACKED, vcs.files["README.tmp"]?.changeKind)
    }

    @Test
    fun `CosmicPluginHost terminalHost forwards to active handler and returns false when unbound`() {
        val previous = CosmicPluginHost.onOpenTerminal
        try {
            CosmicPluginHost.onOpenTerminal = null
            assertFalse(CosmicPluginHost.terminalHost.openTerminal("Shell", File("/tmp")))

            var capturedTitle: String? = null
            var capturedDir: File? = null
            var capturedCmd: String? = null
            var capturedArgs: List<String>? = null
            CosmicPluginHost.onOpenTerminal = { title, dir, cmd, args ->
                capturedTitle = title
                capturedDir = dir
                capturedCmd = cmd
                capturedArgs = args
                true
            }

            assertTrue(
                CosmicPluginHost.terminalHost.openTerminal(
                    title = "Build",
                    workingDirectory = File("/tmp/proj"),
                    command = "bash",
                    arguments = listOf("-c", "echo hi")
                )
            )
            assertEquals("Build", capturedTitle)
            assertEquals(File("/tmp/proj"), capturedDir)
            assertEquals("bash", capturedCmd)
            assertEquals(listOf("-c", "echo hi"), capturedArgs)
        } finally {
            CosmicPluginHost.onOpenTerminal = previous
        }
    }

    @Test
    fun `RunConfigurationProvider and TextMateGrammarProvider integrate via extension points`() = runBlocking {
        val registry = DefaultExtensionRegistry()
        val project = Project(File("/tmp/demo"), Language.Empty)

        registry.register(
            ProjectExtensionPoints.RUN_CONFIGURATION_PROVIDER,
            object : RunConfigurationProvider {
                override val id = "demo.run"
                override val displayName = "Demo Run"
                override fun supports(project: Project): Boolean = project.name == "demo"
                override suspend fun configurations(project: Project): List<RunConfiguration> = listOf(
                    RunConfiguration(id = "serve", name = "Serve", command = "python3 -m http.server")
                )
            },
            ownerPluginId = "org.example.demo"
        )

        registry.register(
            EditorExtensionPoints.TEXTMATE_GRAMMAR_PROVIDER,
            object : TextMateGrammarProvider {
                override val id = "demo.grammar"
                override val displayName = "Demo Grammar"
                override val fileExtensions = listOf("dml")
                override fun getGrammar(): TextMateGrammar = TextMateGrammar(
                    scopeName = "source.demolang",
                    fileTypes = listOf("dml"),
                    patterns = listOf(GrammarRule(name = "keyword.demolang", match = "\\bdemo\\b"))
                )
            },
            ownerPluginId = "org.example.demo"
        )

        val configs = registry.extensions(ProjectExtensionPoints.RUN_CONFIGURATION_PROVIDER)
            .filter { it.supports(project) }
            .flatMap { it.configurations(project) }
        assertEquals(listOf("Serve"), configs.map { it.name })

        registry.extensions(EditorExtensionPoints.TEXTMATE_GRAMMAR_PROVIDER).forEach { provider ->
            provider.getGrammar()?.let { TextMateGrammarRegistry.registerGrammar(it) }
        }
        assertNotNull(TextMateGrammarRegistry.getGrammarForExtension("dml"))
    }
}
