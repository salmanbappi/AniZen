package mihon.icons.custommaterialsymbols.rounded

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols

val CustomMaterialSymbols.Rounded.LabelRefresh: ImageVector
    get() {
        if (_labelRefresh != null) {
            return _labelRefresh!!
        }
        _labelRefresh = ImageVector.Builder(
            name = "CustomMaterialSymbols.Rounded.LabelRefresh",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                pathData = PathParser().parsePathString("M15 4q.48 0 .9.21t.7.59l4.5 6q.4.53.4 1.2t-.4 1.2l-4.5 6q-.28.38-.7.59T15 20h-2q-.42 0-.71-.29Q12 19.43 12 19t.29-.71T13 18h2l4.5-6L15 6H4v4q0 .42-.29.71T3 11t-.71-.29Q2 10.43 2 10V6q0-.82.59-1.41T4 4Z").toNodes(),
            )
            path(
                fill = SolidColor(Color.Black),
                pathData = PathParser().parsePathString("M6.03 22.006q-1.45 0-2.63-.74t-1.8-1.94q-.15-.27-.04-.57t.39-.43.56-.04.44.36q.43.83 1.24 1.34t1.84.52q1.45 0 2.48-1.02t1.02-2.48-1.02-2.47-2.48-1.03q-.72 0-1.35.26t-1.1.74h.7q.32 0 .54.21t.21.54-.21.54-.54.21H2.03q-.42 0-.71-.29-.29-.28-.29-.71v-2.25q0-.33.21-.54t.54-.21.54.21.21.54v.67q.68-.65 1.57-1.04.91-.38 1.93-.38 2.08 0 3.54 1.46t1.46 3.54-1.46 3.54-3.54 1.46").toNodes(),
            )
        }.build()
        return _labelRefresh!!
    }

private var _labelRefresh: ImageVector? = null
