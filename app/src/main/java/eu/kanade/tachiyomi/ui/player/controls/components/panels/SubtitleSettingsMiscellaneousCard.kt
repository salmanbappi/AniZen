/*
 * Copyright 2024 Abdallah Mehiz
 * https://github.com/abdallahmehiz/mpvKt
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package eu.kanade.tachiyomi.ui.player.controls.components.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import eu.kanade.presentation.player.components.ExpandableCard
import eu.kanade.presentation.player.components.SliderItem
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.controls.CARDS_MAX_WIDTH
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.toFixed
import eu.kanade.tachiyomi.ui.player.controls.panelCardsColors
import eu.kanade.tachiyomi.ui.player.settings.SubtitleAssOverride
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import `is`.xyz.mpv.MPV
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.AlignVerticalCenter
import mihon.icons.materialsymbols.rounded.BorderStyle
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.EditOff
import mihon.icons.materialsymbols.rounded.FormatSize
import mihon.icons.materialsymbols.rounded.Tune
import tachiyomi.core.common.preference.deleteAndGet
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// ANZ -->
@Composable
fun SubtitlesMiscellaneousCard(
    modifier: Modifier = Modifier,
    mpv: MPV? = (LocalContext.current as? PlayerActivity)?.viewModel?.mpv,
) {
    val preferences = remember { Injekt.get<SubtitlePreferences>() }
    var isExpanded by remember { mutableStateOf(true) }
    ExpandableCard(
        isExpanded,
        title = {
            Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium)) {
                Icon(MaterialSymbols.Rounded.Tune, null)
                Text(stringResource(MR.strings.player_sheets_sub_misc_title))
            }
        },
        onExpand = { isExpanded = !isExpanded },
        modifier.widthIn(max = CARDS_MAX_WIDTH),
        colors = panelCardsColors(),
    ) {
        Column {
            var selectingOverrideAss by remember { mutableStateOf(false) }
            var overrideAssSubs by remember {
                mutableStateOf(
                    mpv?.getPropertyString("sub-ass-override")?.let { SubtitleAssOverride.byValue(it) }
                        ?: preferences.overrideSubsASS().get(),
                )
            }
            Box {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            onClick = {
                                selectingOverrideAss = !selectingOverrideAss
                            },
                        )
                        .padding(
                            horizontal = MaterialTheme.padding.medium,
                            vertical = MaterialTheme.padding.small,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.large),
                ) {
                    Icon(MaterialSymbols.Rounded.BorderStyle, null)
                    Column {
                        Text(
                            text = stringResource(MR.strings.player_sheets_sub_override_ass),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = stringResource(overrideAssSubs.titleRes),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                DropdownMenu(expanded = selectingOverrideAss, onDismissRequest = { selectingOverrideAss = false }) {
                    SubtitleAssOverride.entries.forEach {
                        DropdownMenuItem(
                            text = { Text(stringResource(it.titleRes)) },
                            onClick = {
                                overrideAssSubs = it
                                preferences.overrideSubsASS().set(it)
                                mpv?.setPropertyString("sub-ass-override", it.value)
                                selectingOverrideAss = false
                            },
                            trailingIcon = {
                                if (overrideAssSubs == it) {
                                    Icon(
                                        imageVector = MaterialSymbols.Rounded.Check,
                                        contentDescription = null,
                                    )
                                }
                            },
                        )
                    }
                }
            }
            var subScale by remember {
                mutableStateOf(mpv?.getPropertyDouble("sub-scale")?.toFloat() ?: 1f)
            }
            var subPos by remember {
                mutableStateOf(mpv?.getPropertyInt("sub-pos") ?: 100)
            }
            SliderItem(
                label = stringResource(MR.strings.player_sheets_sub_scale),
                value = subScale,
                valueText = subScale.toFixed(2).toString(),
                onChange = {
                    subScale = it
                    preferences.subtitleFontScale().set(it)
                    mpv?.setPropertyDouble("sub-scale", it.toDouble())
                },
                max = 5f,
                icon = {
                    Icon(
                        MaterialSymbols.Rounded.FormatSize,
                        null,
                    )
                },
            )
            SliderItem(
                label = stringResource(MR.strings.player_sheets_sub_position),
                value = subPos,
                valueText = subPos.toString(),
                onChange = {
                    subPos = it
                    preferences.subtitlePos().set(it)
                    mpv?.setPropertyInt("sub-pos", it)
                },
                max = 150,
                icon = {
                    Icon(
                        MaterialSymbols.Rounded.AlignVerticalCenter,
                        null,
                    )
                },
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = MaterialTheme.padding.medium, bottom = MaterialTheme.padding.medium),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = {
                        preferences.subtitlePos().deleteAndGet().let {
                            subPos = it
                            mpv?.setPropertyInt("sub-pos", it)
                        }
                        preferences.subtitleFontScale().deleteAndGet().let {
                            subScale = it
                            mpv?.setPropertyDouble("sub-scale", it.toDouble())
                        }
                        preferences.overrideSubsASS().deleteAndGet().let {
                            overrideAssSubs = it
                            mpv?.setPropertyString("sub-ass-override", it.value)
                        }
                    },
                ) {
                    Row {
                        Icon(MaterialSymbols.Rounded.EditOff, null)
                        Text(stringResource(MR.strings.action_reset))
                    }
                }
            }
        }
    }
}
// ANZ <--
