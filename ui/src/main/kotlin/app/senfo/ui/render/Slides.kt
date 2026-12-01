package app.senfo.ui.render

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.sul.Values
import app.senfo.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

/** A motion presentation: story-style progress, tap or swipe to move, each slide's parts animate in. */
@Composable
fun SSlides(p: Props, m: Modifier) {
    val mood = LocalMood.current
    val slides = p.list("slides").map { if (it is Map<*, *>) it else mapOf("title" to Values.str(it)) }
    if (slides.isEmpty()) { SEmpty("The slides are on their way…", "🎞️", m); return }
    var local by remember(slides.size) { mutableIntStateOf(0) }
    val idx = (if (p.has("bind")) Values.num(p.bound()).toInt() else local).coerceIn(0, slides.size - 1)
    fun go(i: Int) { val n = i.coerceIn(0, slides.size - 1); if (p.has("bind")) p.assignBind(n.toDouble()) else local = n }
    val auto = p.num("auto", 0.0).let { if (p.bool("auto") && it <= 1.0) 6.0 else it }
    if (auto > 0) LaunchedEffect(idx) { delay((auto * 1000).toLong()); go(if (idx < slides.size - 1) idx + 1 else 0) }
    val motion = p.str("motion", "slide")
    val hDp = p.num("h", 540.0)
    var forward by remember { mutableStateOf(true) }
    val t = rememberInfiniteTransition(label = "deck")
    val drift by t.animateFloat(0f, 6.283f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "drift")

    Box(m.fillMaxWidth().height(hDp.dp).clip(Senfo.HeroShape)
        .pointerInput(slides.size, idx) {
            detectTapGestures { o -> if (o.x > size.width * 0.35f) { forward = true; go(idx + 1) } else { forward = false; go(idx - 1) } }
        }
        .pointerInput(slides.size, idx) {
            var dx = 0f
            detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = { if (dx < -60) { forward = true; go(idx + 1) } else if (dx > 60) { forward = false; go(idx - 1) } }) { _, d -> dx += d }
        }) {
        AnimatedContent(idx, transitionSpec = {
            val dir = if (forward) 1 else -1
            when (motion) {
                "zoom" -> (scaleIn(tween(520, easing = FastOutSlowInEasing), initialScale = 0.82f) + fadeIn(tween(420))) togetherWith (scaleOut(tween(420), targetScale = 1.12f) + fadeOut(tween(300)))
                "fade" -> fadeIn(tween(600)) togetherWith fadeOut(tween(400))
                "flip" -> (slideInVertically(tween(520, easing = FastOutSlowInEasing)) { it * dir } + fadeIn()) togetherWith (slideOutVertically(tween(420)) { -it * dir / 2 } + fadeOut())
                else -> (slideInHorizontally(tween(480, easing = FastOutSlowInEasing)) { it * dir } + fadeIn()) togetherWith (slideOutHorizontally(tween(420)) { -it * dir / 3 } + fadeOut())
            }
        }, label = "slide") { i -> SlideFace(slides[i], i, mood, drift) }

        // story-style progress bars and counter
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val fg = Mood.onColor(slideBg(slides[idx], idx, mood))
            slides.indices.forEach { i -> Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(fg.copy(alpha = if (i <= idx) 0.95f else 0.3f))) }
        }
        Text("${idx + 1} / ${slides.size}", style = SenfoType.caption, color = Mood.onColor(slideBg(slides[idx], idx, mood)).copy(alpha = 0.7f),
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp))
    }
}

private fun slideBg(s: Map<*, *>, i: Int, mood: Mood): Color =
    Mood.parseColor(Values.str(s["bg"])) ?: if (i % 2 == 0) mood.seed else Hsl.of(mood.seed).let { it.copy(h = (it.h + 28f) % 360f, l = (it.l * 0.8f).coerceAtLeast(0.2f)) }.toColor()

