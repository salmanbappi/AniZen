package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.DantotsuUser
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class CommentsPreferences(
    private val preferenceStore: PreferenceStore,
    private val json: Json,
) {

    fun authToken(): Preference<String> =
        preferenceStore.getString(Preference.privateKey("dantotsu_comments_auth_token"), "")

    fun cachedUserJson(): Preference<String> =
        preferenceStore.getString(Preference.privateKey("dantotsu_comments_user_json"), "")

    fun acceptedRulesVersion(): Preference<Int> =
        preferenceStore.getInt("dantotsu_comments_rules_version", 0)

    fun blurProfanity(): Preference<Boolean> =
        preferenceStore.getBoolean("dantotsu_comments_blur_profanity", true)

    fun imageUploadEndpoint(): Preference<String> =
        preferenceStore.getString("anizen_comments_image_upload_url", "")

    fun imageUploadAuthHeader(): Preference<String> =
        preferenceStore.getString(Preference.privateKey("anizen_comments_image_upload_auth"), "")

    fun mediaOverride(animeId: Long): Preference<String> =
        preferenceStore.getString("anizen_comments_media_override_$animeId", "")

    // ANZ -->
    fun lastSeenNotificationCommentId(): Preference<Long> =
        preferenceStore.getLong("dantotsu_comments_last_seen_notification_id", 0L)
    // ANZ <--

    fun loadCachedUser(): DantotsuUser? {
        val raw = cachedUserJson().get()
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<DantotsuUser>(raw) }.getOrNull()
    }

    fun saveSession(token: String, user: DantotsuUser) {
        authToken().set(token)
        cachedUserJson().set(json.encodeToString(user))
    }

    fun saveUser(user: DantotsuUser) {
        cachedUserJson().set(json.encodeToString(user))
    }

    fun clearSession() {
        authToken().delete()
        cachedUserJson().delete()
    }

    fun hasAcceptedCurrentRules(): Boolean = acceptedRulesVersion().get() >= CURRENT_RULES_VERSION

    fun markRulesAccepted() {
        acceptedRulesVersion().set(CURRENT_RULES_VERSION)
    }

    companion object {
        const val CURRENT_RULES_VERSION = 1
    }
}
