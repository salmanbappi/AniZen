package mihon.icons.materialsymbols.rounded

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.Rounded.Notes: ImageVector
    get() {
        if (_notes != null) {
            return _notes!!
        }
        _notes = ImageVector.Builder(
            name = "MaterialSymbols.Rounded.Notes",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                pathData = PathParser().parsePathString("M4,18q-0.42,0-0.71-0.29Q3,17.43 3,17t0.29-0.71T4,16H14q0.43,0 0.71,0.29T15,17t-0.29,0.71T14,18H4Zm0-5q-0.42,0-0.71-0.29Q3,12.43 3,12t0.29-0.71T4,11H20q0.43,0 0.71,0.29T21,12t-0.29,0.71T20,13H4ZM4,8Q3.58,8 3.29,7.71Q3,7.43 3,7T3.29,6.29T4,6H20q0.43,0 0.71,0.29T21,7T20.71,7.71T20,8H4Z").toNodes(),
            )
        }.build()
        return _notes!!
    }

private var _notes: ImageVector? = null
