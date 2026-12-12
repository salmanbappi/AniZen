package mihon.icons.materialsymbols.roundedfilled

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.RoundedFilled.Extension: ImageVector
    get() {
        if (_extension != null) {
            return _extension!!
        }
        _extension = ImageVector.Builder(
            name = "MaterialSymbols.RoundedFilled.Extension",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        ).apply {
            group(translationX = -0f, translationY = 960f) {
                path(
                    fill = SolidColor(Color.Black),
                    pathData = PathParser().parsePathString("M200-120q-34 0-57-23t-23-57v-125q0-11 8-19.5t19-10.5q39-8 66-36.5t27-68.5q0-39-27-67t-66-37q-11-3-19-11.5t-8-19.5v-125q0-33 23.5-56.5T200-800h122q7-51 46-85.5t92-34.5q52 0 91 34.5t47 85.5h122q33 0 56.5 23.5T800-720v134q36 18 58 52t22 74q0 41-22 75t-58 51v134q0 34-23.5 57T720-120H200Z").toNodes(),
                )
            }
        }.build()
        return _extension!!
    }

private var _extension: ImageVector? = null
