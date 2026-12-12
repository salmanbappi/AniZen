package eu.kanade.presentation.more.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ANZ -->
val LocalMoreUseContainer = compositionLocalOf { true }
// ANZ <--

@Composable
fun MoreSection(
    title: String,
    // ANZ -->
    useContainer: Boolean = true,
    // ANZ <--
    content: @Composable ColumnScope.() -> Unit,
) {
    // ANZ -->
    CompositionLocalProvider(LocalMoreUseContainer provides useContainer) {
        if (!useContainer) {
            Column {
                content()
            }
            return@CompositionLocalProvider
        }
        // ANZ <--
        Column {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                ),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 12.dp, bottom = 8.dp),
            )
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 2.dp,
            ) {
                Column {
                    content()
                }
            }
        }
        // ANZ -->
    }
    // ANZ <--
}

@Composable
fun MoreItem(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconPainter: Painter? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
) {
    // ANZ -->
    val useContainer = LocalMoreUseContainer.current
    // ANZ <--
    Surface(
        onClick = onClick,
        color = Color.Transparent,
    ) {
        Row(
            // ANZ -->
            modifier = Modifier
                .fillMaxWidth()
                .then(if (useContainer) Modifier else Modifier.sizeIn(minHeight = 56.dp))
                .padding(horizontal = 16.dp, vertical = if (useContainer) 12.dp else 16.dp),
            // ANZ <--
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null || iconPainter != null) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(24.dp),
                    )
                } else if (iconPainter != null) {
                    Icon(
                        painter = iconPainter,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(24.dp),
                    )
                }
                // ANZ -->
                Spacer(modifier = Modifier.width(if (useContainer) 16.dp else 24.dp))
                // ANZ <--
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    // ANZ -->
                    style = if (useContainer) {
                        MaterialTheme.typography.bodyLarge
                    } else {
                        MaterialTheme.typography.titleLarge.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Normal,
                        )
                    },
                    color = if (useContainer) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    // ANZ <--
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        // ANZ -->
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (useContainer) 0.6f else 0.78f),
                        // ANZ <--
                    )
                }
            }
            // ANZ -->
            if (useContainer) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                )
            }
            // ANZ <--
        }
    }
}
