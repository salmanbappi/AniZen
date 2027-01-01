package eu.kanade.presentation.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.browse.components.BaseBrowseItem
import eu.kanade.presentation.browse.components.ExtensionIcon
import eu.kanade.presentation.browse.components.ExtensionPill
import eu.kanade.presentation.browse.components.label
import eu.kanade.presentation.components.WarningBanner
import eu.kanade.presentation.more.settings.screen.browse.ExtensionReposScreen
import eu.kanade.presentation.util.animateItemFastScroll
import eu.kanade.presentation.util.rememberRequestPackageInstallsPermissionState
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.ui.browse.extension.ExtensionUiModel
import eu.kanade.tachiyomi.ui.browse.extension.ExtensionsScreenModel
import eu.kanade.tachiyomi.util.system.LocaleHelper
import eu.kanade.tachiyomi.util.system.launchRequestPackageInstallsPermission
import kotlinx.collections.immutable.persistentListOf
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Settings
import mihon.icons.materialsymbols.rounded.VerifiedUser
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.icons.CustomIcons
import tachiyomi.presentation.core.icons.Magnet
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.theme.header
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.plus
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// ANZ -->
private val topContainerShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
private val bottomContainerShape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
private val fullContainerShape = RoundedCornerShape(16.dp)
private val middleContainerShape = androidx.compose.ui.graphics.RectangleShape // ANZ
// ANZ <--

@Composable
fun ExtensionScreen(
    state: ExtensionsScreenModel.State,
    contentPadding: PaddingValues,
    searchQuery: String?,
    onLongClickItem: (Extension) -> Unit,
    onClickItemCancel: (Extension) -> Unit,
    onOpenWebView: (Extension.Available) -> Unit,
    onInstallExtension: (Extension.Available) -> Unit,
    onUninstallExtension: (Extension) -> Unit,
    onUpdateExtension: (Extension.Installed) -> Unit,
    onTrustExtension: (Extension.Untrusted) -> Unit,
    onOpenExtension: (Extension.Installed) -> Unit,
    onClickUpdateAll: () -> Unit,
    onRefresh: () -> Unit,
) {
    val navigator = LocalNavigator.currentOrThrow
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    // ANZ -->
    val tachiStyle by uiPreferences.tachiStyle().collectAsState()
    val useContainer = !tachiStyle
    // ANZ <--

    PullRefresh(
        refreshing = state.isRefreshing,
        onRefresh = onRefresh,
        enabled = !state.isLoading,
    ) {
        when {
            state.isLoading -> LoadingScreen(Modifier.padding(contentPadding))
            state.isEmpty -> {
                val msg = if (!searchQuery.isNullOrEmpty()) {
                    MR.strings.no_results_found
                } else {
                    MR.strings.empty_screen
                }
                EmptyScreen(
                    stringRes = msg,
                    modifier = Modifier.padding(contentPadding),
                    actions = persistentListOf(
                        EmptyScreenAction(
                            // ANZ -->
                            stringRes = AMR.strings.label_extension_stores,
                            // ANZ <--
                            icon = MaterialSymbols.Rounded.Settings,
                            onClick = { navigator.push(ExtensionReposScreen()) },
                        ),
                    ),
                )
            }
            else -> {
                ExtensionContent(
                    state = state,
                    contentPadding = contentPadding,
                    onLongClickItem = onLongClickItem,
                    onClickItemCancel = onClickItemCancel,
                    onOpenWebView = onOpenWebView,
                    onInstallExtension = onInstallExtension,
                    onUninstallExtension = onUninstallExtension,
                    onUpdateExtension = onUpdateExtension,
                    onTrustExtension = onTrustExtension,
                    onOpenExtension = onOpenExtension,
                    onClickUpdateAll = onClickUpdateAll,
                    useContainer = useContainer,
                )
            }
        }
    }
}

