package eu.kanade.tachiyomi.data.connections.discord

import kotlinx.serialization.Serializable

@Serializable
data class DiscordAccount(
    val id: String,
    val username: String,
    val avatarUrl: String?,
    val token: String,
    // ANZ -->
    val refreshToken: String = "",
    val expiresAtEpochSeconds: Long = 0L,
    // ANZ <--
    val isActive: Boolean = false,
)
