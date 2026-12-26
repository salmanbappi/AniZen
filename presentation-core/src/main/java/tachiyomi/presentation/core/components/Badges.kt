package tachiyomi.presentation.core.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun BadgeGroup(
    modifier: Modifier = Modifier,
    // ANZ -->
    shape: Shape = CircleShape,
    // ANZ <--
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        // ANZ -->
        modifier = modifier.clip(shape),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        // ANZ <--
    ) {
        content()
    }
}

@Composable
fun Badge(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.secondary,
    textColor: Color = MaterialTheme.colorScheme.onSecondary,
    // ANZ -->
    shape: Shape = CircleShape,
    // ANZ <--
) {
    // ANZ -->
    Box(
        modifier = modifier
            .background(color = color, shape = shape)
            .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = textColor,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            style = MaterialTheme.typography.labelMedium.copy(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
    // ANZ <--
}

@Composable
fun Badge(
    imageVector: ImageVector,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.secondary,
    iconColor: Color = MaterialTheme.colorScheme.onSecondary,
    // ANZ -->
    shape: Shape = CircleShape,
    // ANZ <--
) {
    // ANZ -->
    Box(
        modifier = modifier
            .background(color = color, shape = shape)
            .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = iconColor,
        )
    }
    // ANZ <--
}

// KMK -->
@Composable
fun Badge(
    painter: Painter,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.secondary,
    tint: Color = Color.Unspecified,
    // ANZ -->
    shape: Shape = CircleShape,
    // ANZ <--
) {
    // ANZ -->
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .background(color = color, shape = shape)
            .clip(shape),
    ) {
        Icon(
            painter = painter,
            tint = tint,
            contentDescription = null,
            modifier = modifier,
        )
    }
    // ANZ <--
}

@Composable
fun Badge(
    imageBitmap: ImageBitmap,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.secondary,
    tint: Color? = null,
    // ANZ -->
    shape: Shape = CircleShape,
    // ANZ <--
) {
    // ANZ -->
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .background(color = color, shape = shape)
            .clip(shape),
    ) {
        Image(
            bitmap = imageBitmap,
            colorFilter = tint?.let { ColorFilter.tint(it) },
            contentDescription = null,
            modifier = modifier,
        )
    }
    // ANZ <--
}
// KMK <--
