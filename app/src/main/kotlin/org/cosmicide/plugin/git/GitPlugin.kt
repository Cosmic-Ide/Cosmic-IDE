/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.plugin.git

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import org.cosmicide.command.CommandExtensionPoints
import org.cosmicide.command.IdeCommand
import org.cosmicide.command.IdeCommandContext
import org.cosmicide.command.IdeCommandProvider
import org.cosmicide.editor.EditorAction
import org.cosmicide.editor.EditorActionProvider
import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.plugin.api.CosmicPlugin
import org.cosmicide.plugin.api.PluginCapabilities
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.PluginDescriptor
import org.cosmicide.plugin.api.register
import org.cosmicide.plugin.git.ui.GitScreen
import org.cosmicide.project.CommandExecutionService
import org.cosmicide.project.CommandRequest
import org.cosmicide.project.IdeServices
import org.cosmicide.project.Language
import org.cosmicide.project.OperationMessageKind
import org.cosmicide.project.OperationReporter
import org.cosmicide.project.OperationUpdate
import org.cosmicide.project.PluginFormField
import org.cosmicide.project.PluginFormFieldType
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectCreationProvider
import org.cosmicide.project.ProjectCreationRequest
import org.cosmicide.project.ProjectCreationResult
import org.cosmicide.project.ProjectExtensionPoints
import org.cosmicide.ui.NotificationSeverity
import org.cosmicide.ui.PluginScreenProvider
import org.cosmicide.ui.StatusBarAlignment
import org.cosmicide.ui.StatusBarContext
import org.cosmicide.ui.StatusBarItem
import org.cosmicide.ui.StatusBarItemProvider
import org.cosmicide.ui.StatusBarTone
import org.cosmicide.ui.UiExtensionPoints
import org.cosmicide.ui.UserInteractionService
import org.cosmicide.vcs.VcsExtensionPoints
import org.cosmicide.vcs.VcsFileChangeKind
import org.cosmicide.vcs.VcsFileStatusEntry
import org.cosmicide.vcs.VcsProvider
import org.cosmicide.vcs.VcsRepositoryStatus
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class GitPlugin : CosmicPlugin {
    override fun activate(context: PluginContext) {
        val commands = context.services.require(IdeServices.COMMAND_EXECUTION)
        val userInteraction = context.services.get(IdeServices.USER_INTERACTION)
        val gitService = GitService(commands)
        val vcsProvider = GitVcsProvider(gitService)

        context.register(UiExtensionPoints.PLUGIN_SCREEN, GitScreenProvider(gitService), priority = 300)
        context.register(EditorExtensionPoints.EDITOR_ACTION_PROVIDER, GitEditorActionProvider(), priority = 300)
        context.register(ProjectExtensionPoints.CREATION_PROVIDER, GitCloneProjectProvider(commands), priority = 300)
        context.register(VcsExtensionPoints.VCS_PROVIDER, vcsProvider, priority = 300)
        context.register(
            CommandExtensionPoints.COMMAND_PROVIDER,
            GitCommandProvider(gitService, vcsProvider, userInteraction),
            priority = 300
        )
        context.register(
            UiExtensionPoints.STATUS_BAR_ITEM,
            GitStatusBarItemProvider(vcsProvider),
            priority = 300
        )
    }

    companion object {
        const val PLUGIN_ID = "org.cosmicide.git"

        val descriptor = PluginDescriptor(
            id = PLUGIN_ID,
            name = "Git",
            version = "2.1.0",
            entryClass = GitPlugin::class.java.name,
            description = "Integrated Git version control with dedicated changes, branches, history, status bar, and Command Palette integration.",
            author = "Cosmic IDE",
            capabilities = setOf(
                PluginCapabilities.PROCESS_EXECUTE,
                PluginCapabilities.PROJECT_CREATE,
                PluginCapabilities.UI_SCREEN,
                PluginCapabilities.UI_SETTINGS,
                PluginCapabilities.UI_STATUS_BAR,
                PluginCapabilities.EDITOR_ACTION,
                PluginCapabilities.COMMANDS_REGISTER,
                PluginCapabilities.VCS_PROVIDER
            )
        )
    }
}

