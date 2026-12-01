package app.senfo.ui.render

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import app.senfo.ui.theme.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.sul.Builtins
import app.senfo.sul.Values
import app.senfo.ui.theme.*
import kotlinx.coroutines.delay

// ------------------------------------------------------------------ Timer

@Composable
fun STimer(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val total = p.num("seconds", 60.0).toLong().coerceIn(0, 360_000)
    val up = p.str("mode") == "up"
    var left by remember(total) { mutableLongStateOf(if (up) 0 else total) }
    var running by remember { mutableStateOf(p.bool("auto")) }
    LaunchedEffect(running, total) {
        while (running) {
            delay(1000)
            if (up) left++ else if (left > 0) left--
            if (p.has("bind")) p.assignBind(left.toDouble())
            if (!up && left == 0L) { running = false; p.fire("onDone"); p.ctx.rt.host.haptic("long") }
        }
    }
    val frac = if (up) ((left % 60) / 60f) else if (total == 0L) 0f else left.toFloat() / total
    val animFrac by animateFloatAsState(frac, tween(900, easing = LinearEasing), label = "t")
    Column(m.fillMaxWidth().lifted(Senfo.CardShape, c.dark).clip(Senfo.CardShape).background(c.surface).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        p.strOrNull("label")?.let { Text(it, style = SenfoType.heading, color = c.ink) }
        Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawArc(mood.container, 0f, 360f, false, style = Stroke(22f))
                drawArc(mood.gradient, -90f, 360f * animFrac, false, style = Stroke(22f, cap = StrokeCap.Round))
            }
            Text(Values.str(Builtins.fns["duration"]!!(p.ctx.rt.evaluator(), listOf(left.toDouble()), emptyMap())), style = SenfoType.display, color = c.ink)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Pressable(Modifier.height(52.dp).widthIn(min = 120.dp).clip(Senfo.PillShape).background(mood.seed), onClick = { if (!up && left == 0L) left = total; running = !running }) {
                Text(if (running) "Pause" else if ((!up && left == total) || (up && left == 0L)) "Start" else "Resume", style = SenfoType.body, fontWeight = FontWeight.Bold, color = mood.onSeed)
            }
            Pressable(Modifier.size(52.dp).clip(CircleShape).background(mood.container), onClick = { running = false; left = if (up) 0 else total; if (p.has("bind")) p.assignBind(left.toDouble()) }) {
                Text("↺", fontSize = 22.sp, color = mood.onContainer)
            }
        }
    }
}

// ------------------------------------------------------------------ Quiz

