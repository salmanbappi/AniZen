package eu.kanade.presentation.more.settings.screen.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Locale
import java.util.MissingResourceException

// ANZ -->
internal fun findInvalidLanguageCode(pref: String): String? {
    val langs = pref.split(",").map(String::trim).filter(String::isNotEmpty)
    for (lang in langs) {
        try {
            val locale = Locale(lang)
            if (locale.isO3Language == locale.language &&
                locale.language == locale.getDisplayName(Locale.ENGLISH)
            ) {
                return lang
            }
        } catch (_: MissingResourceException) {
            return lang
        }
    }
    return null
}
// ANZ <--

object PlayerSettingsSubtitleScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_player_subtitle

    @Composable
    override fun getPreferences(): List<Preference> {
        val subtitlePreferences = remember { Injekt.get<SubtitlePreferences>() }

        val langPref = subtitlePreferences.preferredSubLanguages()
        val whitelist = subtitlePreferences.subtitleWhitelist()
        val blacklist = subtitlePreferences.subtitleBlacklist()
        val disableAutoSubtitles = subtitlePreferences.disableAutoSubtitles()
        // ANZ -->
        val blackBars = subtitlePreferences.subtitleBlackBars()
        val systemFonts = subtitlePreferences.subtitleSystemFonts()
        val invalidLangFormat = stringResource(AMR.strings.pref_player_subtitle_invalid_lang)
        // ANZ <--

        return listOf(
            Preference.PreferenceItem.SwitchPreference(
                pref = disableAutoSubtitles,
                title = stringResource(MR.strings.pref_disable_auto_subtitles),
                subtitle = stringResource(MR.strings.pref_disable_auto_subtitles_summary),
            ),
            Preference.PreferenceItem.EditTextInfoPreference(
                pref = langPref,
                title = stringResource(MR.strings.pref_player_subtitle_lang),
                dialogSubtitle = stringResource(MR.strings.pref_player_subtitle_lang_info),
                // ANZ -->
                validate = { findInvalidLanguageCode(it) == null },
                errorMessage = { pref ->
                    findInvalidLanguageCode(pref)?.let { invalidLangFormat.format(it) }.orEmpty()
                },
                // ANZ <--
            ),
            Preference.PreferenceItem.EditTextInfoPreference(
                pref = whitelist,
                title = stringResource(MR.strings.pref_player_subtitle_whitelist),
                dialogSubtitle = stringResource(MR.strings.pref_player_subtitle_whitelist_info),
            ),
            Preference.PreferenceItem.EditTextInfoPreference(
                pref = blacklist,
                title = stringResource(MR.strings.pref_player_subtitle_blacklist),
                dialogSubtitle = stringResource(MR.strings.pref_player_subtitle_blacklist_info),
            ),
            // ANZ -->
            Preference.PreferenceItem.SwitchPreference(
                pref = blackBars,
                title = stringResource(AMR.strings.player_pref_subtitle_black_bars),
                subtitle = stringResource(AMR.strings.player_pref_subtitle_black_bars_summary),
            ),
            Preference.PreferenceItem.SwitchPreference(
                pref = systemFonts,
                title = stringResource(AMR.strings.player_pref_subtitle_system_fonts),
            ),
            // ANZ <--
        )
    }
}
