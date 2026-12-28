package eu.kanade.tachiyomi.ui.player.domain

import androidx.core.os.LocaleListCompat
import eu.kanade.tachiyomi.ui.player.VideoTrack
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Locale
import java.util.MissingResourceException

// ANZ -->
private fun String.parseCommaSeparatedList(): List<String> =
    split(",").map { it.trim() }.filter { it.isNotEmpty() }

internal fun parseLocaleCandidate(raw: String): Locale? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if ('-' in trimmed || '_' in trimmed) {
        val tagCandidate = Locale.forLanguageTag(trimmed.replace('_', '-'))
        if (!tagCandidate.language.isNullOrBlank()) {
            return tagCandidate
        }
    }
    return Locale(trimmed)
}

internal fun Locale.safeIso3Language(): String? {
    if (language.isNullOrBlank()) return null
    return try {
        isO3Language?.takeIf { it.isNotBlank() }
    } catch (_: MissingResourceException) {
        null
    } catch (_: NullPointerException) {
        // Android 16 Locale.getISO3Language() can throw NPE calling String.isEmpty() on null.
        null
    }
}

internal fun Locale.isRecognizedLanguageCode(): Boolean {
    val lang = language
    if (lang.isNullOrBlank()) return false
    val iso3 = safeIso3Language() ?: return false
    val displayName = try {
        getDisplayName(Locale.ENGLISH)
    } catch (_: MissingResourceException) {
        null
    } catch (_: NullPointerException) {
        null
    }
    return !(iso3 == lang && lang == displayName)
}

class TrackSelect(
    private val subtitlePreferences: SubtitlePreferences = Injekt.get(),
    private val audioPreferences: AudioPreferences = Injekt.get(),
) {
    fun getPreferredTrackIndex(tracks: List<VideoTrack>, subtitle: Boolean = true): VideoTrack? {
        val prefLangs = if (subtitle) {
            subtitlePreferences.preferredSubLanguages().get()
        } else {
            audioPreferences.preferredAudioLanguages().get()
        }.parseCommaSeparatedList()

        val whitelist = if (subtitle) {
            subtitlePreferences.subtitleWhitelist().get()
        } else {
            ""
        }.parseCommaSeparatedList()

        val blacklist = if (subtitle) {
            subtitlePreferences.subtitleBlacklist().get()
        } else {
            ""
        }.parseCommaSeparatedList()

        val locales = prefLangs.map { resolveLocale(it) }.ifEmpty {
            listOfNotNull(LocaleListCompat.getDefault()[0]).ifEmpty { listOf(Locale.getDefault()) }
        }

        val chosenLocale = locales.firstOrNull { locale ->
            tracks.any { t -> containsLang(t, locale) }
        }

        val filtered = tracks.asSequence()
            .filterNot { track ->
                blacklist.any { track.title.contains(it, true) }
            }
            .filter { track ->
                chosenLocale?.let { containsLang(track, it) } ?: true
            }

        whitelist.forEach { w ->
            filtered.firstOrNull { track ->
                track.title.contains(w, true)
            }?.let { return it }
        }

        return filtered.firstOrNull()
    }

    fun toMpvLangCodes(raw: String): String? =
        raw.parseCommaSeparatedList()
            .flatMap { token ->
                val locale = resolveLocale(token)
                val iso3 = locale.safeIso3Language()
                val iso2 = locale.language?.takeIf { it.isNotBlank() }
                listOfNotNull(iso3, iso2).ifEmpty { listOf(token) }
            }
            .distinct()
            .joinToString(",")
            .takeIf { it.isNotEmpty() }

    private fun resolveLocale(raw: String): Locale {
        val candidate = parseLocaleCandidate(raw) ?: Locale.getDefault()
        if (candidate.isRecognizedLanguageCode()) return candidate

        return Locale.getAvailableLocales().firstOrNull { locale ->
            runCatching {
                locale.getDisplayName(Locale.ENGLISH).equals(raw, ignoreCase = true) ||
                    locale.getDisplayLanguage(Locale.ENGLISH).equals(raw, ignoreCase = true) ||
                    locale.getDisplayName(locale).equals(raw, ignoreCase = true)
            }.getOrDefault(false)
        } ?: candidate
    }

    private fun containsLang(track: VideoTrack, locale: Locale): Boolean {
        val iso3 = locale.safeIso3Language() ?: return false
        val lang = locale.language?.takeIf { it.isNotBlank() } ?: return false
        return try {
            val localName = locale.getDisplayName(locale)
            val englishName = locale.getDisplayName(Locale.ENGLISH).substringBefore(" (")
            val langRegex = Regex(
                """\b${Regex.escape(iso3)}|\b${Regex.escape(lang)}\b""",
                RegexOption.IGNORE_CASE,
            )
            val trackTitle = track.title

            trackTitle.contains(localName, true) ||
                trackTitle.contains(englishName, true) ||
                (track.lang?.let { langRegex.find(it) != null } ?: false)
        } catch (_: MissingResourceException) {
            false
        } catch (_: NullPointerException) {
            false
        }
    }
}
// ANZ <--
