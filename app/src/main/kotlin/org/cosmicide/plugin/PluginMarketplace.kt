/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 */

package org.cosmicide.plugin

import android.content.Context
import android.net.Uri
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.withContext
import org.cosmicide.common.AppDispatchers
import org.cosmicide.plugin.api.PluginDescriptor
import org.cosmicide.plugin.api.PluginHandle
import org.cosmicide.plugin.api.PluginLoadResult
import org.cosmicide.plugin.api.PluginSetupAction
import org.cosmicide.plugin.api.PluginState
import org.cosmicide.plugin.runtime.AndroidPluginManager
import org.cosmicide.plugin.runtime.PluginManifestReader
import org.cosmicide.util.FileUtil
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.utils.io.readAvailable
import io.ktor.client.request.header
import io.ktor.http.userAgent

data class PluginDependencyEntry(
    val id: String,
    val optional: Boolean = false,
    val minVersion: String = ""
)

data class PluginRepositoryEntry(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val shortDescription: String,
    val detailedDescription: String,
    val source: String,
    val downloadUrl: String,
    val sha256: String,
    val price: Double = 0.0,
    val formattedPrice: String = "Free",
    val category: String = "",
    val isOfficial: Boolean = false,
    val downloadsCount: Int = 0,
    val capabilities: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val dependencies: List<PluginDependencyEntry> = emptyList()
)

fun getMarketplaceWebUrl(repositoryUrl: String): String {
    return runCatching {
        val uri = URI(repositoryUrl)
        "${uri.scheme}://${uri.authority}"
    }.getOrDefault("https://plugins.ide.invokevirtual.org")
}

fun getPluginWebUrl(repositoryUrl: String, pluginId: String): String {
    val base = getMarketplaceWebUrl(repositoryUrl).trimEnd('/')
    return "$base/plugin/$pluginId"
}

data class PluginInstallResult(
    val plugin: PluginHandle,
    val firstInstall: Boolean,
    val setupActions: List<PluginSetupAction>
)

data class PluginMetadata(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val price: Double = 0.0
)

