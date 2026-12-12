package mihon.icons.materialsymbols.rounded

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.Rounded.KeyboardDoubleArrowRight: ImageVector
    get() {
        if (_keyboardDoubleArrowRight != null) {
            return _keyboardDoubleArrowRight!!
        }
        _keyboardDoubleArrowRight = ImageVector.Builder(
            name = "MaterialSymbols.Rounded.KeyboardDoubleArrowRight",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                pathData = PathParser().parsePathString("M9.58,12L5.7,8.1Q5.43,7.82 5.41,7.41T5.7,6.7Q5.98,6.43 6.4,6.43T7.1,6.7l4.6,4.6q0.15,0.15 0.21,0.33T11.98,12t-0.06,0.38T11.7,12.7L7.1,17.3q-0.28,0.27-0.69,0.29T5.7,17.3q-0.27-0.28-0.27-0.7T5.7,15.9L9.58,12Zm6.6,0L12.3,8.1q-0.28-0.28-0.29-0.69T12.3,6.7Q12.58,6.43 13,6.43T13.7,6.7l4.6,4.6q0.15,0.15 0.21,0.33T18.58,12t-0.06,0.38T18.3,12.7l-4.6,4.6q-0.28,0.27-0.69,0.29T12.3,17.3q-0.28-0.28-0.28-0.7t0.28-0.7L16.18,12Z").toNodes(),
            )
        }.build()
        return _keyboardDoubleArrowRight!!
    }

private var _keyboardDoubleArrowRight: ImageVector? = null
