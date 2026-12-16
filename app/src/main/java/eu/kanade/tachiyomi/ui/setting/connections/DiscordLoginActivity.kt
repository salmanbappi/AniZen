// AM (DISCORD) -->
// ANZ -->
package eu.kanade.tachiyomi.ui.setting.connections

import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.discord.socialsdk.DiscordSocialSdkInit
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.tachiyomi.data.connections.ConnectionsManager
import eu.kanade.tachiyomi.data.connections.discord.DiscordAccount
import eu.kanade.tachiyomi.data.connections.discord.DiscordSocialSdk
import eu.kanade.tachiyomi.data.connections.discord.RICH_PRESENCE_APPLICATION_ID_LONG
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.view.setComposeContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.injectLazy

class DiscordLoginActivity : BaseActivity() {

    private val connectionsManager: ConnectionsManager by injectLazy()
    private val connectionsPreferences: ConnectionsPreferences by injectLazy()
    private val networkHelper: NetworkHelper by injectLazy()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiscordSocialSdkInit.setEngineActivity(this)

        setComposeContent {
            var retryTrigger by remember { mutableIntStateOf(0) }
            var errorMessage by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(retryTrigger) {
                errorMessage = null
                val result = performOAuthLogin()
                result.fold(
                    onSuccess = {
                        toast(MR.strings.login_success)
                        setResult(RESULT_OK)
                        finish()
                    },
                    onFailure = { error ->
                        errorMessage = error.message ?: "Discord authorization failed"
                    },
                )
            }

            DiscordLoginContent(
                errorMessage = errorMessage,
                onRetry = { retryTrigger++ },
                onCancel = {
                    setResult(RESULT_CANCELED)
                    finish()
                },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        DiscordSocialSdkInit.setEngineActivity(this)
    }

    private suspend fun performOAuthLogin(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tokenResult = DiscordSocialSdk.authorize(RICH_PRESENCE_APPLICATION_ID_LONG).getOrThrow()
            val statusCode = connectionsPreferences.discordRPCStatus().get()
            DiscordSocialSdk.connectWithToken(tokenResult.accessToken, statusCode).getOrThrow()

            val user = DiscordSocialSdk.getCurrentUser()
                ?: fetchOAuthUser(tokenResult.accessToken)

            val nowEpochSeconds = System.currentTimeMillis() / MILLIS_PER_SECOND
            val account = DiscordAccount(
                id = user.id,
                username = user.displayName.ifBlank { user.username },
                avatarUrl = user.avatarUrl,
                token = tokenResult.accessToken,
                refreshToken = tokenResult.refreshToken,
                expiresAtEpochSeconds = nowEpochSeconds + tokenResult.expiresInSeconds,
                isActive = true,
            )

            connectionsManager.discord.addAccount(account)
            connectionsPreferences.connectionsToken(connectionsManager.discord).set(tokenResult.accessToken)
            connectionsPreferences.setConnectionsCredentials(
                connectionsManager.discord,
                account.username,
                "Logged In",
            )
            connectionsManager.discord.restartRichPresence()
        }
    }

    private fun fetchOAuthUser(accessToken: String): DiscordSocialSdk.UserInfo {
        val request = Request.Builder()
            .url("https://discord.com/api/v10/users/@me")
            .addHeader("Authorization", "Bearer $accessToken")
            .build()

        networkHelper.client.newCall(request).execute().use { res ->
            if (!res.isSuccessful) {
                error("Failed to fetch Discord profile (HTTP ${res.code})")
            }
            val json = JSONObject(res.body.string())
            val id = json.getString("id")
            val username = json.getString("username")
            val displayName = json.optString("global_name").ifBlank { username }
            val avatarId = json.optString("avatar")
            val avatarUrl = if (avatarId.isNotBlank()) {
                "https://cdn.discordapp.com/avatars/$id/$avatarId.png"
            } else {
                null
            }
            return DiscordSocialSdk.UserInfo(
                id = id,
                username = username,
                displayName = displayName,
                avatarUrl = avatarUrl,
            )
        }
    }

    companion object {
        private const val MILLIS_PER_SECOND = 1000L
    }
}

@Suppress("MagicNumber")
@Composable
private fun DiscordLoginContent(
    errorMessage: String?,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (errorMessage == null) {
                    CircularProgressIndicator()
                    Text(
                        text = stringResource(AMR.strings.discord_oauth_connecting),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onCancel) {
                            Text(text = stringResource(MR.strings.action_cancel))
                        }
                        Button(onClick = onRetry) {
                            Text(text = stringResource(MR.strings.action_retry))
                        }
                    }
                }
            }
        }
    }
}
// ANZ <--
// <-- AM (DISCORD)
