package eu.kanade.tachiyomi.ui.player.controls.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.FastForward
import java.util.Locale
import kotlin.math.abs

// ANZ -->
private const val SPEED_MIN = 0.5f
private const val SPEED_RANGE = 3.5f
private const val SPEED_RAMP_ANIM_MS = 180
private const val SPEED_DRAG_ANIM_MS = 100
private const val FULL_BAR_AUTO_COLLAPSE_MS = 1500L
private const val STOP_HIGHLIGHT_TOLERANCE = 0.1f
private const val PILL_CORNER_RADIUS_DP = 36
private const val PILL_BG_ALPHA = 0.6f
private const val TRACK_WIDTH_DP = 240
private const val TRACK_HEIGHT_DP = 3
private const val DOT_RADIUS_DP = 3
private const val THUMB_RADIUS_DP = 5
private const val TRACK_CONTAINER_HEIGHT_DP = 12
private const val LABEL_HALF_WIDTH_DP = 12
private const val LABEL_FONT_SIZE_SP = 10
private const val STATUS_FONT_SIZE_SP = 12
private const val COMPACT_FONT_SIZE_SP = 14
private const val TRACK_BG_ALPHA = 0.3f
private const val DOT_INACTIVE_ALPHA = 0.7f
private const val BAR_PADDING_H_DP = 20
private const val BAR_PADDING_V_DP = 12
private const val LABEL_BOTTOM_PADDING_DP = 6
private const val STATUS_TOP_SPACER_DP = 8
private const val STATUS_ICON_SIZE_DP = 16
private const val STATUS_ICON_SPACER_DP = 4
private const val COMPACT_PADDING_H_DP = 14
private const val COMPACT_PADDING_V_DP = 8

private val speedStops = listOf(0.5f, 1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 3.5f, 4.0f)
private val speedStopLabels = speedStops.map { String.format(Locale.US, "%.1fx", it) }

