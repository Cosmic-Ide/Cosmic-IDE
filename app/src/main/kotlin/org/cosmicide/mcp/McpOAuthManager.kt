/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.mcp

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.edit
import androidx.core.net.toUri
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.formUrlEncode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class StoredOAuthTokens(
    val issuer: String,
    val clientId: String,
    val accessToken: String,
    val refreshToken: String? = null,
    val tokenEndpoint: String,
    val expiresAtEpochMs: Long = 0L
)

data class OAuthPendingSession(
    val serverId: String,
    val issuer: String,
    val clientId: String,
    val tokenEndpoint: String,
    val redirectUri: String,
    val codeVerifier: String,
    val state: String,
    val deferred: CompletableDeferred<Result<StoredOAuthTokens>>
)

/**
 * OAuth 2.1 + PKCE S256 manager for remote MCP servers supporting RFC 9728 Protected Resource
 * Metadata, RFC 8414 Authorization Server Metadata, RFC 7591 Dynamic Client Registration, and
 * RFC 9207 `iss` verification. Credentials are keyed strictly by `(serverId, issuer)`.
 */
class McpOAuthManager(
    private val context: Context?,
    private val httpClient: HttpClient = HttpClient(CIO)
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs = context?.getSharedPreferences("cosmic_mcp_oauth", Context.MODE_PRIVATE)
    private val memoryTokens = ConcurrentHashMap<String, StoredOAuthTokens>()
    private val pendingByState = ConcurrentHashMap<String, OAuthPendingSession>()

    suspend fun getValidAccessToken(
        serverId: String,
        serverUrl: String,
        authConfig: McpAuthConfig.OAuth2
    ): String? {
        val issuerKey = resolveSavedIssuer(serverId) ?: return null
        val stored = loadTokens(serverId, issuerKey) ?: return null
        val now = System.currentTimeMillis()
        if (stored.expiresAtEpochMs == 0L || stored.expiresAtEpochMs - 60_000L > now) {
            return stored.accessToken
        }
        val refresh = stored.refreshToken ?: return null
        return refreshAccessToken(serverId, stored, refresh).getOrNull()?.accessToken
    }

    suspend fun startAuthorization(
        serverId: String,
        serverUrl: String,
        authConfig: McpAuthConfig.OAuth2,
        wwwAuthenticateHeader: String? = null
    ): Result<StoredOAuthTokens> = runCatching {
        val authServerUrl = discoverAuthorizationServer(
            serverUrl = serverUrl,
            explicitAuthServer = authConfig.authorizationServerUrl,
            wwwAuthenticate = wwwAuthenticateHeader
        )
        val metadata = fetchAuthorizationServerMetadata(authServerUrl)
        val issuer = metadata["issuer"]?.jsonPrimitive?.contentOrNull ?: authServerUrl
        val authEndpoint = metadata["authorization_endpoint"]?.jsonPrimitive?.contentOrNull
            ?: error("Authorization server metadata missing authorization_endpoint")
        val tokenEndpoint = metadata["token_endpoint"]?.jsonPrimitive?.contentOrNull
            ?: error("Authorization server metadata missing token_endpoint")
        val registrationEndpoint = metadata["registration_endpoint"]?.jsonPrimitive?.contentOrNull

        val clientId = authConfig.clientId.takeIf { it.isNotBlank() }
            ?: loadRegisteredClientId(serverId, issuer)
            ?: registerDynamicClient(
                registrationEndpoint = registrationEndpoint,
                redirectUri = authConfig.redirectUri
            ).also { saveRegisteredClientId(serverId, issuer, it) }

        val verifier = generateCodeVerifier()
        val challenge = computeS256Challenge(verifier)
        val state = generateRandomUrlSafe(24)

        val authUriBuilder = Uri.parse(authEndpoint).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", authConfig.redirectUri)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .appendQueryParameter("resource", serverUrl)
        if (authConfig.scopes.isNotEmpty()) {
            authUriBuilder.appendQueryParameter("scope", authConfig.scopes.joinToString(" "))
        }

        val deferred = CompletableDeferred<Result<StoredOAuthTokens>>()
        pendingByState[state] = OAuthPendingSession(
            serverId = serverId,
            issuer = issuer,
            clientId = clientId,
            tokenEndpoint = tokenEndpoint,
            redirectUri = authConfig.redirectUri,
            codeVerifier = verifier,
            state = state,
            deferred = deferred
        )

        withContext(Dispatchers.Main) {
            val appContext = checkNotNull(context) { "Android Context required to open browser" }
            val customTabsIntent = CustomTabsIntent.Builder().build()
            customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            customTabsIntent.launchUrl(appContext, authUriBuilder.build())
        }

        deferred.await().getOrThrow()
    }

    suspend fun handleCallback(uri: Uri): Boolean {
        if (!uri.scheme.equals("cosmic", ignoreCase = true) ||
            !uri.host.equals("mcp-oauth", ignoreCase = true)
        ) {
            return false
        }
        val state = uri.getQueryParameter("state") ?: return true
        val pending = pendingByState.remove(state) ?: return true

        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            val desc = uri.getQueryParameter("error_description") ?: error
            pending.deferred.complete(Result.failure(IllegalStateException("OAuth error: $desc")))
            return true
        }

        // RFC 9207 issuer validation if `iss` is present
        val callbackIss = uri.getQueryParameter("iss")
        if (!callbackIss.isNullOrBlank() && callbackIss.trimEnd('/') != pending.issuer.trimEnd('/')) {
            pending.deferred.complete(
                Result.failure(
                    SecurityException("OAuth issuer mismatch: expected ${pending.issuer}, got $callbackIss")
                )
            )
            return true
        }

        val code = uri.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            pending.deferred.complete(Result.failure(IllegalStateException("Missing authorization code")))
            return true
        }

        val exchanged = exchangeAuthorizationCode(pending, code)
        pending.deferred.complete(exchanged)
        return true
    }

    fun clearTokens(serverId: String) {
        val prefix = "${serverId}|"
        memoryTokens.keys.filter { it.startsWith(prefix) }.forEach { memoryTokens.remove(it) }
        prefs?.let { p ->
            val toRemove = p.all.keys.filter { it.startsWith("tok_$prefix") || it.startsWith("cid_$prefix") || it == "iss_$serverId" }
            p.edit { toRemove.forEach(::remove) }
        }
    }

    private suspend fun exchangeAuthorizationCode(
        pending: OAuthPendingSession,
        code: String
    ): Result<StoredOAuthTokens> = withContext(Dispatchers.IO) {
        runCatching {
            val body = listOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to pending.redirectUri,
                "client_id" to pending.clientId,
                "code_verifier" to pending.codeVerifier
            ).formUrlEncode()

            val response = httpClient.post(pending.tokenEndpoint) {
                contentType(ContentType.Application.FormUrlEncoded)
                header(HttpHeaders.Accept, "application/json")
                setBody(body)
            }
            val payload = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val accessToken = payload["access_token"]?.jsonPrimitive?.contentOrNull
                ?: error("Token response missing access_token")
            val refreshToken = payload["refresh_token"]?.jsonPrimitive?.contentOrNull
            val expiresIn = payload["expires_in"]?.jsonPrimitive?.longOrNull
            val expiresAt = expiresIn?.let { System.currentTimeMillis() + it * 1000L } ?: 0L

            StoredOAuthTokens(
                issuer = pending.issuer,
                clientId = pending.clientId,
                accessToken = accessToken,
                refreshToken = refreshToken,
                tokenEndpoint = pending.tokenEndpoint,
                expiresAtEpochMs = expiresAt
            ).also { saveTokens(pending.serverId, it) }
        }
    }

    private suspend fun refreshAccessToken(
        serverId: String,
        stored: StoredOAuthTokens,
        refreshToken: String
    ): Result<StoredOAuthTokens> = withContext(Dispatchers.IO) {
        runCatching {
            val body = listOf(
                "grant_type" to "refresh_token",
                "refresh_token" to refreshToken,
                "client_id" to stored.clientId
            ).formUrlEncode()
            val response = httpClient.post(stored.tokenEndpoint) {
                contentType(ContentType.Application.FormUrlEncoded)
                header(HttpHeaders.Accept, "application/json")
                setBody(body)
            }
            val payload = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val accessToken = payload["access_token"]?.jsonPrimitive?.contentOrNull
                ?: error("Refresh response missing access_token")
            val nextRefresh = payload["refresh_token"]?.jsonPrimitive?.contentOrNull ?: refreshToken
            val expiresIn = payload["expires_in"]?.jsonPrimitive?.longOrNull
            val expiresAt = expiresIn?.let { System.currentTimeMillis() + it * 1000L } ?: 0L

            stored.copy(
                accessToken = accessToken,
                refreshToken = nextRefresh,
                expiresAtEpochMs = expiresAt
            ).also { saveTokens(serverId, it) }
        }
    }

    private suspend fun discoverAuthorizationServer(
        serverUrl: String,
        explicitAuthServer: String,
        wwwAuthenticate: String?
    ): String {
        if (explicitAuthServer.isNotBlank()) return explicitAuthServer.trimEnd('/')

        val resourceMetadataUrl = extractResourceMetadataUrl(wwwAuthenticate)
            ?: buildWellKnownUrl(serverUrl, "/.well-known/oauth-protected-resource")
        val prm = runCatching {
            val resp = httpClient.get(resourceMetadataUrl)
            json.parseToJsonElement(resp.bodyAsText()).jsonObject
        }.getOrNull()
        val authServers = (prm?.get("authorization_servers") as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
        if (!authServers.isNullOrEmpty()) {
            return authServers.first().trimEnd('/')
        }

        val parsed = URI(serverUrl)
        return "${parsed.scheme}://${parsed.authority}"
    }

    private suspend fun fetchAuthorizationServerMetadata(authServerBase: String): JsonObject {
        val urls = listOf(
            "${authServerBase.trimEnd('/')}/.well-known/oauth-authorization-server",
            "${authServerBase.trimEnd('/')}/.well-known/openid-configuration"
        )
        for (url in urls) {
            val res = runCatching {
                val resp = httpClient.get(url)
                json.parseToJsonElement(resp.bodyAsText()).jsonObject
            }.getOrNull()
            if (res != null && res.containsKey("authorization_endpoint")) return res
        }
        return buildJsonObject {
            put("issuer", authServerBase)
            put("authorization_endpoint", "${authServerBase.trimEnd('/')}/authorize")
            put("token_endpoint", "${authServerBase.trimEnd('/')}/token")
        }
    }

    private suspend fun registerDynamicClient(
        registrationEndpoint: String?,
        redirectUri: String
    ): String {
        val endpoint = registrationEndpoint
            ?: error("Client ID not configured and server has no dynamic registration endpoint")
        val payload = buildJsonObject {
            put("client_name", "Cosmic IDE")
            put("application_type", "native")
            put("redirect_uris", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(redirectUri)) })
            put("grant_types", buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive("authorization_code"))
                add(kotlinx.serialization.json.JsonPrimitive("refresh_token"))
            })
            put("response_types", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("code")) })
            put("token_endpoint_auth_method", "none")
        }
        val resp = httpClient.post(endpoint) {
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val obj = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        return obj["client_id"]?.jsonPrimitive?.contentOrNull
            ?: error("Dynamic client registration did not return client_id")
    }

    private fun saveTokens(serverId: String, tokens: StoredOAuthTokens) {
        val key = "$serverId|${tokens.issuer}"
        memoryTokens[key] = tokens
        prefs?.edit {
            putString("iss_$serverId", tokens.issuer)
            putString("tok_$key", json.encodeToString(StoredOAuthTokens.serializer(), tokens))
        }
    }

    private fun loadTokens(serverId: String, issuer: String): StoredOAuthTokens? {
        val key = "$serverId|$issuer"
        memoryTokens[key]?.let { return it }
        val raw = prefs?.getString("tok_$key", null) ?: return null
        return runCatching { json.decodeFromString(StoredOAuthTokens.serializer(), raw) }.getOrNull()
    }

    private fun resolveSavedIssuer(serverId: String): String? {
        memoryTokens.values.firstOrNull()?.let { /* check key */ }
        memoryTokens.entries.firstOrNull { it.key.startsWith("$serverId|") }?.let {
            return it.value.issuer
        }
        return prefs?.getString("iss_$serverId", null)
    }

    private fun saveRegisteredClientId(serverId: String, issuer: String, clientId: String) {
        prefs?.edit { putString("cid_$serverId|$issuer", clientId) }
    }

    private fun loadRegisteredClientId(serverId: String, issuer: String): String? =
        prefs?.getString("cid_$serverId|$issuer", null)

    companion object {
        fun generateCodeVerifier(): String = generateRandomUrlSafe(48)

        fun computeS256Challenge(verifier: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(verifier.toByteArray(Charsets.US_ASCII))
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        fun extractResourceMetadataUrl(wwwAuthenticate: String?): String? {
            if (wwwAuthenticate.isNullOrBlank()) return null
            val match = Regex("""resource_metadata="([^"]+)"""").find(wwwAuthenticate)
            return match?.groupValues?.getOrNull(1)
        }

        private fun buildWellKnownUrl(serverUrl: String, suffix: String): String {
            val uri = URI(serverUrl)
            return "${uri.scheme}://${uri.authority}$suffix"
        }

        private fun generateRandomUrlSafe(byteCount: Int): String {
            val bytes = ByteArray(byteCount)
            SecureRandom().nextBytes(bytes)
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}
