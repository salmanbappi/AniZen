package mihon.icons.materialsymbols.rounded

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.Rounded.MobileLockPortrait: ImageVector
    get() {
        if (_mobileLockPortrait != null) {
            return _mobileLockPortrait!!
        }
        _mobileLockPortrait = ImageVector.Builder(
            name = "MaterialSymbols.Rounded.MobileLockPortrait",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        ).apply {
            group(translationX = -0f, translationY = 960f) {
                addPath(
                    fill = SolidColor(Color.Black),
                    pathData = PathParser().parsePathString("M280-40q-33 0-56.5-23.5T200-120v-720q0-33 23.5-56.5T280-920h400q33 0 56.5 23.5T760-840v124q18 7 29 22t11 34v80q0 19-11 34t-29 22v404q0 33-23.5 56.5T680-40H280Zm0-80h400v-720H280v720Zm0 0v-720 720Zm114-200h172q14 0 24-10t10-24v-132q0-14-10-24t-24-10h-6v-40q0-33-23.5-56.5T480-640q-33 0-56.5 23.5T400-560v40h-6q-14 0-24 10t-10 24v132q0 14 10 24t24 10Zm46-200v-40q0-17 11.5-28.5T480-600q17 0 28.5 11.5T520-560v40h-80Z").toNodes(),
                )
            }
        }.build()
        return _mobileLockPortrait!!
    }

private var _mobileLockPortrait: ImageVector? = null
