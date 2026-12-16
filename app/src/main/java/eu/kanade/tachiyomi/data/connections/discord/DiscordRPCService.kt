// AM (DISCORD) -->

// Taken from Animiru. Thank you Quickdev for permission!

package eu.kanade.tachiyomi.data.connections.discord

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.compose.ui.util.fastAny
import androidx.core.app.ServiceCompat
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.connections.ConnectionsManager
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.util.system.notificationBuilder
import kotlinx.coroutines.DelicateCoroutinesApi
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category.Companion.UNCATEGORIZED_ID
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import kotlin.math.ceil
import kotlin.math.floor

class DiscordRPCService : Service() {

    private val connectionsManager: ConnectionsManager by injectLazy()

    @OptIn(DelicateCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        // ANZ -->
        val activeAccount = connectionsManager.discord.getActiveAccount()
        val statusCode = connectionsPreferences.discordRPCStatus().get()
        if (activeAccount != null && activeAccount.refreshToken.isNotBlank()) {
            notification(this)
            DiscordSocialSdk.onTokenExpirationListener = {
                launchIO {
                    val current = connectionsManager.discord.getActiveAccount()
                    if (current != null) {
                        val refreshed = connectionsManager.discord.ensureFreshToken(current)
                        if (refreshed != null) {
                            rpc?.closeRPC()
                            val clientRpc = DiscordRPC(refreshed.token, connectionsPreferences.discordRPCStatus().get())
                            if (clientRpc.connect().isSuccess) {
                                rpc = clientRpc
                                val pending = pendingPlayerData
                                if (pending != null) {
                                    setPlayerActivity(this@DiscordRPCService, pending)
                                } else {
                                    setAnimeScreen(this@DiscordRPCService, lastUsedScreen)
                                }
                            }
                        } else {
                            connectionsPreferences.enableDiscordRPC().set(false)
                            stopSelf()
                        }
                    }
                }
            }
            launchIO {
                try {
                    val freshAccount = connectionsManager.discord.ensureFreshToken(activeAccount)
                    if (freshAccount == null) {
                        connectionsPreferences.enableDiscordRPC().set(false)
                        stopSelf()
                        return@launchIO
                    }
                    val clientRpc = DiscordRPC(freshAccount.token, statusCode)
                    val connected = clientRpc.connect()
                    if (connected.isFailure) {
                        Log.e(TAG, "Discord Social SDK connect failed: ${connected.exceptionOrNull()?.message}")
                        stopSelf()
                        return@launchIO
                    }
                    rpc = clientRpc
                    val pending = pendingPlayerData
                    if (pending != null) {
                        setPlayerActivity(this@DiscordRPCService, pending)
                    } else {
                        setAnimeScreen(this@DiscordRPCService, lastUsedScreen)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error setting screen: ${e.message}", e)
                    stopSelf()
                }
            }
        } else {
            stopSelf()
            connectionsPreferences.enableDiscordRPC().set(false)
        }
        // ANZ <--
    }
    override fun onDestroy() {
        NotificationReceiver.dismissNotification(this, Notifications.ID_DISCORD_RPC)
        // ANZ -->
        DiscordSocialSdk.onTokenExpirationListener = null
        // ANZ <--
        pendingPlayerData = null
        rpc?.closeRPC() // Check for null before closing
        rpc = null
        super.onDestroy()
    }

    // ANZ -->
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        pendingPlayerData = null
        rpc?.closeRPC()
        rpc = null
        stopSelf()
    }
    // ANZ <--

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    // ANZ -->
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val activeAccount = connectionsManager.discord.getActiveAccount()
        if (!connectionsPreferences.enableDiscordRPC().get() || activeAccount == null || activeAccount.refreshToken.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }
    // ANZ <--

    private fun notification(context: Context) {
        val appName = context.getString(R.string.app_name) // Get app name once
        val builder = context.notificationBuilder(Notifications.CHANNEL_DISCORD_RPC) {
            setLargeIcon(BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher))
            setSmallIcon(R.drawable.ic_discord_24dp)
            setContentText(context.resources.getString(R.string.pref_discord_rpc))
            setAutoCancel(false)
            setOngoing(true)
            setUsesChronometer(true)
        }