@Composable
fun SQuiz(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val qs0 = p.list("questions").filterIsInstance<Map<*, *>>()
    val qs = remember(qs0.size, p.bool("shuffle")) { if (p.bool("shuffle")) qs0.shuffled() else qs0 }
    if (qs.isEmpty()) { SEmpty(p.failed("questions") ?: "No questions yet", "❓", m); return }
    var idx by remember(qs) { mutableIntStateOf(0) }
    var picked by remember(qs) { mutableStateOf<Int?>(null) }
    var score by remember(qs) { mutableIntStateOf(0) }
    val done = idx >= qs.size
    Column(m.fillMaxWidth().lifted(Senfo.CardShape, c.dark).clip(Senfo.CardShape).background(c.surface).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (done) {
            val pct = score * 100 / qs.size
            val bounce = rememberInfiniteTransition(label = "b").animateFloat(0.9f, 1.1f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "s")
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (pct >= 80) "🏆" else if (pct >= 50) "🌟" else "💪", fontSize = 72.sp, modifier = Modifier.graphicsLayer { scaleX = bounce.value; scaleY = bounce.value })
                Text("$score / ${qs.size}", style = SenfoType.display, color = mood.seed)
                Text(if (pct >= 80) "Amazing work!" else if (pct >= 50) "Nice going!" else "Keep practising!", style = SenfoType.heading, color = c.ink)
                Pressable(Modifier.clip(Senfo.PillShape).background(mood.seed).padding(horizontal = 22.dp, vertical = 12.dp), onClick = { idx = 0; picked = null; score = 0 }) {
                    Text("Play again", fontWeight = FontWeight.Bold, color = mood.onSeed)
                }
            }
            LaunchedEffect(Unit) { if (p.has("bind")) p.assignBind(score.toDouble()); p.fire("onDone", mapOf("score" to score.toDouble(), "total" to qs.size.toDouble())) }
            return@Column
        }
        val q = qs[idx]
        val options = Values.list(q["options"] ?: q["choices"]).map { Values.str(it) }
        val answer = (q["answer"] ?: q["correct"]).let { a -> Values.numOrNull(a)?.toInt()?.takeIf { a !is String || options.none { o -> o == a } } ?: options.indexOf(Values.str(a)) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Question ${idx + 1} of ${qs.size}", style = SenfoType.caption, color = c.muted)
            SBadge("⭐ $score", "mood", Modifier)
        }
        Box(Modifier.fillMaxWidth().height(6.dp).clip(Senfo.PillShape).background(mood.container)) { Box(Modifier.fillMaxWidth((idx.toFloat() / qs.size)).fillMaxHeight().background(mood.seed)) }
        q["art"]?.let { Text(Values.str(it), fontSize = 48.sp, modifier = Modifier.align(Alignment.CenterHorizontally)) }
        Text(Values.str(q["q"] ?: q["question"] ?: q["text"]), style = SenfoType.title, color = c.ink)
        options.forEachIndexed { i, o ->
            val state = when { picked == null -> 0; i == answer -> 1; i == picked -> 2; else -> 3 }
            val bg = when (state) { 1 -> Senfo.Good.copy(alpha = 0.16f); 2 -> Senfo.Bad.copy(alpha = 0.14f); else -> mood.soft }
            val border = when (state) { 1 -> Senfo.Good; 2 -> Senfo.Bad; else -> Color.Transparent }
            Pressable(Modifier.fillMaxWidth().clip(Senfo.ItemShape).background(bg).border(1.5.dp, border, Senfo.ItemShape), enabled = picked == null, onClick = {
                picked = i; if (i == answer) { score++; p.ctx.rt.host.haptic("success") } else p.ctx.rt.host.haptic("error")
            }) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(if (state == 0) c.surface else Color.Transparent), contentAlignment = Alignment.Center) {
                        Text(('A' + i).toString(), style = SenfoType.caption, fontWeight = FontWeight.Bold, color = mood.seed)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(o, style = SenfoType.body, fontWeight = FontWeight.SemiBold, color = c.ink, modifier = Modifier.weight(1f))
                    Text(when (state) { 1 -> "✅"; 2 -> "❌"; else -> "" }, fontSize = 18.sp)
                }
            }
        }
        AnimatedVisibility(picked != null, enter = fadeIn() + expandVertically()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                (q["explain"] ?: q["why"])?.let { Text("💡 " + Values.str(it), style = SenfoType.body, color = c.muted) }
                Pressable(Modifier.fillMaxWidth().height(50.dp).clip(Senfo.PillShape).background(mood.seed), onClick = { idx++; picked = null }) {
                    Text(if (idx == qs.size - 1) "See score" else "Next", fontWeight = FontWeight.Bold, color = mood.onSeed)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Flashcards

@Composable
fun SFlashcards(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val cards = p.list("cards").filterIsInstance<Map<*, *>>()
    if (cards.isEmpty()) { SEmpty("No cards yet", "🃏", m); return }
    var idx by remember(cards.size) { mutableIntStateOf(0) }
    var flipped by remember(idx) { mutableStateOf(false) }
    val rot by animateFloatAsState(if (flipped) 180f else 0f, spring(dampingRatio = 0.7f, stiffness = 200f), label = "flip")
    val card = cards[idx.coerceIn(0, cards.size - 1)]
    Column(m.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(230.dp).graphicsLayer { rotationY = rot; cameraDistance = 14f * density }
            .clip(Senfo.CardShape).background(if (rot <= 90f) mood.gradient else Brush.linearGradient(listOf(c.surface, c.surface)))
            .clickable { flipped = !flipped }.padding(24.dp), contentAlignment = Alignment.Center) {
            if (rot <= 90f) Text(Values.str(card["front"] ?: card["q"] ?: card["word"]), style = SenfoType.display.copy(fontSize = 34.sp), color = mood.onSeed, textAlign = TextAlign.Center)
            else Text(Values.str(card["back"] ?: card["a"] ?: card["meaning"]), style = SenfoType.title, color = c.ink, textAlign = TextAlign.Center, modifier = Modifier.graphicsLayer { rotationY = 180f })
        }
        Text("Tap the card to flip · ${idx + 1}/${cards.size}", style = SenfoType.caption, color = c.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Pressable(Modifier.clip(Senfo.PillShape).background(mood.container).padding(horizontal = 22.dp, vertical = 12.dp), enabled = idx > 0, onClick = { idx-- }) { Text("‹ Back", color = mood.onContainer, fontWeight = FontWeight.Bold) }
            Pressable(Modifier.clip(Senfo.PillShape).background(mood.seed).padding(horizontal = 22.dp, vertical = 12.dp), onClick = { idx = (idx + 1) % cards.size; if (p.has("bind")) p.assignBind(idx.toDouble()) }) { Text("Next ›", color = mood.onSeed, fontWeight = FontWeight.Bold) }
        }
    }
}

// ------------------------------------------------------------------ Story

@Composable
fun SStory(p: Props, m: Modifier) {
    val c = LocalSenfoColors.current
    val pages = p.list("pages").map { if (it is Map<*, *>) it else mapOf("text" to Values.str(it)) }
    if (pages.isEmpty()) { SEmpty("The story is being written…", "📖", m); return }
    var idx by remember(pages.size) { mutableIntStateOf(0) }
    val page = pages[idx.coerceIn(0, pages.size - 1)]
    if (p.bool("auto")) LaunchedEffect(idx) { delay(6000); if (idx < pages.size - 1) idx++ }
    val bg = Mood.parseColor(Values.str(page["bg"])) ?: Senfo.Palette[idx % Senfo.Palette.size]
    val fg = Mood.onColor(bg)
    val bob = rememberInfiniteTransition(label = "bob")
    val dy by bob.animateFloat(-10f, 10f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "dy")
    val rot by bob.animateFloat(-4f, 4f, infiniteRepeatable(tween(2300, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "rot")
    Column(m.fillMaxWidth().clip(Senfo.CardShape).background(Brush.verticalGradient(listOf(bg, bg.copy(alpha = 0.78f)))).padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AnimatedContent(idx, transitionSpec = { (slideInHorizontally { it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 3 } + fadeOut()) }, label = "page") { i ->
            val pg = pages[i]
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Values.str(pg["art"] ?: pg["emoji"] ?: "✨"), fontSize = 84.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.graphicsLayer { translationY = dy; rotationZ = rot })
                Text(Values.str(pg["text"]), style = SenfoType.heading.copy(fontSize = 21.sp, lineHeight = 30.sp), color = fg, textAlign = TextAlign.Center)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Pressable(Modifier.size(48.dp).clip(CircleShape).background(fg.copy(alpha = 0.15f)), enabled = idx > 0, onClick = { idx-- }) { Text("‹", fontSize = 26.sp, color = fg) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pages.indices.forEach { i -> Box(Modifier.size(if (i == idx) 10.dp else 7.dp).clip(CircleShape).background(fg.copy(alpha = if (i == idx) 1f else 0.4f))) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pressable(Modifier.size(48.dp).clip(CircleShape).background(fg.copy(alpha = 0.15f)), onClick = { p.ctx.rt.host.speak(Values.str(page["text"])) }) { Text("🔊", fontSize = 20.sp) }
                Pressable(Modifier.size(48.dp).clip(CircleShape).background(fg.copy(alpha = 0.15f)), enabled = idx < pages.size - 1, onClick = { idx++ }) { Text("›", fontSize = 26.sp, color = fg) }
            }
        }
    }
}
