package mihon.icons.materialsymbols.rounded

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.Rounded.LabelOff: ImageVector
    get() {
        if (_labelOff != null) {
            return _labelOff!!
        }
        _labelOff = ImageVector.Builder(
            name = "MaterialSymbols.Rounded.LabelOff",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        ).apply {
            group(translationX = -0f, translationY = 960f) {
                path(
                    fill = SolidColor(Color.Black),
                    pathData = PathParser().parsePathString("m757-317-57-57 80-106-180-240H354l-80-80h326q19 0 36 8.5t28 23.5l180 240q16 21 16 48t-16 48l-87 115Zm-597 77h448L160-688v448Zm0 80q-33 0-56.5-23.5T80-240v-480q0-11 2.5-20.5T90-758l-34-34q-11-11-11-28t11-28q11-11 28-11t28 11l736 736q11 11 11.5 27.5T848-56q-11 11-28 11t-28-11L661-187q-10 13-24 20t-31 7H160Zm224-304Zm183-83Z").toNodes(),
                )
            }
        }.build()
        return _labelOff!!
    }

private var _labelOff: ImageVector? = null