        // ANZ -->
        ServiceCompat.startForeground(
            this,
            Notifications.ID_DISCORD_RPC,
            builder.build(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
        // ANZ <--
    }

    companion object {

        private val connectionsPreferences: ConnectionsPreferences by injectLazy()

        private var rpc: DiscordRPC? = null // Consider making private

        private val handler = Handler(Looper.getMainLooper())
        private val playerPreferences: PlayerPreferences by injectLazy()

        // ANZ -->
        fun start(context: Context) {
            handler.removeCallbacksAndMessages(null)
            if (connectionsPreferences.enableDiscordRPC().get()) {
                if (rpc == null) {
                    since = System.currentTimeMillis()
                    context.startService(Intent(context, DiscordRPCService::class.java))
                }
            } else {
                stop(context, delay = 0L)
            }
        }
        // ANZ <--

        fun stop(context: Context, delay: Long = 30000L) {
            handler.postDelayed(
                { context.stopService(Intent(context, DiscordRPCService::class.java)) },
                delay,
            )
        }

        private var since = 0L // Consider making private

        internal var lastUsedScreen = DiscordScreen.APP // Consider making private
            set(value) {
                field = if ((
                        value == DiscordScreen.VIDEO ||
                            value == DiscordScreen.MANGA
                        ) ||
                    value == DiscordScreen.WEBVIEW
                ) {
                    field
                } else {
                    value
                }
            }
        private const val TAG = "DiscordRPCService"

        // ANZ -->
        private const val MAX_IMAGE_URL_LENGTH = 256
        // ANZ <--

        private var lastCustomDetails: String? = null
        private var lastCustomState: String? = null
        private var lastPlayerData: PlayerData? = null

        // ANZ -->
        @Volatile
        private var pendingPlayerData: PlayerData? = null

        // ANZ <--
        private var isIncognitoActive: Boolean = false

        private fun isIncognitoModeActive(incognitoMode: Boolean = false): Boolean {
            val basePreferences: eu.kanade.domain.base.BasePreferences by injectLazy()
            val isGlobalIncognito = basePreferences.incognitoMode().get()
            val isDiscordIncognito = connectionsPreferences.discordRPCIncognito().get()
            return isGlobalIncognito || isDiscordIncognito || incognitoMode
        }

        internal suspend fun setAnimeScreen(
            context: Context,
            discordScreen: DiscordScreen,
            customDetails: String? = null,
            customState: String? = null,
            playerData: PlayerData = PlayerData(),
            smallImageUri: String? = null,
        ) {
            if (isIncognitoModeActive(playerData.incognitoMode)) {
                if (!isIncognitoActive) {
                    isIncognitoActive = true
                    rpc?.updateRPC(null)
                }
                return
            }
            isIncognitoActive = false

            // ANZ -->
            if (discordScreen != DiscordScreen.VIDEO) {
                pendingPlayerData = null
            }
            // ANZ <--

            if (discordScreen == lastUsedScreen &&
                customDetails == lastCustomDetails &&
                customState == lastCustomState &&
                playerData == lastPlayerData
            ) {
                return
            }

            lastUsedScreen = discordScreen
            lastCustomDetails = customDetails
            lastCustomState = customState
            lastPlayerData = playerData

            if (rpc == null) return

            if (discordScreen == DiscordScreen.VIDEO) {
                updateDiscordRPC(
                    context = context,
                    playerData = playerData,
                    discordScreen = discordScreen,
                    customDetails = customDetails,
                    customState = customState,
                    largeImageUri = playerData.thumbnailUrl,
                    smallImageUri = smallImageUri ?: DiscordScreen.APP.imageUrl,
                )
            } else {
                // ANZ -->
                updateDiscordRPC(
                    context = context,
                    playerData = playerData,
                    discordScreen = discordScreen,
                    customDetails = customDetails,
                    customState = customState,
                    largeImageUri = DiscordScreen.APP.imageUrl,
                    smallImageUri = null,
                )
                // ANZ <--
            }
        }

        private suspend fun updateDiscordRPC(
            context: Context,
            playerData: PlayerData,
            discordScreen: DiscordScreen,
            sinceTime: Long = since,
            customDetails: String? = null,
            customState: String? = null,
            largeImageUri: String? = null,
            smallImageUri: String? = null,
        ) {
            val appName = context.getString(R.string.app_name)

            val customMessage = connectionsPreferences.discordCustomMessage().get()
            val showProgress = connectionsPreferences.discordShowProgress().get()
            val showTimestamp = connectionsPreferences.discordShowTimestamp().get()
            val showButtons = connectionsPreferences.discordShowButtons().get()
            val showDownloadButton = connectionsPreferences.discordShowDownloadButton().get()
            val showDiscordButton = connectionsPreferences.discordShowDiscordButton().get()

            val name = when (discordScreen) {
                DiscordScreen.VIDEO -> playerData.animeTitle ?: appName
                else -> appName
            }

            val details = when {
                customDetails != null -> customDetails
                // ANZ -->
                discordScreen == DiscordScreen.VIDEO -> playerData.animeTitle ?: appName
                // ANZ <--
                customMessage.isNotBlank() -> customMessage
                else -> context.getString(discordScreen.details)
            }

            val state = when {
                customState != null -> customState
                discordScreen == DiscordScreen.VIDEO && showProgress -> playerData.episodeNumber
                else -> null
            }

            // ANZ -->
            val finalLargeImage = sanitizeImageUrl(largeImageUri)
                ?: sanitizeImageUrl(playerData.thumbnailUrl)
                ?: DiscordScreen.APP.imageUrl
            val finalSmallImage = if (discordScreen == DiscordScreen.VIDEO) {
                sanitizeImageUrl(smallImageUri) ?: DiscordScreen.APP.imageUrl
            } else {
                null
            }
            // ANZ <--

            val timestamps = if (showTimestamp && !playerData.isPaused && discordScreen == DiscordScreen.VIDEO) {
                Activity.Timestamps(
                    start = playerData.startTimestamp ?: since,
                    end = playerData.endTimestamp,
                )
            } else {
                null
            }

            val buttons = if (showButtons) {
                buildList {
                    if (showDownloadButton) add(DOWNLOAD_BUTTON_LABEL)
                    if (showDiscordButton) add(DISCORD_BUTTON_LABEL)
                }.takeIf { it.isNotEmpty() }
            } else {
                null
            }

            val metadata = buttons?.let {
                Activity.Metadata(
                    buttonUrls = buildList {
                        if (showDownloadButton) add(DOWNLOAD_BUTTON_URL)
                        if (showDiscordButton) add(DISCORD_BUTTON_URL)
                    },
                )
            }

            rpc?.updateRPC(
                activity = Activity(
                    applicationId = RICH_PRESENCE_APPLICATION_ID,
                    name = name,
                    details = details,
                    state = state,
                    type = 3,
                    timestamps = timestamps,
                    // ANZ -->
                    assets = Activity.Assets(
                        largeImage = finalLargeImage,
                        smallImage = finalSmallImage,
                        smallText = context.getString(DiscordScreen.APP.text),
                    ),
                    // ANZ <--
                    buttons = buttons,
                    metadata = metadata,
                ),
                since = sinceTime,
            )
        }

        internal suspend fun setMangaScreen(
            context: Context,
            discordScreen: DiscordScreen,
            readerData: ReaderData = ReaderData(),
        ) {
            if (discordScreen == DiscordScreen.MANGA) {
                lastUsedScreen = discordScreen // Update last used screen
                if (rpc == null) return
                updateDiscordRPC(context, readerData, discordScreen)
            } else {
                setAnimeScreen(context, discordScreen)
            }
        }

        private suspend fun updateDiscordRPC(
            context: Context,
            readerData: ReaderData,
            discordScreen: DiscordScreen,
            sinceTime: Long = since,
        ) {
            val appName = context.getString(R.string.app_name)
            val name = readerData.mangaTitle ?: appName
            val details = readerData.mangaTitle ?: context.getString(discordScreen.details)
            val state = readerData.chapterNumber ?: context.getString(discordScreen.text)
            // ANZ -->
            val imageUrl = sanitizeImageUrl(readerData.thumbnailUrl) ?: discordScreen.imageUrl
            // ANZ <--

            val showButtons = connectionsPreferences.discordShowButtons().get()
            val showDownloadButton = connectionsPreferences.discordShowDownloadButton().get()
            val showDiscordButton = connectionsPreferences.discordShowDiscordButton().get()

            val buttons = if (showButtons) {
                buildList {
                    if (showDownloadButton) add(DOWNLOAD_BUTTON_LABEL)
                    if (showDiscordButton) add(DISCORD_BUTTON_LABEL)
                }.takeIf { it.isNotEmpty() }
            } else {
                null
            }

            val metadata = buttons?.let {
                Activity.Metadata(
                    buttonUrls = buildList {
                        if (showDownloadButton) add(DOWNLOAD_BUTTON_URL)
                        if (showDiscordButton) add(DISCORD_BUTTON_URL)
                    },
                )
            }

            rpc?.updateRPC(
                activity = Activity(
                    applicationId = RICH_PRESENCE_APPLICATION_ID,
                    name = name,
                    details = details,
                    state = state,
                    type = 3,
                    timestamps = Activity.Timestamps(start = sinceTime),
                    // ANZ -->
                    assets = Activity.Assets(
                        largeImage = imageUrl,
                        smallImage = DiscordScreen.APP.imageUrl,
                        smallText = context.getString(DiscordScreen.APP.text),
                    ),
                    // ANZ <--
                    buttons = buttons,
                    metadata = metadata,
                ),
                since = since,
            )
        }

        @Suppress("SwallowedException", "TooGenericExceptionCaught")
        internal suspend fun setAnimeDetailsActivity(
            context: Context,
            animeTitle: String?,
            thumbnailUrl: String?,
            animeId: Long? = null,
        ) {
            if (rpc == null || animeTitle == null) return
            try {
                val categories = if (animeId != null) getCategories(animeId) else emptyList()
                val discordIncognito = isIncognito(categories, false)

                val displayTitle = animeTitle.takeUnless { discordIncognito }
                val displayThumbnail = if (discordIncognito) null else thumbnailUrl

                // ANZ -->
                setAnimeScreen(
                    context = context,
                    discordScreen = DiscordScreen.DETAILS,
                    playerData = PlayerData(
                        animeTitle = displayTitle,
                        thumbnailUrl = displayThumbnail,
                    ),
                    smallImageUri = DiscordScreen.APP.imageUrl,
                )
                // ANZ <--
            } catch (e: Exception) {
                Log.e(TAG, "Error setting anime details activity: ${e.message}", e)
            }
        }

        @Suppress("SwallowedException", "TooGenericExceptionCaught", "CyclomaticComplexMethod")
        internal suspend fun setPlayerActivity(
            context: Context,
            playerData: PlayerData = PlayerData(),
        ) {
            // ANZ -->
            if (playerData.animeId == null) return
            pendingPlayerData = playerData
            if (rpc == null) return
            // ANZ <--

            try { // Wrap in try-catch
                val categories = getCategories(playerData.animeId)
                val discordIncognito = isIncognito(categories, playerData.incognitoMode)

                val animeTitle = playerData.animeTitle.takeUnless { discordIncognito }
                val episodeNumber = getFormattedEpisodeNumber(playerData, discordIncognito)
                val (startTime, end) = getTimestamps(playerData)

                // ANZ -->
                setAnimeScreen(
                    context = context,
                    discordScreen = DiscordScreen.VIDEO,
                    playerData = PlayerData(
                        animeTitle = animeTitle,
                        episodeNumber = episodeNumber,
                        thumbnailUrl = if (discordIncognito) null else playerData.thumbnailUrl,
                        startTimestamp = startTime,
                        endTimestamp = end,
                        isPaused = playerData.isPaused,
                    ),
                    smallImageUri = DiscordScreen.APP.imageUrl,
                )
                // ANZ <--
            } catch (e: Exception) {
                Log.e(TAG, "Error setting player activity: ${e.message}", e)
            }
        }

        @Suppress("SwallowedException", "TooGenericExceptionCaught", "CyclomaticComplexMethod")
        internal suspend fun setReaderActivity(
            context: Context,
            readerData: ReaderData = ReaderData(),
        ) {
            // ANZ -->
            if (rpc == null || readerData.mangaId == null) return
            // ANZ <--
            try {
                val categories = getCategories(readerData.mangaId)
                val discordIncognito = isIncognito(categories, readerData.incognitoMode)

                val mangaTitle = readerData.mangaTitle.takeUnless { discordIncognito }
                val chapterNumber = getFormattedChapterNumber(readerData, discordIncognito)

                // ANZ -->
                setMangaScreen(
                    context = context,
                    discordScreen = DiscordScreen.MANGA,
                    readerData = ReaderData(
                        mangaTitle = mangaTitle,
                        chapterNumber = chapterNumber,
                        thumbnailUrl = if (discordIncognito) null else readerData.thumbnailUrl,
                    ),
                )
                // ANZ <--
            } catch (e: Exception) {
                Log.e(TAG, "Error setting reader activity: ${e.message}", e)
            }
        }

        // Helper functions

        private suspend fun getCategories(id: Long?): List<String> {
            if (id == null) return listOf(UNCATEGORIZED_ID.toString())
            return Injekt.get<GetCategories>()
                .await(id)
                .map { it.id.toString() }
                .run { ifEmpty { plus(UNCATEGORIZED_ID.toString()) } }
        }

        private fun isIncognito(categories: List<String>, incognitoMode: Boolean): Boolean {
            val discordIncognitoMode = connectionsPreferences.discordRPCIncognito().get()
            val incognitoCategories = connectionsPreferences.discordRPCIncognitoCategories().get()
            val incognitoCategory = categories.fastAny { it in incognitoCategories }
            return discordIncognitoMode || incognitoMode || incognitoCategory
        }

        private fun getFormattedEpisodeNumber(playerData: PlayerData, discordIncognito: Boolean): String? {
            return playerData.episodeNumber?.takeUnless { discordIncognito }
        }
        private fun getFormattedChapterNumber(readerData: ReaderData, discordIncognito: Boolean): String? {
            val chapterNumber = readerData.chapterNumber
            val chapterProgress = readerData.chapterProgress
            return chapterNumber?.let {
                when {
                    discordIncognito -> null
                    connectionsPreferences.useChapterTitles().get() ->
                        "$it (${chapterProgress.first}/${chapterProgress.second})"

                    ceil(it.toDouble()) == floor(it.toDouble()) -> "Chapter ${it.toInt()} " +
                        "(${chapterProgress.first}/${chapterProgress.second})"

                    else -> "Chapter $it (${chapterProgress.first}/${chapterProgress.second})"
                }
            }
        }

        private fun getTimestamps(playerData: PlayerData): Pair<Long?, Long?> {
            val startTime = playerData.startTimestamp ?: System.currentTimeMillis()
            val end = playerData.endTimestamp
            return Pair(startTime, end)
        }

        // ANZ -->
        private fun sanitizeImageUrl(url: String?): String? {
            val trimmed = url?.trim()?.takeIf {
                it.isNotEmpty() && !it.equals("null", ignoreCase = true)
            } ?: return null
            val normalized = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
            if (!normalized.startsWith("https://", ignoreCase = true) &&
                !normalized.startsWith("http://", ignoreCase = true)
            ) {
                return null
            }
            return normalized.takeIf { it.length <= MAX_IMAGE_URL_LENGTH }
        }
        // ANZ <--
    }
}
// <-- AM (DISCORD)
