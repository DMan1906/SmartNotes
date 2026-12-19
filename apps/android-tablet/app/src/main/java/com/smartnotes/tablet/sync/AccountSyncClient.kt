package com.smartnotes.tablet.sync

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
data class CloudUserProfile(
    val id: String = "",
    val email: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("preferred_locale") val preferredLocale: String = "ro",
)

@Serializable
private data class AuthResponsePayload(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    val user: CloudUserProfile,
)

@Serializable
private data class LoginRequestPayload(
    val email: String,
    val password: String,
    @SerialName("device_name") val deviceName: String,
)

@Serializable
private data class RegisterRequestPayload(
    val email: String,
    val password: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("preferred_locale") val preferredLocale: String = "ro",
    @SerialName("device_name") val deviceName: String,
)

data class CloudAccountUiState(
    val isLoggedIn: Boolean = false,
    val user: CloudUserProfile? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val isBusy: Boolean = false,
    val isTestingConnection: Boolean = false,
    val connectionStatus: String = "Neconfigurat",
    val connectionHealthy: Boolean? = null,
    val lastSyncEpochMs: Long = 0L,
    val syncStatusText: String = "Offline-first (local)",
    val connectedDevices: List<String> = listOf(Build.MODEL ?: "Android Device"),
    val authError: String? = null,
)

data class ServerConnectionTestResult(
    val reachable: Boolean,
    val authenticated: Boolean,
    val latencyMs: Long,
    val summary: String,
)

/**
 * Unified Account, Auth (JWT + Refresh), Health Check & Multi-Device Sync REST client
 * supporting HTTPS/WSS Dokploy deployments seamlessly across Phone, Tablet, and Web.
 */
