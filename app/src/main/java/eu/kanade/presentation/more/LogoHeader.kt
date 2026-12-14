package eu.kanade.presentation.more

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.R

@Composable
fun LogoHeader(
    // ANZ -->
    iconPadding: PaddingValues = PaddingValues(vertical = 32.dp),
    showDivider: Boolean = false,
    // ANZ <--
) {
    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AsyncImage(
            model = R.drawable.ic_splash_logo,
            contentDescription = null,
            // ANZ -->
            modifier = Modifier
                .padding(iconPadding)
                .size(64.dp),
            // ANZ <--
        )
        // ANZ -->
        if (showDivider) {
            HorizontalDivider()
        }
        // ANZ <--
    }
}
