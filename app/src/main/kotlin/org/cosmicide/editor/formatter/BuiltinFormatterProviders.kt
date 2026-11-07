package org.cosmicide.editor.formatter

import org.cosmicide.editor.EditorExtensionPoints
import org.cosmicide.plugin.api.MutableExtensionRegistry

fun registerBuiltinFormatterExtensions(registry: MutableExtensionRegistry) {
    registry.register(EditorExtensionPoints.FORMATTER_PROVIDER, LspEditorFormatterProvider)
}