internal class GitVcsProvider(
    private val gitService: GitService
) : VcsProvider {
    override val id = "org.cosmicide.git.vcs"
    override val displayName = "Git Source Control"
    override val description = "Provides Git branch status and file change indicators."
    override val vcsName = "Git"

    private val statusCache = ConcurrentHashMap<String, MutableStateFlow<VcsRepositoryStatus?>>()

    override fun supports(projectRoot: File): Boolean = gitService.isRepository(projectRoot)

    override fun observeStatus(projectRoot: File): Flow<VcsRepositoryStatus?> {
        if (!supports(projectRoot)) return flow { emit(null) }
        val key = canonicalKey(projectRoot)
        val state = statusCache.getOrPut(key) { MutableStateFlow(null) }
        return flow {
            if (state.value == null) {
                refreshStatus(projectRoot)
            }
            state.collect { emit(it) }
        }
    }

    override suspend fun refreshStatus(projectRoot: File): VcsRepositoryStatus? {
        if (!supports(projectRoot)) return null
        val status = gitService.getStatus(projectRoot).getOrNull()?.toVcsRepositoryStatus()
        statusCache.getOrPut(canonicalKey(projectRoot)) { MutableStateFlow(null) }.value = status
        return status
    }

    private fun canonicalKey(file: File): String =
        runCatching { file.canonicalFile.absolutePath }.getOrElse { file.absolutePath }
}

internal fun GitStatus.toVcsRepositoryStatus(): VcsRepositoryStatus {
    val entries = linkedMapOf<String, VcsFileStatusEntry>()
    for (file in staged) {
        entries[file.path] = VcsFileStatusEntry(
            relativePath = file.path,
            changeKind = file.toChangeKind(),
            staged = true
        )
    }
    for (file in unstaged) {
        entries[file.path] = VcsFileStatusEntry(
            relativePath = file.path,
            changeKind = file.toChangeKind(),
            staged = entries[file.path]?.staged == true
        )
    }
    for (file in untracked) {
        entries[file.path] = VcsFileStatusEntry(
            relativePath = file.path,
            changeKind = VcsFileChangeKind.UNTRACKED,
            staged = false
        )
    }
    return VcsRepositoryStatus(
        branch = branch,
        trackingBranch = tracking,
        ahead = ahead,
        behind = behind,
        files = entries
    )
}

private fun GitFileStatus.toChangeKind(): VcsFileChangeKind = when {
    stagedState == 'U' || unstagedState == 'U' -> VcsFileChangeKind.CONFLICTED
    isUntracked -> VcsFileChangeKind.UNTRACKED
    isAdded -> VcsFileChangeKind.ADDED
    isDeleted -> VcsFileChangeKind.DELETED
    stagedState == 'R' || unstagedState == 'R' -> VcsFileChangeKind.RENAMED
    isModified -> VcsFileChangeKind.MODIFIED
    else -> VcsFileChangeKind.MODIFIED
}

private class GitStatusBarItemProvider(
    private val vcsProvider: GitVcsProvider
) : StatusBarItemProvider {
    override val id = "org.cosmicide.git.statusBar"
    override val displayName = "Git Branch Status"
    override val description = "Displays the active Git branch and pending change count in the status bar."

    override fun observeItem(context: StatusBarContext): Flow<StatusBarItem?> {
        if (!vcsProvider.supports(context.project.root)) return flow { emit(null) }
        return vcsProvider.observeStatus(context.project.root).map { status ->
            status?.let {
                val suffix = buildString {
                    if (it.changedCount > 0) append(" *${it.changedCount}")
                    if (it.ahead > 0) append(" ↑${it.ahead}")
                    if (it.behind > 0) append(" ↓${it.behind}")
                }
                StatusBarItem(
                    id = "git.branch",
                    text = "${it.branch}$suffix",
                    icon = "git_branch",
                    tooltip = "Git branch ${it.branch} (${it.changedCount} changed)",
                    alignment = StatusBarAlignment.START,
                    priority = 200,
                    tone = if (it.isClean) StatusBarTone.NEUTRAL else StatusBarTone.ACCENT,
                    onClick = {
                        context.navigateToPluginScreen(
                            "git",
                            mapOf("project_path" to context.project.root.absolutePath)
                        )
                    }
                )
            }
        }
    }
}

