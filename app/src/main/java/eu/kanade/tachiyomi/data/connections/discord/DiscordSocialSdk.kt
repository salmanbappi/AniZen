// ANZ -->
package eu.kanade.tachiyomi.data.connections.discord

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.atomic.AtomicBoolean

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

    private val initialized = AtomicBoolean(false)
    private val authMutex = Mutex()
    private val refreshMutex = Mutex()
    private val connectMutex = Mutex()
    private val statusFlow = MutableStateFlow(ConnectionStatus("Disconnected"))

    @Volatile
    private var pendingAuth: CompletableDeferred<Result<TokenResult>>? = null

    @Volatile
    private var pendingRefresh: CompletableDeferred<Result<TokenResult>>? = null

    @Volatile
    var onTokenExpirationListener: (() -> Unit)? = null

    fun ensureInitialized() {
        if (initialized.compareAndSet(false, true)) {
            System.loadLibrary("anizen_discord_social")
            nativeInit()
        }
    }

    suspend fun authorize(applicationId: Long = RICH_PRESENCE_APPLICATION_ID_LONG): Result<TokenResult> {
        ensureInitialized()
        return authMutex.withLock {
            val deferred = CompletableDeferred<Result<TokenResult>>()
            pendingAuth = deferred
            nativeAuthorize(applicationId)
            try {
                deferred.await()
            } finally {
                if (pendingAuth === deferred) pendingAuth = null
            }
        }
    }

    suspend fun refreshToken(
        refreshToken: String,
        applicationId: Long = RICH_PRESENCE_APPLICATION_ID_LONG,
    ): Result<TokenResult> {
        ensureInitialized()
        return refreshMutex.withLock {
            val deferred = CompletableDeferred<Result<TokenResult>>()
            pendingRefresh = deferred
            nativeRefreshToken(applicationId, refreshToken)
            try {
                deferred.await()
            } finally {
                if (pendingRefresh === deferred) pendingRefresh = null
            }
        }
    }

    suspend fun connectWithToken(
        accessToken: String,
        statusCode: Int,
        timeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
    ): Result<Unit> = connectMutex.withLock {
        ensureInitialized()
        statusFlow.value = ConnectionStatus("Connecting")
        nativeConnectWithToken(accessToken, statusCode)

        val terminal = withTimeoutOrNull(timeoutMs) {
            statusFlow.first { state ->
                state.status == "Ready" || state.error.isNotEmpty() || state.status == "Disconnected"
            }
        }

        when {
            terminal == null -> Result.failure(IllegalStateException("Timed out connecting to Discord Social SDK"))
            terminal.status == "Ready" -> Result.success(Unit)
            else -> Result.failure(
                IllegalStateException(
                    "Discord connection failed: ${terminal.error.ifEmpty { terminal.status }} (${terminal.errorDetail})",
                ),
            )
        }
    }

    fun revokeToken(
        token: String,
        applicationId: Long = RICH_PRESENCE_APPLICATION_ID_LONG,
    ) {
        if (token.isBlank()) return
        ensureInitialized()
        nativeRevokeToken(applicationId, token)
    }

    fun setOnlineStatus(statusCode: Int) {
        ensureInitialized()
        nativeSetOnlineStatus(statusCode)
    }

    fun updateRichPresence(activity: Activity) {
        ensureInitialized()
        val buttonLabels = activity.buttons.orEmpty()
        val buttonUrls = activity.metadata?.buttonUrls.orEmpty()
        val button1Label = buttonLabels.getOrNull(0)
        val button1Url = buttonUrls.getOrNull(0)
        val button2Label = buttonLabels.getOrNull(1)
        val button2Url = buttonUrls.getOrNull(1)

        val startSeconds = normalizeUnixSeconds(activity.timestamps?.start)
        val endSeconds = normalizeUnixSeconds(activity.timestamps?.end)

        nativeUpdateRichPresence(
            activityType = activity.type ?: ACTIVITY_TYPE_WATCHING,
            name = activity.name,
            details = activity.details,
            state = activity.state,
            startSeconds = startSeconds,
            endSeconds = endSeconds,
            largeImage = activity.assets?.largeImage,
            largeText = activity.assets?.largeText,
            smallImage = activity.assets?.smallImage,
            smallText = activity.assets?.smallText,
            button1Label = button1Label,
            button1Url = button1Url,
            button2Label = button2Label,
            button2Url = button2Url,
        )
    }

    fun clearRichPresence() {
        if (!initialized.get()) return
        nativeClearRichPresence()
    }

    fun getCurrentUser(): UserInfo? {
        if (!initialized.get()) return null
        val fields = nativeGetCurrentUser() ?: return null
        if (fields.size < MIN_USER_FIELDS) return null
        val id = fields[0]
        val username = fields[1]
        val displayName = fields[2].ifBlank { username }
        val avatarHash = fields[3]
        val avatarUrl = if (id.isNotBlank() && avatarHash.isNotBlank()) {
            "https://cdn.discordapp.com/avatars/$id/$avatarHash.png"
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

    fun disconnect() {
        if (!initialized.get()) return
        nativeDisconnect()
        statusFlow.value = ConnectionStatus("Disconnected")
    }

    private fun normalizeUnixSeconds(rawTimestamp: Long?): Long {
        if (rawTimestamp == null || rawTimestamp <= 0L) return 0L
        return if (rawTimestamp > MILLIS_THRESHOLD) rawTimestamp / MILLIS_PER_SECOND else rawTimestamp
    }

    @JvmStatic
    @Suppress("unused")
    private fun onAuthResult(
        success: Boolean,
        accessToken: String,
        refreshToken: String,
        expiresIn: Int,
        error: String,
    ) {
        val result = if (success) {
            Result.success(TokenResult(accessToken, refreshToken, expiresIn))
        } else {
            Result.failure(IllegalStateException(error.ifBlank { "Discord authorization failed" }))
        }
        pendingAuth?.complete(result)
    }

    @JvmStatic
    @Suppress("unused")
    private fun onTokenRefreshed(
        success: Boolean,
        accessToken: String,
        refreshToken: String,
        expiresIn: Int,
        error: String,
    ) {
        val result = if (success) {
            Result.success(TokenResult(accessToken, refreshToken, expiresIn))
        } else {
            Result.failure(IllegalStateException(error.ifBlank { "Discord token refresh failed" }))
        }
        pendingRefresh?.complete(result)
    }

    @JvmStatic
    @Suppress("unused")
    private fun onStatusChanged(status: String, error: String, errorDetail: Int) {
        logcat(LogPriority.DEBUG) { "DiscordSocialSdk status=$status error=$error detail=$errorDetail" }
        statusFlow.value = ConnectionStatus(status, error, errorDetail)
    }

    @JvmStatic
    @Suppress("unused")
    private fun onTokenExpiration() {
        logcat(LogPriority.INFO) { "DiscordSocialSdk token expiration callback triggered" }
        onTokenExpirationListener?.invoke()
    }

    @JvmStatic
    @Suppress("unused")
    private fun onPresenceResult(success: Boolean, error: String) {
        if (!success) {
            logcat(LogPriority.WARN) { "DiscordSocialSdk UpdateRichPresence failed: $error" }
        }
    }

    @JvmStatic
    private external fun nativeInit()

    @JvmStatic
    private external fun nativeAuthorize(applicationId: Long)

    @JvmStatic
    private external fun nativeConnectWithToken(accessToken: String, statusCode: Int)

    @JvmStatic
    private external fun nativeRefreshToken(applicationId: Long, refreshToken: String)

    @JvmStatic
    private external fun nativeRevokeToken(applicationId: Long, token: String)

    @JvmStatic
    private external fun nativeSetOnlineStatus(statusCode: Int)

    @JvmStatic
    @Suppress("LongParameterList")
    private external fun nativeUpdateRichPresence(
        activityType: Int,
        name: String?,
        details: String?,
        state: String?,
        startSeconds: Long,
        endSeconds: Long,
        largeImage: String?,
        largeText: String?,
        smallImage: String?,
        smallText: String?,
        button1Label: String?,
        button1Url: String?,
        button2Label: String?,
        button2Url: String?,
    )

    @JvmStatic
    private external fun nativeClearRichPresence()

    @JvmStatic
    private external fun nativeGetCurrentUser(): Array<String>?

    @JvmStatic
    private external fun nativeDisconnect()

    private const val ACTIVITY_TYPE_WATCHING = 3
    private const val DEFAULT_CONNECT_TIMEOUT_MS = 15_000L
    private const val MIN_USER_FIELDS = 4
    private const val MILLIS_THRESHOLD = 1_000_000_000_000L
    private const val MILLIS_PER_SECOND = 1000L
}
// ANZ <--
