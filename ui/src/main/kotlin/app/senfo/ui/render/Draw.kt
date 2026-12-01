package app.senfo.ui.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.sul.Values
import app.senfo.ui.theme.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Cap on shapes per frame, so a runaway `range(100000)` can't freeze the phone. */
const val MAX_SHAPES = 1500

/**
 * Free 2D canvas. `shapes` is re-evaluated every frame with `t` (seconds), `w`/`h` (canvas size in dp)
 * and `tx`/`ty` (last touch) in scope, so drawings can animate and react to touch without any JS.
 */
@OptIn(ExperimentalTextApi::class)
@Composable
fun SDraw(p: Props, m: Modifier) {
    val c = LocalSenfoColors.current
    val hDp = p.num("h", 300.0)
    val animate = p.bool("animate")
    var t by remember { mutableStateOf(0.0) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    if (animate) LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { now -> t = (now - start) / 1e9 }
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current.density
    val bg = p.strOrNull("bg")?.let { Mood.parseColor(it) } ?: c.surface
    val shapesExpr = p.expr("shapes")
    Canvas(m.fillMaxWidth().height(hDp.dp).clip(Senfo.CardShape).background(bg)
        .pointerInput(Unit) {
            detectTapGestures { o -> touch = o / density; p.fire("onTouch", mapOf("x" to (o.x / density).toDouble(), "y" to (o.y / density).toDouble())) }
        }
        .pointerInput(Unit) {
            detectDragGestures { ch, _ -> val o = ch.position / density; touch = o; p.fire("onTouch", mapOf("x" to o.x.toDouble(), "y" to o.y.toDouble(), "drag" to true)) }
        }) {
        val wDp = size.width / density; val hhDp = size.height / density
        val locals = p.locals + mapOf("t" to t, "w" to wDp.toDouble(), "h" to hhDp.toDouble(),
            "tx" to (touch?.x ?: (wDp / 2)).toDouble(), "ty" to (touch?.y ?: (hhDp / 2)).toDouble(), "touched" to (touch != null))
        val shapes = shapesExpr?.let { e -> p.ctx.rt.withAmbient(locals) { p.ctx.rt.safe { p.ctx.rt.evaluator(locals).eval(e) } } }
        val list = Values.list(shapes).flatMap { if (it is List<*>) it else listOf(it) }.take(MAX_SHAPES)
        list.forEach { s -> (s as? Map<*, *>)?.let { drawShape(it, density, measurer, c.ink) } }
    }
}

private fun Map<*, *>.n(k: String, d: Double = 0.0) = this[k]?.let { Values.numOrNull(it) } ?: d
private fun Map<*, *>.col(k: String): Color? = this[k]?.let { Mood.parseColor(Values.str(it)) }

@OptIn(ExperimentalTextApi::class)
fun DrawScope.drawShape(s: Map<*, *>, d: Float, measurer: TextMeasurer, ink: Color) {
    val kind = Values.str(s["s"] ?: s["shape"] ?: s["type"] ?: "circle").lowercase()
    val x = s.n("x").toFloat() * d; val y = s.n("y").toFloat() * d
    val alpha = s.n("alpha", 1.0).toFloat().coerceIn(0f, 1f)
    val fill = s.col("fill")?.let { it.copy(alpha = it.alpha * alpha) }
    val stroke = s.col("stroke")?.let { it.copy(alpha = it.alpha * alpha) }
    val sw = (s.n("width", 2.0) * d).toFloat()
    val rot = s.n("rot").toFloat()
    val glow = Values.truthy(s["glow"])
    val paintFill = fill ?: if (stroke == null) ink.copy(alpha = alpha) else null
    rotate(rot, Offset(x, y)) {
        when (kind) {
            "circle", "dot" -> {
                val r = (s.n("r", 10.0) * d).toFloat()
                if (glow) (paintFill ?: stroke)?.let { g -> drawCircle(Brush.radialGradient(listOf(g.copy(alpha = 0.55f * g.alpha), Color.Transparent), Offset(x, y), r * 3f), r * 3f, Offset(x, y)) }
                paintFill?.let { drawCircle(it, r, Offset(x, y)) }
                stroke?.let { drawCircle(it, r, Offset(x, y), style = Stroke(sw)) }
            }
            "rect", "box", "square" -> {
                val w = (s.n("w", 40.0) * d).toFloat(); val h = (s.n("h", s.n("w", 40.0)) * d).toFloat()
                val r = CornerRadius((s.n("round") * d).toFloat())
                val tl = Offset(x - w / 2, y - h / 2)
                if (glow) (paintFill ?: stroke)?.let { g -> drawRoundRect(g.copy(alpha = 0.25f * g.alpha), tl - Offset(6 * d, 6 * d), Size(w + 12 * d, h + 12 * d), CornerRadius(r.x + 6 * d)) }
                paintFill?.let { drawRoundRect(it, tl, Size(w, h), r) }
                stroke?.let { drawRoundRect(it, tl, Size(w, h), r, style = Stroke(sw)) }
            }
            "line" -> {
                val end = Offset(s.n("x2").toFloat() * d, s.n("y2").toFloat() * d)
                val col = stroke ?: fill ?: ink.copy(alpha = alpha)
                if (glow) drawLine(col.copy(alpha = 0.3f * col.alpha), Offset(x, y), end, sw * 4, StrokeCap.Round)
                drawLine(col, Offset(x, y), end, sw, StrokeCap.Round)
            }
            "path", "poly", "polygon", "star" -> {
                val pts: List<Offset> = if (kind == "star") {
                    val r = s.n("r", 30.0).toFloat() * d; val inner = r * s.n("inner", 0.45).toFloat(); val k = s.n("points", 5.0).toInt().coerceIn(3, 24)
                    (0 until k * 2).map { i -> val rr = if (i % 2 == 0) r else inner; val a = -PI / 2 + i * PI / k; Offset(x + (cos(a) * rr).toFloat(), y + (sin(a) * rr).toFloat()) }
                } else Values.list(s["pts"] ?: s["points"]).mapNotNull { pt ->
                    when (pt) { is List<*> -> Offset(Values.num(pt.getOrNull(0)).toFloat() * d, Values.num(pt.getOrNull(1)).toFloat() * d)
                        is Map<*, *> -> Offset(pt.n("x").toFloat() * d, pt.n("y").toFloat() * d); else -> null }
                }.take(MAX_SHAPES)
                if (pts.size < 2) return@rotate
                val closed = kind != "path" || Values.truthy(s["closed"])
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    if (Values.truthy(s["smooth"]) && pts.size > 2) for (i in 1 until pts.size) { val a = pts[i - 1]; val b = pts[i]; quadraticBezierTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2) }
                    else pts.drop(1).forEach { lineTo(it.x, it.y) }
                    if (closed) close()
                }
                if (closed) paintFill?.let { drawPath(path, it) }
                val sc = stroke ?: if (!closed) (fill ?: ink.copy(alpha = alpha)) else null
                sc?.let { if (glow) drawPath(path, it.copy(alpha = 0.3f * it.alpha), style = Stroke(sw * 4, cap = StrokeCap.Round, join = StrokeJoin.Round)); drawPath(path, it, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
            "arc" -> {
                val r = (s.n("r", 30.0) * d).toFloat()
                val col = stroke ?: fill ?: ink.copy(alpha = alpha)
                drawArc(col, s.n("start", 0.0).toFloat(), s.n("sweep", 90.0).toFloat(), fill != null && stroke == null, Offset(x - r, y - r), Size(2 * r, 2 * r),
                    style = if (fill != null && stroke == null) androidx.compose.ui.graphics.drawscope.Fill else Stroke(sw, cap = StrokeCap.Round))
            }
            "text", "emoji", "label" -> {
                val txt = Values.str(s["text"] ?: s["emoji"] ?: s["value"] ?: "")
                if (txt.isEmpty()) return@rotate
                val size = s.n("size", if (kind == "emoji") 32.0 else 16.0)
                val style = TextStyle(fontFamily = Fonts.sans, fontSize = size.sp, fontWeight = if (Values.truthy(s["bold"])) FontWeight.Bold else FontWeight.Medium, color = paintFill ?: ink)
                val layout = measurer.measure(withEmoji(txt) ?: androidx.compose.ui.text.AnnotatedString(txt), style)
                drawText(layout, topLeft = Offset(x - layout.size.width / 2f, y - layout.size.height / 2f), alpha = alpha)
            }
        }
    }
}