@Composable
private fun SlideFace(s: Map<*, *>, i: Int, mood: Mood, drift: Float) {
    val bg = slideBg(s, i, mood)
    val fg = Mood.onColor(bg)
    val deep = Hsl.of(bg).let { it.copy(l = (it.l - 0.14f).coerceAtLeast(0.06f), h = (it.h + 20f) % 360f) }.toColor()
    val layout = Values.str(s["layout"]).ifEmpty { when { s["stat"] != null -> "big"; s["quote"] != null -> "quote"; s["bullets"] != null -> "bullets"; else -> "title" } }
    // staggered entrance for the slide's parts
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(120); enter.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    fun part(k: Int) = Modifier.graphicsLayer {
        val v = ((enter.value - k * 0.12f) / 0.6f).coerceIn(0f, 1f)
        alpha = v; translationY = (1 - v) * 40f
    }
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(bg, deep))).drawBehind {
        // slow drifting light blobs
        drawCircle(Color.White.copy(alpha = 0.10f), size.width * 0.55f, Offset(size.width * (0.85f + 0.06f * cos(drift)), size.height * (0.12f + 0.04f * sin(drift))))
        drawCircle(Color.White.copy(alpha = 0.07f), size.width * 0.35f, Offset(size.width * (0.1f + 0.05f * sin(drift)), size.height * (0.92f + 0.03f * cos(drift))))
    }.padding(start = 28.dp, end = 28.dp, top = 48.dp, bottom = 44.dp)) {
        val title = Values.str(s["title"]); val sub = Values.str(s["sub"] ?: s["subtitle"])
        val art = Values.str(s["art"] ?: s["emoji"] ?: s["icon"])
        when (layout) {
            "big" -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                if (title.isNotEmpty()) Text(title.uppercase(), style = SenfoType.label.copy(letterSpacing = 2.sp), color = fg.copy(alpha = 0.75f), modifier = part(0))
                Text(Values.str(s["stat"] ?: s["value"] ?: title), style = SenfoType.display.copy(fontSize = 92.sp, lineHeight = 96.sp, letterSpacing = (-3).sp), color = fg, modifier = part(1))
                if (sub.isNotEmpty()) Text(sub, style = SenfoType.title, color = fg.copy(alpha = 0.85f), modifier = part(2))
            }
            "quote" -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                Text("“", style = SenfoType.display.copy(fontSize = 120.sp, lineHeight = 90.sp), color = fg.copy(alpha = 0.35f), modifier = part(0))
                Text(Values.str(s["quote"] ?: title), style = SenfoType.headline.copy(fontSize = 28.sp, lineHeight = 36.sp, fontStyle = FontStyle.Italic, fontWeight = FontWeight.SemiBold), color = fg, modifier = part(1))
                if (sub.isNotEmpty()) Text("— $sub", style = SenfoType.body, color = fg.copy(alpha = 0.8f), modifier = part(2).padding(top = 16.dp))
            }
            "bullets", "list" -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                if (art.isNotEmpty()) Text(art, fontSize = 44.sp, modifier = part(0).padding(bottom = 12.dp))
                Text(title, style = SenfoType.display.copy(fontSize = 34.sp, lineHeight = 40.sp), color = fg, modifier = part(0))
                Spacer(Modifier.height(20.dp))
                Values.list(s["bullets"] ?: s["points"]).take(7).forEachIndexed { k, b ->
                    Row(part(k + 1).padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 9.dp).size(8.dp).clip(CircleShape).background(fg))
                        Spacer(Modifier.width(14.dp))
                        Text(Values.str(b), style = SenfoType.body.copy(fontSize = 19.sp, lineHeight = 27.sp, fontWeight = FontWeight.Medium), color = fg)
                    }
                }
            }
            "split" -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Text(art.ifEmpty { "✨" }, fontSize = 96.sp, modifier = part(0).graphicsLayer { translationY = 8f * sin(drift * 3) })
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = SenfoType.headline, color = fg, modifier = part(1))
                    if (sub.isNotEmpty()) Text(sub, style = SenfoType.body, color = fg.copy(alpha = 0.85f), modifier = part(2).padding(top = 8.dp))
                }
            }
            else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                if (art.isNotEmpty()) Box(part(0).size(132.dp).graphicsLayer { translationY = 10f * sin(drift * 3); rotationZ = -6f }.clip(RoundedCornerShape(36.dp)).background(Color.White.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center) { Text(art, fontSize = 72.sp) }
                Spacer(Modifier.height(28.dp))
                Text(title, style = SenfoType.display.copy(fontSize = 40.sp, lineHeight = 46.sp), color = fg, textAlign = TextAlign.Center, modifier = part(1))
                if (sub.isNotEmpty()) Text(sub, style = SenfoType.title.copy(fontWeight = FontWeight.Medium), color = fg.copy(alpha = 0.8f), textAlign = TextAlign.Center, modifier = part(2).padding(top = 10.dp))
            }
        }
    }
}
