package mihon.icons.materialsymbols.automirroredroundedfilled

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.AutoMirroredRoundedFilled.ViewList: ImageVector
    get() {
        if (_viewList != null) {
            return _viewList!!
        }
        _viewList = ImageVector.Builder(
            name = "MaterialSymbols.AutoMirroredRoundedFilled.ViewList",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
            autoMirror = true,
        ).apply {
            group(translationX = -0f, translationY = 960f) {
                path(
                    fill = SolidColor(Color.Black),
                    pathData = PathParser().parsePathString("M400-160q-17 0-28.5-11.5T360-200v-80q0-17 11.5-28.5T400-320h440q17 0 28.5 11.5T880-280v80q0 17-11.5 28.5T840-160H400ZM120-640q-17 0-28.5-11.5T80-680v-80q0-17 11.5-28.5T120-800h120q17 0 28.5 11.5T280-760v80q0 17-11.5 28.5T240-640H120Zm0 240q-17 0-28.5-11.5T80-440v-80q0-17 11.5-28.5T120-560h120q17 0 28.5 11.5T280-520v80q0 17-11.5 28.5T240-400H120Zm0 240q-17 0-28.5-11.5T80-200v-80q0-17 11.5-28.5T120-320h120q17 0 28.5 11.5T280-280v80q0 17-11.5 28.5T240-160H120Zm280-240q-17 0-28.5-11.5T360-440v-80q0-17 11.5-28.5T400-560h440q17 0 28.5 11.5T880-520v80q0 17-11.5 28.5T840-400H400Zm0-240q-17 0-28.5-11.5T360-680v-80q0-17 11.5-28.5T400-800h440q17 0 28.5 11.5T880-760v80q0 17-11.5 28.5T840-640H400Z").toNodes(),
                )
            }
        }.build()
        return _viewList!!
    }

private var _viewList: ImageVector? = null
