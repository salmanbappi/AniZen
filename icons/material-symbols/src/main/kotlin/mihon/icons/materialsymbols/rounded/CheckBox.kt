package mihon.icons.materialsymbols.rounded

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.Rounded.CheckBox: ImageVector
    get() {
        if (_checkBox != null) {
            return _checkBox!!
        }
        _checkBox = ImageVector.Builder(
            name = "MaterialSymbols.Rounded.CheckBox",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                pathData = PathParser().parsePathString("M10.6,13.4L8.45,11.25q-0.28-0.28-0.7-0.28q-0.42,0-0.7,0.28q-0.28,0.27-0.28,0.7t0.28,0.7L9.9,15.5q0.3,0.3 0.7,0.3t0.7-0.3l5.65-5.65q0.28-0.28 0.28-0.7q0-0.42-0.28-0.7q-0.27-0.28-0.7-0.28t-0.7,0.28L10.6,13.4ZM5,21q-0.83,0-1.41-0.59T3,19V5Q3,4.17 3.59,3.59T5,3H19q0.83,0 1.41,0.59T21,5V19q0,0.82-0.59,1.41T19,21H5Zm0-2H19V5H5V19ZM5,5V19V5Z").toNodes(),
            )
        }.build()
        return _checkBox!!
    }

private var _checkBox: ImageVector? = null
