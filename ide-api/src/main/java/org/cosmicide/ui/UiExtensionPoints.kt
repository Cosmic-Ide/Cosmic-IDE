/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui

import org.cosmicide.plugin.api.ExtensionPoint

object UiExtensionPoints {
    @JvmField
    val SETTINGS_UI = ExtensionPoint("org.cosmicide.ui.settings", SettingsUiProvider::class.java)

    @JvmField
    val SETTINGS_SCHEMA = ExtensionPoint(
        "org.cosmicide.ui.settingsSchema",
        SettingsSchemaProvider::class.java
    )

    @JvmField
    val PLUGIN_SCREEN = ExtensionPoint("org.cosmicide.ui.screen", PluginScreenProvider::class.java)

    @JvmField
    val STATUS_BAR_ITEM = ExtensionPoint(
        "org.cosmicide.ui.statusBarItem",
        StatusBarItemProvider::class.java
    )

    @Deprecated("Use EditorExtensionPoints.TOOL_WINDOW_PROVIDER instead")
    @JvmField
    val TOOL_WINDOW_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.toolWindowProvider",
        EditorToolWindowProvider::class.java
    )

    @Deprecated("Use EditorExtensionPoints.OVERLAY_PROVIDER instead")
    @JvmField
    val OVERLAY_PROVIDER = ExtensionPoint(
        "org.cosmicide.editor.overlayProvider",
        EditorOverlayProvider::class.java
    )
}
