package app.senfo.ui.render

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.sul.Values
import app.senfo.ui.theme.*
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

private const val MAX_POINTS = 400

/** Series colours: the app's mood first, then the Senfo palette. */
@Composable
fun seriesColors(): List<Color> { val mood = LocalMood.current; return listOf(mood.seed, mood.accent) + Senfo.Palette.filter { it != mood.seed } }

@Composable
fun SChart(p: Props, m: Modifier) {
    val c = LocalSenfoColors.current
    if (p.loading("data")) { Shimmer(m.fillMaxWidth().height(200.dp)); return }
    val rows = p.list("data")
    if (rows.isEmpty()) { SEmpty(p.failed("data") ?: "No data yet", "📊", m); return }
    val xKey = p.strOrNull("x"); val yKey = p.strOrNull("y")
    // aggregate big data before drawing (data never goes to the model; the phone does the maths)
    val points: List<Pair<String, Double>> = rows.mapIndexed { i, r ->
        val x = if (r is Map<*, *>) Values.str(xKey?.let { r[it] } ?: r.values.firstOrNull { it is String } ?: (i + 1)) else (i + 1).toString()
        val y = if (r is Map<*, *>) Values.num(yKey?.let { r[it] } ?: r.values.firstOrNull { it is Number }) else Values.num(r)
        x to y
    }.let { pts -> if (pts.size > MAX_POINTS) pts.chunked((pts.size + MAX_POINTS - 1) / MAX_POINTS).map { ch -> ch.first().first to ch.sumOf { it.second } / ch.size } else pts }
    val type = p.str("type", "bar").lowercase()
    val anim = remember(points.size, type) { Animatable(0f) }
    LaunchedEffect(points.size, type) { anim.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    val colors = seriesColors()
    Column(m.fillMaxWidth().clip(Senfo.CardShape).background(c.surface).border(1.dp, c.line, Senfo.CardShape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        p.strOrNull("label")?.let { Text(it, style = SenfoType.heading, color = c.ink) }
        when (type) {
            "pie", "donut", "doughnut" -> PieChart(points, type != "pie", anim.value, colors)
            "line", "area" -> LineChart(points, type == "area", anim.value, colors[0], c)
            else -> BarChart(points, anim.value, colors, c)
        }
    }
}

private fun shortLabel(s: String): String {
    // dates like 2026-11-30 -> 30 Nov ; long text -> trimmed
    Regex("""^\d{4}-(\d{2})-(\d{2})""").find(s)?.let { val (mo, d) = it.destructured
        val names = listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")
        return "${d.trimStart('0')} ${names.getOrElse(mo.toInt() - 1) { mo }}" }
    return if (s.length > 8) s.take(7) + "…" else s
}

@Composable
private fun BarChart(points: List<Pair<String, Double>>, t: Float, colors: List<Color>, c: SenfoColors) {
    val maxV = max(points.maxOf { it.second }, 0.0).let { if (it == 0.0) 1.0 else it }
    val labelEvery = maxOf(1, points.size / 7)
    Row(Modifier.fillMaxWidth().height(190.dp), horizontalArrangement = Arrangement.spacedBy(if (points.size > 20) 2.dp else 8.dp), verticalAlignment = Alignment.Bottom) {
        points.forEachIndexed { i, (x, y) ->
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                if (points.size <= 8) Text(Builtinsish.compact(y), style = SenfoType.caption.copy(fontSize = 10.sp), color = c.muted, maxLines = 1)
                val frac = (y / maxV).toFloat().coerceIn(0f, 1f) * t
                Box(Modifier.fillMaxWidth().fillMaxHeight(frac.coerceAtLeast(0.01f) * 0.82f).clip(RoundedCornerShapeDp(10))
                    .background(Brush.verticalGradient(listOf(colors[0], colors[1].copy(alpha = 0.75f)))))
                Spacer(Modifier.height(6.dp))
                Text(if (i % labelEvery == 0) shortLabel(x) else "", style = SenfoType.caption.copy(fontSize = 10.sp), color = c.muted, maxLines = 1, overflow = TextOverflow.Clip)
            }
        }
    }
}

/** Avoid a ui→core import cycle just for formatting. */
object Builtinsish { fun compact(d: Double) = app.senfo.sul.Builtins.compact(d) }

@Composable
private fun LineChart(points: List<Pair<String, Double>>, area: Boolean, t: Float, color: Color, c: SenfoColors) {
    val minV = points.minOf { it.second }; val maxV = points.maxOf { it.second }
    val range = (maxV - minV).let { if (it == 0.0) 1.0 else it }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(Builtinsish.compact(maxV), style = SenfoType.caption, color = c.muted)
            Text("low ${Builtinsish.compact(minV)}", style = SenfoType.caption, color = c.muted)
        }
        Canvas(Modifier.fillMaxWidth().height(170.dp).padding(vertical = 8.dp)) {
            val n = points.size
            val dx = if (n > 1) size.width / (n - 1) else size.width
            fun pt(i: Int) = Offset(i * dx, size.height - ((points[i].second - minV) / range).toFloat() * size.height)
            // grid
            repeat(3) { g -> val y = size.height * g / 2f; drawLine(c.line, Offset(0f, y), Offset(size.width, y), 1f) }
            val path = Path(); val shown = maxOf(1, (n * t).toInt())
            for (i in 0 until shown) { val o = pt(i); if (i == 0) path.moveTo(o.x, o.y) else {
                val prev = pt(i - 1); val mx = (prev.x + o.x) / 2; path.cubicTo(mx, prev.y, mx, o.y, o.x, o.y) } }
            if (area && shown > 1) {
                val fill = Path().apply { addPath(path); lineTo(pt(shown - 1).x, size.height); lineTo(0f, size.height); close() }
                drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), color.copy(alpha = 0.02f))))
            }
            drawPath(path, color, style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (n <= 31) for (i in 0 until shown) drawCircle(color, 6f, pt(i))
            drawCircle(Color.White, 5f, pt(shown - 1)); drawCircle(color, 9f, pt(shown - 1), style = Stroke(4f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(shortLabel(points.first().first), style = SenfoType.caption, color = c.muted)
            if (points.size > 2) Text(shortLabel(points[points.size / 2].first), style = SenfoType.caption, color = c.muted)
            Text(shortLabel(points.last().first), style = SenfoType.caption, color = c.muted)
        }
    }
}

