package eu.kanade.presentation.more.settings.widget

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun PreferenceGroupHeader(
    title: String,
    // ANZ -->
    useContainer: Boolean = true,
    // ANZ <--
) {
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxWidth()
            // ANZ -->
            .padding(
                bottom = 8.dp,
                top = 14.dp,
                start = if (useContainer) 12.dp else 0.dp,
            ),
            // ANZ <--
    ) {
        Text(
            // ANZ -->
            text = if (useContainer) title.uppercase() else title,
            color = if (useContainer) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(horizontal = PrefsHorizontalPadding),
            style = if (useContainer) {
                MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                )
            } else {
                MaterialTheme.typography.bodyMedium
            },
            // ANZ <--
        )
    }
}
