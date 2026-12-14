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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import eu.kanade.presentation.player.components.PlayerSheet
import eu.kanade.presentation.player.components.SliderItem
import eu.kanade.presentation.player.components.SwitchPreference
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.RestartAlt
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.pow
import kotlin.math.roundToInt

// ANZ -->
private const val MIN_SPEED_SLIDER = 0.01f
private const val MAX_SPEED_SLIDER = 6f
private const val SPEED_PRECISION = 2
private const val BASE_TEN = 10.0f

@Composable
fun PlaybackSpeedSheet(
    pitchCorrection: Boolean,
    onPitchCorrectionChange: (Boolean) -> Unit,
    speed: Float,
    speedPresets: List<Float>,
    onSpeedChange: (Float) -> Unit,
    onPersistSpeed: (Float) -> Unit,
    onAddSpeedPreset: (Float) -> Unit,
    onRemoveSpeedPreset: (Float) -> Unit,
    onResetPresets: () -> Unit,
    longPressSpeed: Float,
    longPressSpeedPresets: List<Float>,
    onLongPressSpeedChange: (Float) -> Unit,
    onAddLongPressSpeedPreset: (Float) -> Unit,
    onRemoveLongPressSpeedPreset: (Float) -> Unit,
    onResetLongPressPresets: () -> Unit,
    onMakeDefault: (Float) -> Unit,
    onResetDefault: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isDraggingSpeed by remember { mutableStateOf(false) }
    var dragSpeed by remember { mutableFloatStateOf(speed) }
    LaunchedEffect(speed) {
        if (!isDraggingSpeed) dragSpeed = speed
    }

    var isDraggingLongPressSpeed by remember { mutableStateOf(false) }
    var dragLongPressSpeed by remember { mutableFloatStateOf(longPressSpeed) }
    LaunchedEffect(longPressSpeed) {
        if (!isDraggingLongPressSpeed) dragLongPressSpeed = longPressSpeed
    }

    PlayerSheet(onDismissRequest = onDismissRequest) {
        Column(
            modifier
                .verticalScroll(rememberScrollState())
                .padding(vertical = MaterialTheme.padding.medium),
        ) {
            SliderItem(
                label = stringResource(MR.strings.player_sheets_speed_slider_label),
                value = dragSpeed,
                valueText = stringResource(MR.strings.player_speed, dragSpeed),
                onChange = {
                    isDraggingSpeed = true
                    val rounded = it.toFixed(SPEED_PRECISION)
                    if (rounded != dragSpeed) {
                        dragSpeed = rounded
                        onSpeedChange(rounded)
                    }
                },
                onValueChangeFinished = {
                    isDraggingSpeed = false
                    onPersistSpeed(dragSpeed)
                },
                max = MAX_SPEED_SLIDER,
                min = MIN_SPEED_SLIDER,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaterialTheme.padding.medium),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            ) {
                FilledTonalIconButton(onClick = onResetPresets) {
                    Icon(MaterialSymbols.Rounded.RestartAlt, null)
                }
                LazyRow(
                    modifier = Modifier
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                ) {
                    items(speedPresets, key = { "speed-$it" }) {
                        InputChip(
                            selected = dragSpeed.toFixed(SPEED_PRECISION) == it.toFixed(SPEED_PRECISION),
                            onClick = {
                                val snapped = it.toFixed(SPEED_PRECISION)
                                dragSpeed = snapped
                                onSpeedChange(snapped)
                                onPersistSpeed(snapped)
                            },
                            label = { Text(stringResource(MR.strings.player_speed, it)) },
                            modifier = Modifier
                                .animateItem(),
                            trailingIcon = {
                                Icon(
                                    MaterialSymbols.Rounded.Close,
                                    null,
                                    modifier = Modifier.clickable { onRemoveSpeedPreset(it.toFixed(SPEED_PRECISION)) },
                                )
                            },
                        )
                    }
                }
                FilledTonalIconButton(onClick = { onAddSpeedPreset(dragSpeed.toFixed(SPEED_PRECISION)) }) {
                    Icon(MaterialSymbols.Rounded.Add, null)
                }
            }

            SliderItem(
                label = stringResource(AMR.strings.player_sheets_speed_long_press),
                value = dragLongPressSpeed,
                valueText = stringResource(MR.strings.player_speed, dragLongPressSpeed),
                onChange = {
                    isDraggingLongPressSpeed = true
                    val rounded = it.toFixed(SPEED_PRECISION)
                    if (rounded != dragLongPressSpeed) {
                        dragLongPressSpeed = rounded
                    }
                },
                onValueChangeFinished = {
                    isDraggingLongPressSpeed = false
                    onLongPressSpeedChange(dragLongPressSpeed)
                },
                max = MAX_SPEED_SLIDER,
                min = MIN_SPEED_SLIDER,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaterialTheme.padding.medium),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            ) {
                FilledTonalIconButton(onClick = onResetLongPressPresets) {
                    Icon(MaterialSymbols.Rounded.RestartAlt, null)
                }
                LazyRow(
                    modifier = Modifier
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                ) {
                    items(longPressSpeedPresets, key = { "lp-speed-$it" }) {
                        InputChip(
                            selected = dragLongPressSpeed.toFixed(SPEED_PRECISION) == it.toFixed(SPEED_PRECISION),
                            onClick = {
                                val snapped = it.toFixed(SPEED_PRECISION)
                                dragLongPressSpeed = snapped
                                onLongPressSpeedChange(snapped)
                            },
                            label = { Text(stringResource(MR.strings.player_speed, it)) },
                            modifier = Modifier
                                .animateItem(),
                            trailingIcon = {
                                Icon(
                                    MaterialSymbols.Rounded.Close,
                                    null,
                                    modifier = Modifier.clickable {
                                        onRemoveLongPressSpeedPreset(it.toFixed(SPEED_PRECISION))
                                    },
                                )
                            },
                        )
                    }
                }
                FilledTonalIconButton(
                    onClick = { onAddLongPressSpeedPreset(dragLongPressSpeed.toFixed(SPEED_PRECISION)) },
                ) {
                    Icon(MaterialSymbols.Rounded.Add, null)
                }
            }

            SwitchPreference(
                value = pitchCorrection,
                onValueChange = onPitchCorrectionChange,
                content = {
                    Column(
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(text = stringResource(MR.strings.pref_audio_pitch_correction_title))
                        Text(
                            text = stringResource(MR.strings.pref_audio_pitch_correction_summary),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                },
                modifier = Modifier
                    .padding(MaterialTheme.padding.medium),
            )
            Row(
                modifier = Modifier
                    .padding(horizontal = MaterialTheme.padding.medium),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = { onMakeDefault(dragSpeed) },
                ) {
                    Text(text = stringResource(MR.strings.player_sheets_speed_make_default))
                }
                FilledIconButton(onClick = onResetDefault) {
                    Icon(imageVector = MaterialSymbols.Rounded.RestartAlt, contentDescription = null)
                }
            }
        }
    }
}

fun Float.toFixed(precision: Int = 1): Float {
    val factor = BASE_TEN.pow(precision)
    return (this * factor).roundToInt() / factor
}
// ANZ <--
