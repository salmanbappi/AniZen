package mihon.icons.materialsymbols.rounded

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.Rounded.SwapCalls: ImageVector
    get() {
        if (_swapCalls != null) {
            return _swapCalls!!
        }
        _swapCalls = ImageVector.Builder(
            name = "MaterialSymbols.Rounded.SwapCalls",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        ).apply {
            group(translationX = -0f, translationY = 960f) {
                path(
                    fill = SolidColor(Color.Black),
                    pathData = PathParser().parsePathString("M200-354v-286q0-66 47-113t113-47q66 0 113 47t47 113v280q0 33 23.5 56.5T600-280q33 0 56.5-23.5T680-360v-286l-35 35q-12 12-28.5 11.5T588-612q-11-12-11.5-28t11.5-28l104-104q6-6 13-8.5t15-2.5q8 0 15 2.5t13 8.5l104 104q12 12 11.5 28T852-612q-12 12-28.5 12.5T795-611l-35-35v286q0 66-47 113t-113 47q-66 0-113-47t-47-113v-280q0-33-23.5-56.5T360-720q-33 0-56.5 23.5T280-640v286l35-35q12-12 28.5-11.5T372-388q11 12 11.5 28T372-332L268-228q-6 6-13 8.5t-15 2.5q-8 0-15-2.5t-13-8.5L108-332q-12-12-11.5-28t11.5-28q12-12 28.5-12.5T165-389l35 35Z").toNodes(),
                )
            }
        }.build()
        return _swapCalls!!
    }

private var _swapCalls: ImageVector? = null
