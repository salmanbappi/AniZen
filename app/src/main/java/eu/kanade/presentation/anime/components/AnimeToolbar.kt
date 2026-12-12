package eu.kanade.presentation.anime.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.anime.DownloadAction
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.DownloadDropdownMenu
import eu.kanade.presentation.components.UpIcon
import kotlinx.collections.immutable.persistentListOf
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Label
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.DeleteSweep
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Edit
<<<<<<< Updated upstream
=======
import mihon.icons.materialsymbols.rounded.EditNote
>>>>>>> Stashed changes
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.icons.materialsymbols.rounded.FlipToBack
import mihon.icons.materialsymbols.rounded.Folder
import mihon.icons.materialsymbols.rounded.HeartPlus
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.SelectAll
import mihon.icons.materialsymbols.rounded.Settings
import mihon.icons.materialsymbols.rounded.Share
import mihon.icons.materialsymbols.rounded.SwapCalls
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.theme.active

@Composable
fun AnimeToolbar(
    title: String,
    titleAlphaProvider: () -> Float,
    hasFilters: Boolean,
    onBackClicked: () -> Unit,
    onClickFilter: () -> Unit,
    onClickShare: (() -> Unit)?,
    onClickDownload: ((DownloadAction) -> Unit)?,
    onClickEditCategory: (() -> Unit)?,
    onClickRefresh: () -> Unit,
    onClickMigrate: (() -> Unit)?,
    onClickEditNotes: () -> Unit,
    onClickSettings: (() -> Unit)?,
    onClickSuggestions: (() -> Unit)?,
    // SY -->
    onClickEditInfo: (() -> Unit)?,
    onClickClearAnime: (() -> Unit)?,
    onClickOpenAnimeFolder: (() -> Unit)?,
    onClickMerge: (() -> Unit)?,
    // SY <--
    // Anime only
    changeAnimeSkipIntro: (() -> Unit)?,
    // For action mode
    actionModeCounter: Int,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundAlphaProvider: () -> Float = titleAlphaProvider,
) {
    val statusBarPadding = WindowInsets.systemBars.only(WindowInsetsSides.Top).asPaddingValues()
    val topPadding = statusBarPadding.calculateTopPadding()
    var stableTopPadding by remember { mutableStateOf(0.dp) }
    if (topPadding > 0.dp && stableTopPadding == 0.dp) {
        stableTopPadding = topPadding
    }

    // Capture the surface color during composition; alpha is applied during draw only.
    val bgColor = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp)
    Column(
        modifier = modifier
            .drawBehind {
                // drawBehind reads backgroundAlphaProvider() in the draw phase — not
                // composition — so the Column is NOT recomposed on every animation frame
                // of the transparent-to-solid toolbar transition. Only the background
                // fades; toolbar icons and content remain fully visible at all times.
                drawRect(color = bgColor.copy(alpha = backgroundAlphaProvider()))
            }
            .padding(top = stableTopPadding),
    ) {
        val isActionMode = actionModeCounter > 0
        TopAppBar(
            title = {
                Text(
                    text = if (isActionMode) actionModeCounter.toString() else title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer {
                        alpha = if (isActionMode) 1f else titleAlphaProvider()
                    },
                )
            },
            navigationIcon = {
                IconButton(onClick = onBackClicked) {
                    // ANZ -->
                    UpIcon(navigationIcon = MaterialSymbols.Rounded.Close.takeIf { isActionMode })
                    // ANZ <--
                }
            },
            actions = {
                if (isActionMode) {
                    AppBarActions(
                        persistentListOf(
                            AppBar.Action(
                                title = stringResource(MR.strings.action_select_all),
                                // ANZ -->
                                icon = MaterialSymbols.Rounded.SelectAll,
                                // ANZ <--
                                onClick = onSelectAll,
                            ),
                            AppBar.Action(
                                title = stringResource(MR.strings.action_select_inverse),
                                // ANZ -->
                                icon = MaterialSymbols.Rounded.FlipToBack,
                                // ANZ <--
                                onClick = onInvertSelection,
                            ),
                        ),
                    )
                } else {
                    var downloadExpanded by remember { mutableStateOf(false) }
                    if (onClickDownload != null) {
                        val onDismissRequest = { downloadExpanded = false }
                        DownloadDropdownMenu(
                            expanded = downloadExpanded,
                            onDismissRequest = onDismissRequest,
                            onDownloadClicked = onClickDownload,
                        )
                    }

                    val filterTint = if (hasFilters) MaterialTheme.colorScheme.active else LocalContentColor.current
                    AppBarActions(
                        actions = persistentListOf<AppBar.AppBarAction>().builder()
                            .apply {
                                if (onClickDownload != null) {
                                    add(
                                        AppBar.Action(
                                            title = stringResource(MR.strings.manga_download),
                                            // ANZ -->
                                            icon = MaterialSymbols.Rounded.Download,
                                            // ANZ <--
                                            onClick = { downloadExpanded = !downloadExpanded },
                                        ),
                                    )
                                }
                                add(
                                    AppBar.Action(
                                        title = stringResource(MR.strings.action_filter),
                                        // ANZ -->
                                        icon = MaterialSymbols.Rounded.FilterList,
                                        // ANZ <--
                                        iconTint = filterTint,
                                        onClick = onClickFilter,
                                    ),
                                )
                                if (onClickRefresh != null) {
                                    add(
                                        AppBar.OverflowAction(
                                            title = stringResource(MR.strings.action_webview_refresh),
                                            onClick = onClickRefresh,
                                            // ANZ -->
                                            icon = MaterialSymbols.Rounded.Refresh,
                                            // ANZ <--
                                        ),
                                    )
                                }
                                if (onClickEditCategory != null) {
                                    add(
                                        AppBar.OverflowAction(
                                            title = stringResource(MR.strings.action_edit_categories),
                                            onClick = onClickEditCategory,
                                            // ANZ -->
                                            icon = MaterialSymbols.AutoMirroredRounded.Label,
                                            // ANZ <--
                                        ),
                                    )
                                }
                                if (onClickMigrate != null) {
                                    add(
                                        AppBar.OverflowAction(
                                            title = stringResource(MR.strings.action_migrate),
                                            onClick = onClickMigrate,
                                            // ANZ -->
                                            icon = MaterialSymbols.Rounded.SwapCalls,
                                            // ANZ <--
                                        ),
                                    )
                                }
                                if (onClickShare != null) {
                                    add(
                                        AppBar.OverflowAction(
                                            title = stringResource(MR.strings.action_share),
                                            onClick = onClickShare,
                                            // ANZ -->
                                            icon = MaterialSymbols.Rounded.Share,
                                            // ANZ <--
                                        ),
                                    )
                                }
                                // ANZ -->
                                add(AppBar.OverflowSeparator)
                                // ANZ <--
                                add(
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.action_edit_notes),
                                        onClick = onClickEditNotes,
                                        // ANZ -->
                                        icon = MaterialSymbols.Rounded.EditNote,
                                        // ANZ <--
                                    ),
                                )
                                // SY -->
                                if (onClickMerge != null) {
                                    add(
                                        AppBar.OverflowAction(
                                            title = stringResource(MR.strings.merge_settings),
                                            onClick = onClickMerge,
                                            // ANZ -->
                                            icon = Icons.AutoMirrored.Outlined.CallMerge,
                                            // ANZ <--
                                        ),
                                    )
                                }
                                if (onClickEditInfo != null) {
                                    add(
                                        AppBar.OverflowAction(
                                            title = stringResource(MR.strings.action_edit_info),
                                            onClick = onClickEditInfo,
                                            // ANZ -->
                                            icon = MaterialSymbols.Rounded.Edit,
                                            // ANZ <--
                                        ),
                                    )
                                }
                                if (onClickOpenAnimeFolder != null) {
                                    add(
                                        AppBar.OverflowAction(
                                            title = stringResource(KMR.strings.action_open_folder),
                                            onClick = onClickOpenAnimeFolder,
                                            // ANZ -->
                                            icon = MaterialSymbols.Rounded.Folder,
                                            // ANZ <--
                                        ),
                                    )
                                }
                                if (onClickClearAnime != null) {
                                    add(
                                        AppBar.OverflowAction(
                                            title = stringResource(MR.strings.action_clear_anime),
                                            onClick = onClickClearAnime,
                                            // ANZ -->
                                            icon = MaterialSymbols.Rounded.DeleteSweep,
                                            // ANZ <--
                                        ),
                                    )
                                }
                                if (onClickSuggestions != null) {
                                    add(
                                        AppBar.OverflowAction(
                                            // ANZ -->
                                            title = stringResource(AMR.strings.action_recommendations),
                                            // ANZ <--
                                            onClick = onClickSuggestions,
                                            // ANZ -->
                                            icon = MaterialSymbols.Rounded.HeartPlus,
                                            // ANZ <--
                                        ),
                                    )
                                }
                                if (onClickSettings != null) {
                                    // ANZ -->
                                    add(AppBar.OverflowSeparator)
                                    // ANZ <--
                                    add(
                                        AppBar.OverflowAction(
                                            title = stringResource(MR.strings.settings),
                                            onClick = onClickSettings,
                                            // ANZ -->
                                            icon = MaterialSymbols.Rounded.Settings,
                                            // ANZ <--
                                        ),
                                    )
                                }
                                // SY <--
                            }
                            .build(),
                    )
                }
            },
            windowInsets = WindowInsets(0, 0, 0, 0),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
            ),
        )
    }
}
