package eu.kanade.tachiyomi.network

import eu.kanade.tachiyomi.util.system.WebViewUtil
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class NetworkPreferences(
    private val preferenceStore: PreferenceStore,
    private val verboseLogging: Boolean = false,
) {

    fun verboseLogging(): Preference<Boolean> {
        return preferenceStore.getBoolean("verbose_logging", verboseLogging)
    }

    fun dohProvider(): Preference<Int> {
        return preferenceStore.getInt("doh_provider", -1)
    }

    fun defaultUserAgent(): Preference<String> {
        return preferenceStore.getString(
            "default_user_agent",
            // ANZ -->
            WebViewUtil.getDefaultUserAgent(),
            // ANZ <--
        )
    }

    // ANZ -->
    fun redactSensitiveHeaders(): Preference<Boolean> {
        return preferenceStore.getBoolean("pref_redact_sensitive_headers", true)
    }

    fun showCloudflareChallenges(): Preference<Boolean> {
        return preferenceStore.getBoolean("show_cloudflare_challenges", true)
    }
    // ANZ <--
}
