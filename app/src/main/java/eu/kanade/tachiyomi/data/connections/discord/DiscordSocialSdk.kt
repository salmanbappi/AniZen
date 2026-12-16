// ANZ -->
package eu.kanade.tachiyomi.data.connections.discord

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Base64
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin Discord Rich Presence + OAuth2 PKCE (`sdk.social_layer_presence`) client.
 * Replaces the native `discord_partner_sdk.aar` / JNI bridge.
 */
object DiscordSocialSdk {

    data class TokenResult(
        val accessToken: String,
        val refreshToken: String,
        val expiresInSeconds: Int,
    )

    data class UserInfo(
        val id: String,
        val username: String,
        val displayName: String,
        val avatarUrl: String?,
    )

    data class ConnectionStatus(
        val status: String,
        val error: String = "",
        val errorDetail: Int = 0,
    )

    private data class PendingPkce(
        val applicationId: Long,
        val state: String,
        val verifier: String,
        val redirectUri: String,
        val deferred: CompletableDeferred<Result<Uri>>,
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val authMutex = Mutex()
    private val refreshMutex = Mutex()
    private val connectMutex = Mutex()
    private val statusFlow = MutableStateFlow(ConnectionStatus("Disconnected"))

    @Volatile
    private var pendingPkce: PendingPkce? = null

    @Volatile
    private var gateway: DiscordGateway? = null

    @Volatile
    private var currentAccessToken: String? = null

    @Volatile
    private var currentStatusCode: Int = 1

    @Volatile
    private var lastActivity: Activity? = null

    @Volatile
    private var cachedUser: UserInfo? = null

    @Volatile
    var onTokenExpirationListener: (() -> Unit)? = null

    private val httpClient: OkHttpClient
        get() = Injekt.get<NetworkHelper>().client

    fun ensureInitialized() {
        // Pure-Kotlin implementation requires no native library initialization.
    }

    suspend fun authorize(applicationId: Long = RICH_PRESENCE_APPLICATION_ID_LONG): Result<TokenResult> =
        authMutex.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val state = randomUrlSafe(24)
                    val verifier = randomUrlSafe(48)
                    val redirectUri = "discord-$applicationId:/authorize/callback"
                    val deferred = CompletableDeferred<Result<Uri>>()
                    pendingPkce = PendingPkce(
                        applicationId = applicationId,
                        state = state,
                        verifier = verifier,
                        redirectUri = redirectUri,
                        deferred = deferred,
                    )

                    val authUrl = Uri.parse(AUTHORIZE_ENDPOINT).buildUpon()
                        .appendQueryParameter("client_id", applicationId.toString())
                        .appendQueryParameter("response_type", "code")
                        .appendQueryParameter("redirect_uri", redirectUri)
                        .appendQueryParameter("scope", "openid sdk.social_layer_presence")
                        .appendQueryParameter("state", state)
                        .appendQueryParameter("code_challenge", sha256Challenge(verifier))
                        .appendQueryParameter("code_challenge_method", "S256")
                        .build()

                    val app = Injekt.get<Application>()
                    val browserIntent = Intent(Intent.ACTION_VIEW, authUrl).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    app.startActivity(browserIntent)

                    val redirect = withTimeoutOrNull(AUTH_TIMEOUT_MS) {
                        deferred.await()
                    }?.getOrThrow() ?: error("Timed out waiting for Discord authorization")

                    val returnedState = redirect.getQueryParameter("state")
                    require(returnedState == state) { "Discord authorization state mismatch" }

                    redirect.getQueryParameter("error")?.let { err ->
                        error(redirect.getQueryParameter("error_description") ?: err)
                    }

                    val code = redirect.getQueryParameter("code")?.takeIf { it.isNotBlank() }
                        ?: error("Discord returned no authorization code")

                    val body = FormBody.Builder()
                        .add("client_id", applicationId.toString())
                        .add("grant_type", "authorization_code")
                        .add("code", code)
                        .add("redirect_uri", redirectUri)
                        .add("code_verifier", verifier)
                        .build()

                    requestTokens(body)
                }.also {
                    pendingPkce = null
                }
            }
        }

    fun onOAuthRedirect(uri: Uri?) {
        val pending = pendingPkce ?: return
        if (uri == null) {
            pending.deferred.complete(Result.failure(IllegalStateException("Discord authorization cancelled")))
        } else {
            pending.deferred.complete(Result.success(uri))
        }
    }

    suspend fun refreshToken(
        refreshToken: String,
        applicationId: Long = RICH_PRESENCE_APPLICATION_ID_LONG,
    ): Result<TokenResult> = refreshMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                require(refreshToken.isNotBlank()) { "Missing refresh token" }
                val body = FormBody.Builder()
                    .add("client_id", applicationId.toString())
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", refreshToken)
                    .build()
                requestTokens(body)
            }
        }
    }

    suspend fun connectWithToken(
        accessToken: String,
        statusCode: Int,
        timeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
    ): Result<Unit> = connectMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                require(accessToken.isNotBlank()) { "Missing Discord access token" }
                currentAccessToken = accessToken
                currentStatusCode = statusCode
                statusFlow.value = ConnectionStatus("Connecting")

                gateway?.close()
                val gw = DiscordGateway(httpClient).apply {
                    onClosed = { closed ->
                        statusFlow.value = ConnectionStatus("Disconnected", closed.reason, closed.code)
                        if (closed.fatal) {
                            onTokenExpirationListener?.invoke()
                        }
                    }
                }
                gateway = gw

                val connected = withTimeoutOrNull(timeoutMs) {
                    gw.connect(accessToken)
                    true
                } ?: false
                if (!connected) {
                    gw.close()
                    if (gateway === gw) gateway = null
                    error("Timed out connecting to Discord Gateway")
                }

                statusFlow.value = ConnectionStatus("Ready")
                cachedUser = runCatching { fetchUser(accessToken) }.getOrNull()
                Unit
            }.onFailure { err ->
                statusFlow.value = ConnectionStatus("Disconnected", err.message ?: "Connect failed")
            }
        }
    }

    fun revokeToken(
        token: String,
        applicationId: Long = RICH_PRESENCE_APPLICATION_ID_LONG,
    ) {
        if (token.isBlank()) return
        scope.launch {
            val body = FormBody.Builder()
                .add("client_id", applicationId.toString())
                .add("token", token)
                .build()
            runCatching {
                httpClient.newCall(Request.Builder().url(REVOKE_ENDPOINT).post(body).build())
                    .execute()
                    .close()
            }
        }
    }

    fun setOnlineStatus(statusCode: Int) {
        currentStatusCode = statusCode
        val activity = lastActivity
        if (activity != null) {
            updateRichPresence(activity)
        } else {
            clearRichPresence()
        }
    }

    fun updateRichPresence(activity: Activity) {
        lastActivity = activity
        val payload = buildPresencePayload(activity, currentStatusCode)
        scope.launch {
            val gw = ensureGatewayReady() ?: return@launch
            if (!gw.sendPresence(payload)) {
                logcat(LogPriority.WARN) { "DiscordGateway sendPresence failed; reconnecting" }
                val reconnected = reconnectGateway() ?: return@launch
                reconnected.sendPresence(payload)
            }
        }
    }

    fun clearRichPresence() {
        lastActivity = null
        val payload = buildClearedPresencePayload(currentStatusCode)
        scope.launch {
            gateway?.sendPresence(payload)
        }
    }

    fun getCurrentUser(): UserInfo? = cachedUser

    fun disconnect() {
        lastActivity = null
        cachedUser = null
        currentAccessToken = null
        gateway?.close()
        gateway = null
        statusFlow.value = ConnectionStatus("Disconnected")
    }

    private suspend fun ensureGatewayReady(): DiscordGateway? {
        val existing = gateway
        if (existing != null && existing.isReady) return existing
        return reconnectGateway()
    }

    private suspend fun reconnectGateway(): DiscordGateway? {
        val token = currentAccessToken ?: return null
        val result = connectWithToken(token, currentStatusCode)
        return if (result.isSuccess) gateway else null
    }

    private fun requestTokens(body: FormBody): TokenResult {
        val request = Request.Builder().url(TOKEN_ENDPOINT).post(body).build()
        httpClient.newCall(request).execute().use { response ->
            val text = response.body.string()
            if (!response.isSuccessful) {
                error("Discord token endpoint HTTP ${response.code}: ${text.take(200)}")
            }
            val json = JSONObject(text)
            return TokenResult(
                accessToken = json.getString("access_token"),
                refreshToken = json.optString("refresh_token"),
                expiresInSeconds = json.optInt("expires_in", 0),
            )
        }
    }

    private fun fetchUser(accessToken: String): UserInfo {
        val request = Request.Builder()
            .url(CURRENT_USER_ENDPOINT)
            .addHeader("Authorization", "Bearer $accessToken")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val json = JSONObject(response.body.string())
            val id = json.getString("id")
            val username = json.getString("username")
            val displayName = json.optString("global_name").ifBlank { username }
            val avatarId = json.optString("avatar")
            val avatarUrl = if (id.isNotBlank() && avatarId.isNotBlank()) {
                "https://cdn.discordapp.com/avatars/$id/$avatarId.png"
            } else {
                null
            }
            return UserInfo(
                id = id,
                username = username,
                displayName = displayName,
                avatarUrl = avatarUrl,
            )
        }
    }

    private fun buildPresencePayload(activity: Activity, statusCode: Int): JSONObject {
        val activityJson = JSONObject()
            .put("name", (activity.name ?: "AniZen").take(MAX_TEXT))
            .put("type", activity.type ?: ACTIVITY_TYPE_WATCHING)
            .put("application_id", activity.applicationId?.toLongOrNull() ?: RICH_PRESENCE_APPLICATION_ID_LONG)
            .put("platform", "android")

        activity.details?.trim()?.takeIf { it.length >= 2 }?.let { details ->
            activityJson.put("details", details.take(MAX_TEXT))
            activityJson.put("status_display_type", STATUS_DISPLAY_DETAILS)
        }
        activity.state?.trim()?.takeIf { it.length >= 2 }?.let { state ->
            activityJson.put("state", state.take(MAX_TEXT))
        }

        val startMs = normalizeUnixMillis(activity.timestamps?.start)
        val endMs = normalizeUnixMillis(activity.timestamps?.end)
        if (startMs > 0L || endMs > 0L) {
            val timestamps = JSONObject()
            if (startMs > 0L) timestamps.put("start", startMs)
            if (endMs > 0L) timestamps.put("end", endMs)
            activityJson.put("timestamps", timestamps)
        }

        val assets = JSONObject()
        activity.assets?.largeImage?.takeIf { it.isNotBlank() }?.let { assets.put("large_image", it) }
        activity.assets?.largeText?.takeIf { it.isNotBlank() }?.let { assets.put("large_text", it.take(MAX_TEXT)) }
        activity.assets?.smallImage?.takeIf { it.isNotBlank() }?.let { assets.put("small_image", it) }
        activity.assets?.smallText?.takeIf { it.isNotBlank() }?.let { assets.put("small_text", it.take(MAX_TEXT)) }
        if (assets.length() > 0) activityJson.put("assets", assets)

        val buttons = activity.buttons.orEmpty()
        val buttonUrls = activity.metadata?.buttonUrls.orEmpty()
        if (buttons.isNotEmpty() && buttonUrls.isNotEmpty()) {
            val labels = JSONArray()
            val urls = JSONArray()
            buttons.zip(buttonUrls).take(2).forEach { (label, url) ->
                if (label.isNotBlank() && url.isNotBlank()) {
                    labels.put(label.take(MAX_BUTTON_LABEL))
                    urls.put(url.take(MAX_BUTTON_URL))
                }
            }
            if (labels.length() > 0) {
                activityJson.put("buttons", labels)
                activityJson.put("metadata", JSONObject().put("button_urls", urls))
            }
        }

        return sessionPresence(statusCode).put("activities", JSONArray().put(activityJson))
    }

    private fun buildClearedPresencePayload(statusCode: Int): JSONObject =
        sessionPresence(statusCode).put("activities", JSONArray())

    private fun sessionPresence(statusCode: Int): JSONObject {
        val status = when (statusCode) {
            -1 -> "dnd"
            0 -> "idle"
            else -> "online"
        }
        return JSONObject()
            .put("status", status)
            .put("afk", false)
            .put("since", if (status == "idle") System.currentTimeMillis() else JSONObject.NULL)
    }

    private fun normalizeUnixMillis(rawTimestamp: Long?): Long {
        if (rawTimestamp == null || rawTimestamp <= 0L) return 0L
        return if (rawTimestamp < MILLIS_THRESHOLD) rawTimestamp * MILLIS_PER_SECOND else rawTimestamp
    }

    private fun randomUrlSafe(bytes: Int): String = ByteArray(bytes)
        .also(SecureRandom()::nextBytes)
        .let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }

    private fun sha256Challenge(verifier: String): String = MessageDigest.getInstance("SHA-256")
        .digest(verifier.toByteArray(Charsets.US_ASCII))
        .let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }

    private const val AUTHORIZE_ENDPOINT = "https://discord.com/oauth2/authorize"
    private const val TOKEN_ENDPOINT = "https://discord.com/api/v10/oauth2/token"
    private const val REVOKE_ENDPOINT = "https://discord.com/api/v10/oauth2/token/revoke"
    private const val CURRENT_USER_ENDPOINT = "https://discord.com/api/v10/users/@me"

    private const val ACTIVITY_TYPE_WATCHING = 3
    private const val STATUS_DISPLAY_DETAILS = 2
    private const val MAX_TEXT = 128
    private const val MAX_BUTTON_LABEL = 32
    private const val MAX_BUTTON_URL = 512
    private const val DEFAULT_CONNECT_TIMEOUT_MS = 15_000L
    private const val AUTH_TIMEOUT_MS = 120_000L
    private const val MILLIS_THRESHOLD = 1_000_000_000_000L
    private const val MILLIS_PER_SECOND = 1000L
}
// ANZ <--