@Composable
private fun ExtensionContent(
    state: ExtensionsScreenModel.State,
    contentPadding: PaddingValues,
    onLongClickItem: (Extension) -> Unit,
    onClickItemCancel: (Extension) -> Unit,
    onOpenWebView: (Extension.Available) -> Unit,
    onInstallExtension: (Extension.Available) -> Unit,
    onUninstallExtension: (Extension) -> Unit,
    onUpdateExtension: (Extension.Installed) -> Unit,
    onTrustExtension: (Extension.Untrusted) -> Unit,
    onOpenExtension: (Extension.Installed) -> Unit,
    onClickUpdateAll: () -> Unit,
    useContainer: Boolean,
) {
    val context = LocalContext.current
    var trustState by remember { mutableStateOf<Extension.Untrusted?>(null) }
    val installGranted = rememberRequestPackageInstallsPermissionState(initialValue = true)

    val handleItemClick: (Extension) -> Unit = remember(onInstallExtension, onOpenExtension) {
        { ext ->
            when (ext) {
                is Extension.Available -> onInstallExtension(ext)
                is Extension.Installed -> onOpenExtension(ext)
                is Extension.Untrusted -> {
                    trustState = ext
                }
            }
        }
    }
    val handleItemSecondaryAction: (Extension) -> Unit = remember(onOpenWebView, onOpenExtension) {
        { ext ->
            when (ext) {
                is Extension.Available -> onOpenWebView(ext)
                is Extension.Installed -> onOpenExtension(ext)
                else -> {}
            }
        }
    }
    val handleItemAction: (Extension) -> Unit = remember(onInstallExtension, onUpdateExtension, onOpenExtension) {
        { ext ->
            when (ext) {
                is Extension.Available -> onInstallExtension(ext)
                is Extension.Installed -> {
                    if (ext.hasUpdate) {
                        onUpdateExtension(ext)
                    } else {
                        onOpenExtension(ext)
                    }
                }
                is Extension.Untrusted -> {
                    trustState = ext
                }
            }
        }
    }

    FastScrollLazyColumn(
        contentPadding = PaddingValues(
            start = contentPadding.calculateStartPadding(LocalLayoutDirection.current),
            end = contentPadding.calculateEndPadding(LocalLayoutDirection.current),
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 8.dp,
        ),
    ) {
        if (!installGranted && state.installer?.requiresSystemPermission == true) {
            item(key = "extension-permissions-warning") {
                WarningBanner(
                    textRes = MR.strings.ext_permission_install_apps_warning,
                    modifier = Modifier.clickable {
                        context.launchRequestPackageInstallsPermission()
                    },
                )
            }
        }

        // ANZ -->
        val usedItemKeys = HashSet<String>()
        // ANZ <--

        state.items.forEach { (header, items) ->
            item(
                contentType = "header",
                key = "extensionHeader-${header.hashCode()}",
            ) {
                when (header) {
                    is ExtensionUiModel.Header.Resource -> {
                        val action: @Composable RowScope.() -> Unit =
                            if (header.textRes == MR.strings.ext_updates_pending) {
                                {
                                    Button(onClick = { onClickUpdateAll() }) {
                                        Text(
                                            text = stringResource(MR.strings.ext_update_all),
                                            style = LocalTextStyle.current.copy(
                                                color = MaterialTheme.colorScheme.onPrimary,
                                            ),
                                        )
                                    }
                                }
                            } else {
                                {}
                            }
                        ExtensionHeader(
                            textRes = header.textRes,
                            // KMK -->
                            modifier = Modifier
                                .padding(end = MaterialTheme.padding.small)
                                .animateItemFastScroll(),
                            // KMK <--
                            action = action,
                        )
                    }
                    is ExtensionUiModel.Header.Text -> {
                        ExtensionHeader(
                            text = header.text,
                            // KMK -->
                            modifier = Modifier.animateItemFastScroll(),
                            // KMK <--
                        )
                    }
                }
            }

            // ANZ -->
            val itemKeys = items.map { item ->
                val baseKey = when (val ext = item.extension) {
                    is Extension.Untrusted -> "extension-untrusted-${ext.pkgName}"
                    is Extension.Installed -> "extension-installed-${ext.pkgName}"
                    is Extension.Available -> {
                        "extension-available-${ext.pkgName}-${ext.versionCode}-" +
                            "${ext.repoUrl}-${ext.signingKeyFingerprint}"
                    }
                }
                if (usedItemKeys.add(baseKey)) {
                    baseKey
                } else {
                    var suffix = 1
                    while (!usedItemKeys.add("$baseKey-#$suffix")) {
                        suffix++
                    }
                    "$baseKey-#$suffix"
                }
            }
            // ANZ <--

            itemsIndexed(
                items = items,
                // ANZ -->
                key = { index, _ -> itemKeys[index] },
                // ANZ <--
                contentType = { _, _ -> "extension_item" },
            ) { index, item ->
                val itemModifier = if (useContainer) {
                    val isFirst = index == 0
                    val isLast = index == items.lastIndex
                    val containerShape = when {
                        isFirst && isLast -> fullContainerShape
                        isFirst -> topContainerShape
                        isLast -> bottomContainerShape
                        else -> middleContainerShape
                    }
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .background(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = containerShape,
                        )
                } else {
                    Modifier
                } // ANZ
                ExtensionItem(
                    modifier = itemModifier.animateItemFastScroll(),
                    item = item,
                    onClickItem = handleItemClick,
                    onLongClickItem = onLongClickItem,
                    onClickItemSecondaryAction = handleItemSecondaryAction,
                    onClickItemCancel = onClickItemCancel,
                    onClickItemAction = handleItemAction,
                )
                // ANZ <--
            }
        }
    }
    if (trustState != null) {
        ExtensionTrustDialog(
            onClickConfirm = {
                val untrusted = trustState ?: return@ExtensionTrustDialog
                onTrustExtension(untrusted)
                trustState = null
            },
            onClickDismiss = {
                val untrusted = trustState ?: return@ExtensionTrustDialog
                onUninstallExtension(untrusted)
                trustState = null
            },
            onDismissRequest = {
                trustState = null
            },
        )
    }
}