class AccountSyncClient(
    context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    private val prefs = context.getSharedPreferences("smartnotes_account_v1", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun deviceName(): String = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "SmartNotes Android" }

    fun loadSavedServerUrl(defaultUrl: String = "https://api.notes.example.com"): String =
        prefs.getString("server_url", null)?.takeIf { it.isNotBlank() } ?: defaultUrl

    fun saveServerUrl(url: String) {
        prefs.edit().putString("server_url", normalizeHttpBaseUrl(url)).apply()
    }

    fun loadSavedAccountState(): CloudAccountUiState {
        val access = prefs.getString("access_token", null)
        val refresh = prefs.getString("refresh_token", null)
        val email = prefs.getString("user_email", null)
        val name = prefs.getString("user_name", null)
        val id = prefs.getString("user_id", null)
        val lastSync = prefs.getLong("last_sync_ms", 0L)
        val loggedIn = !access.isNullOrBlank() && !email.isNullOrBlank()
        return CloudAccountUiState(
            isLoggedIn = loggedIn,
            user = if (loggedIn) CloudUserProfile(id.orEmpty(), email.orEmpty(), name.orEmpty()) else null,
            accessToken = access,
            refreshToken = refresh,
            lastSyncEpochMs = lastSync,
            syncStatusText = if (loggedIn) "Sincronizat în cont ($email)" else "Offline-first (neautentificat)",
            connectedDevices = listOf(deviceName(), "Companion Web"),
        )
    }

    fun saveSession(accessToken: String, refreshToken: String, user: CloudUserProfile) {
        prefs.edit()
            .putString("access_token", accessToken)
            .putString("refresh_token", refreshToken)
            .putString("user_id", user.id)
            .putString("user_email", user.email)
            .putString("user_name", user.displayName)
            .apply()
    }

    fun saveLastSyncTime(epochMs: Long) {
        prefs.edit().putLong("last_sync_ms", epochMs).apply()
    }

    fun clearSession() {
        prefs.edit()
            .remove("access_token")
            .remove("refresh_token")
            .remove("user_id")
            .remove("user_email")
            .remove("user_name")
            .apply()
    }

    /**
     * Tests connectivity to `<serverUrl>/health` and verifies JWT session status via `/api/v1/auth/me`.
     */
    suspend fun testConnection(
        rawServerUrl: String,
        accessToken: String?,
    ): ServerConnectionTestResult = withContext(Dispatchers.IO) {
        val base = normalizeHttpBaseUrl(rawServerUrl)
        val t0 = System.currentTimeMillis()
        runCatching {
            val healthReq = Request.Builder().url("$base/health").get().build()
            httpClient.newCall(healthReq).execute().use { resp ->
                val latency = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                if (!resp.isSuccessful) {
                    return@withContext ServerConnectionTestResult(
                        reachable = false,
                        authenticated = false,
                        latencyMs = latency,
                        summary = "Serverul a răspuns HTTP ${resp.code} (${latency}ms)",
                    )
                }
                var authOk = false
                if (!accessToken.isNullOrBlank()) {
                    val meReq = Request.Builder()
                        .url("$base/api/v1/auth/me")
                        .header("Authorization", "Bearer $accessToken")
                        .get()
                        .build()
                    runCatching {
                        httpClient.newCall(meReq).execute().use { meResp ->
                            authOk = meResp.isSuccessful
                        }
                    }
                }
                val wsProto = if (base.startsWith("https://")) "WSS" else "WS"
                val authTxt = when {
                    accessToken.isNullOrBlank() -> "Neautentificat"
                    authOk -> "Autentificat ✓"
                    else -> "Token expirat (reautentifică-te)"
                }
                ServerConnectionTestResult(
                    reachable = true,
                    authenticated = authOk,
                    latencyMs = latency,
                    summary = "Conectat ✓ (${latency}ms • $wsProto pregătit • $authTxt)",
                )
            }
        }.getOrElse { err ->
            val latency = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            ServerConnectionTestResult(
                reachable = false,
                authenticated = false,
                latencyMs = latency,
                summary = "Conexiune eșuată: ${err.message ?: "server inaccesibil"}",
            )
        }
    }

    suspend fun login(
        rawServerUrl: String,
        email: String,
        password: String,
    ): Result<Triple<String, String, CloudUserProfile>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeHttpBaseUrl(rawServerUrl)
            val payload = json.encodeToString(LoginRequestPayload(email.trim(), password, deviceName()))
            val req = Request.Builder()
                .url("$base/api/v1/auth/login")
                .post(payload.toRequestBody(jsonMedia))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Autentificare eșuată (HTTP ${resp.code}): ${body.take(120)}")
                }
                val parsed = json.decodeFromString<AuthResponsePayload>(body)
                saveSession(parsed.accessToken, parsed.refreshToken, parsed.user)
                Triple(parsed.accessToken, parsed.refreshToken, parsed.user)
            }
        }
    }

    suspend fun register(
        rawServerUrl: String,
        email: String,
        password: String,
        displayName: String,
    ): Result<Triple<String, String, CloudUserProfile>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeHttpBaseUrl(rawServerUrl)
            val payload = json.encodeToString(
                RegisterRequestPayload(email.trim(), password, displayName.trim().ifBlank { "Utilizator" }, "ro", deviceName()),
            )
            val req = Request.Builder()
                .url("$base/api/v1/auth/register")
                .post(payload.toRequestBody(jsonMedia))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Înregistrare eșuată (HTTP ${resp.code}): ${body.take(120)}")
                }
                val parsed = json.decodeFromString<AuthResponsePayload>(body)
                saveSession(parsed.accessToken, parsed.refreshToken, parsed.user)
                Triple(parsed.accessToken, parsed.refreshToken, parsed.user)
            }
        }
    }

    companion object {
        fun normalizeHttpBaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return "https://api.notes.example.com"
            return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                "https://$trimmed"
            }
        }

        fun toWebSocketBaseUrl(httpUrl: String): String {
            val norm = normalizeHttpBaseUrl(httpUrl)
            return when {
                norm.startsWith("https://") -> "wss://${norm.removePrefix("https://")}"
                norm.startsWith("http://") -> "ws://${norm.removePrefix("http://")}"
                else -> "wss://$norm"
            }
        }
    }
}
