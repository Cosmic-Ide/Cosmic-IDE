/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 */

package org.cosmicide.editor

import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.plugin.api.ConfigurableExtension
import org.cosmicide.plugin.api.Disposable
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.register
import org.cosmicide.project.Project
import java.io.File

/** Context provided when the user long-clicks or right-clicks in the editor. */
interface EditorContextMenuContext {
    val editor: EditorState
    val project: Project
    val file: File
    val selectedText: String
    val line: Int
    val column: Int
}

data class EditorContextMenuItem(
    val id: String,
    val label: String,
    val icon: String? = null,
    val onClick: (EditorContextMenuContext) -> Unit
)

interface EditorContextMenuProvider : ConfigurableExtension {
    fun menuItems(context: EditorContextMenuContext): List<EditorContextMenuItem>
}

/** Context provided to custom floating text action items (selection window). */
interface EditorTextActionContext {
    val editor: EditorState
    val selectedText: String
    val project: Project
    val file: File
}

data class EditorTextActionItem(
    val id: String,
    val label: String,
    val onClick: (EditorTextActionContext) -> Unit
)

interface EditorTextActionProvider : ConfigurableExtension {
    fun textActions(context: EditorTextActionContext): List<EditorTextActionItem>
}

/** Allows plugins to subscribe to Editor events when an editor instance is created or opened. */
interface EditorEventSubscriber : ConfigurableExtension {
    fun onEditorCreated(editor: EditorState, project: Project, file: File, disposable: Disposable)
}

/**
 * Registers an editor toolbar action in 1 line.
 */
fun PluginContext.registerEditorAction(
    id: String,
    label: String,
    icon: String? = null,
    description: String = "",
    priority: Int = 350,
    placement: EditorActionPlacement = EditorActionPlacement.OVERFLOW,
    group: String? = null,
    onClick: (EditorActionContext) -> Unit
): Disposable = registerEditorAction(
    id = id,
    label = label,
    icon = icon,
    description = description,
    priority = priority,
    placement = placement,
    group = group,
    fileExtensions = emptySet(),
    supports = null,
    onClick = onClick
)

/**
 * Registers an editor toolbar action optionally filtered by file extensions or predicate.
 */
fun PluginContext.registerEditorAction(
    id: String,
    label: String,
    icon: String? = null,
    description: String = "",
    priority: Int = 350,
    placement: EditorActionPlacement = EditorActionPlacement.OVERFLOW,
    group: String? = null,
    fileExtensions: Set<String> = emptySet(),
    supports: ((project: Project, file: File?) -> Boolean)? = null,
    onClick: (EditorActionContext) -> Unit
): Disposable {
    val normalizedExts = fileExtensions.map { it.lowercase().removePrefix(".") }.toSet()
    val provider = object : EditorActionProvider {
        override val id: String = id
        override val displayName: String = label

        override fun actions(project: Project, file: File?): List<EditorAction> {
            if (normalizedExts.isNotEmpty() && file?.extension?.lowercase() !in normalizedExts) {
                return emptyList()
            }
            if (supports != null && !supports(project, file)) {
                return emptyList()
            }
            return listOf(
                EditorAction(
                    id = id,
                    label = label,
                    description = description,
                    icon = icon,
                    placement = placement,
                    group = group,
                    onClick = onClick
                )
            )
        }
    }
    return register(EditorExtensionPoints.EDITOR_ACTION_PROVIDER, provider, priority)
}

/**
 * Registers a context menu (long-click/right-click) action in 1 line.
 */
fun PluginContext.registerContextMenuAction(
    id: String,
    label: String,
    icon: String? = null,
    priority: Int = 350,
    onClick: (EditorContextMenuContext) -> Unit
): Disposable = registerContextMenuAction(
    id = id,
    label = label,
    icon = icon,
    priority = priority,
    fileExtensions = emptySet(),
    supports = null,
    onClick = onClick
)

/**
 * Registers a context menu action optionally filtered by file extensions or predicate.
 */
fun PluginContext.registerContextMenuAction(
    id: String,
    label: String,
    icon: String? = null,
    priority: Int = 350,
    fileExtensions: Set<String> = emptySet(),
    supports: ((EditorContextMenuContext) -> Boolean)? = null,
    onClick: (EditorContextMenuContext) -> Unit
): Disposable {
    val normalizedExts = fileExtensions.map { it.lowercase().removePrefix(".") }.toSet()
    val provider = object : EditorContextMenuProvider {
        override val id: String = id
        override val displayName: String = label

        override fun menuItems(context: EditorContextMenuContext): List<EditorContextMenuItem> {
            if (normalizedExts.isNotEmpty() && context.file.extension.lowercase() !in normalizedExts) {
                return emptyList()
            }
            if (supports != null && !supports(context)) {
                return emptyList()
            }
            return listOf(
                EditorContextMenuItem(
                    id = id,
                    label = label,
                    icon = icon,
                    onClick = onClick
                )
            )
        }
    }
    return register(EditorExtensionPoints.CONTEXT_MENU_PROVIDER, provider, priority)
}

/**
 * Registers a floating text action (selection window) in 1 line.
 */
fun PluginContext.registerTextAction(
    id: String,
    label: String,
    priority: Int = 350,
    onClick: (EditorTextActionContext) -> Unit
): Disposable = registerTextAction(
    id = id,
    label = label,
    priority = priority,
    fileExtensions = emptySet(),
    supports = null,
    onClick = onClick
)

/**
 * Registers a floating text action optionally filtered by file extensions or predicate.
 */
fun PluginContext.registerTextAction(
    id: String,
    label: String,
    priority: Int = 350,
    fileExtensions: Set<String> = emptySet(),
    supports: ((EditorTextActionContext) -> Boolean)? = null,
    onClick: (EditorTextActionContext) -> Unit
): Disposable {
    val normalizedExts = fileExtensions.map { it.lowercase().removePrefix(".") }.toSet()
    val provider = object : EditorTextActionProvider {
        override val id: String = id
        override val displayName: String = label

        override fun textActions(context: EditorTextActionContext): List<EditorTextActionItem> {
            if (normalizedExts.isNotEmpty() && context.file.extension.lowercase() !in normalizedExts) {
                return emptyList()
            }
            if (supports != null && !supports(context)) {
                return emptyList()
            }
            return listOf(
                EditorTextActionItem(
                    id = id,
                    label = label,
                    onClick = onClick
                )
            )
        }
    }
    return register(EditorExtensionPoints.TEXT_ACTION_PROVIDER, provider, priority)
}

/**
 * Subscribes to Editor events when an editor is created or opened.
 */
fun PluginContext.subscribeEditorEvents(
    id: String = "${descriptor.id}.editorEvents",
    priority: Int = 350,
    onCreated: (editor: EditorState, project: Project, file: File, disposable: Disposable) -> Unit
): Disposable {
    val subscriber = object : EditorEventSubscriber {
        override val id: String = id
        override val displayName: String = "Editor Event Subscriber"

        override fun onEditorCreated(
            editor: EditorState,
            project: Project,
            file: File,
            disposable: Disposable
        ) {
            onCreated(editor, project, file, disposable)
        }
    }
    return register(EditorExtensionPoints.EVENT_SUBSCRIBER, subscriber, priority)
}
