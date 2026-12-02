/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui

import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.PluginSettings
import org.cosmicide.plugin.api.register

/**
 * Declarative setting item specification rendered natively by Cosmic IDE's Material 3 Expressive
 * settings UI and backed directly by the plugin's [PluginSettings].
 */
sealed class PluginSettingSpec {
    abstract val key: String
    abstract val title: String
    abstract val summary: String

    data class Toggle(
        override val key: String,
        override val title: String,
        override val summary: String = "",
        val defaultValue: Boolean = false
    ) : PluginSettingSpec() {
        init {
            require(key.isNotBlank()) { "Setting key must not be blank" }
            require(title.isNotBlank()) { "Setting title must not be blank" }
        }
    }

    data class Text(
        override val key: String,
        override val title: String,
        override val summary: String = "",
        val defaultValue: String = "",
        val placeholder: String = "",
        val secret: Boolean = false
    ) : PluginSettingSpec() {
        init {
            require(key.isNotBlank()) { "Setting key must not be blank" }
            require(title.isNotBlank()) { "Setting title must not be blank" }
        }
    }

    data class IntSlider(
        override val key: String,
        override val title: String,
        override val summary: String = "",
        val defaultValue: Int,
        val minValue: Int,
        val maxValue: Int,
        val step: Int = 1,
        val unitSuffix: String = ""
    ) : PluginSettingSpec() {
        init {
            require(key.isNotBlank()) { "Setting key must not be blank" }
            require(title.isNotBlank()) { "Setting title must not be blank" }
            require(minValue < maxValue) { "minValue ($minValue) must be < maxValue ($maxValue)" }
            require(defaultValue in minValue..maxValue) {
                "defaultValue ($defaultValue) must be in $minValue..$maxValue"
            }
            require(step > 0) { "step must be positive" }
        }
    }

    data class Choice(
        override val key: String,
        override val title: String,
        override val summary: String = "",
        val defaultValue: String,
        val options: List<ChoiceOption>
    ) : PluginSettingSpec() {
        init {
            require(key.isNotBlank()) { "Setting key must not be blank" }
            require(title.isNotBlank()) { "Setting title must not be blank" }
            require(options.isNotEmpty()) { "Choice setting '$key' must define at least one option" }
        }
    }

    data class ChoiceOption(
        val value: String,
        val label: String,
        val description: String = ""
    ) {
        init {
            require(value.isNotBlank()) { "Option value must not be blank" }
            require(label.isNotBlank()) { "Option label must not be blank" }
        }
    }
}

data class PluginSettingsSection(
    val title: String,
    val items: List<PluginSettingSpec>
) {
    init {
        require(title.isNotBlank()) { "Section title must not be blank" }
        require(items.isNotEmpty()) { "Section '$title' must contain at least one item" }
    }
}

/**
 * Contributes a declarative, UI-consistent settings schema rendered automatically by the host.
 */
interface SettingsSchemaProvider : ConfigurableExtension {
    val label: String
    val sections: List<PluginSettingsSection>
    val settings: PluginSettings
}

class SettingsSchemaBuilder {
    private val sections = mutableListOf<PluginSettingsSection>()

    fun section(title: String, build: MutableList<PluginSettingSpec>.() -> Unit) {
        val items = mutableListOf<PluginSettingSpec>().apply(build)
        sections += PluginSettingsSection(title, items)
    }

    internal fun build(): List<PluginSettingsSection> = sections.toList()
}

/**
 * Registers a declarative settings screen backed by this plugin's namespaced [PluginSettings].
 */
fun PluginContext.registerSettingsSchema(
    id: String = "${descriptor.id}.settings",
    label: String = descriptor.name,
    description: String = "",
    priority: Int = 350,
    configure: SettingsSchemaBuilder.() -> Unit
): Disposable {
    val pluginSettings = services.require(PluginSettings.KEY)
    val builtSections = SettingsSchemaBuilder().apply(configure).build()
    val provider = object : SettingsSchemaProvider {
        override val id: String = id
        override val displayName: String = label
        override val description: String = description
        override val label: String = label
        override val sections: List<PluginSettingsSection> = builtSections
        override val settings: PluginSettings = pluginSettings
    }
    return register(UiExtensionPoints.SETTINGS_SCHEMA, provider, priority)
}
