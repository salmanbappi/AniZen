package eu.kanade.presentation.more.settings.screen

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.more.components.LocalMoreUseContainer
import eu.kanade.presentation.more.components.MoreItem
import eu.kanade.presentation.more.components.MoreSection
import eu.kanade.presentation.more.settings.screen.NavigationSettingsScreen
import eu.kanade.presentation.more.settings.screen.about.AboutScreen
import eu.kanade.presentation.util.LocalBackPress
import eu.kanade.presentation.util.Screen
import kotlinx.collections.immutable.persistentListOf
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.CalendarMonth
import mihon.icons.materialsymbols.rounded.Code
import mihon.icons.materialsymbols.rounded.CollectionsBookmark
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Explore
import mihon.icons.materialsymbols.rounded.Info
import mihon.icons.materialsymbols.rounded.Link
import mihon.icons.materialsymbols.rounded.Palette
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.rounded.Security
import mihon.icons.materialsymbols.rounded.Storage
import mihon.icons.materialsymbols.rounded.Sync
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import cafe.adriel.voyager.core.screen.Screen as VoyagerScreen
import tachiyomi.presentation.core.util.collectAsState as collectAsStatePref

object SettingsMainScreen : Screen() {
    @Composable
    override fun Content() {
        Content(twoPane = false)
    }

    @Composable
    private fun getPalerSurface(): Color {
        val surface = MaterialTheme.colorScheme.surface
        val dark = isSystemInDarkTheme()
        return remember(surface, dark) {
            val arr = FloatArray(3)
            ColorUtils.colorToHSL(surface.toArgb(), arr)
            arr[2] = if (dark) {
                arr[2] - 0.05f
            } else {
                arr[2] + 0.02f
            }.coerceIn(0f, 1f)
            Color.hsl(arr[0], arr[1], arr[2])
        }
    }