private class GitCommandProvider(
    private val gitService: GitService,
    private val vcsProvider: GitVcsProvider,
    private val userInteraction: UserInteractionService?
) : IdeCommandProvider {
    override val id = "org.cosmicide.git.commands"
    override val displayName = "Git Commands"
    override val description = "Command Palette actions for Git status, pull, push, and fetch."

    override fun commands(context: IdeCommandContext): List<IdeCommand> {
        val project = context.project ?: return emptyList()
        val isRepo = gitService.isRepository(project.root)
        return listOf(
            IdeCommand(
                id = "git.open",
                title = "Open Git Manager",
                category = "Git",
                description = "View changes, branches, commit history, and remotes"
            ) { cmdContext ->
                cmdContext.navigateToPluginScreen(
                    "git",
                    mapOf("project_path" to project.root.absolutePath)
                )
            },
            IdeCommand(
                id = "git.fetch",
                title = "Git: Fetch All",
                category = "Git",
                description = "Fetch updates from all configured remotes",
                isEnabled = { isRepo }
            ) {
                val result = gitService.fetch(project.root)
                vcsProvider.refreshStatus(project.root)
                userInteraction?.notify(
                    message = if (result.successful) "Git fetch completed" else "Git fetch failed",
                    severity = if (result.successful) NotificationSeverity.SUCCESS else NotificationSeverity.ERROR
                )
            },
            IdeCommand(
                id = "git.pull",
                title = "Git: Pull",
                category = "Git",
                description = "Pull latest changes for the current branch",
                isEnabled = { isRepo }
            ) {
                val result = gitService.pull(project.root)
                vcsProvider.refreshStatus(project.root)
                userInteraction?.notify(
                    message = if (result.successful) "Git pull completed" else "Git pull failed",
                    severity = if (result.successful) NotificationSeverity.SUCCESS else NotificationSeverity.ERROR
                )
            },
            IdeCommand(
                id = "git.push",
                title = "Git: Push",
                category = "Git",
                description = "Push commits to the configured upstream branch",
                isEnabled = { isRepo }
            ) {
                val result = gitService.push(project.root)
                vcsProvider.refreshStatus(project.root)
                userInteraction?.notify(
                    message = if (result.successful) "Git push completed" else "Git push failed",
                    severity = if (result.successful) NotificationSeverity.SUCCESS else NotificationSeverity.ERROR
                )
            }
        )
    }
}

private class GitScreenProvider(
    private val gitService: GitService
) : PluginScreenProvider {
    override val id = "org.cosmicide.git.screen"
    override val screenId = "git"
    override val title = "Git"
    override val displayName = "Git"
    override val description = "Version control and Git management screen"

    @Composable
    override fun Content(args: Map<String, String>) {
        GitScreen(gitService = gitService, args = args)
    }

    @Composable
    override fun Content() {
        GitScreen(gitService = gitService, args = emptyMap())
    }
}

private class GitEditorActionProvider : EditorActionProvider {
    override val id = "org.cosmicide.git.editorAction"
    override val displayName = "Git"
    override val description = "Open Git version control screen from the editor"

    override fun actions(project: Project, file: File?): List<EditorAction> {
        return listOf(
            EditorAction(
                id = "git",
                label = "Git",
                description = "Open Git version control for ${project.name}"
            ) { context ->
                context.navigateToPluginScreen(
                    screenId = "git",
                    args = mapOf("project_path" to context.project.root.absolutePath)
                )
            }
        )
    }
}

