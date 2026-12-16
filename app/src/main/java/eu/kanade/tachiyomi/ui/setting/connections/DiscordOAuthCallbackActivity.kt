// ANZ -->
package eu.kanade.tachiyomi.ui.setting.connections

import android.app.Activity
import android.os.Bundle
import eu.kanade.tachiyomi.data.connections.discord.DiscordSocialSdk

class DiscordOAuthCallbackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiscordSocialSdk.onOAuthRedirect(intent?.data)
        finish()
    }
}
// ANZ <--
