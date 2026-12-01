package app.senfo.ui.theme

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.runtime.IconLibrary

/** Premium line icons by name, built once and cached. */
object LineIcons {
    private val cache = HashMap<String, ImageVector>()

    fun vector(spec: String?): ImageVector? {
        val e = IconLibrary.find(spec) ?: return null
        return synchronized(cache) {
            cache.getOrPut(e.name) {
                ImageVector.Builder(e.name, 24.dp, 24.dp, 24f, 24f).addPath(
                    PathParser().parsePathString(e.path).toNodes(), fill = null, stroke = SolidColor(Color.Black),
                    strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                ).build()
            }
        }
    }
}

/**
 * Draws `spec` as a line icon when it names one ("dumbbell", "shopping-cart"), else as text (an emoji).
 * Every icon prop in generated apps goes through here, so models can use either.
 */
@Composable
fun Glyph(spec: String, size: Dp, tint: Color, modifier: Modifier = Modifier) {
    val v = LineIcons.vector(spec)
    if (v != null) Icon(v, contentDescription = null, tint = tint, modifier = modifier.size(size))
    else Text(spec, fontSize = (size.value * 0.92f).sp, modifier = modifier)
}