private class GitCloneProjectProvider(
    private val commands: CommandExecutionService
) : ProjectCreationProvider {
    override val id = "org.cosmicide.git.clone"
    override val displayName = "Clone Git repository"
    override val description = "Clone a remote repository into the Cosmic projects directory."
    override val actionLabel = "Clone"
    override val fields = listOf(
        PluginFormField(
            id = FIELD_URL,
            label = "Repository URL",
            placeholder = "https://github.com/owner/repository.git",
            required = true
        ),
        PluginFormField(
            id = FIELD_DIRECTORY,
            label = "Project directory",
            description = "Leave blank to use the repository name.",
            placeholder = "repository"
        ),
        PluginFormField(
            id = FIELD_BRANCH,
            label = "Branch or tag",
            description = "Leave blank to use the remote default branch."
        ),
        PluginFormField(
            id = FIELD_SHALLOW,
            label = "Shallow clone (latest revision only)",
            type = PluginFormFieldType.BOOLEAN,
            defaultValue = "false"
        )
    )

    override suspend fun create(
        request: ProjectCreationRequest,
        reporter: OperationReporter
    ): ProjectCreationResult {
        val repositoryUrl = request.values[FIELD_URL].orEmpty().trim()
        require(repositoryUrl.isNotEmpty()) { "Repository URL is required" }
        require(!repositoryUrl.startsWith("-")) { "Repository URL cannot start with '-'" }

        val requestedDirectory = request.values[FIELD_DIRECTORY].orEmpty().trim()
        val directoryName = (requestedDirectory.ifEmpty { repositoryName(repositoryUrl) })
        require(PROJECT_DIRECTORY.matches(directoryName)) {
            "Project directory must start with a letter or number and use only letters, numbers, '.', '_' or '-'"
        }

        val projectsDirectory = request.projectsDirectory.canonicalFile
        val destination = projectsDirectory.resolve(directoryName).canonicalFile
        require(destination.parentFile == projectsDirectory) { "Invalid project directory" }
        require(!destination.exists()) { "A project named '$directoryName' already exists" }

        val branch = request.values[FIELD_BRANCH].orEmpty().trim()
        require(branch.isEmpty() || isSafeRef(branch)) { "Invalid branch or tag name" }

        val arguments = buildList {
            add("clone")
            add("--progress")
            if (request.values[FIELD_SHALLOW].toBoolean()) {
                add("--depth")
                add("1")
            }
            if (branch.isNotEmpty()) {
                add("--branch")
                add(branch)
            }
            add(repositoryUrl)
            add(directoryName)
        }

        reporter.report(OperationUpdate("Cloning $repositoryUrl…"))
        try {
            runGit(commands, projectsDirectory, arguments, reporter)
        } catch (error: Throwable) {
            if (destination.exists()) destination.deleteRecursively()
            throw error
        }

        val project = Project(destination, Language.Empty)
        return ProjectCreationResult(project, "Cloned ${project.name}")
    }

    private companion object {
        const val FIELD_URL = "url"
        const val FIELD_DIRECTORY = "directory"
        const val FIELD_BRANCH = "branch"
        const val FIELD_SHALLOW = "shallow"
    }
}

private suspend fun runGit(
    commands: CommandExecutionService,
    workingDirectory: File,
    arguments: List<String>,
    reporter: OperationReporter
) = commands.execute(
    CommandRequest(
        command = "git",
        arguments = arguments,
        workingDirectory = workingDirectory,
        environment = mapOf("GIT_TERMINAL_PROMPT" to "0")
    )
) { chunk ->
    val percentage = gitProgress(chunk)
    reporter.report(
        OperationUpdate(
            message = chunk,
            progress = percentage,
            kind = OperationMessageKind.OUTPUT
        )
    )
}.also { result ->
    check(result.successful) {
        result.output.lineSequence().lastOrNull { it.isNotBlank() }?.trim()
            ?: "Git exited with code ${result.exitCode}"
    }
}

internal fun repositoryName(url: String): String {
    val path = url.trimEnd('/').substringAfterLast('/').substringAfterLast(':')
    return path.removeSuffix(".git").ifBlank { "repository" }
}

internal fun isSafeRef(ref: String): Boolean {
    return ref.isNotBlank() &&
            !ref.startsWith('-') &&
            !ref.endsWith('.') &&
            !ref.endsWith('/') &&
            !ref.contains("..") &&
            !ref.contains("@{") &&
            SAFE_REF.matches(ref)
}

internal fun gitProgress(chunk: String): Float? {
    return PROGRESS.findAll(chunk)
        .lastOrNull()
        ?.groupValues
        ?.get(1)
        ?.toFloatOrNull()
        ?.div(100f)
}

private val PROJECT_DIRECTORY = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
private val SAFE_REF = Regex("[A-Za-z0-9][A-Za-z0-9._/-]*")
private val PROGRESS = Regex("(\\d{1,3})%")
