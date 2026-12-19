package eu.kanade.domain.source.interactor

import eu.kanade.domain.source.service.SourcePreferences
import tachiyomi.core.common.preference.getAndSet

// ANZ -->
class ToggleIncognito(
    private val preferences: SourcePreferences,
) {
    fun await(extensionKey: String, enable: Boolean) {
        preferences.incognitoExtensions().getAndSet {
            if (enable) it.plus(extensionKey) else it.minus(extensionKey)
        }
    }
}
// ANZ <--
