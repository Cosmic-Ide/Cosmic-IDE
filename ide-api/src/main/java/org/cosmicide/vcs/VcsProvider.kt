/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.vcs

import kotlinx.coroutines.flow.Flow
import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.plugin.api.ExtensionPoint
import java.io.File

enum class VcsFileChangeKind {
    UNMODIFIED,
    MODIFIED,
    ADDED,
    DELETED,
    RENAMED,
    UNTRACKED,
    CONFLICTED,
    IGNORED
}

data class VcsFileStatusEntry(
    val relativePath: String,
    val changeKind: VcsFileChangeKind,
    val staged: Boolean = false
)

data class VcsRepositoryStatus(
    val branch: String,
    val trackingBranch: String? = null,
    val ahead: Int = 0,
    val behind: Int = 0,
    val files: Map<String, VcsFileStatusEntry> = emptyMap()
) {
    val isClean: Boolean
        get() = files.isEmpty()

    val changedCount: Int
        get() = files.size
}

enum class VcsHunkKind {
    ADDED,
    MODIFIED,
    DELETED
}

/** 0-based line range representing a single gutter diff hunk. */
data class VcsLineHunk(
    val startLine: Int,
    val endLine: Int,
    val kind: VcsHunkKind
) {
    init {
        require(startLine >= 0) { "startLine must be >= 0" }
        require(endLine >= startLine) { "endLine must be >= startLine" }
    }
}

data class VcsFileDiff(
    val file: File,
    val hunks: List<VcsLineHunk>,
    val unifiedDiff: String = ""
)

/**
 * Source Control (VCS) abstraction allowing plugins (Git, Mercurial, Jujutsu, etc.) to supply
 * branch status, file explorer badges, gutter diff indicators, and original file content.
 */
interface VcsProvider : ConfigurableExtension {
    val vcsName: String

    fun supports(projectRoot: File): Boolean

    fun observeStatus(projectRoot: File): Flow<VcsRepositoryStatus?>

    suspend fun refreshStatus(projectRoot: File): VcsRepositoryStatus?

    suspend fun getFileDiff(projectRoot: File, file: File): VcsFileDiff? = null

    suspend fun getOriginalContent(projectRoot: File, file: File): String? = null
}

object VcsExtensionPoints {
    @JvmField
    val VCS_PROVIDER = ExtensionPoint(
        "org.cosmicide.vcs.provider",
        VcsProvider::class.java
    )
}
