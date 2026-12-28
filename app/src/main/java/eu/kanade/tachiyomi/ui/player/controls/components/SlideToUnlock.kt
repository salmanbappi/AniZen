package eu.kanade.tachiyomi.ui.player.controls.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.Lock
import mihon.icons.materialsymbols.roundedfilled.LockOpen
import kotlin.math.roundToInt

@Composable
fun SlideToUnlock(
    onUnlock: () -> Unit,
    onDraggingChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // ANZ -->
    val offsetAnim = remember { Animatable(0f) }
    var sliderWidth by remember { mutableStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val density = LocalDensity.current
    val buttonSize = 48.dp
    val buttonSizePx = with(density) { buttonSize.toPx() }

    val maxOffset = if (sliderWidth > 0) (sliderWidth - buttonSizePx).coerceAtLeast(0f) else 0f
    val unlockThreshold = maxOffset * 0.85f
    val isUnlocking by remember(unlockThreshold) {
        derivedStateOf { offsetAnim.value > unlockThreshold / 2f }
    }
    // ANZ <--

    LaunchedEffect(isDragging) {
        onDraggingChanged(isDragging)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth(0.5f)
            .height(56.dp)
            .onSizeChanged { sliderWidth = it.width },
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.5f),
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.CenterStart,
        ) {
            // Background Text
            // ANZ -->
            Text(
                text = "Slide to Unlock",
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer {
                        val progress = offsetAnim.value / maxOffset.coerceAtLeast(1f)
                        alpha = (1f - progress).coerceIn(0f, 1f)
                    },
            )

            // Draggable Button
            Box(
                modifier = Modifier
                    .offset { IntOffset(offsetAnim.value.roundToInt(), 0) }
                    .size(buttonSize)
                    .padding(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta ->
                            isDragging = true
                            val next = (offsetAnim.value + delta).coerceIn(0f, maxOffset)
                            scope.launch { offsetAnim.snapTo(next) }
                        },
                        onDragStopped = {
                            isDragging = false
                            if (offsetAnim.value > unlockThreshold && maxOffset > 0f) {
                                onUnlock()
                            }
                            scope.launch {
                                offsetAnim.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Crossfade(
                    targetState = isUnlocking,
                    label = "lockIcon",
                ) { unlocking ->
                    Icon(
                        imageVector = if (unlocking) MaterialSymbols.RoundedFilled.LockOpen else MaterialSymbols.RoundedFilled.Lock,
                        contentDescription = "Unlock",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            // ANZ <--
        }
    }
}
