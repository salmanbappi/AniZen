package tachiyomi.presentation.core.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun BadgeGroup(
    modifier: Modifier = Modifier,
    // ANZ -->
    shape: Shape = MaterialTheme.shapes.small,
    // ANZ <--
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            // ANZ -->
            .clip(shape)
            // ANZ <--
            .height(18.dp),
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
    shape: Shape = MaterialTheme.shapes.small,
    // ANZ <--
) {
    // ANZ -->
    Text(
        text = text,
        modifier = modifier
            .background(color = color, shape = shape)
            .padding(horizontal = 4.dp, vertical = 1.dp),
        color = textColor,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        style = MaterialTheme.typography.bodySmall,
    )
    // ANZ <--
}

@Composable
fun Badge(
    imageVector: ImageVector,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.secondary,
    iconColor: Color = MaterialTheme.colorScheme.onSecondary,
    // ANZ -->
    shape: Shape = MaterialTheme.shapes.small,
    // ANZ <--
) {
    // ANZ -->
    Box(
        modifier = modifier
            .background(color = color, shape = shape)
            .padding(horizontal = 4.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = null,
            modifier = Modifier.size(12.dp),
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
    shape: Shape = MaterialTheme.shapes.small,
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
    shape: Shape = MaterialTheme.shapes.small,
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