class PluginMarketplace(
    context: Context,
    private val manager: () -> AndroidPluginManager?
) {
    private val appContext = context.applicationContext

    private val httpClient = HttpClient(CIO) {
        engine {
            requestTimeout = 30000
            endpoint.connectTimeout = 10000
            endpoint.keepAliveTime = 5000
            dnsResolver = { hostname ->
                runCatching {
                    val addrs = java.net.InetAddress.getAllByName(hostname).mapNotNull { it.hostAddress }
                    // Filter out unreachable Cloudflare anycast ranges (e.g. 172.67.* which Indian ISPs drop)
                    addrs.sortedBy { if (it.startsWith("172.67.")) 1 else 0 }
                }.getOrDefault(emptyList())
            }
        }
    }

    fun close() {
        httpClient.close()
    }

    suspend fun fetch(repositoryUrl: String): List<PluginRepositoryEntry> =
        withContext(AppDispatchers.IO) {
            requireHttpsUrl(repositoryUrl, "Plugin repository URL")
            val json = downloadText(repositoryUrl)
            parsePluginRepository(json)
        }

    suspend fun fetchPluginMetadata(licenseKey: String, marketplaceUrl: String): PluginMetadata? =
        withContext(AppDispatchers.IO) {
            runCatching {
                requireHttpsUrl(marketplaceUrl, "Marketplace URL")
                val normalizedMarketplace = marketplaceUrl.trimEnd('/')
                val encodedLicense = URLEncoder.encode(licenseKey.trim(), "UTF-8")
                val response = httpClient.get("$normalizedMarketplace/api/license/validate?license=$encodedLicense") {
                    userAgent("Cosmic-IDE-Plugin-Marketplace")
                }
                if (response.status.value in 200..299) {
                    val json = JsonParser.parseString(response.bodyAsText()).asJsonObject
                    val plugin = json.getAsJsonObject("plugin") ?: return@runCatching null
                    PluginMetadata(
                        id = plugin.get("id")?.asString.orEmpty(),
                        name = plugin.get("name")?.asString.orEmpty(),
                        version = plugin.get("version")?.asString.orEmpty(),
                        author = plugin.get("author")?.asString.orEmpty(),
                        description = plugin.get("description")?.asString.orEmpty(),
                        price = plugin.get("price")?.asDouble ?: 0.0
                    )
                } else null
            }.getOrNull()
        }

    suspend fun installFromDeeplink(
        licenseKey: String,
        token: String = "",
        marketplaceUrl: String,
        expectedPluginId: String? = null,
        expectedVersion: String? = null
    ): PluginInstallResult = withContext(AppDispatchers.IO) {
        requireHttpsUrl(marketplaceUrl, "Marketplace URL")
        val pluginManager = checkNotNull(manager()) { "Plugin runtime is not initialized" }
        val pluginRoot = FileUtil.pluginDir.apply { mkdirs() }
        val localToken = UUID.randomUUID().toString()
        val archive = appContext.cacheDir.resolve("plugin-dl-$localToken.zip")
        val staging = pluginRoot.resolve(".install-dl-$localToken")

        val normalizedMarketplace = marketplaceUrl.trimEnd('/')
        val encodedLicense = URLEncoder.encode(licenseKey.trim(), "UTF-8")
        val encodedToken = URLEncoder.encode(token.trim(), "UTF-8")
        val downloadEndpoint = buildString {
            append("$normalizedMarketplace/api/download?license=$encodedLicense")
            if (token.isNotBlank()) {
                append("&token=$encodedToken")
            }
        }

        try {
            // Directly call the download API. It verifies the license and session token, then streams the package or returns error.
            downloadFile(downloadEndpoint, archive, licenseKey = licenseKey.trim(), userToken = token.trim())

            check(staging.mkdirs()) { "Could not create plugin staging directory" }
            extractPluginArchive(archive, staging)
            val descriptor = PluginManifestReader.read(staging)
                ?: error("Plugin package is missing ${PluginManifestReader.MANIFEST_FILE}")

            if (!expectedPluginId.isNullOrBlank()) {
                require(descriptor.id == expectedPluginId) {
                    "Downloaded plugin id '${descriptor.id}' does not match expected '$expectedPluginId'"
                }
            }
            if (!expectedVersion.isNullOrBlank()) {
                require(descriptor.version == expectedVersion) {
                    "Downloaded plugin version '${descriptor.version}' does not match expected '$expectedVersion'"
                }
            }

            val target = org.cosmicide.plugin.runtime.installedPluginDirectory(pluginRoot, descriptor.id)
            val backup = pluginRoot.resolve(".backup-${descriptor.id}-$localToken")
            val firstInstall = !target.exists()
            val existingHandle = pluginManager.plugins.firstOrNull { it.descriptor.id == descriptor.id }
            require(
                target.isDirectory ||
                        existingHandle == null ||
                        existingHandle.state == PluginState.FAILED
            ) {
                "Bundled plugin ${descriptor.id} cannot be replaced from the marketplace"
            }

            val loadableArtifacts = validateStagedArtifacts(descriptor, staging)
            makeArtifactsReadOnly(loadableArtifacts)
            makeNativeLibsReadOnly(staging)

            installStagedPlugin(
                manager = pluginManager,
                descriptor = descriptor,
                staging = staging,
                target = target,
                backup = backup
            )

            val handle = pluginManager.plugins.firstOrNull {
                it.descriptor.id == descriptor.id
            } ?: error("Plugin was installed but did not become active")
            check(
                handle.descriptor == descriptor &&
                        handle.state == PluginState.ACTIVE
            ) {
                "Plugin was installed but did not become active"
            }

            PluginInstallResult(
                plugin = handle,
                firstInstall = firstInstall,
                setupActions = handle.setupActions
            )
        } finally {
            archive.delete()
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    suspend fun inspectLocalArchive(uri: Uri): PluginDescriptor =
        withContext(AppDispatchers.IO) {
            val localToken = UUID.randomUUID().toString()
            val archive = appContext.cacheDir.resolve("plugin-inspect-$localToken.zip")
            val staging = appContext.cacheDir.resolve(".inspect-$localToken")
            try {
                copyUriToFile(uri, archive)
                check(staging.mkdirs()) { "Could not create plugin staging directory" }
                extractPluginArchive(archive, staging)
                val descriptor = PluginManifestReader.read(staging)
                    ?: error("Plugin package is missing ${PluginManifestReader.MANIFEST_FILE}")
                validateStagedArtifacts(descriptor, staging)
                descriptor
            } finally {
                archive.delete()
                if (staging.exists()) staging.deleteRecursively()
            }
        }

    suspend fun installFromLocalArchive(
        uri: Uri,
        expectedPluginId: String? = null,
        expectedVersion: String? = null
    ): PluginInstallResult = withContext(AppDispatchers.IO) {
        val pluginManager = checkNotNull(manager()) { "Plugin runtime is not initialized" }
        val pluginRoot = FileUtil.pluginDir.apply { mkdirs() }
        val localToken = UUID.randomUUID().toString()
        val archive = appContext.cacheDir.resolve("plugin-import-$localToken.zip")
        val staging = pluginRoot.resolve(".install-import-$localToken")

        try {
            copyUriToFile(uri, archive)
            check(staging.mkdirs()) { "Could not create plugin staging directory" }
            extractPluginArchive(archive, staging)
            val descriptor = PluginManifestReader.read(staging)
                ?: error("Plugin package is missing ${PluginManifestReader.MANIFEST_FILE}")

            if (!expectedPluginId.isNullOrBlank()) {
                require(descriptor.id == expectedPluginId) {
                    "Imported plugin id '${descriptor.id}' does not match expected '$expectedPluginId'"
                }
            }
            if (!expectedVersion.isNullOrBlank()) {
                require(descriptor.version == expectedVersion) {
                    "Imported plugin version '${descriptor.version}' does not match expected '$expectedVersion'"
                }
            }

            val target = org.cosmicide.plugin.runtime.installedPluginDirectory(pluginRoot, descriptor.id)
            val backup = pluginRoot.resolve(".backup-${descriptor.id}-$localToken")
            val firstInstall = !target.exists()
            val existingHandle = pluginManager.plugins.firstOrNull { it.descriptor.id == descriptor.id }
            require(
                target.isDirectory ||
                        existingHandle == null ||
                        existingHandle.state == PluginState.FAILED
            ) {
                "Bundled plugin ${descriptor.id} cannot be replaced by a local import"
            }

            val loadableArtifacts = validateStagedArtifacts(descriptor, staging)
            makeArtifactsReadOnly(loadableArtifacts)
            makeNativeLibsReadOnly(staging)

            installStagedPlugin(
                manager = pluginManager,
                descriptor = descriptor,
                staging = staging,
                target = target,
                backup = backup
            )

            val handle = pluginManager.plugins.firstOrNull {
                it.descriptor.id == descriptor.id
            } ?: error("Plugin was imported but did not become active")
            check(
                handle.descriptor == descriptor &&
                        handle.state == PluginState.ACTIVE
            ) {
                "Plugin was imported but did not become active"
            }

            PluginInstallResult(
                plugin = handle,
                firstInstall = firstInstall,
                setupActions = handle.setupActions
            )
        } finally {
            archive.delete()
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    private fun copyUriToFile(uri: Uri, target: File) {
        val input = appContext.contentResolver.openInputStream(uri)
            ?: error("Could not open selected plugin archive")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        input.use { source ->
            target.outputStream().buffered().use { output ->
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    total += read
                    check(total <= MAX_ARCHIVE_BYTES) {
                        "Plugin archive exceeds allowed size (50 MB)"
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        check(total > 0L) { "Selected plugin archive is empty" }
    }

    suspend fun install(entry: PluginRepositoryEntry, licenseKey: String? = null): PluginInstallResult =
        withContext(AppDispatchers.IO) {
            val pluginManager = checkNotNull(manager()) { "Plugin runtime is not initialized" }
            val pluginRoot = FileUtil.pluginDir.apply { mkdirs() }
            val token = UUID.randomUUID().toString()
            val archive = appContext.cacheDir.resolve("plugin-$token.zip")
            val staging = pluginRoot.resolve(".install-$token")
            val backup = pluginRoot.resolve(".backup-${entry.id}-$token")
            val target = org.cosmicide.plugin.runtime.installedPluginDirectory(pluginRoot, entry.id)
            val firstInstall = !target.exists()
            val existingHandle = pluginManager.plugins.firstOrNull {
                it.descriptor.id == entry.id
            }
            require(
                target.isDirectory ||
                        existingHandle == null ||
                        existingHandle.state == PluginState.FAILED
            ) {
                "Bundled plugin ${entry.id} cannot be replaced from the marketplace"
            }

            try {
                downloadFile(entry.downloadUrl, archive, licenseKey)
                val actualDigest = archive.sha256()
                if (entry.sha256.isNotBlank()) {
                    check(actualDigest.equals(entry.sha256, ignoreCase = true)) {
                        "Plugin checksum mismatch"
                    }
                }

                check(staging.mkdirs()) { "Could not create plugin staging directory" }
                extractPluginArchive(archive, staging)
                val descriptor = PluginManifestReader.read(staging)
                    ?: error("Plugin package is missing ${PluginManifestReader.MANIFEST_FILE}")
                val artifacts = validatePackage(entry, descriptor, staging)
                makeArtifactsReadOnly(artifacts)
                makeNativeLibsReadOnly(staging)

                installStagedPlugin(
                    manager = pluginManager,
                    descriptor = descriptor,
                    staging = staging,
                    target = target,
                    backup = backup
                )

                val handle = pluginManager.plugins.firstOrNull {
                    it.descriptor.id == descriptor.id
                } ?: error("Plugin was installed but did not become active")
                check(
                    handle.descriptor == descriptor &&
                            handle.state == PluginState.ACTIVE
                ) {
                    "Plugin was installed but did not become active"
                }

                PluginInstallResult(
                    plugin = handle,
                    firstInstall = firstInstall,
                    setupActions = handle.setupActions
                )
            } finally {
                archive.delete()
                if (staging.exists()) staging.deleteRecursively()
            }
        }

    suspend fun uninstall(pluginId: String) = withContext(AppDispatchers.IO) {
        val pluginManager = checkNotNull(manager()) { "Plugin runtime is not initialized" }
        pluginManager.withPackageTransaction {
            val target =
                org.cosmicide.plugin.runtime.installedPluginDirectory(FileUtil.pluginDir, pluginId)
            val existingHandle = pluginManager.plugins.firstOrNull {
                it.descriptor.id == pluginId
            }
            if (!target.isDirectory) {
                if (existingHandle?.state == PluginState.FAILED) {
                    pluginManager.forget(pluginId)
                    CosmicPluginHost.refreshRuntimeGrammars()
                    return@withPackageTransaction
                }
                throw IllegalArgumentException("Bundled plugin $pluginId cannot be uninstalled")
            }
            val descriptor = PluginManifestReader.read(target)
            if (descriptor != null && existingHandle?.state != PluginState.FAILED) {
                require(descriptor.id == pluginId) { "Installed plugin id does not match its directory" }
            }

            val token = UUID.randomUUID().toString()
            val removing = FileUtil.pluginDir.resolve(".remove-$pluginId-$token")
            pluginManager.unload(pluginId)
            try {
                check(target.renameTo(removing)) { "Could not prepare $pluginId for removal" }
                check(removing.deleteRecursively()) { "Could not remove $pluginId" }
                pluginManager.forget(pluginId)
                CosmicPluginHost.refreshRuntimeGrammars()
            } catch (error: Throwable) {
                error.printStackTrace()
                if (removing.exists() && !target.exists()) {
                    removing.renameTo(target)
                }
                if (target.isDirectory && descriptor != null) {
                    pluginManager.load(descriptor)
                }
                throw error
            }
        }
    }

    private fun installStagedPlugin(
        manager: AndroidPluginManager,
        descriptor: PluginDescriptor,
        staging: File,
        target: File,
        backup: File
    ) = manager.withPackageTransaction {
        val replacing = target.isDirectory
        if (target.exists() && !replacing) {
            error("Plugin install target is not a directory")
        }

        // Refusal must occur outside rollback and before any installed-package mutation.
        manager.unload(descriptor.id)
        manager.forget(descriptor.id)
        if (replacing && !target.renameTo(backup)) {
            PluginManifestReader.read(target)?.let(manager::load)
            error("Could not preserve the installed plugin")
        }

        try {
            check(staging.renameTo(target)) { "Could not activate the downloaded plugin package" }
            when (val result = manager.load(descriptor)) {
                is PluginLoadResult.Loaded -> Unit
                is PluginLoadResult.Failed -> {
                    error("Plugin activation failed: ${result.reason}")
                }
            }
            if (backup.exists()) backup.deleteRecursively()
            CosmicPluginHost.refreshRuntimeGrammars()
        } catch (error: Throwable) {
            error.printStackTrace()
            manager.unload(descriptor.id)
            if (target.exists()) target.deleteRecursively()
            if (backup.exists() && backup.renameTo(target)) {
                PluginManifestReader.read(target)?.let(manager::load)
            } else {
                manager.forget(descriptor.id)
            }
            throw error
        }
    }

    private fun validatePackage(
        entry: PluginRepositoryEntry,
        descriptor: PluginDescriptor,
        staging: File
    ): List<File> {
        require(descriptor.id == entry.id) {
            "Plugin id ${descriptor.id} does not match repository entry ${entry.id}"
        }
        require(descriptor.version == entry.version) {
            "Plugin version ${descriptor.version} does not match repository entry ${entry.version}"
        }

        val artifacts = if (descriptor.classPath.isNotEmpty()) {
            descriptor.classPath.map { path ->
                require(!File(path).isAbsolute) {
                    "Marketplace plugin artifacts must use package-relative paths"
                }
                staging.resolve(path).canonicalFile.also { artifact ->
                    require(artifact.toPath().startsWith(staging.canonicalFile.toPath())) {
                        "Plugin artifact is outside the package"
                    }
                }
            }
        } else {
            listOf("plugin.apk", "plugin.dex", "plugin.jar").map(staging::resolve)
        }
        val loadableArtifacts = artifacts.filter(File::isFile)
        require(loadableArtifacts.isNotEmpty()) { "Plugin package has no loadable artifact" }
        return loadableArtifacts
    }

    private suspend fun downloadText(url: String): String {
        val response = httpClient.get(url) {
            userAgent("Cosmic-IDE-Plugin-Marketplace")
        }
        val channel = response.bodyAsChannel()
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = channel.readAvailable(buffer, 0, buffer.size)
            if (read < 0) break
            total += read
            check(total <= MAX_TEXT_BYTES) { "Marketplace response exceeds allowed size" }
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private suspend fun downloadFile(
        url: String,
        target: File,
        licenseKey: String? = null,
        userToken: String? = null
    ) {
        val response = httpClient.get(url) {
            userAgent("Cosmic-IDE-Plugin-Marketplace")
            if (!licenseKey.isNullOrBlank()) {
                headers.append("X-License-Key", licenseKey)
            }
            if (!userToken.isNullOrBlank()) {
                headers.append("Authorization", "Bearer $userToken")
            }
        }

        if (response.status.value !in 200..299) {
            val errorText = runCatching { response.bodyAsText() }.getOrNull()
            val message = try {
                val json = JsonParser.parseString(errorText).asJsonObject
                json.get("error")?.asString ?: "HTTP ${response.status.value}"
            } catch (_: Throwable) {
                errorText?.take(200)?.ifBlank { null } ?: "HTTP ${response.status.value}"
            }
            error("Download failed ($message)")
        }

        val channel = response.bodyAsChannel()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        target.outputStream().buffered().use { output ->
            while (true) {
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read < 0) break
                total += read
                check(total <= MAX_ARCHIVE_BYTES) { "Plugin archive exceeds allowed size (50 MB)" }
                output.write(buffer, 0, read)
            }
        }
    }

    private companion object {
        const val MAX_TEXT_BYTES = 2L * 1024 * 1024
        const val MAX_ARCHIVE_BYTES = 50L * 1024 * 1024
    }
}

internal fun makeNativeLibsReadOnly(staging: File) {
    val libDir = staging.resolve("lib")
    if (!libDir.isDirectory) return
    libDir.walkTopDown().filter { it.isFile && it.extension.equals("so", ignoreCase = true) }.forEach { lib ->
        lib.setReadOnly()
    }
}

internal fun validateStagedArtifacts(descriptor: PluginDescriptor, staging: File): List<File> {
    val canonicalStaging = staging.canonicalFile.toPath()
    val artifacts = if (descriptor.classPath.isNotEmpty()) {
        descriptor.classPath.map { path ->
            require(!File(path).isAbsolute) {
                "Plugin artifacts must use package-relative paths"
            }
            staging.resolve(path).canonicalFile.also { artifact ->
                require(artifact.toPath().startsWith(canonicalStaging)) {
                    "Plugin artifact is outside the package"
                }
            }
        }
    } else {
        listOf("plugin.apk", "plugin.dex", "plugin.jar").map(staging::resolve)
    }
    val loadableArtifacts = artifacts.filter(File::isFile)
    require(loadableArtifacts.isNotEmpty()) { "Plugin package has no loadable artifact" }
    return loadableArtifacts
}

internal fun makeArtifactsReadOnly(artifacts: List<File>) {
    artifacts.forEach { artifact ->
        check(artifact.setReadOnly() || !artifact.canWrite()) {
            "Could not make plugin artifact read-only: ${artifact.name}"
        }
        check(!artifact.canWrite()) {
            "Plugin artifact is still writable: ${artifact.name}"
        }
    }
}

internal fun parsePluginRepository(json: String): List<PluginRepositoryEntry> {
    val root = JsonParser.parseString(json)
    val entries = when {
        root.isJsonArray -> root.asJsonArray
        root.isJsonObject -> root.asJsonObject.getAsJsonArray("plugins")
        else -> null
    } ?: error("Plugin repository must be a JSON array or contain a plugins array")

    val plugins = entries.mapIndexed { index, element ->
        require(element.isJsonObject) { "Plugin entry $index must be an object" }
        element.asJsonObject.toRepositoryEntry(index)
    }
    require(plugins.distinctBy(PluginRepositoryEntry::id).size == plugins.size) {
        "Plugin repository contains duplicate ids"
    }
    return plugins
}

private fun JsonObject.toRepositoryEntry(index: Int): PluginRepositoryEntry {
    fun required(name: String): String {
        return get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: error("Plugin entry $index is missing $name")
    }

    fun optional(name: String): String? {
        return get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()
            ?.takeIf(String::isNotEmpty)
    }

    val id = required("id")
    val downloadUrl = required("downloadUrl")
    val sha256 = required("sha256").lowercase()
    val source = optional("source").orEmpty()
    require(id.matches(Regex("[A-Za-z0-9_.-]+"))) { "Invalid plugin id: $id" }
    requireHttpsUrl(downloadUrl, "Plugin download URL")
    if (source.isNotEmpty()) requireHttpsUrl(source, "Plugin source URL")
    require(sha256.matches(Regex("[0-9a-f]{64}"))) {
        "Plugin $id must provide a SHA-256 checksum"
    }

    val price = get("price")?.takeIf { it.isJsonPrimitive }?.asDouble ?: 0.0
    val formattedPrice = optional("formattedPrice") ?: if (price > 0) "$$price" else "Free"
    val category = optional("category").orEmpty()
    val isOfficial = get("isOfficial")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
    val downloadsCount = get("downloadsCount")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
    val capabilities = get("capabilities")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { if (it.isJsonPrimitive) it.asString else null } ?: emptyList()
    val tags = get("tags")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { if (it.isJsonPrimitive) it.asString else null } ?: emptyList()
    val dependencies = get("dependencies")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { depElement ->
            if (depElement.isJsonObject) {
                val depObj = depElement.asJsonObject
                val depId = depObj.get("id")?.asString ?: return@mapNotNull null
                val optional = depObj.get("optional")?.asBoolean ?: false
                val minVersion = depObj.get("minVersion")?.asString.orEmpty()
                PluginDependencyEntry(depId, optional, minVersion)
            } else null
        } ?: emptyList()

    return PluginRepositoryEntry(
        id = id,
        name = required("name"),
        version = required("version"),
        author = optional("author").orEmpty(),
        shortDescription = optional("shortDescription")
            ?: optional("description").orEmpty(),
        detailedDescription = optional("detailedDescription")
            ?: optional("description")
            ?: optional("shortDescription").orEmpty(),
        source = source,
        downloadUrl = downloadUrl,
        sha256 = sha256,
        price = price,
        formattedPrice = formattedPrice,
        category = category,
        isOfficial = isOfficial,
        downloadsCount = downloadsCount,
        capabilities = capabilities,
        tags = tags,
        dependencies = dependencies
    )
}

private fun requireHttpsUrl(value: String, label: String): URI {
    val uri = runCatching { URI(value) }
        .getOrElse { throw IllegalArgumentException("$label is invalid", it) }
    require(
        uri.isAbsolute &&
                uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank() &&
                uri.userInfo == null
    ) {
        "$label must use an absolute HTTPS URL without user information"
    }
    return uri
}

internal fun extractPluginArchive(archive: File, destination: File) {
    val destinationPath = destination.canonicalFile.toPath()
    var entryCount = 0
    var extractedBytes = 0L

    ZipInputStream(archive.inputStream().buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            entryCount += 1
            check(entryCount <= 256) { "Plugin package contains too many files" }
            require(!entry.name.contains('\\')) { "Invalid plugin package path" }

            val output = destination.resolve(entry.name).canonicalFile
            require(output.toPath().startsWith(destinationPath)) {
                "Plugin package tries to write outside its directory"
            }

            if (entry.isDirectory) {
                check(output.mkdirs() || output.isDirectory) {
                    "Could not create plugin package directory"
                }
            } else {
                require(output.toPath() != destinationPath) {
                    "Plugin package entry cannot overwrite its destination root"
                }
                val parent = checkNotNull(output.parentFile) {
                    "Plugin package entry has no parent directory"
                }
                check(parent.mkdirs() || parent.isDirectory) {
                    "Could not create plugin package directory"
                }
                output.outputStream().use { stream ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        extractedBytes += count
                        check(extractedBytes <= 50L * 1024 * 1024) {
                            "Plugin package expands beyond the allowed size"
                        }
                        stream.write(buffer, 0, count)
                    }
                }
            }
            zip.closeEntry()
        }
    }
}

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().buffered().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
