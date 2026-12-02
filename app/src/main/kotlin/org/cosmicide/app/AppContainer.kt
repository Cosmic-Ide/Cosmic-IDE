package org.cosmicide.app

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.cosmicide.model.ProjectRepository
import org.cosmicide.model.ProjectViewModel
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.project.ProjectExtensionPoints
import org.cosmicide.ui.home.HomeExtensionRepository
import org.cosmicide.ui.home.HomeProjectArchiveRepository
import org.cosmicide.ui.settings.extensions.ExtensionsSettingsRepository
import org.cosmicide.util.FileUtil
import java.io.File

/**
 * Activity-scoped composition root for services still implemented in the app module.
 */
internal class AppContainer(context: Context) {
    private val appContext = context.applicationContext ?: context

    val projectsDirectory: File = FileUtil.projectDir
    val projectRepository: ProjectRepository = ProjectRepository(projectsDirectory) {
        CosmicPluginHost.enabledExtensions(ProjectExtensionPoints.TYPE_PROVIDER)
    }
    val projectViewModelFactory: ViewModelProvider.Factory = viewModelFactory {
        initializer { ProjectViewModel(projectRepository) }
    }
    val projectSessionServices: ProjectSessionServices = ProjectSessionServices
    val homeProjectArchiveRepository: HomeProjectArchiveRepository =
        HomeProjectArchiveRepository(appContext, projectsDirectory)
    val homeExtensionRepository: HomeExtensionRepository = HomeExtensionRepository
    val extensionsSettingsRepository: ExtensionsSettingsRepository =
        ExtensionsSettingsRepository(appContext)
}

internal val LocalAppContainer = staticCompositionLocalOf<AppContainer> {
    error("AppContainer has not been provided")
}
