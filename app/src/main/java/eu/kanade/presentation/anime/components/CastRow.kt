package eu.kanade.presentation.anime.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import eu.kanade.tachiyomi.animesource.model.Credit
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Person

@Composable
fun CastRow(
    cast: List<Credit>,
    modifier: Modifier = Modifier,
    onClick: (Credit) -> Unit = {},
) {
    if (cast.isEmpty()) return

    // ANZ -->
    val colorScheme = MaterialTheme.colorScheme
    val cardShape = remember {
        RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 8.dp,
            bottomStart = 8.dp,
            bottomEnd = 16.dp,
        )
    }
    val borderBrush = remember(colorScheme.primary, colorScheme.secondary, colorScheme.tertiary) {
        Brush.sweepGradient(
            colors = listOf(
                colorScheme.primary.copy(alpha = 0.7f),
                colorScheme.secondary.copy(alpha = 0.7f),
                colorScheme.tertiary.copy(alpha = 0.7f),
                colorScheme.primary.copy(alpha = 0.7f),
            ),
        )
    }
    val cardBackgroundBrush = remember(colorScheme.surface, colorScheme.surfaceVariant, colorScheme.primary) {
        Brush.radialGradient(
            colors = listOf(
                colorScheme.surface,
                colorScheme.surfaceVariant.copy(alpha = 0.5f),
                colorScheme.primary.copy(alpha = 0.1f),
                colorScheme.surface,
            ),
            center = Offset(0.5f, 0.2f),
            radius = 150f,
        )
    }
    // ANZ <--

    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier,
    ) {
        // ANZ -->
        items(
            count = cast.size,
            key = { idx ->
                val c = cast[idx]
                "${c.name}-${c.role.orEmpty()}-${c.character.orEmpty()}-$idx"
            },
            contentType = { "cast" },
        ) { idx ->
            val credit = cast[idx]
            val interactionSource = remember { MutableInteractionSource() }
            val isPressed by interactionSource.collectIsPressedAsState()
            val scaleState = animateFloatAsState(
                targetValue = if (isPressed) 0.95f else 1f,
                animationSpec = tween(durationMillis = 150),
                label = "scale",
            )
            val elevation by animateDpAsState(
                targetValue = if (isPressed) 8.dp else 4.dp,
                animationSpec = tween(durationMillis = 150),
                label = "elevation",
            )

            Card(
                elevation = CardDefaults.cardElevation(
                    defaultElevation = elevation,
                ),
                shape = cardShape,
                colors = CardDefaults.cardColors(
                    containerColor = Color.Transparent,
                ),
                modifier = Modifier
                    .width(100.dp)
                    .height(160.dp)
                    .graphicsLayer {
                        val s = scaleState.value
                        scaleX = s
                        scaleY = s
                    }
                    .animateItem()
                    .border(
                        width = 1.5.dp,
                        brush = borderBrush,
                        shape = cardShape,
                    )
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                    ) { onClick(credit) },
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxHeight()
                        .background(brush = cardBackgroundBrush)
                        .padding(8.dp),
                ) {
                    // ANZ <--
                    val imageModifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(
                            width = 2.dp,
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            shape = CircleShape,
                        )

                    Box(
                        modifier = imageModifier,
                        contentAlignment = Alignment.Center,
                    ) {
                        val ctx = LocalContext.current
                        if (credit.image_url.isNullOrBlank()) {
                            PersonPlaceholder(modifier = Modifier.fillMaxSize())
                            return@Box
                        }

                        var isLoading by remember(credit.image_url) { mutableStateOf(true) }
                        var isError by remember(credit.image_url) { mutableStateOf(false) }

                        if (isLoading) {
                            ShimmerPlaceholder(modifier = Modifier.fillMaxSize())
                        }
                        if (isError) {
                            PersonPlaceholder(modifier = Modifier.fillMaxSize())
                        }

                        val request = remember(credit.image_url) {
                            ImageRequest.Builder(ctx)
                                .data(credit.image_url)
                                .crossfade(true)
                                .build()
                        }

                        AsyncImage(
                            model = request,
                            contentDescription = credit.name,
                            modifier = Modifier.fillMaxSize(),
                            onSuccess = {
                                isLoading = false
                                isError = false
                            },
                            onError = {
                                isLoading = false
                                isError = true
                            },
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = credit.name,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        minLines = 1,
                    )

                    if (!credit.role.isNullOrBlank()) {
                        Text(
                            text = credit.role ?: "",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.primary,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    } else if (!credit.character.isNullOrBlank()) {
                        Text(
                            text = credit.character ?: "",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.secondary,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonPlaceholder(modifier: Modifier = Modifier) {
    Icon(
        imageVector = MaterialSymbols.Rounded.Person,
        contentDescription = null,
        modifier = modifier
            .background(
                brush = Brush.radialGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.1f),
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.05f),
                    ),
                    center = Offset(0.5f, 0.5f),
                    radius = 40f,
                ),
            ),
        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
    )
}

@Composable
private fun ShimmerPlaceholder(modifier: Modifier = Modifier) {
    // ANZ -->
    val transition = rememberInfiniteTransition(label = "shimmer")
    val translateAnim = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1000f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer_translate",
    )
    val shimmerColors = remember {
        listOf(
            Color.LightGray.copy(alpha = 0.6f),
            Color.LightGray.copy(alpha = 0.2f),
            Color.LightGray.copy(alpha = 0.6f),
        )
    }

    Box(
        modifier = modifier.drawBehind {
            val offset = translateAnim.value
            drawRect(
                brush = Brush.linearGradient(
                    colors = shimmerColors,
                    start = Offset.Zero,
                    end = Offset(x = offset, y = offset),
                    tileMode = TileMode.Mirror,
                ),
            )
        },
    )
    // ANZ <--
}
