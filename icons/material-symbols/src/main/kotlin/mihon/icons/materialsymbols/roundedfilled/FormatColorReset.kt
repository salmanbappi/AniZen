package mihon.icons.materialsymbols.roundedfilled

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols

val MaterialSymbols.RoundedFilled.FormatColorReset: ImageVector
    get() {
        if (_formatColorReset != null) {
            return _formatColorReset!!
        }
        _formatColorReset = ImageVector.Builder(
            name = "MaterialSymbols.RoundedFilled.FormatColorReset",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        ).apply {
            group(translationX = -0f, translationY = 960f) {
                path(
                    fill = SolidColor(Color.Black),
                    pathData = PathParser().parsePathString("M706-658q44 42 69 99.5T800-436q0 21-3 41t-8 40q-5 18-24 22.5t-33-9.5L364-710q-12-12-11.5-28t12.5-28l73-73q9-9 20-13t22-4q11 0 22 4.5t20 12.5l184 181ZM480-120q-133 0-226.5-92.5T160-436q0-51 16-98t48-90L84-764q-11-11-11-28t11-28q11-11 28-11t28 11l680 680q11 11 11 28t-11 28q-11 11-28 11t-28-11l-96-96q-41 29-88 44.5T480-120Z").toNodes(),
                )
            }
        }.build()
        return _formatColorReset!!
    }

private var _formatColorReset: ImageVector? = null