@Composable
private fun ExtensionItem(
    item: ExtensionUiModel.Item,
    onClickItem: (Extension) -> Unit,
    onLongClickItem: (Extension) -> Unit,
    onClickItemCancel: (Extension) -> Unit,
    onClickItemAction: (Extension) -> Unit,
    onClickItemSecondaryAction: (Extension) -> Unit,
    modifier: Modifier = Modifier,
) {
    val (extension, installStep) = item
    // ANZ -->
    BaseBrowseItem(
        modifier = modifier,
        onClickItem = { onClickItem(extension) }, // ANZ
        onLongClickItem = { onLongClickItem(extension) },
        icon = {
            Box(
                modifier = Modifier.size(40.dp),
                contentAlignment = Alignment.Center,
            ) {
                val idle = installStep.isCompleted()
                if (!idle) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(40.dp),
                        strokeWidth = 2.dp,
                    )
                }

                val padding = if (idle) 0.dp else 8.dp
                ExtensionIcon(
                    extension = extension,
                    modifier = Modifier
                        .matchParentSize()
                        .padding(padding),
                )
            }
        },
        action = {
            ExtensionItemActions(
                extension = extension,
                installStep = installStep,
                onClickItemCancel = onClickItemCancel,
                onClickItemAction = onClickItemAction,
                onClickItemSecondaryAction = onClickItemSecondaryAction,
            )
        },
        content = {
            ExtensionItemContent(
                extension = extension,
                installStep = installStep,
                repoName = item.repoName,
                modifier = Modifier.weight(1f),
            )
        },
    )
    // ANZ <--
}

