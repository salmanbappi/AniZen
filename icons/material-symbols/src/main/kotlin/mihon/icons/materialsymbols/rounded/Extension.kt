package mihon.icons.materialsymbols.rounded

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.Rounded.Extension: ImageVector
    get() {
        if (_extension != null) {
            return _extension!!
        }
        _extension = ImageVector.Builder(
            name = "MaterialSymbols.Rounded.Extension",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        ).apply {
            group(translationX = -0f, translationY = 960f) {
                addPath(
                    fill = SolidColor(Color.Black),
                    pathData = PathParser().parsePathString("M200-200h520v-159q0-11 5.5-21t16.5-15l23-11q16-8 25.5-22t9.5-32q0-17-9.5-31.5T765-514l-22-10q-11-5-17-14.5t-6-21.5v-160H563q-15 0-26.5-9.5T523-754l-5-34q-3-22-19.5-37T460-840q-23 0-39.5 15T401-788l-5 34q-2 15-13.5 24.5T356-720H200v86q56 21 88 68t32 106q0 60-32 107t-88 68v85Zm0 80q-34 0-57-23t-23-57v-125q0-11 8-19.5t19-10.5q39-8 66-36.5t27-68.5q0-39-27-67t-66-37q-11-3-19-11.5t-8-19.5v-125q0-33 23.5-56.5T200-800h122q7-51 46-85.5t92-34.5q52 0 91 34.5t47 85.5h122q33 0 56.5 23.5T800-720v134q36 18 58 52t22 74q0 41-22 75t-58 51v134q0 34-23.5 57T720-120H200Zm300-340Z").toNodes(),
                )
            }
        }.build()
        return _extension!!
    }

private var _extension: ImageVector? = null
