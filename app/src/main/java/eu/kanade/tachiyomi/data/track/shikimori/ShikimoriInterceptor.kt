package eu.kanade.tachiyomi.data.track.shikimori

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.shikimori.dto.SMOAuth
import eu.kanade.tachiyomi.data.track.shikimori.dto.isExpired
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Response
import uy.kohesive.injekt.injectLazy

class ShikimoriInterceptor(private val shikimori: Shikimori) : Interceptor {

    private val json: Json by injectLazy()

    // ANZ -->
    private val refreshLock = Any()
    private val authLock = Any()
    private var authGeneration: Long = 0L

    /**
     * OAuth object used for authenticated requests.
     */
    @Volatile
    private var oauth: SMOAuth? = shikimori.restoreToken()
    // ANZ <--

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        // ANZ -->
        var currAuth = oauth ?: throw Exception("Not authenticated with Shikimori")

        // Refresh access token if expired.
        if (currAuth.isExpired()) {
            currAuth = refreshToken(chain)
        }
        // Add the authorization header to the original request.
        val authRequest = originalRequest.newBuilder()
            .addHeader("Authorization", "Bearer ${currAuth.accessToken}")
            // ANZ <--
            .header("User-Agent", "AniZen v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
            .build()

        return chain.proceed(authRequest)
    }

    // ANZ -->
    private fun refreshToken(chain: Interceptor.Chain): SMOAuth = synchronized(refreshLock) {
        val (latest, generation) = synchronized(authLock) {
            val current = oauth ?: throw Exception("Not authenticated with Shikimori")
            current to authGeneration
        }
        if (!latest.isExpired()) return@synchronized latest

        val refreshToken = latest.refreshToken ?: return@synchronized latest
        val refreshed = chain.proceed(ShikimoriApi.refreshTokenRequest(refreshToken)).use { response ->
            if (response.isSuccessful) {
                json.decodeFromString<SMOAuth>(response.body.string())
            } else {
                null
            }
        }
        synchronized(authLock) {
            if (refreshed != null && authGeneration == generation) {
                this.oauth = refreshed
                shikimori.saveToken(refreshed)
            }
            oauth ?: throw Exception("Not authenticated with Shikimori")
        }
    }
    // ANZ <--

    fun newAuth(oauth: SMOAuth?) {
        // ANZ -->
        synchronized(authLock) {
            authGeneration++
            this.oauth = oauth
            shikimori.saveToken(oauth)
        }
        // ANZ <--
    }
}