    @Composable
    fun Content(twoPane: Boolean) {
        val navigator = LocalNavigator.currentOrThrow
        val backPress = LocalBackPress.currentOrThrow
        val containerColor = if (twoPane) getPalerSurface() else MaterialTheme.colorScheme.background
        val topBarState = rememberTopAppBarState()

        val groupedItems = remember {
            mapOf(
                "User Interface" to listOf(
                    // ANZ -->
                    Item(
                        titleRes = MR.strings.pref_category_appearance,
                        subtitleRes = MR.strings.pref_appearance_summary,
                        icon = MaterialSymbols.Rounded.Palette,
                        screen = SettingsAppearanceScreen,
                    ),
                    Item(
                        titleRes = MR.strings.pref_category_library,
                        subtitleRes = MR.strings.pref_library_summary,
                        icon = MaterialSymbols.Rounded.CollectionsBookmark,
                        screen = SettingsLibraryScreen,
                    ),
                ),
                "Core Features" to listOf(
                    Item(
                        titleRes = MR.strings.pref_category_schedule,
                        subtitleRes = MR.strings.pref_category_schedule_summary,
                        icon = MaterialSymbols.Rounded.CalendarMonth,
                        screen = SettingsScheduleScreen,
                    ),
                    Item(
                        titleRes = MR.strings.pref_category_downloads,
                        subtitleRes = MR.strings.pref_downloads_summary,
                        icon = MaterialSymbols.Rounded.Download,
                        screen = SettingsDownloadScreen,
                    ),
                    Item(
                        titleRes = MR.strings.pref_category_tracking,
                        subtitleRes = MR.strings.pref_tracking_summary,
                        icon = MaterialSymbols.Rounded.Sync,
                        screen = SettingsTrackingScreen,
                    ),
                    Item(
                        titleRes = MR.strings.pref_category_ai,
                        subtitleRes = MR.strings.pref_ai_summary,
                        icon = Icons.Default.AutoAwesome,
                        screen = SettingsAiScreen,
                    ),
                ),
                "Connections" to listOf(
                    Item(
                        titleRes = KMR.strings.pref_category_connections,
                        subtitleRes = KMR.strings.pref_connections_summary,
                        icon = MaterialSymbols.Rounded.Link,
                        screen = SettingsConnectionsScreen,
                    ),
                    Item(
                        titleRes = MR.strings.browse,
                        subtitleRes = MR.strings.pref_browse_summary,
                        icon = MaterialSymbols.Rounded.Explore,
                        screen = SettingsBrowseScreen,
                    ),
                ),
                "System" to listOf(
                    Item(
                        titleRes = MR.strings.label_data_storage,
                        subtitleRes = MR.strings.pref_backup_summary,
                        icon = MaterialSymbols.Rounded.Storage,
                        screen = SettingsDataScreen,
                    ),
                    Item(
                        titleRes = MR.strings.pref_category_security,
                        subtitleRes = MR.strings.pref_security_summary,
                        icon = MaterialSymbols.Rounded.Security,
                        screen = SettingsSecurityScreen,
                    ),
                    Item(
                        titleRes = MR.strings.pref_category_advanced,
                        subtitleRes = MR.strings.pref_advanced_summary,
                        icon = MaterialSymbols.Rounded.Code,
                        screen = SettingsAdvancedScreen,
                    ),
                ),
                "About" to listOf(
                    Item(
                        titleRes = MR.strings.pref_category_about,
                        formatSubtitle = {
                            "${stringResource(MR.strings.app_name)} ${AboutScreen.getVersionName(
                                withBuildDate = false,
                            )}"
                        },
                        icon = MaterialSymbols.Rounded.Info,
                        screen = AboutScreen,
                    ),
                    // ANZ <--
                ),
            )
        }

        val uiPreferences = remember { Injekt.get<UiPreferences>() }
        val hazeEnabled by uiPreferences.hazeEnabled().collectAsStatePref()
        // ANZ -->
        val tachiStyle by uiPreferences.tachiStyle().collectAsStatePref()
        val useContainer = !tachiStyle
        // ANZ <--

        Scaffold(
            topBarScrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(topBarState),
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(MR.strings.label_settings),
                    navigateUp = backPress::invoke,
                    actions = {
                        AppBarActions(
                            persistentListOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_search),
                                    // ANZ -->
                                    icon = MaterialSymbols.Rounded.Search,
                                    // ANZ <--
                                    onClick = { navigator.navigate(SettingsSearchScreen(), twoPane) },
                                ),
                            ),
                        )
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
            containerColor = containerColor,
            hazeEnabled = hazeEnabled,
            content = { contentPadding ->
                val state = rememberLazyListState()

                // ANZ -->
                CompositionLocalProvider(LocalMoreUseContainer provides useContainer) {
                    LazyColumn(
                        state = state,
                        // ANZ -->
                        contentPadding = if (useContainer) PaddingValues(16.dp) else contentPadding,
                        modifier = if (useContainer) {
                            Modifier.padding(top = contentPadding.calculateTopPadding())
                        } else {
                            Modifier
                        },
                        verticalArrangement = Arrangement.spacedBy(if (useContainer) 16.dp else 0.dp),
                        // ANZ <--
                    ) {
                        // ANZ -->
                        if (useContainer) {
                            groupedItems.forEach { (category, items) ->
                                item(key = "settings-category-$category") {
                                    MoreSection(title = category) {
                                        items.forEach { item ->
                                            val onClick = remember(item.screen, twoPane, navigator) {
                                                { navigator.navigate(item.screen, twoPane) }
                                            }
                                            MoreItem(
                                                title = stringResource(item.titleRes),
                                                subtitle = item.formatSubtitle(),
                                                icon = item.icon,
                                                onClick = onClick,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            groupedItems.values.flatten().forEach { item ->
                                item(key = "settings-item-${item.titleRes}") {
                                    val onClick = remember(item.screen, twoPane, navigator) {
                                        { navigator.navigate(item.screen, twoPane) }
                                    }
                                    MoreItem(
                                        title = stringResource(item.titleRes),
                                        subtitle = item.formatSubtitle(),
                                        icon = item.icon,
                                        onClick = onClick,
                                    )
                                }
                            }
                        }
                        // ANZ <--
                    }
                }
            },
        )
    }

    private fun Navigator.navigate(screen: VoyagerScreen, twoPane: Boolean) {
        if (lastItem.key == screen.key) return
        if (twoPane) replace(screen) else push(screen)
    }

    @androidx.compose.runtime.Immutable
    data class Item(
        val titleRes: StringResource,
        val subtitleRes: StringResource? = null,
        val formatSubtitle: @Composable () -> String? = { subtitleRes?.let { stringResource(it) } },
        val icon: ImageVector,
        val screen: VoyagerScreen,
    )
}
