package eu.kanade.presentation.more.settings.screen

import android.app.Activity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.materialkolor.PaletteStyle
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.StartScreen
import eu.kanade.domain.ui.model.TabletUiMode
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.domain.ui.model.setAppCompatDelegateThemeMode
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.appearance.AppCustomThemeColorPickerScreen
import eu.kanade.presentation.more.settings.screen.appearance.AppLanguageScreen
import eu.kanade.presentation.more.settings.widget.AppThemeModePreferenceWidget
import eu.kanade.presentation.more.settings.widget.AppThemePreferenceWidget
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableMap
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.LocalDate

object SettingsAppearanceScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_category_appearance

    @Composable
    override fun getPreferences(): List<Preference> {
        val uiPreferences = remember { Injekt.get<UiPreferences>() }

        return listOf(
            getThemeGroup(uiPreferences = uiPreferences),
            // ANZ -->
            getAnimeInfoGroup(uiPreferences = uiPreferences),
            getDisplayGroup(uiPreferences = uiPreferences),
            getTimestampGroup(uiPreferences = uiPreferences),
            // ANZ <--
        )
    }

    @Composable
    @Suppress("SpreadOperator")
    private fun getThemeGroup(
        uiPreferences: UiPreferences,
    ): Preference.PreferenceGroup {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow

        val themeModePref = uiPreferences.themeMode()
        val themeMode by themeModePref.collectAsState()

        val appThemePref = uiPreferences.appTheme()
        val appTheme by appThemePref.collectAsState()

        val amoledPref = uiPreferences.themeDarkAmoled()
        val amoled by amoledPref.collectAsState()

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_category_theme),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.CustomPreference(
                    title = stringResource(MR.strings.pref_app_theme),
                ) {
                    Column {
                        AppThemeModePreferenceWidget(
                            value = themeMode,
                            onItemClick = {
                                themeModePref.set(it)
                                setAppCompatDelegateThemeMode(it)
                            },
                        )

                        AppThemePreferenceWidget(
                            value = appTheme,
                            amoled = amoled,
                            onItemClick = { appThemePref.set(it) },
                        )
                    }
                },
                // ANZ -->
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(KMR.strings.pref_custom_color),
                    subtitle = stringResource(KMR.strings.custom_color_description),
                    enabled = appTheme == AppTheme.CUSTOM,
                    onClick = { navigator.push(AppCustomThemeColorPickerScreen()) },
                ),
                Preference.PreferenceItem.ListPreference(
                    pref = uiPreferences.customThemeStyle(),
                    // ANZ -->
                    entries = paletteStyleEntries(),
                    // ANZ <--
                    title = stringResource(KMR.strings.pref_custom_theme_style),
                    enabled = appTheme == AppTheme.CUSTOM,
                    onValueChanged = {
                        (context as? Activity)?.let { ActivityCompat.recreate(it) }
                        true
                    },
                ),
                // ANZ <--
                Preference.PreferenceItem.SwitchPreference(
                    pref = amoledPref,
                    title = stringResource(MR.strings.pref_dark_theme_pure_black),
                    enabled = themeMode != ThemeMode.LIGHT,
                    onValueChanged = {
                        (context as? Activity)?.let { ActivityCompat.recreate(it) }
                        true
                    },
                ),
            ),
        )
    }

    // ANZ -->
    @Composable
    private fun paletteStyleEntries() = PaletteStyle.entries
        .associateWith {
            when (it) {
                PaletteStyle.TonalSpot ->
                    stringResource(KMR.strings.pref_theme_cover_based_style_tonalspot)
                PaletteStyle.Neutral ->
                    stringResource(KMR.strings.pref_theme_cover_based_style_neutral)
                PaletteStyle.Vibrant ->
                    stringResource(KMR.strings.pref_theme_cover_based_style_vibrant)
                PaletteStyle.Expressive ->
                    stringResource(KMR.strings.pref_theme_cover_based_style_expressive)
                PaletteStyle.Rainbow ->
                    stringResource(KMR.strings.pref_theme_cover_based_style_rainbow)
                PaletteStyle.FruitSalad ->
                    stringResource(KMR.strings.pref_theme_cover_based_style_fruitsalad)
                PaletteStyle.Monochrome ->
                    stringResource(KMR.strings.pref_theme_cover_based_style_monochrome)
                PaletteStyle.Fidelity ->
                    stringResource(KMR.strings.pref_theme_cover_based_style_fidelity)
                PaletteStyle.Content ->
                    stringResource(KMR.strings.pref_theme_cover_based_style_content)
            }
        }
        .toImmutableMap()

    @Composable
    private fun getAnimeInfoGroup(
        uiPreferences: UiPreferences,
    ): Preference.PreferenceGroup {
        val dynamicAnimeTheme by uiPreferences.dynamicAnimeTheme().collectAsState()

        return Preference.PreferenceGroup(
            title = stringResource(AMR.strings.pref_anime_info),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.dynamicAnimeTheme(),
                    title = stringResource(KMR.strings.pref_theme_cover_based),
                ),
                Preference.PreferenceItem.ListPreference(
                    pref = uiPreferences.themeCoverBasedStyle(),
                    entries = paletteStyleEntries(),
                    title = stringResource(KMR.strings.pref_theme_cover_based_style),
                    enabled = dynamicAnimeTheme,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.usePanoramaCoverAnimeInfo(),
                    title = stringResource(AMR.strings.pref_panorama_cover_anime_info),
                    subtitle = stringResource(AMR.strings.pref_panorama_cover_anime_info_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.topAlignCover(),
                    title = stringResource(KMR.strings.pref_top_align_cover),
                    subtitle = stringResource(AMR.strings.pref_top_align_cover_summary_anime),
                ),
            ),
        )
    }

    @Composable
    private fun getDisplayGroup(
        uiPreferences: UiPreferences,
    ): Preference.PreferenceGroup {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val dynamicAnimeTheme by uiPreferences.dynamicAnimeTheme().collectAsState()

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_category_display),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.pref_app_language),
                    onClick = { navigator.push(AppLanguageScreen()) },
                ),
                Preference.PreferenceItem.ListPreference(
                    pref = uiPreferences.tabletUiMode(),
                    title = stringResource(MR.strings.pref_tablet_ui_mode),
                    entries = TabletUiMode.entries
                        .associateWith { stringResource(it.titleRes) }
                        .toImmutableMap(),
                    onValueChanged = {
                        context.toast(MR.strings.requires_app_restart)
                        true
                    },
                ),
                Preference.PreferenceItem.ListPreference(
                    pref = uiPreferences.startScreen(),
                    title = stringResource(MR.strings.pref_start_screen),
                    entries = StartScreen.entries
                        .associateWith { it.titleRes }
                        .mapValues { stringResource(it.value) }
                        .toImmutableMap(),
                    onValueChanged = {
                        context.toast(MR.strings.requires_app_restart)
                        true
                    },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.pref_bottom_nav_settings),
                    onClick = { navigator.push(NavigationSettingsScreen(null)) },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.panoramaCover(),
                    title = stringResource(MR.strings.pref_panorama_cover),
                    subtitle = stringResource(MR.strings.pref_panorama_cover_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.dynamicPlayerTheme(),
                    title = "Dynamic Player Theme",
                    subtitle = "Adapts player colors to the current anime cover",
                    enabled = dynamicAnimeTheme,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.tachiStyle(),
                    title = "Tachi Style",
                    subtitle = "Classic Tachiyomi/Anikku flat layout without card containers",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.showRelatedAnime(),
                    title = "Show related anime",
                    subtitle = "Display prequel and sequel cards on the anime page",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.showCast(),
                    title = "Show characters & cast",
                    subtitle = "Display character and voice actor cards on the anime page",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.showComments(),
                    title = "Show comments",
                    subtitle = "Display the comments button on the anime page",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.imagesInDescription(),
                    title = stringResource(AMR.strings.pref_render_images_description),
                ),
            ),
        )
    }

    @Composable
    private fun getTimestampGroup(
        uiPreferences: UiPreferences,
    ): Preference.PreferenceGroup {
        val now = remember { LocalDate.now() }

        val dateFormat by uiPreferences.dateFormat().collectAsState()
        val formattedNow = remember(dateFormat) {
            UiPreferences.dateFormat(dateFormat).format(now)
        }

        return Preference.PreferenceGroup(
            title = stringResource(AMR.strings.pref_category_timestamps),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.ListPreference(
                    pref = uiPreferences.dateFormat(),
                    title = stringResource(MR.strings.pref_date_format),
                    entries = DateFormats
                        .associateWith {
                            val formattedDate = UiPreferences.dateFormat(it).format(now)
                            "${it.ifEmpty { stringResource(MR.strings.label_default) }} ($formattedDate)"
                        }
                        .toImmutableMap(),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    pref = uiPreferences.relativeTime(),
                    title = stringResource(MR.strings.pref_relative_format),
                    subtitle = stringResource(
                        MR.strings.pref_relative_format_summary,
                        stringResource(MR.strings.relative_time_today),
                        formattedNow,
                    ),
                ),
            ),
        )
    }
    // ANZ <--
}

private val DateFormats = listOf(
    "", // Default
    "MM/dd/yy",
    "dd/MM/yy",
    "yyyy-MM-dd",
    "dd MMM yyyy",
    "MMM dd, yyyy",
)
