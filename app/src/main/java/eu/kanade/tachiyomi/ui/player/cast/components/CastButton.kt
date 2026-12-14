package eu.kanade.tachiyomi.ui.player.cast.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import eu.kanade.tachiyomi.ui.player.CastManager
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Cast
import mihon.icons.materialsymbols.rounded.CastConnected

@Composable
fun CastButton(
    castState: CastManager.CastState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val alpha by animateFloatAsState(
        targetValue = 1f,
        label = "cast_button_alpha",
    )

    IconButton(
        onClick = onClick,
        modifier = modifier
            .alpha(alpha)
            .combinedClickable(
                onClick = onClick,
            ),
    ) {
        Icon(
            // ANZ -->
            imageVector = if (castState == CastManager.CastState.CONNECTED) {
                MaterialSymbols.Rounded.CastConnected
            } else {
                MaterialSymbols.Rounded.Cast
            },
            // ANZ <--
            contentDescription = null,
            tint = LocalContentColor.current.copy(alpha = alpha),
        )
    }
}