@Composable
private fun ExtensionItemContent(
    extension: Extension,
    installStep: InstallStep,
    repoName: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(start = MaterialTheme.padding.medium),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (extension.isTorrent) {
                Icon(
                    imageVector = CustomIcons.Magnet,
                    contentDescription = "(Torrent)",
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = extension.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        // ANZ -->
        if (repoName != null) {
            Text(
                text = repoName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall / 2),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val langText = if (extension is Extension.Installed && extension.lang.isNotEmpty()) {
                LocaleHelper.getSourceDisplayName(
                    extension.lang,
                    LocalContext.current,
                )
            } else {
                null
            }
            val versionText = extension.versionName.takeIf { it.isNotEmpty() }
            val facts = listOfNotNull(langText, versionText).joinToString(" • ")
            if (facts.isNotEmpty()) {
                Text(
                    text = facts,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val installLabel = when (installStep) {
                InstallStep.Pending -> MR.strings.ext_pending
                InstallStep.Downloading -> MR.strings.ext_downloading
                InstallStep.Installing -> MR.strings.ext_installing
                else -> null
            }
            if (installLabel != null) {
                ExtensionPill(
                    text = stringResource(installLabel),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            val warning = when {
                extension is Extension.Untrusted -> MR.strings.ext_untrusted
                extension is Extension.Installed && extension.isObsolete -> AMR.strings.ext_orphaned
                else -> null
            }
            if (warning != null) {
                ExtensionPill(
                    text = stringResource(warning),
                    color = MaterialTheme.colorScheme.error,
                )
            }

            val contentWarningLabel = extension.contentWarning.label
            if (contentWarningLabel != null) {
                ExtensionPill(
                    text = stringResource(contentWarningLabel.title),
                    color = contentWarningLabel.color,
                )
            }

            if (extension is Extension.Installed && !extension.isShared) {
                ExtensionPill(
                    text = stringResource(MR.strings.ext_installer_private),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // ANZ <--
    }
}

@Composable
private fun ExtensionItemActions(
    extension: Extension,
    installStep: InstallStep,
    modifier: Modifier = Modifier,
    onClickItemCancel: (Extension) -> Unit = {},
    onClickItemAction: (Extension) -> Unit = {},
    onClickItemSecondaryAction: (Extension) -> Unit = {},
) {
    val isIdle = installStep.isCompleted()

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        when {
            !isIdle -> {
                IconButton(onClick = { onClickItemCancel(extension) }) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Close,
                        contentDescription = stringResource(MR.strings.action_cancel),
                    )
                }
            }
            installStep == InstallStep.Error -> {
                IconButton(onClick = { onClickItemAction(extension) }) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Refresh,
                        contentDescription = stringResource(MR.strings.action_retry),
                    )
                }
            }
            else -> {
                when (extension) {
                    is Extension.Installed -> {
                        IconButton(onClick = { onClickItemSecondaryAction(extension) }) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Settings,
                                contentDescription = stringResource(MR.strings.action_settings),
                            )
                        }

                        if (extension.hasUpdate) {
                            IconButton(onClick = { onClickItemAction(extension) }) {
                                Icon(
                                    imageVector = MaterialSymbols.Rounded.Download,
                                    contentDescription = stringResource(MR.strings.ext_update),
                                )
                            }
                        }
                    }
                    is Extension.Untrusted -> {
                        IconButton(onClick = { onClickItemAction(extension) }) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.VerifiedUser,
                                contentDescription = stringResource(MR.strings.ext_trust),
                            )
                        }
                    }
                    is Extension.Available -> {
                        if (extension.sources.isNotEmpty()) {
                            IconButton(
                                onClick = { onClickItemSecondaryAction(extension) },
                            ) {
                                Icon(
                                    imageVector = MaterialSymbols.Rounded.Public,
                                    contentDescription = stringResource(MR.strings.action_open_in_web_view),
                                )
                            }
                        }

                        IconButton(onClick = { onClickItemAction(extension) }) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Download,
                                contentDescription = stringResource(MR.strings.ext_install),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtensionHeader(
    textRes: StringResource,
    modifier: Modifier = Modifier,
    action: @Composable RowScope.() -> Unit = {},
) {
    ExtensionHeader(
        text = stringResource(textRes),
        modifier = modifier,
        action = action,
    )
}

@Composable
private fun ExtensionHeader(
    text: String,
    modifier: Modifier = Modifier,
    action: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.padding(horizontal = MaterialTheme.padding.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier
                .padding(vertical = 8.dp)
                .weight(1f),
            style = MaterialTheme.typography.header,
        )
        action()
    }
}

@Composable
private fun ExtensionTrustDialog(
    onClickConfirm: () -> Unit,
    onClickDismiss: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    AlertDialog(
        title = {
            Text(text = stringResource(MR.strings.untrusted_extension))
        },
        text = {
            Text(text = stringResource(MR.strings.untrusted_extension_message))
        },
        confirmButton = {
            TextButton(onClick = onClickConfirm) {
                Text(text = stringResource(MR.strings.ext_trust))
            }
        },
        dismissButton = {
            TextButton(onClick = onClickDismiss) {
                Text(text = stringResource(MR.strings.ext_uninstall))
            }
        },
        onDismissRequest = onDismissRequest,
    )
}

private const val TORRENT_ICON = "torrentIcon"
