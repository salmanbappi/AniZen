// AM (DISCORD) -->
// ANZ -->
package eu.kanade.tachiyomi.data.connections.discord

/**
 * DiscordRPC delegates Rich Presence updates to the official Discord Social SDK.
 */
class DiscordRPC(val token: String, val status: Int) {

    suspend fun connect(): Result<Unit> {
        return DiscordSocialSdk.connectWithToken(token, status)
    }

    fun closeRPC() {
        DiscordSocialSdk.disconnect()
    }

    fun updateRPC(
        activity: Activity?,
        @Suppress("UNUSED_PARAMETER") since: Long? = null,
    ) {
        if (activity != null) {
            DiscordSocialSdk.updateRichPresence(activity)
        } else {
            DiscordSocialSdk.clearRichPresence()
        }
    }
}
// ANZ <--
// <-- AM (DISCORD)
