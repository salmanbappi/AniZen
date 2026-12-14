package mihon.icons.materialsymbols.rounded

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.Rounded.MobileLandscape: ImageVector
    get() {
        if (_mobileLandscape != null) {
            return _mobileLandscape!!
        }
        _mobileLandscape = ImageVector.Builder(
            name = "MaterialSymbols.Rounded.MobileLandscape",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        ).apply {
            group(translationX = -0f, translationY = 960f) {
                addPath(
                    fill = SolidColor(Color.Black),
                    pathData = PathParser().parsePathString("M120-200q-33 0-56.5-23.5T40-280v-400q0-33 23.5-56.5T120-760h124q7-18 22-29t34-11h80q19 0 34 11t22 29h404q33 0 56.5 23.5T920-680v400q0 33-23.5 56.5T840-200H120Zm720-80v-400H120v400h720ZM120-680v400-400Zm108.5 228.5Q240-463 240-480t-11.5-28.5Q217-520 200-520t-28.5 11.5Q160-497 160-480t11.5 28.5Q183-440 200-440t28.5-11.5Z").toNodes(),
                )
            }
        }.build()
        return _mobileLandscape!!
    }

private var _mobileLandscape: ImageVector? = null
