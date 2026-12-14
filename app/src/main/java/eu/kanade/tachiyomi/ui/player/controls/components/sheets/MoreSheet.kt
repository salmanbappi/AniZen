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

package eu.kanade.tachiyomi.ui.player.controls.components.sheets

import android.text.format.DateUtils
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import eu.kanade.presentation.player.components.PlayerSheet
import eu.kanade.tachiyomi.ui.player.Decoder
import eu.kanade.tachiyomi.ui.player.LongPressAction
import eu.kanade.tachiyomi.ui.player.PausedLongPressAction
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.execute
import eu.kanade.tachiyomi.ui.player.executeLongPress
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioChannels
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Schedule
import mihon.icons.materialsymbols.rounded.Timer
import mihon.icons.materialsymbols.rounded.Tune
import mihon.icons.materialsymbols.roundedfilled.KeyboardAlt
import tachiyomi.domain.custombuttons.model.CustomButton
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
fun MoreSheet(
    selectedDecoder: Decoder,
    onSelectDecoder: (Decoder) -> Unit,
    remainingTime: Int,
    onStartTimer: (Int) -> Unit,
    onDismissRequest: () -> Unit,
    onEnterFiltersPanel: () -> Unit,
    customButtons: List<CustomButton>,
    modifier: Modifier = Modifier,
) {
    val advancedPreferences = remember { Injekt.get<AdvancedPlayerPreferences>() }
    val audioPreferences = remember { Injekt.get<AudioPreferences>() }
    val gesturePreferences = remember { Injekt.get<GesturePreferences>() }
    // ANZ -->
    val activity = LocalContext.current as? PlayerActivity
    val mpv = activity?.viewModel?.mpv
    // ANZ <--
    val longPressAction by gesturePreferences.longPressAction().collectAsState()
    val pausedLongPressAction by gesturePreferences.pausedLongPressAction().collectAsState()
    val longPressSliding by gesturePreferences.gestureLongPressSpeedSliding().collectAsState()
    val statisticsPage by advancedPreferences.playerStatisticsPage().collectAsState()

    PlayerSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MaterialTheme.padding.medium)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(MR.strings.player_sheets_more_title),
                    style = MaterialTheme.typography.headlineMedium,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                ) {
                    var isSleepTimerDialogShown by remember { mutableStateOf(false) }
                    TextButton(onClick = { isSleepTimerDialogShown = true }) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                        ) {
                            Icon(imageVector = MaterialSymbols.Rounded.Timer, contentDescription = null)
                            Text(
                                text =
                                if (remainingTime == 0) {
                                    stringResource(MR.strings.timer_title)
                                } else {
                                    stringResource(
                                        MR.strings.timer_remaining,
                                        DateUtils.formatElapsedTime(remainingTime.toLong()),
                                    )
                                },
                            )
                            if (isSleepTimerDialogShown) {
                                TimePickerDialog(
                                    remainingTime = remainingTime,
                                    onDismissRequest = { isSleepTimerDialogShown = false },
                                    onTimeSelect = onStartTimer,
                                )
                            }
                        }
                    }
                    TextButton(onClick = onEnterFiltersPanel) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                        ) {
                            Icon(imageVector = MaterialSymbols.Rounded.Tune, contentDescription = null)
                            Text(text = stringResource(MR.strings.player_sheets_filters_title))
                        }
                    }
                }
            }

            Text(stringResource(MR.strings.player_hwdec_mode))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                itemsIndexed(
                    items = Decoder.entries.minus(Decoder.Auto),
                    key = { _, it -> "ms-decoder-${it.name}" },
                ) { _, decoder ->
                    FilterChip(
                        selected = decoder == selectedDecoder,
                        onClick = { onSelectDecoder(decoder) },
                        label = { Text(text = decoder.title) },
                    )
                }
            }

            Text(stringResource(MR.strings.player_sheets_stats_page_title))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                items(
                    count = 7,
                    key = { "ms-stats-page-$it" },
                ) { page ->
                    FilterChip(
                        label = {
                            Text(
                                stringResource(
                                    if (page ==
                                        0
                                    ) {
                                        MR.strings.player_sheets_tracks_off
                                    } else {
                                        MR.strings.player_sheets_stats_page_chip
                                    },
                                    page,
                                ),
                            )
                        },
                        onClick = {
                            val isInternalPage = page in 1..5
                            val wasInternalPage = statisticsPage in 1..5
                            val isPageSix = page == 6
                            val wasPageSix = statisticsPage == 6

                            if (isPageSix) {
                                // If switching TO page 6, hide internal stats and show native Page 6
                                // ANZ -->
                                if (wasInternalPage) {
                                    mpv?.command("script-binding", "stats/display-stats-toggle")
                                }
                            } else {
                                // If switching away FROM Page 6
                                if (isInternalPage) {
                                    // If switching TO an internal page (1-5)
                                    if (statisticsPage == 0 || wasPageSix) {
                                        mpv?.command("script-binding", "stats/display-stats-toggle")
                                    }
                                    mpv?.command("script-binding", "stats/display-page-$page")
                                } else if (page == 0) {
                                    // If turning stats OFF
                                    if (wasInternalPage) {
                                        mpv?.command("script-binding", "stats/display-stats-toggle")
                                    }
                                }
                                // ANZ <--
                            }
                            advancedPreferences.playerStatisticsPage().set(page)
                        },
                        selected = statisticsPage == page,
                    )
                }
            }

            if (customButtons.isNotEmpty()) {
                Text(text = stringResource(MR.strings.player_sheets_custom_buttons_title))
                FlowRow(
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.mediumSmall),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                    maxItemsInEachRow = Int.MAX_VALUE,
                ) {
                    customButtons.forEach { button ->

                        val inputChipInteractionSource = remember { MutableInteractionSource() }

                        Box {
                            FilterChip(
                                onClick = {},
                                label = { Text(text = button.name) },
                                selected = false,
                                interactionSource = inputChipInteractionSource,
                            )
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .combinedClickable(
                                        // ANZ -->
                                        onClick = { mpv?.let { button.execute(it) } },
                                        onLongClick = { mpv?.let { button.executeLongPress(it) } },
                                        // ANZ <--
                                        interactionSource = inputChipInteractionSource,
                                        indication = null,
                                    ),
                            )
                        }
                    }
                }
            }
            Text(text = stringResource(MR.strings.pref_audio_channels))
            val audioChannels by audioPreferences.audioChannels().collectAsState()
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                itemsIndexed(
                    items = AudioChannels.entries,
                    key = { _, it -> "ms-audio-channels-${it.name}" },
                ) { _, it ->
                    FilterChip(
                        selected = audioChannels == it,
                        onClick = {
                            audioPreferences.audioChannels().set(it)
                            // ANZ -->
                            if (it == AudioChannels.ReverseStereo) {
                                mpv?.setPropertyString(AudioChannels.AutoSafe.property, AudioChannels.AutoSafe.value)
                            } else {
                                mpv?.setPropertyString(AudioChannels.ReverseStereo.property, "")
                            }
                            mpv?.setPropertyString(it.property, it.value)
                            // ANZ <--
                        },
                        label = { Text(text = stringResource(it.titleRes)) },
                    )
                }
            }

            Text(text = "Long press action (Playing)")
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                itemsIndexed(
                    items = LongPressAction.entries,
                    key = { _, it -> "ms-lp-playing-${it.name}" },
                ) { _, action ->
                    FilterChip(
                        selected = longPressAction == action,
                        onClick = { gesturePreferences.longPressAction().set(action) },
                        label = { Text(text = stringResource(action.stringRes)) },
                    )
                }
            }

            Text(text = "Long press action (Paused)")
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                itemsIndexed(
                    items = PausedLongPressAction.entries,
                    key = { _, it -> "ms-lp-paused-${it.name}" },
                ) { _, action ->
                    FilterChip(
                        selected = pausedLongPressAction == action,
                        onClick = { gesturePreferences.pausedLongPressAction().set(action) },
                        label = { Text(text = stringResource(action.stringRes)) },
                    )
                }
            }

            if (longPressAction == LongPressAction.Speed) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(text = "Speed sliding")
                    Switch(
                        checked = longPressSliding,
                        onCheckedChange = { gesturePreferences.gestureLongPressSpeedSliding().set(it) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(
    onDismissRequest: () -> Unit,
    onTimeSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    remainingTime: Int = 0,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            modifier = modifier.padding(MaterialTheme.padding.medium),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .width(IntrinsicSize.Max)
                    .animateContentSize()
                    .padding(MaterialTheme.padding.medium),
            ) {
                var currentLayoutType by rememberSaveable { mutableIntStateOf(0) }
                Text(
                    text = stringResource(
                        if (currentLayoutType == 1) {
                            MR.strings.timer_picker_pick_time
                        } else {
                            MR.strings.timer_picker_enter_timer
                        },
                    ),
                )

                val state = rememberTimePickerState(
                    remainingTime / 3600,
                    (remainingTime % 3600) / 60,
                    is24Hour = true,
                )
                Box(
                    contentAlignment = Alignment.Center,
                ) {
                    if (currentLayoutType == 1) {
                        TimePicker(state = state)
                    } else {
                        TimeInput(state = state)
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    IconButton(onClick = { currentLayoutType = if (currentLayoutType == 0) 1 else 0 }) {
                        Icon(
                            imageVector = if (currentLayoutType ==
                                0
                            ) {
                                MaterialSymbols.Rounded.Schedule
                            } else {
                                MaterialSymbols.RoundedFilled.KeyboardAlt
                            },
                            contentDescription = null,
                        )
                    }
                    Row {
                        if (remainingTime > 0) {
                            TextButton(onClick = {
                                onTimeSelect(0)
                                onDismissRequest()
                            }) {
                                Text(stringResource(MR.strings.timer_cancel_timer))
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(
                            onClick = {
                                onTimeSelect(state.hour * 3600 + state.minute * 60)
                                onDismissRequest()
                            },
                        ) {
                            Text(stringResource(MR.strings.action_ok))
                        }
                    }
                }
            }
        }
    }
}