@Composable
private fun PieChart(points0: List<Pair<String, Double>>, donut: Boolean, t: Float, colors: List<Color>) {
    val c = LocalSenfoColors.current
    // keep the top 7 slices and fold the rest into "Other"
    val sorted = points0.filter { it.second > 0 }.sortedByDescending { it.second }
    val points = if (sorted.size > 8) sorted.take(7) + ("Other" to sorted.drop(7).sumOf { it.second }) else sorted
    val total = points.sumOf { it.second }.let { if (it == 0.0) 1.0 else it }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                var start = -90f
                points.forEachIndexed { i, (_, v) ->
                    val sweep = (v / total * 360f).toFloat() * t
                    if (donut) drawArc(colors[i % colors.size], start, (sweep - 2f).coerceAtLeast(0.5f), false, style = Stroke(width = size.minDimension * 0.18f, cap = StrokeCap.Butt),
                        topLeft = Offset(size.minDimension * 0.09f, size.minDimension * 0.09f), size = Size(size.minDimension * 0.82f, size.minDimension * 0.82f))
                    else drawArc(colors[i % colors.size], start, sweep, true)
                    start += sweep
                }
            }
            if (donut) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Builtinsish.compact(points0.sumOf { it.second }), style = SenfoType.heading, color = c.ink)
                Text("total", style = SenfoType.caption, color = c.muted)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            points.forEachIndexed { i, (k, v) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(colors[i % colors.size]))
                    Text(k.ifBlank { "—" }, style = SenfoType.caption, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 110.dp))
                    Text("${Math.round(v / total * 100)}%", style = SenfoType.caption, fontWeight = FontWeight.Bold, color = c.muted)
                }
            }
        }
    }
}

@Composable
fun SProgress(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val max = p.num("max", 1.0).let { if (it == 0.0) 1.0 else it }
    val frac by animateFloatAsState((p.num("value", 0.0) / max).toFloat().coerceIn(0f, 1f), spring(stiffness = 120f), label = "prog")
    Column(m.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        p.strOrNull("label")?.let { l -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(l, style = SenfoType.caption, color = c.muted); Text("${Math.round(frac * 100)}%", style = SenfoType.caption, fontWeight = FontWeight.Bold, color = mood.seed) } }
        Box(Modifier.fillMaxWidth().height(12.dp).clip(Senfo.PillShape).background(mood.container)) {
            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(Senfo.PillShape).background(mood.gradient))
        }
    }
}

@Composable
fun SRing(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val max = p.num("max", 1.0).let { if (it == 0.0) 1.0 else it }
    val frac by animateFloatAsState((p.num("value", 0.0) / max).toFloat().coerceIn(0f, 1f), spring(stiffness = 80f), label = "ring")
    Column(m, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                drawArc(mood.container, 0f, 360f, false, style = Stroke(26f, cap = StrokeCap.Round))
                drawArc(Brush.sweepGradient(listOf(mood.seed, mood.accent, mood.seed)), -90f, 360f * frac, false, style = Stroke(26f, cap = StrokeCap.Round))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(p.str("center", "${Math.round(frac * 100)}%"), style = SenfoType.title, color = c.ink)
                p.strOrNull("label")?.let { Text(it, style = SenfoType.caption, color = c.muted) }
            }
        }
    }
}

@Composable
fun SGauge(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val min = p.num("min", 0.0); val max = p.num("max", 100.0).let { if (it <= min) min + 1 else it }
    val raw = p.num("value", min)
    val frac by animateFloatAsState(((raw - min) / (max - min)).toFloat().coerceIn(0f, 1f), spring(stiffness = 200f), label = "gauge")
    Column(m.fillMaxWidth().clip(Senfo.CardShape).background(c.surface).border(1.dp, c.line, Senfo.CardShape).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        p.strOrNull("label")?.let { Text(it, style = SenfoType.caption, color = c.muted) }
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val r = minOf(size.width / 2, size.height) * 0.9f
            val center = Offset(size.width / 2, size.height)
            val tl = Offset(center.x - r, center.y - r); val sz = Size(r * 2, r * 2)
            drawArc(mood.container, 180f, 180f, false, tl, sz, style = Stroke(22f, cap = StrokeCap.Round))
            drawArc(mood.gradient, 180f, 180f * frac, false, tl, sz, style = Stroke(22f, cap = StrokeCap.Round))
            val a = Math.toRadians((180 + 180 * frac).toDouble())
            drawLine(c.ink, center, Offset(center.x + (r * 0.75f * cos(a)).toFloat(), center.y + (r * 0.75f * sin(a)).toFloat()), 6f, StrokeCap.Round)
            drawCircle(c.ink, 9f, center)
        }
        Text(Values.fmtNum(Math.round(raw * 10) / 10.0) + p.str("unit").let { if (it.isEmpty()) "" else " $it" }, style = SenfoType.title, color = c.ink)
    }
}
