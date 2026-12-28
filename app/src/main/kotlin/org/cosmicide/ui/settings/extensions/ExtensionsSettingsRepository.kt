package org.cosmicide.ui.settings.extensions

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import org.cosmicide.common.Prefs
import org.cosmicide.editor.lsp.CustomLspConfiguration
import org.cosmicide.editor.lsp.CustomLspConfigurationStore
import org.cosmicide.plugin.CosmicPluginHost
import org.cosmicide.plugin.ExtensionSettingsItem
import org.cosmicide.plugin.PluginInstallResult
import org.cosmicide.plugin.PluginMarketplace
import org.cosmicide.plugin.PluginRepositoryEntry
import org.cosmicide.plugin.api.PluginDescriptor
import org.cosmicide.plugin.api.PluginHandle
import org.cosmicide.plugin.customproject.CustomProjectTypeConfiguration
import org.cosmicide.plugin.customproject.CustomProjectTypeStore
import org.cosmicide.util.PreferenceKeys

internal class ExtensionsSettingsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(
        appContext.packageName + "_preferences",
        Context.MODE_PRIVATE
    )
    private val customLspStore = CustomLspConfigurationStore(appContext)
    private val customProjectTypeStore = CustomProjectTypeStore(appContext)
    private val pluginMarketplace = PluginMarketplace(appContext) {
        CosmicPluginHost.pluginManager
    }

    fun extensionItems(): List<ExtensionSettingsItem> =
        CosmicPluginHost.configurableExtensions()

    fun isExtensionEnabled(item: ExtensionSettingsItem): Boolean =
        CosmicPluginHost.extensionSettings.isEnabled(item.extension)

    fun setExtensionEnabled(item: ExtensionSettingsItem, enabled: Boolean) {
        CosmicPluginHost.extensionSettings.setEnabled(item.extension, enabled)
    }

    fun customLspConfigurations(): List<CustomLspConfiguration> =
        customLspStore.configurations()

    fun saveCustomLsp(configuration: CustomLspConfiguration) {
        customLspStore.save(configuration)
    }

    fun removeCustomLsp(id: String) {
        customLspStore.remove(id)
    }

    fun customProjectTypes(): List<CustomProjectTypeConfiguration> =
        customProjectTypeStore.configurations()

    fun saveCustomProjectType(configuration: CustomProjectTypeConfiguration) {
        customProjectTypeStore.save(configuration)
    }

    fun removeCustomProjectType(id: String) {
        customProjectTypeStore.remove(id)
    }

    fun installedPlugins(): List<PluginHandle> =
        CosmicPluginHost.pluginManager?.plugins.orEmpty()

    suspend fun availablePlugins(): List<PluginRepositoryEntry> =
        pluginMarketplace.fetch(pluginRepository())

    suspend fun installPlugin(plugin: PluginRepositoryEntry): PluginInstallResult =
        pluginMarketplace.install(plugin)

    suspend fun inspectLocalPlugin(uri: Uri): PluginDescriptor =
        pluginMarketplace.inspectLocalArchive(uri)

    suspend fun importLocalPlugin(
        uri: Uri,
        expectedPluginId: String? = null,
        expectedVersion: String? = null
    ): PluginInstallResult =
        pluginMarketplace.installFromLocalArchive(uri, expectedPluginId, expectedVersion)

    suspend fun uninstallPlugin(pluginId: String) {
        pluginMarketplace.uninstall(pluginId)
    }

    fun pluginRepository(): String = preferences.getString(
        PreferenceKeys.PLUGIN_REPOSITORY,
        Prefs.pluginRepository
    ) ?: Prefs.pluginRepository

    fun setPluginRepository(repository: String) {
        preferences.edit { putString(PreferenceKeys.PLUGIN_REPOSITORY, repository) }
    }

    fun marketplace(): PluginMarketplace = pluginMarketplace
}