@Composable
fun DoubleSpeedIndicator(
    speed: Float,
    isDragging: Boolean,
    modifier: Modifier = Modifier,
    fromSpeed: Float = speed,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    val contentColor = MaterialTheme.colorScheme.onBackground
    val containerColor = MaterialTheme.colorScheme.background.copy(alpha = PILL_BG_ALPHA)
    var showFullBar by remember { mutableStateOf(false) }
    val animatedSpeed = remember { Animatable(fromSpeed) }

    LaunchedEffect(speed, isDragging) {
        if (isDragging) {
            showFullBar = true
            delay(FULL_BAR_AUTO_COLLAPSE_MS)
            showFullBar = false
        } else {
            showFullBar = false
        }
    }

    LaunchedEffect(speed) {
        animatedSpeed.animateTo(
            targetValue = speed,
            animationSpec = tween(
                durationMillis = if (isDragging) SPEED_DRAG_ANIM_MS else SPEED_RAMP_ANIM_MS,
                easing = FastOutSlowInEasing,
            ),
        )
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(PILL_CORNER_RADIUS_DP.dp))
            .background(containerColor)
            .animateContentSize(),
        contentAlignment = Alignment.Center,
    ) {
        if (showFullBar) {
            val trackWidth = TRACK_WIDTH_DP.dp
            val activeStopIndex by remember {
                derivedStateOf {
                    val current = animatedSpeed.value
                    speedStops.indexOfFirst { abs(current - it) < STOP_HIGHLIGHT_TOLERANCE }
                }
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = BAR_PADDING_H_DP.dp, vertical = BAR_PADDING_V_DP.dp),
            ) {
                // Top labels
                Box(
                    modifier = Modifier
                        .width(trackWidth)
                        .padding(bottom = LABEL_BOTTOM_PADDING_DP.dp),
                ) {
                    speedStops.forEachIndexed { index, stopVal ->
                        val labelProgress = ((stopVal - SPEED_MIN) / SPEED_RANGE).coerceIn(0f, 1f)
                        Text(
                            text = speedStopLabels[index],
                            color = if (index == activeStopIndex) accentColor else contentColor,
                            fontSize = LABEL_FONT_SIZE_SP.sp,
                            fontWeight = FontWeight.Bold,
                            // ANZ -->
                            modifier = Modifier.offset {
                                val xPx = (trackWidth * labelProgress - LABEL_HALF_WIDTH_DP.dp).roundToPx()
                                androidx.compose.ui.unit.IntOffset(xPx, 0)
                            },
                            // ANZ <--
                        )
                    }
                }

                // Track, progress fill, dot markers, and thumb drawn in Canvas to avoid per-frame layout passes
                Canvas(
                    modifier = Modifier
                        .width(trackWidth)
                        .height(TRACK_CONTAINER_HEIGHT_DP.dp),
                ) {
                    val currentSpeed = animatedSpeed.value
                    val centerY = size.height / 2f
                    val trackHeightPx = TRACK_HEIGHT_DP.dp.toPx()
                    val dotRadiusPx = DOT_RADIUS_DP.dp.toPx()
                    val thumbRadiusPx = THUMB_RADIUS_DP.dp.toPx()
                    val progress = ((currentSpeed - SPEED_MIN) / SPEED_RANGE).coerceIn(0f, 1f)
                    val activeEndX = size.width * progress

                    drawLine(
                        color = contentColor.copy(alpha = TRACK_BG_ALPHA),
                        start = Offset(0f, centerY),
                        end = Offset(size.width, centerY),
                        strokeWidth = trackHeightPx,
                        cap = StrokeCap.Round,
                    )

                    if (activeEndX > 0f) {
                        drawLine(
                            color = accentColor,
                            start = Offset(0f, centerY),
                            end = Offset(activeEndX, centerY),
                            strokeWidth = trackHeightPx,
                            cap = StrokeCap.Round,
                        )
                    }

                    val inactiveDotColor = contentColor.copy(alpha = DOT_INACTIVE_ALPHA)
                    for (stopVal in speedStops) {
                        val dotProgress = ((stopVal - SPEED_MIN) / SPEED_RANGE).coerceIn(0f, 1f)
                        val dotX = (size.width * dotProgress).coerceIn(dotRadiusPx, size.width - dotRadiusPx)
                        val isPassed = currentSpeed >= stopVal - STOP_HIGHLIGHT_TOLERANCE
                        drawCircle(
                            color = if (isPassed) accentColor else inactiveDotColor,
                            radius = dotRadiusPx,
                            center = Offset(dotX, centerY),
                        )
                    }

                    val thumbX = activeEndX.coerceIn(thumbRadiusPx, size.width - thumbRadiusPx)
                    drawCircle(
                        color = accentColor,
                        radius = thumbRadiusPx,
                        center = Offset(thumbX, centerY),
                    )
                }

                // Bottom status text
                Spacer(modifier = Modifier.height(STATUS_TOP_SPACER_DP.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = MaterialSymbols.RoundedFilled.FastForward,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(STATUS_ICON_SIZE_DP.dp),
                    )
                    Spacer(modifier = Modifier.width(STATUS_ICON_SPACER_DP.dp))
                    SpeedValueText(
                        speedProvider = { animatedSpeed.value },
                        suffix = " Speed Playing",
                        fontSizeSp = STATUS_FONT_SIZE_SP,
                        color = contentColor,
                    )
                }
            }
        } else {
            // Minimized View (Only Text)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = COMPACT_PADDING_H_DP.dp, vertical = COMPACT_PADDING_V_DP.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                SpeedValueText(
                    speedProvider = { animatedSpeed.value },
                    suffix = "",
                    fontSizeSp = COMPACT_FONT_SIZE_SP,
                    color = contentColor,
                )
            }
        }
    }
}

@Composable
private fun SpeedValueText(
    speedProvider: () -> Float,
    suffix: String,
    fontSizeSp: Int,
    color: Color,
) {
    // ANZ -->
    val speedCents by remember {
        derivedStateOf { (speedProvider() * 100f).toInt() }
    }
    val formatted = remember(speedCents) {
        String.format(Locale.US, "%.2fx", speedCents / 100f)
    }
    // ANZ <--
    Text(
        text = if (suffix.isEmpty()) formatted else "$formatted$suffix",
        color = color,
        fontSize = fontSizeSp.sp,
        fontWeight = FontWeight.Bold,
        style = TextStyle(fontFeatureSettings = "tnum"),
    )
}
// ANZ <--
