/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 */
package org.cosmicide.plugin.api

import java.io.File

/**
 * Provides isolated data and cache directories for a plugin with canonical path confinement helpers.
 */
interface PluginStorage {
    val dataDir: File
    val cacheDir: File

    /**
     * Resolves [relativePath] inside [dataDir], throwing [IllegalArgumentException] if the
     * canonicalized target escapes [dataDir] or is absolute.
     */
    fun resolveData(relativePath: String): File = confineRelativePath(dataDir, relativePath)

    /**
     * Resolves [relativePath] inside [cacheDir], throwing [IllegalArgumentException] if the
     * canonicalized target escapes [cacheDir] or is absolute.
     */
    fun resolveCache(relativePath: String): File = confineRelativePath(cacheDir, relativePath)

    companion object {
        @JvmField
        val KEY = ServiceKey("org.cosmicide.plugin.storage", PluginStorage::class.java)

        fun confineRelativePath(root: File, relativePath: String): File {
            require(relativePath.isNotBlank()) { "Relative path must not be blank" }
            require(!File(relativePath).isAbsolute && !relativePath.contains('\\')) {
                "Storage path must be a relative POSIX path: $relativePath"
            }
            val canonicalRoot = root.canonicalFile
            val candidate = File(canonicalRoot, relativePath).canonicalFile
            val rootPath = canonicalRoot.toPath()
            val candidatePath = candidate.toPath()
            require(candidatePath.startsWith(rootPath) && candidatePath != rootPath) {
                "Storage path escapes plugin directory: $relativePath"
            }
            return candidate
        }
    }
}
