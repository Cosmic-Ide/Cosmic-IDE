package org.cosmicide.app

import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.project.Project
import org.cosmicide.project.ProjectCommand
import org.cosmicide.project.ProjectExtensionPoints
import org.cosmicide.project.ProjectTaskProvider
import org.cosmicide.project.RunConfiguration
import org.cosmicide.project.RunConfigurationProvider

internal object ProjectSessionServices {
    fun commands(project: Project): List<ProjectCommand> = CosmicPluginHost
        .enabledExtensions(ProjectExtensionPoints.COMMAND_PROVIDER)
        .flatMap { provider ->
            runCatching { provider.commands(project) }.getOrDefault(emptyList())
        }

    fun taskProviders(project: Project): List<ProjectTaskProvider> = CosmicPluginHost
        .enabledExtensions(ProjectExtensionPoints.TASK_PROVIDER)
        .filter { provider ->
            runCatching { provider.supports(project) }.getOrDefault(false)
        }

    fun runConfigurationProviders(project: Project): List<RunConfigurationProvider> = CosmicPluginHost
        .enabledExtensions(ProjectExtensionPoints.RUN_CONFIGURATION_PROVIDER)
        .filter { provider ->
            runCatching { provider.supports(project) }
                .onFailure { it.printStackTrace() }
                .getOrDefault(false)
        }

    suspend fun runConfigurations(project: Project): List<RunConfiguration> =
        runConfigurationProviders(project).flatMap { provider ->
            runCatching { provider.configurations(project) }
                .onFailure { it.printStackTrace() }
                .getOrDefault(emptyList())
        }
}
