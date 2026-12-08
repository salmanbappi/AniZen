// AM (DISCORD) -->

// Taken from Animiru. Thank you Quickdev for permission!

package eu.kanade.tachiyomi.data.connections.discord

import android.graphics.Color
import androidx.annotation.StringRes
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.connections.ConnectionsService
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class Discord(id: Long) : ConnectionsService(id) {

    @StringRes
    override fun nameRes() = R.string.connections_discord

    override fun getLogo() = R.drawable.ic_discord_24dp

    @Suppress("MagicNumber")
    override fun getLogoColor() = Color.rgb(88, 101, 242)

    // ANZ -->
    override val isLogged: Boolean
        get() = super.isLogged && getActiveAccount()?.refreshToken?.isNotBlank() == true
    // ANZ <--

    override fun logout() {
        // ANZ -->
        getAccounts().forEach { account ->
            val tokenToRevoke = account.refreshToken.ifBlank { account.token }
            if (account.refreshToken.isNotBlank()) {
                DiscordSocialSdk.revokeToken(tokenToRevoke)
            }
        }
        DiscordSocialSdk.disconnect()
        connectionsPreferences.discordAccounts().delete()
        // ANZ <--
        super.logout()
        connectionsPreferences.connectionsToken(this).delete()
    }

    override suspend fun login(username: String, password: String) {
        // Not Needed
    }

    private val json = Injekt.get<Json>()

    fun getAccounts(): List<DiscordAccount> {
        val accountsJson = connectionsPreferences.discordAccounts().get()
        return try {
            if (accountsJson.isNotBlank()) {
                json.decodeFromString<List<DiscordAccount>>(accountsJson)
            } else {
                emptyList()
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addAccount(account: DiscordAccount) {
        val accounts = getAccounts().toMutableList()
        logcat(LogPriority.DEBUG) { "Debug: Adding account: $account" }

        if (account.isActive) {
            accounts.replaceAll { it.copy(isActive = false) }
            connectionsPreferences.connectionsToken(this).set(account.token)
        }

        val index = accounts.indexOfFirst { it.id == account.id }
        if (index >= 0) {
            accounts[index] = account
        } else {
            accounts.add(account)
        }

        logcat(LogPriority.DEBUG) { "Debug: Updated accounts: $accounts" } // Debug log
        saveAccounts(accounts)
    }

    fun removeAccount(accountId: String) {
        val accounts = getAccounts().toMutableList()
        // ANZ -->
        val removed = accounts.find { it.id == accountId }
        if (removed != null && removed.refreshToken.isNotBlank()) {
            DiscordSocialSdk.revokeToken(removed.refreshToken)
        }
        accounts.removeAll { it.id == accountId }
        if (accounts.isEmpty()) {
            logout()
            return
        }
        if (removed?.isActive == true) {
            val next = accounts.first()
            accounts[0] = next.copy(isActive = true)
            connectionsPreferences.connectionsToken(this).set(next.token)
            connectionsPreferences.setConnectionsCredentials(this, next.username, "Logged In")
        }
        // ANZ <--
        saveAccounts(accounts)
    }

    // ANZ -->
    fun getActiveAccount(): DiscordAccount? {
        val accounts = getAccounts()
        return accounts.firstOrNull { it.isActive } ?: accounts.firstOrNull()
    }

    suspend fun ensureFreshToken(account: DiscordAccount): DiscordAccount? {
        if (account.refreshToken.isBlank()) {
            logcat(LogPriority.WARN) { "Legacy Discord token cannot be used with Social SDK; re-authentication required" }
            return null
        }

        val nowEpochSeconds = System.currentTimeMillis() / MILLIS_PER_SECOND
        if (account.expiresAtEpochSeconds > 0L && nowEpochSeconds + TOKEN_REFRESH_LEEWAY_SECONDS < account.expiresAtEpochSeconds) {
            return account
        }

        val refreshResult = DiscordSocialSdk.refreshToken(account.refreshToken)
        return refreshResult.fold(
            onSuccess = { refreshed ->
                val updated = account.copy(
                    token = refreshed.accessToken,
                    refreshToken = refreshed.refreshToken.ifBlank { account.refreshToken },
                    expiresAtEpochSeconds = nowEpochSeconds + refreshed.expiresInSeconds,
                )
                addAccount(updated)
                updated
            },
            onFailure = { error ->
                logcat(LogPriority.ERROR, error) { "Failed to refresh Discord OAuth token" }
                null
            },
        )
    }
    // ANZ <--

    fun setActiveAccount(accountId: String) {
        val accounts = getAccounts().toMutableList()
        accounts.replaceAll { it.copy(isActive = it.id == accountId) }
        saveAccounts(accounts)
        // Update active token and restart RPC
        accounts.find { it.id == accountId }?.let { account ->
            connectionsPreferences.connectionsToken(this).set(account.token)
            // ANZ -->
            connectionsPreferences.setConnectionsCredentials(this, account.username, "Logged In")
            // ANZ <--
            // Trigger RPC restart
            connectionsPreferences.enableDiscordRPC().set(false)
            connectionsPreferences.enableDiscordRPC().set(true)
        }
    }

    fun restartRichPresence() {
        // Trigger RPC restart by toggling the preference
        connectionsPreferences.enableDiscordRPC().set(false)
        connectionsPreferences.enableDiscordRPC().set(true)
    }

    private fun saveAccounts(accounts: List<DiscordAccount>) {
        try {
            val accountsJson = json.encodeToString(accounts)
            connectionsPreferences.discordAccounts().set(accountsJson)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    // ANZ -->
    companion object {
        private const val TOKEN_REFRESH_LEEWAY_SECONDS = 300L
        private const val MILLIS_PER_SECOND = 1000L
    }
    // ANZ <--
}
// <-- AM (DISCORD)
