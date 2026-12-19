package eu.kanade.presentation.more.settings.screen.player

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import eu.kanade.presentation.more.settings.screen.SettingsSearchScreen
import eu.kanade.presentation.more.settings.screen.player.custombutton.PlayerSettingsCustomButtonScreen
import eu.kanade.presentation.more.settings.screen.player.editor.PlayerSettingsEditorScreen
import eu.kanade.presentation.more.settings.screen.player.layout.PlayerSettingsLayoutMainScreen
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.presentation.util.LocalBackPress
import eu.kanade.presentation.util.Screen
import kotlinx.collections.immutable.persistentListOf
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Code
import mihon.icons.materialsymbols.rounded.EditNote
import mihon.icons.materialsymbols.rounded.Gesture
import mihon.icons.materialsymbols.rounded.Memory
import mihon.icons.materialsymbols.rounded.MusicNote
import mihon.icons.materialsymbols.rounded.PlayCircle
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.rounded.Subtitles
import mihon.icons.materialsymbols.rounded.Terminal
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import cafe.adriel.voyager.core.screen.Screen as VoyagerScreen

object PlayerSettingsMainScreen : Screen() {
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
        val containerColor = if (twoPane) getPalerSurface() else MaterialTheme.colorScheme.surface
        val topBarState = rememberTopAppBarState()
        // ANZ -->
        val uiPreferences = remember { Injekt.get<UiPreferences>() }
        val tachiStyle by uiPreferences.tachiStyle().collectAsState()
        val useContainer = !tachiStyle
        // ANZ <--

        Scaffold(
            topBarScrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(topBarState),
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(MR.strings.label_player_settings),
                    navigateUp = backPress::invoke,
                    actions = {
                        AppBarActions(
                            persistentListOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_search),
                                    icon = MaterialSymbols.Rounded.Search,
                                    onClick = { navigator.navigate(SettingsSearchScreen(true), twoPane) },
                                ),
                            ),
                        )
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
            containerColor = containerColor,
            content = { contentPadding ->
                val state = rememberLazyListState()
                val indexSelected = if (twoPane) {
                    items.indexOfFirst { it.screen::class == navigator.items.first()::class }
                        .also {
                            LaunchedEffect(Unit) {
                                state.animateScrollToItem(it)
                                if (it > 0) {
                                    // Lift scroll
                                    topBarState.contentOffset = topBarState.heightOffsetLimit
                                }
                            }
                        }
                } else {
                    null
                }

                // ANZ -->
                CompositionLocalProvider(LocalMoreUseContainer provides useContainer) {
                    LazyColumn(
                        state = state,
                        contentPadding = contentPadding,
                    ) {
                        itemsIndexed(
                            items = items,
                            key = { _, item -> item.hashCode() },
                        ) { index, item ->
                            val selected = indexSelected == index
                            var modifier: Modifier = Modifier
                            var contentColor = LocalContentColor.current
                            if (twoPane) {
                                modifier = Modifier
                                    .padding(horizontal = 8.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .then(
                                        if (selected) {
                                            Modifier.background(
                                                MaterialTheme.colorScheme.surfaceVariant,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )
                                if (selected) {
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            }
                            CompositionLocalProvider(LocalContentColor provides contentColor) {
                                TextPreferenceWidget(
                                    modifier = modifier,
                                    title = stringResource(item.titleRes),
                                    subtitle = item.formatSubtitle(),
                                    icon = item.icon,
                                    onPreferenceClick = { navigator.navigate(item.screen, twoPane) },
                                )
                            }
                        }
                    }
                }
                // ANZ <--
            },
        )
    }

    private fun Navigator.navigate(screen: VoyagerScreen, twoPane: Boolean) {
        if (lastItem.key == screen.key) return
        if (twoPane) replaceAll(screen) else push(screen)
    }

    private data class Item(
        val titleRes: StringResource,
        val subtitleRes: StringResource? = null,
        val formatSubtitle: @Composable () -> String? = { subtitleRes?.let { stringResource(it) } },
        val icon: ImageVector,
        val screen: VoyagerScreen,
    )

    private val items = listOf(
        Item(
            titleRes = MR.strings.pref_player_internal,
            subtitleRes = MR.strings.pref_player_internal_summary,
            // ANZ -->
            icon = MaterialSymbols.Rounded.PlayCircle,
            // ANZ <--
            screen = PlayerSettingsPlayerScreen,
        ),
        Item(
            titleRes = MR.strings.pref_player_layout,
            subtitleRes = MR.strings.pref_player_layout_summary,
            icon = Icons.Outlined.Dashboard,
            screen = PlayerSettingsLayoutMainScreen,
        ),
        Item(
            titleRes = MR.strings.pref_player_gestures,
            subtitleRes = MR.strings.pref_player_gestures_summary,
            icon = MaterialSymbols.Rounded.Gesture,
            screen = PlayerSettingsGesturesScreen,
        ),
        Item(
            titleRes = MR.strings.pref_player_decoder,
            subtitleRes = MR.strings.pref_player_decoder_summary,
            icon = MaterialSymbols.Rounded.Memory,
            screen = PlayerSettingsDecoderScreen,
        ),
        Item(
            titleRes = MR.strings.pref_player_subtitle,
            subtitleRes = MR.strings.pref_player_subtitle_summary,
            icon = MaterialSymbols.Rounded.Subtitles,
            screen = PlayerSettingsSubtitleScreen,
        ),
        Item(
            titleRes = MR.strings.pref_player_audio,
            subtitleRes = MR.strings.pref_player_audio_summary,
            // ANZ -->
            icon = MaterialSymbols.Rounded.MusicNote,
            // ANZ <--
            screen = PlayerSettingsAudioScreen,
        ),
        Item(
            titleRes = MR.strings.pref_player_custom_button,
            subtitleRes = MR.strings.pref_player_custom_button_summary,
            icon = MaterialSymbols.Rounded.Terminal,
            screen = PlayerSettingsCustomButtonScreen,
        ),
        Item(
            titleRes = MR.strings.pref_player_editor,
            subtitleRes = MR.strings.pref_player_editor_summary,
            icon = MaterialSymbols.Rounded.EditNote,
            screen = PlayerSettingsEditorScreen,
        ),
        Item(
            titleRes = MR.strings.pref_player_advanced,
            subtitleRes = MR.strings.pref_player_advanced_summary,
            icon = MaterialSymbols.Rounded.Code,
            screen = PlayerSettingsAdvancedScreen,
        ),
    )
}
