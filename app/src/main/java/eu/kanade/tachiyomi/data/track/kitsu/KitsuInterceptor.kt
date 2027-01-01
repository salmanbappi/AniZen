package eu.kanade.tachiyomi.data.track.kitsu

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.kitsu.dto.KitsuOAuth
import eu.kanade.tachiyomi.data.track.kitsu.dto.isExpired
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Response
import uy.kohesive.injekt.injectLazy

class KitsuInterceptor(private val kitsu: Kitsu) : Interceptor {

    private val json: Json by injectLazy()

    // ANZ -->
    private val refreshLock = Any()
    private val authLock = Any()
    private var authGeneration: Long = 0L

    /**
     * OAuth object used for authenticated requests.
     */
    @Volatile
    private var oauth: KitsuOAuth? = kitsu.restoreToken()
    // ANZ <--

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        // ANZ -->
        var currAuth = oauth ?: throw Exception("Not authenticated with Kitsu")

        // Refresh access token if expired.
        if (currAuth.isExpired()) {
            currAuth = refreshToken(chain)
        }

        // Add the authorization header to the original request.
        val authRequest = originalRequest.newBuilder()
            .addHeader("Authorization", "Bearer ${currAuth.accessToken}")
            // ANZ <--
            .header("User-Agent", "AniZen v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
            .header("Accept", "application/vnd.api+json")
            .header("Content-Type", "application/vnd.api+json")
            .build()

        return chain.proceed(authRequest)
    }

    // ANZ -->
    private fun refreshToken(chain: Interceptor.Chain): KitsuOAuth = synchronized(refreshLock) {
        val (latest, generation) = synchronized(authLock) {
            val current = oauth ?: throw Exception("Not authenticated with Kitsu")
            current to authGeneration
        }
        if (!latest.isExpired()) return@synchronized latest

        val refreshToken = latest.refreshToken ?: return@synchronized latest
        val refreshed = chain.proceed(KitsuApi.refreshTokenRequest(refreshToken)).use { response ->
            if (response.isSuccessful) {
                json.decodeFromString<KitsuOAuth>(response.body.string())
            } else {
                null
            }
        }
        synchronized(authLock) {
            if (refreshed != null && authGeneration == generation) {
                this.oauth = refreshed
                kitsu.saveToken(refreshed)
            }
            oauth ?: throw Exception("Not authenticated with Kitsu")
        }
    }
    // ANZ <--

    fun newAuth(oauth: KitsuOAuth?) {
        // ANZ -->
        synchronized(authLock) {
            authGeneration++
            this.oauth = oauth
            kitsu.saveToken(oauth)
        }
        // ANZ <--
    }
}
