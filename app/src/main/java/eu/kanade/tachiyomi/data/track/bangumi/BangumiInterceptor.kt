package eu.kanade.tachiyomi.data.track.bangumi

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.bangumi.dto.BGMOAuth
import eu.kanade.tachiyomi.data.track.bangumi.dto.isExpired
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.Response
import uy.kohesive.injekt.injectLazy

class BangumiInterceptor(private val bangumi: Bangumi) : Interceptor {

    private val json: Json by injectLazy()

    // ANZ -->
    private val refreshLock = Any()
    private val authLock = Any()
    private var authGeneration: Long = 0L

    /**
     * OAuth object used for authenticated requests.
     */
    @Volatile
    private var oauth: BGMOAuth? = bangumi.restoreToken()
    // ANZ <--

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        // ANZ -->
        var currAuth = oauth ?: throw Exception("Not authenticated with Bangumi")

        if (currAuth.isExpired()) {
            currAuth = refreshToken(chain)
        }
        // ANZ <--

        return originalRequest.newBuilder()
            .header(
                "User-Agent",
                "salmanbappi/AniZen/v${BuildConfig.VERSION_NAME} (Android) (https://github.com/salmanbappi/AniZen)",
            )
            .apply {
                if (originalRequest.method == "GET") {
                    val newUrl = originalRequest.url.newBuilder()
                        .addQueryParameter("access_token", currAuth.accessToken)
                        .build()
                    url(newUrl)
                } else {
                    post(addToken(currAuth.accessToken, originalRequest.body as FormBody))
                }
            }
            .build()
            .let(chain::proceed)
    }

    // ANZ -->
    private fun refreshToken(chain: Interceptor.Chain): BGMOAuth = synchronized(refreshLock) {
        val (latest, generation) = synchronized(authLock) {
            val current = oauth ?: throw Exception("Not authenticated with Bangumi")
            current to authGeneration
        }
        if (!latest.isExpired()) return@synchronized latest

        val refreshToken = latest.refreshToken ?: return@synchronized latest
        val refreshed = chain.proceed(BangumiApi.refreshTokenRequest(refreshToken)).use { response ->
            if (response.isSuccessful) {
                json.decodeFromString<BGMOAuth>(response.body.string())
            } else {
                null
            }
        }
        synchronized(authLock) {
            if (refreshed != null && authGeneration == generation) {
                updateAuthLocked(refreshed)
            }
            oauth ?: throw Exception("Not authenticated with Bangumi")
        }
    }
    // ANZ <--

    fun newAuth(oauth: BGMOAuth?) {
        // ANZ -->
        synchronized(authLock) {
            authGeneration++
            updateAuthLocked(oauth)
        }
        // ANZ <--
    }

    // ANZ -->
    private fun updateAuthLocked(oauth: BGMOAuth?) {
        val updated = if (oauth == null) {
            null
        } else {
            BGMOAuth(
                oauth.accessToken,
                oauth.tokenType,
                System.currentTimeMillis() / 1000,
                oauth.expiresIn,
                oauth.refreshToken,
                oauth.userId ?: this.oauth?.userId,
            )
        }
        this.oauth = updated
        bangumi.saveToken(updated)
    }
    // ANZ <--

    private fun addToken(token: String, oidFormBody: FormBody): FormBody {
        val newFormBody = FormBody.Builder()
        for (i in 0..<oidFormBody.size) {
            newFormBody.add(oidFormBody.name(i), oidFormBody.value(i))
        }
        newFormBody.add("access_token", token)
        return newFormBody.build()
    }
}
