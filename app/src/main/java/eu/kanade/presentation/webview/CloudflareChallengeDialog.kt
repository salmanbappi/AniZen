package eu.kanade.presentation.webview

import android.graphics.Rect
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengeQueue
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

// ANZ -->
@Composable
fun CloudflareChallengeDialog() {
    // Active lifecycle subscription marks the app as in the foreground for CloudflareChallengeQueue.
    val challenges by CloudflareChallengeQueue.challenges.collectAsStateWithLifecycle(
        minActiveState = Lifecycle.State.RESUMED,
    )
    val challenge = challenges.firstOrNull() ?: return
    val widget by challenge.widget.collectAsState()
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val pageSize = with(density) {
        IntSize(
            width = configuration.screenWidthDp.dp.roundToPx(),
            height = configuration.screenHeightDp.dp.roundToPx(),
        )
    }

    Dialog(
        onDismissRequest = challenge.cancel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = true,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = challenge.cancel,
                )
                .systemBarsPadding()
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            key(challenge) {
                CroppedWebView(
                    webView = challenge.webView,
                    pageSize = pageSize,
                    crop = widget,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                )
            }
            IconButton(
                onClick = challenge.cancel,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50)),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Close,
                    contentDescription = stringResource(MR.strings.action_cancel),
                    tint = Color.White,
                )
            }
        }
    }
}

/**
 * Lays the page out at [pageSize] and shows only the [crop] verification box, clamped to the
 * dialog bounds so it never overflows in portrait or landscape.
 */
@Composable
private fun CroppedWebView(
    webView: WebView,
    pageSize: IntSize,
    crop: Rect?,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView
        },
        modifier = modifier
            .clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints.fixed(pageSize.width, pageSize.height))
                val maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else pageSize.width
                val maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else pageSize.height
                val width = (crop?.width() ?: maxWidth).coerceIn(1, maxWidth)
                val height = (crop?.height() ?: minOf(360.dp.roundToPx(), maxHeight)).coerceIn(1, maxHeight)
                layout(width, height) {
                    placeable.place(-(crop?.left ?: 0), -(crop?.top ?: 0))
                }
            },
    )
}
// ANZ <--
