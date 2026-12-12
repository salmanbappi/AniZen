package eu.kanade.presentation.more

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.ai.AiPreferences
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.NavItem
import eu.kanade.presentation.more.components.LocalMoreUseContainer
import eu.kanade.presentation.more.components.MoreItem
import eu.kanade.presentation.more.components.MoreSection
import eu.kanade.presentation.more.settings.screen.ai.AiAssistantScreen
import eu.kanade.presentation.more.settings.widget.SwitchPreferenceWidget
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.more.DownloadQueueState
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Help
import mihon.icons.materialsymbols.automirroredrounded.Label
import mihon.icons.materialsymbols.rounded.CloudOff
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Eyeglasses2
import mihon.icons.materialsymbols.rounded.Info
import mihon.icons.materialsymbols.rounded.QueryStats
import mihon.icons.materialsymbols.rounded.Settings
import mihon.icons.materialsymbols.rounded.Storage
import mihon.icons.materialsymbols.rounded.Terminal
import mihon.icons.materialsymbols.rounded.VideoSettings
import tachiyomi.core.common.Constants
import tachiyomi.i18n.MR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.ScrollbarLazyColumn
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
fun MoreScreen(
    downloadQueueStateProvider: () -> DownloadQueueState,
    downloadedOnly: Boolean,
    onDownloadedOnlyChange: (Boolean) -> Unit,
    incognitoMode: Boolean,
    onIncognitoModeChange: (Boolean) -> Unit,
    isFDroid: Boolean,
    hiddenTabs: List<NavItem>,
    onClickDownloadQueue: () -> Unit,
    onClickCategories: () -> Unit,
    onClickStats: () -> Unit,
    onClickLibraryUpdateErrors: () -> Unit,
    onClickDataAndStorage: () -> Unit,
    onClickPlayerSettings: () -> Unit,
    onClickSettings: () -> Unit,
    onClickAbout: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val navigator = LocalNavigator.currentOrThrow
    val scope = rememberCoroutineScope()
    val aiPreferences = remember { Injekt.get<AiPreferences>() }
    // ANZ -->
    val enableAi by aiPreferences.enableAi().collectAsState()
    val enableAiAssistant by aiPreferences.enableAiAssistant().collectAsState()
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val tachiStyle by uiPreferences.tachiStyle().collectAsState()
    val useContainer = !tachiStyle
    // ANZ <--

    Scaffold(
        topBar = {
            Column(
                modifier = Modifier.windowInsetsPadding(
                    WindowInsets.systemBars.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                    ),
                ),
            ) {
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { contentPadding ->
        // ANZ -->
        CompositionLocalProvider(LocalMoreUseContainer provides useContainer) {
            ScrollbarLazyColumn(
                modifier = Modifier.fillMaxSize().padding(contentPadding),
                // ANZ -->
                contentPadding = if (useContainer) PaddingValues(16.dp) else PaddingValues(0.dp),
                verticalArrangement = Arrangement.spacedBy(if (useContainer) 16.dp else 0.dp),
                // ANZ <--
            ) {
                item {
                    LogoHeader()
                }

                // ANZ -->
                if (!useContainer) {
                    item { HorizontalDivider() }
                }
                // ANZ <--

                item {
                    MoreSection(title = "Preferences", useContainer = useContainer) {
                        SwitchPreferenceWidget(
                            title = stringResource(MR.strings.label_downloaded_only),
                            subtitle = stringResource(MR.strings.downloaded_only_summary),
                            // ANZ -->
                            icon = MaterialSymbols.Rounded.CloudOff,
                            // ANZ <--
                            checked = downloadedOnly,
                            onCheckedChanged = onDownloadedOnlyChange,
                        )
                        SwitchPreferenceWidget(
                            title = stringResource(MR.strings.pref_incognito_mode),
                            subtitle = stringResource(MR.strings.pref_incognito_mode_summary),
                            // ANZ -->
                            icon = MaterialSymbols.Rounded.Eyeglasses2,
                            // ANZ <--
                            checked = incognitoMode,
                            onCheckedChanged = onIncognitoModeChange,
                        )
                    }
                }

                if (!useContainer) {
                    item { HorizontalDivider() }
                }

                item {
                    MoreSection(title = "Library", useContainer = useContainer) {
                        val downloadQueueState = downloadQueueStateProvider()
                        MoreItem(
                            title = stringResource(MR.strings.label_download_queue),
                            subtitle = when (downloadQueueState) {
                                DownloadQueueState.Stopped -> null
                                is DownloadQueueState.Paused -> {
                                    val pending = downloadQueueState.pending
                                    if (pending == 0) {
                                        stringResource(MR.strings.paused)
                                    } else {
                                        "${stringResource(MR.strings.paused)} • ${
                                            pluralStringResource(
                                                MR.plurals.download_queue_summary,
                                                count = pending,
                                                pending,
                                            )
                                        }"
                                    }
                                }
                                is DownloadQueueState.Downloading -> {
                                    val pending = downloadQueueState.pending
                                    pluralStringResource(
                                        MR.plurals.download_queue_summary,
                                        count = pending,
                                        pending,
                                    )
                                }
                            },
                            // ANZ -->
                            icon = MaterialSymbols.Rounded.Download,
                            // ANZ <--
                            onClick = onClickDownloadQueue,
                        )
                        MoreItem(
                            title = stringResource(MR.strings.general_categories),
                            // ANZ -->
                            icon = MaterialSymbols.AutoMirroredRounded.Label,
                            // ANZ <--
                            onClick = onClickCategories,
                        )
                        MoreItem(
                            title = stringResource(MR.strings.label_stats),
                            // ANZ -->
                            icon = MaterialSymbols.Rounded.QueryStats,
                            // ANZ <--
                            onClick = onClickStats,
                        )
                        MoreItem(
                            title = stringResource(SYMR.strings.option_label_library_update_errors),
                            // ANZ -->
                            icon = MaterialSymbols.Rounded.Info,
                            // ANZ <--
                            onClick = onClickLibraryUpdateErrors,
                        )
                        // ANZ -->
                        if (!useContainer) {
                            MoreItem(
                                title = stringResource(MR.strings.label_data_storage),
                                icon = MaterialSymbols.Rounded.Storage,
                                onClick = onClickDataAndStorage,
                            )
                        }
                        // ANZ <--
                    }
                }

                // ANZ -->
                if (enableAi && enableAiAssistant) {
                    if (!useContainer) {
                        item { HorizontalDivider() }
                    }
                    item {
                        MoreSection(title = "System", useContainer = useContainer) {
                            MoreItem(
                                title = "App Diagnostics",
                                subtitle = "Automated troubleshooting and AI insights",
                                icon = MaterialSymbols.Rounded.Terminal,
                                onClick = { navigator.push(AiAssistantScreen()) },
                            )
                        }
                    }
                }
                // ANZ <--

                if (!useContainer) {
                    item { HorizontalDivider() }
                }

                item {
                    MoreSection(title = "General", useContainer = useContainer) {
                        hiddenTabs.forEach { navItem ->
                            MoreItem(
                                title = stringResource(navItem.titleRes),
                                icon = navItem.iconVector,
                                iconPainter = if (navItem.iconVector == null) painterResource(navItem.staticIconRes) else null,
                                onClick = {
                                    scope.launch {
                                        val homeTab = when (navItem) {
                                            NavItem.LIBRARY -> HomeScreen.HomeTab.AnimeLib()
                                            NavItem.FEED -> HomeScreen.HomeTab.Feed
                                            NavItem.UPDATES -> HomeScreen.HomeTab.Updates
                                            NavItem.HISTORY -> HomeScreen.HomeTab.History
                                            NavItem.SCHEDULE -> HomeScreen.HomeTab.Schedule
                                            NavItem.BROWSE -> HomeScreen.HomeTab.Browse()
                                            NavItem.MORE -> HomeScreen.HomeTab.More(false)
                                        }
                                        HomeScreen.openTab(homeTab)
                                    }
                                },
                            )
                        }
                        // ANZ -->
                        if (useContainer) {
                            MoreItem(
                                title = stringResource(MR.strings.label_data_storage),
                                icon = MaterialSymbols.Rounded.Storage,
                                onClick = onClickDataAndStorage,
                            )
                        }
                        MoreItem(
                            title = stringResource(MR.strings.label_settings),
                            icon = MaterialSymbols.Rounded.Settings,
                            onClick = onClickSettings,
                        )
                        MoreItem(
                            title = stringResource(MR.strings.label_player_settings),
                            icon = MaterialSymbols.Rounded.VideoSettings,
                            onClick = onClickPlayerSettings,
                        )
                    }
                }

                if (!useContainer) {
                    item { HorizontalDivider() }
                }

                item {
                    MoreSection(title = "Support", useContainer = useContainer) {
                        MoreItem(
                            title = stringResource(MR.strings.pref_category_about),
                            icon = MaterialSymbols.Rounded.Info,
                            onClick = onClickAbout,
                        )
                        MoreItem(
                            title = stringResource(MR.strings.label_help),
                            icon = MaterialSymbols.AutoMirroredRounded.Help,
                            onClick = { uriHandler.openUri(Constants.URL_HELP) },
                        )
                        // ANZ <--
                    }
                }
            }
        }
    }
}
