package org.cosmicide.editor.navigation

import java.io.File

data class NavigationTarget(
    val file: File,
    val startLine: Int,
    val startColumn: Int,
    val endLine: Int = startLine,
    val endColumn: Int = startColumn
)

object EditorNavigationCoordinator {
    @Volatile
    var navigateTo: ((NavigationTarget) -> Unit)? = null

    fun navigate(target: NavigationTarget): Boolean {
        val handler = navigateTo ?: return false
        handler(target)
        return true
    }
}
