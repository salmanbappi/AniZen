package eu.kanade.tachiyomi.ui.player.controls.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import eu.kanade.presentation.player.components.LeftSideOvalShape
import eu.kanade.presentation.player.components.RightSideOvalShape
import eu.kanade.presentation.theme.playerRippleConfiguration
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource

@Composable
fun DoubleTapToSeekOvals(
    amount: Int,
    text: String?,
    showOvals: Boolean,
    showSeekIcon: Boolean,
    showSeekTime: Boolean,
    interactionSource: MutableInteractionSource,
    modifier: Modifier = Modifier,
) {
    // ANZ -->
    var lastForward by remember { mutableStateOf(true) }
    var lastText by remember { mutableStateOf<String?>(null) }
    if (amount != 0) {
        lastForward = amount > 0
        lastText = text ?: pluralStringResource(MR.plurals.seconds, amount, amount)
    } else if (text != null) {
        lastText = text
    }
    val visible = amount != 0 || text != null
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = if (lastForward) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        CompositionLocalProvider(
            LocalRippleConfiguration provides playerRippleConfiguration,
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(220)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(0.4f), // 2 fifths
                    contentAlignment = Alignment.Center,
                ) {
                    if (showOvals) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(if (lastForward) RightSideOvalShape else LeftSideOvalShape)
                                .drawBehind { drawRect(Color.White, alpha = 0.2f) }
                                .indication(interactionSource, ripple()),
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (showSeekIcon) {
                            DoubleTapSeekTriangles(isForward = lastForward)
                        }
                        if (showSeekTime) {
                            Text(
                                text = lastText.orEmpty(),
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
    // ANZ <--
}
