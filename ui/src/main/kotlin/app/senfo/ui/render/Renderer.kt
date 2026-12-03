package app.senfo.ui.render

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.senfo.ui.theme.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.runtime.AppRuntime
import app.senfo.sul.NodeValue
import app.senfo.sul.Values
import app.senfo.ui.theme.*

/** Renders a running app. Recomposes whenever the runtime's version changes. */
@Composable
fun SenfoAppView(rt: AppRuntime, modifier: Modifier = Modifier, darkOverride: Boolean? = null) {
    val version by rt.version.collectAsState()
    val colors = LocalSenfoColors.current
    val meta = rt.program.meta
    SkinScope(meta.extra["skin"]?.toString(), meta.extra["font"]?.toString()) { _ ->
        val skinned = LocalSenfoColors.current
        val skin = LocalSkin.current
        val mood = remember(meta.color, meta.extra["accent"], skinned.dark, skin) { Mood.from(meta.extra["accent"]?.toString() ?: (if (skin.name in setOf("fluent", "neon", "terminal")) skin.accent else null) ?: meta.color ?: skin.accent,
            darkOverride ?: skinned.dark, meta.title.hashCode()) }
        CompositionLocalProvider(LocalMood provides mood) {
            Column(modifier) {
                val rootId = rt.program.rootId()
                val root = rootId?.let { rt.resolve(it) as? NodeValue }
                if (root == null) Shimmer(Modifier.fillMaxWidth().height(180.dp))
                else RenderNode(root, RenderCtx(rt, version = version))
            }
        }
    }
}

@Composable
fun RenderValue(v: Any?, ctx: RenderCtx, modifier: Modifier = Modifier) {
    when (v) {
        null -> {}
        app.senfo.sul.Missing -> Shimmer(modifier.fillMaxWidth().height(84.dp)) // not streamed in yet
        is NodeValue -> RenderNode(v, ctx, modifier)
        is List<*> -> Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) { v.forEach { RenderValue(it, ctx) } }
        is Map<*, *> -> KeyValues(v, modifier)
        else -> Text(Values.str(v), style = SenfoType.body, color = LocalSenfoColors.current.ink, modifier = modifier)
    }
}

private const val MAX_DEPTH = 40

@Composable
fun RenderNode(n: NodeValue, ctx: RenderCtx, modifier: Modifier = Modifier) {
    if (ctx.depth > MAX_DEPTH) { Text("…", color = LocalSenfoColors.current.muted); return }
    val p = Props(n, ctx)
    if (p.has("visible") && !p.bool("visible", true)) return
    var m = modifier
    p.strOrNull("w")?.let { w -> m = if (w == "full" || w == "fill") m.fillMaxWidth() else m.width(Values.num(w).dp) }
    p.value("h")?.let { if (n.type !in setOf("Spacer", "Image", "Game", "Draw", "Slides")) m = m.height(Values.num(it).dp) }
    if (p.has("pad")) m = m.padding(p.num("pad", 0.0).dp)
    if (p.has("onTap") && n.type !in setOf("Button", "List", "Table")) m = m.clickable { p.fire("onTap") }
    val key = n.id ?: n.type
    Appear(key, m) { mod ->
        when (n.type) {
            "Column" -> SColumn(p, mod)
            "Row" -> SRow(p, mod)
            "Grid" -> SGrid(p, mod)
            "Card" -> SCard(p, mod)
            "Tabs" -> STabs(p, mod)
            "Spacer" -> Spacer(mod.height(p.num("h", 12.0).dp))
            "Divider" -> Box(mod.fillMaxWidth().height(1.dp).background(LocalSenfoColors.current.line))
            "Text" -> SText(p, mod)
            "Hero" -> SHero(p, mod)
            "Stat" -> SStat(p, mod)
            "Badge" -> SBadge(p.str("text"), p.str("tone"), mod)
            "Icon" -> Glyph(p.strOrNull("name") ?: p.strOrNull("icon") ?: p.str("emoji", "sparkles"), p.num("size", 28.0).dp, toneColor(p.strOrNull("color"), LocalMood.current.seed), mod)
            "Image" -> SImage(p, mod)
            "Progress" -> SProgress(p, mod)
            "Ring" -> SRing(p, mod)
            "Gauge" -> SGauge(p, mod)
            "Chart" -> SChart(p, mod)
            "Table" -> STable(p, mod)
            "List" -> SList(p, mod)
            "Empty" -> SEmpty(p.str("text", "Nothing here yet"), p.str("icon", "🌱"), mod)
            "Button" -> SButton(p, mod)
            "Input" -> SInput(p, mod)
            "Toggle" -> SToggle(p, mod)
            "Slider" -> SSlider(p, mod)
            "Select" -> SSelect(p, mod)
            "Chips" -> SChips(p, mod)
            "Stepper" -> SStepper(p, mod)
            "Keypad" -> SKeypad(p, mod)
            "Timer" -> STimer(p, mod)
            "Rating" -> SRating(p, mod)
            "Quiz" -> SQuiz(p, mod)
            "Flashcards" -> SFlashcards(p, mod)
            "Story" -> SStory(p, mod)
            "Draw" -> SDraw(p, mod)
            "Slides" -> SSlides(p, mod)
            "Game" -> LocalPlatformUi.current.GameSurface(ctx.rt, p.num("h", 420.0), mod)
            "Camera" -> LocalPlatformUi.current.CameraButton(p.str("label", "Take photo"), p.bool("front")) { uri -> p.assignBind(uri) }
            "Map" -> SMap(p, mod)
            else -> Text(n.type, color = Senfo.Bad, modifier = mod)
        }
    }
}

/** Springy entrance for newly streamed components. */
@Composable
fun Appear(key: Any, modifier: Modifier, content: @Composable (Modifier) -> Unit) {
    val anim = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { anim.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 320f)) }
    content(modifier.graphicsLayer {
        val v = anim.value
        alpha = v.coerceIn(0f, 1f); scaleX = 0.94f + 0.06f * v; scaleY = 0.94f + 0.06f * v; translationY = (1 - v) * 24f
    })
}

// ------------------------------------------------------------------ layout

private fun align(s: String): Alignment.Horizontal = when (s) { "center" -> Alignment.CenterHorizontally; "end", "right" -> Alignment.End; else -> Alignment.Start }

@Composable
fun SColumn(p: Props, m: Modifier) {
    Column(m.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(p.num("gap", 12.0).dp), horizontalAlignment = align(p.str("align"))) {
        p.children().forEach { RenderValue(it, p.ctx.deeper()) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SRow(p: Props, m: Modifier) {
    val gap = p.num("gap", 10.0).dp
    val kids = p.children()
    if (p.bool("wrap")) {
        FlowRow(m.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) { kids.forEach { RenderValue(it, p.ctx.deeper()) } }
    } else {
        val spread = p.bool("spread")
        Row(m.fillMaxWidth(), horizontalArrangement = if (spread) Arrangement.SpaceBetween else Arrangement.spacedBy(gap, when (p.str("align")) { "center" -> Alignment.CenterHorizontally; "end" -> Alignment.End; else -> Alignment.Start }),
            verticalAlignment = Alignment.CenterVertically) {
            kids.forEach { k ->
                val grow = k is NodeValue && k.type in setOf("Stat", "Card", "Button", "Input", "Progress", "Column", "Select") && !spread
                RenderValue(k, p.ctx.deeper(), if (grow) Modifier.weight(1f) else Modifier)
            }
        }
    }
}

@Composable
fun SGrid(p: Props, m: Modifier) {
    val cols = p.num("cols", 2.0).toInt().coerceIn(1, 4)
    val gap = p.num("gap", 12.0).dp
    Column(m.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
        p.children().chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { RenderValue(it, p.ctx.deeper(), Modifier.weight(1f).fillMaxHeight()) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun SCard(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val tone = p.str("tone", "plain")
    val (bg, fg) = when (tone) {
        "mood", "color", "colour", "primary" -> mood.container to mood.onContainer
        "soft", "tint" -> mood.soft to c.ink
        "dark" -> Color(0xFF15171C) to Color.White
        "glass" -> c.surface.copy(alpha = 0.6f) to c.ink
        "gradient" -> Color.Transparent to mood.onSeed
        else -> (p.strOrNull("bg")?.let { Mood.parseColor(it) } ?: c.surface) to c.ink
    }
    val shape = S.card
    var mod = m.fillMaxWidth()
    mod = when (tone) {
        "plain", "glass" -> mod.skinSurface(shape, fill = if (tone == "plain" && p.has("bg")) bg else null)
        "gradient" -> mod.clip(shape).background(mood.gradient)
        else -> mod.clip(shape).background(bg)
    }
    val compact = LocalInList.current
    CompositionLocalProvider(LocalInk provides fg, LocalInCard provides true, LocalInList provides false) {
        Column(mod.padding(horizontal = 16.dp, vertical = if (compact) 4.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(p.num("gap", 10.0).dp)) {
            p.strOrNull("title")?.let { Text(it, style = SenfoType.heading, color = fg) }
            p.children().forEach { RenderValue(it, p.ctx.deeper()) }
        }
    }
}

/** Ink colour inherited by text inside tinted cards. */
val LocalInk = compositionLocalOf<Color?> { null }

/** True for rows of a List, so cards there are compact. */
val LocalInList = compositionLocalOf { false }

/** True inside a Card, so charts and gauges don't draw a second card inside it. */
val LocalInCard = compositionLocalOf { false }

/** Standalone components get their own lifted card; inside a Card they sit flat. */
@Composable
fun Modifier.surfaceBox(c: SenfoColors): Modifier =
    if (LocalInCard.current) fillMaxWidth() else fillMaxWidth().skinSurface(S.card).padding(16.dp)

@Composable
fun STabs(p: Props, m: Modifier) {
    val kids = p.children()
    val titles = p.list("titles").map { Values.str(it) }
    var local by remember { mutableIntStateOf(0) }
    val sel = if (p.has("bind")) Values.num(p.bound()).toInt() else local
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    Column(m.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Material 3 segmented button
        val outline = androidx.compose.material3.MaterialTheme.colorScheme.outline
        Row(Modifier.fillMaxWidth().height(40.dp).clip(Senfo.PillShape).border(1.dp, outline, Senfo.PillShape)) {
            kids.indices.forEach { i ->
                val on = i == sel
                if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(outline))
                Row(Modifier.weight(1f).fillMaxHeight().background(if (on) mood.container else Color.Transparent)
                    .clickable(role = androidx.compose.ui.semantics.Role.Tab) { if (p.has("bind")) p.assignBind(i.toDouble()) else local = i }.padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    if (on) { androidx.compose.material3.Icon(SenfoIcons.Check, null, tint = mood.onContainer, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
                    Text(titles.getOrNull(i) ?: (kids[i] as? NodeValue)?.id?.replaceFirstChar { it.uppercase() } ?: "Tab ${i + 1}",
                        style = SenfoType.label, color = if (on) mood.onContainer else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        kids.getOrNull(sel.coerceIn(0, (kids.size - 1).coerceAtLeast(0)))?.let { RenderValue(it, p.ctx.deeper()) }
    }
}

// ------------------------------------------------------------------ display

@Composable
fun inkColor(): Color = LocalInk.current ?: LocalSenfoColors.current.ink

@Composable
fun toneColor(name: String?, fallback: Color): Color {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    return when (name?.lowercase()) {
        null, "" -> fallback
        "mood", "primary", "accent" -> mood.seed
        "muted", "secondary", "gray", "grey" -> c.muted
        "good", "green", "success", "positive" -> Senfo.Good
        "bad", "red", "danger", "error", "negative" -> Senfo.Bad
        "warn", "warning", "orange" -> Senfo.Warn
        else -> Mood.parseColor(name) ?: fallback
    }
}

@Composable
fun SText(p: Props, m: Modifier) {
    val style = when (p.str("style", "body")) {
        "display", "h0", "big", "huge" -> SenfoType.display
        "title", "h1" -> SenfoType.title
        "heading", "h2", "h3", "subtitle" -> SenfoType.heading
        "caption", "small", "muted", "label" -> SenfoType.caption
        "mono", "code" -> SenfoType.mono
        else -> SenfoType.body
    }
    val muted = p.str("style") in setOf("caption", "small", "muted", "label")
    val color = toneColor(p.strOrNull("color"), if (muted) LocalSenfoColors.current.muted else inkColor())
    val size = if (p.has("size")) p.num("size", 15.0).sp else style.fontSize
    if (p.loading("value")) { Shimmer(m.width(140.dp).height(style.lineHeight.value.dp)); return }
    Text(p.str("value"), modifier = m, style = style.copy(fontSize = size), color = color,
        fontWeight = if (p.bool("bold")) FontWeight.Bold else style.fontWeight,
        textAlign = when (p.str("align")) { "center" -> TextAlign.Center; "end", "right" -> TextAlign.End; else -> null },
        maxLines = p.num("lines", Int.MAX_VALUE.toDouble()).toInt().coerceAtLeast(1), overflow = TextOverflow.Ellipsis)
}

@Composable
fun SHero(p: Props, m: Modifier) {
    val mood = LocalMood.current
    val float = rememberInfiniteTransition(label = "float")
    val dy by float.animateFloat(-5f, 5f, infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "dy")
    val skin = LocalSkin.current
    val tone = p.str("tone").ifEmpty { if (skin.heroStyle != "gradient") skin.heroStyle else "" }
    if (tone == "flat" || tone == "plain") { FlatHero(p, m, tone == "plain"); return }
    val bg = when (tone) { "dark" -> Brush.linearGradient(listOf(Color(0xFF17161C), Color(0xFF2B2A33))); "soft" -> Brush.linearGradient(listOf(mood.container, mood.soft)); else -> mood.gradient }
    val fg = if (tone == "soft") mood.onContainer else if (tone == "dark") Color.White else mood.onSeed
    val glow = if (fg == Color.White) Color.White else mood.seed
    Box(m.fillMaxWidth().lifted(S.hero, LocalSenfoColors.current.dark || tone == "soft" || LocalSkin.current.shadow == 0.dp, 6.dp).clip(S.hero).background(bg).drawBehind {
        drawCircle(glow.copy(alpha = 0.16f), radius = size.height * 0.9f, center = androidx.compose.ui.geometry.Offset(size.width * 1.02f, -size.height * 0.1f))
        drawCircle(glow.copy(alpha = 0.10f), radius = size.height * 0.5f, center = androidx.compose.ui.geometry.Offset(size.width * 0.78f, size.height * 1.15f))
        drawCircle(glow.copy(alpha = 0.08f), radius = size.height * 0.22f, center = androidx.compose.ui.geometry.Offset(size.width * 0.05f, size.height * 0.08f))
    }.padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (p.loading("title")) Shimmer(Modifier.width(120.dp).height(40.dp), light = true)
                else Text(p.str("title"), style = SenfoType.display, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                p.strOrNull("sub")?.takeIf { it.isNotBlank() }?.let { Text(it, style = SenfoType.body.copy(fontWeight = FontWeight.Medium), color = fg.copy(alpha = 0.82f)) }
                p.failed("title")?.let { Text(it, style = SenfoType.caption, color = fg.copy(alpha = 0.8f)) }
            }
            val art = p.strOrNull("icon") ?: p.strOrNull("art")
            if (!art.isNullOrBlank()) {
                Spacer(Modifier.width(12.dp))
                Box(Modifier.size(80.dp).graphicsLayer { translationY = dy; rotationZ = -6f }.clip(RoundedCornerShape(24.dp)).background(Color.White.copy(alpha = if (tone == "soft") 0.7f else 0.22f)),
                    contentAlignment = Alignment.Center) { Glyph(art, 44.dp, fg) }
            }
        }
    }
}

/** Hero for skins that don't use big gradients (Fluent, iOS, paper, neon, terminal). */
@Composable
private fun FlatHero(p: Props, m: Modifier, plain: Boolean) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current; val skin = LocalSkin.current
    val art = p.strOrNull("icon") ?: p.strOrNull("art")
    val inner = @Composable {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                p.strOrNull("sub")?.takeIf { it.isNotBlank() && skin.uppercaseLabels }?.let { Text(it.uppercase(), style = SenfoType.caption.copy(letterSpacing = 1.5.sp), color = mood.seed) }
                if (p.loading("title")) Shimmer(Modifier.width(120.dp).height(40.dp))
                else Text(p.str("title"), style = SenfoType.display.copy(fontSize = if (plain) 34.sp else 32.sp), color = if (skin.glow) mood.seed else c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                p.strOrNull("sub")?.takeIf { it.isNotBlank() && !skin.uppercaseLabels }?.let { Text(it, style = SenfoType.body, color = c.muted) }
            }
            if (!art.isNullOrBlank()) {
                Spacer(Modifier.width(12.dp))
                Box(Modifier.size(64.dp).clip(S.control).background(mood.container), contentAlignment = Alignment.Center) { Glyph(art, 34.dp, mood.onContainer) }
            }
        }
    }
    if (plain) Box(m.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) { inner() }
    else Box(m.fillMaxWidth().skinSurface(S.hero).drawBehind {
        drawRect(mood.seed, size = androidx.compose.ui.geometry.Size(4.dp.toPx(), size.height))
    }.padding(20.dp)) { inner() }
}

@Composable
fun SStat(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val tinted = p.str("tone") == "mood"
    Column((if (tinted) m.clip(S.card).background(mood.container) else m.skinSurface(S.card)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            p.strOrNull("icon")?.let { Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(if (tinted) c.surface.copy(alpha = 0.7f) else mood.container), contentAlignment = Alignment.Center) { Glyph(it, 20.dp, mood.seed) } }
            Text(p.str("label"), style = SenfoType.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (p.loading("value")) Shimmer(Modifier.width(80.dp).height(28.dp))
        else Text(p.str("value", "–"), style = SenfoType.title, color = if (tinted) mood.onContainer else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val delta = p.strOrNull("delta")
        if (!delta.isNullOrBlank()) SBadge(delta, if (delta.startsWith("-") || delta.startsWith("−")) "bad" else "good", Modifier)
        p.strOrNull("sub")?.let { Text(it, style = SenfoType.caption, color = c.muted) }
    }
}

@Composable
fun SBadge(text: String, tone: String, m: Modifier) {
    val col = toneColor(tone.ifEmpty { "mood" }, LocalMood.current.seed)
    Text(text, m.clip(Senfo.PillShape).background(col.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 4.dp),
        style = SenfoType.caption, fontWeight = FontWeight.Bold, color = col)
}

@Composable
fun SImage(p: Props, m: Modifier) {
    val src = p.str("src")
    val h = p.num("h", 200.0).dp
    val shape = if (p.bool("round")) CircleShape else S.card
    if (src.isBlank()) { Box(m.fillMaxWidth().height(h).clip(shape).background(LocalMood.current.soft), contentAlignment = Alignment.Center) { Text("🖼️", fontSize = 40.sp) }; return }
    LocalPlatformUi.current.Image(src, p.strOrNull("alt"), if (p.str("fit") == "contain") ContentScale.Fit else ContentScale.Crop,
        (if (p.bool("round")) m.size(h) else m.fillMaxWidth().height(h)).clip(shape).background(LocalMood.current.soft))
}

@Composable
fun SEmpty(text: String, icon: String, m: Modifier) {
    Column(m.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Glyph(icon, 44.dp, LocalMood.current.seed.copy(alpha = 0.8f))
        Text(text, style = SenfoType.body, color = LocalSenfoColors.current.muted, textAlign = TextAlign.Center)
    }
}

@Composable
fun KeyValues(v: Map<*, *>, m: Modifier) {
    val c = LocalSenfoColors.current
    Column(m.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        v.entries.take(30).forEach { (k, x) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(k.toString(), style = SenfoType.caption, color = c.muted)
                Text(Values.str(x).take(80), style = SenfoType.body, color = inkColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun SMap(p: Props, m: Modifier) {
    val lat = p.num("lat", Double.NaN); val lon = p.num("lon", Double.NaN)
    val label = p.str("label", "Here")
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    Row(m.fillMaxWidth().clip(S.card).background(mood.soft).clickable(enabled = !lat.isNaN()) {
        p.ctx.rt.host.openUrl("geo:$lat,$lon?q=$lat,$lon(${label.replace(Regex("[^\\w ]"), "")})")
    }.padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("📍", fontSize = 34.sp)
        Column(Modifier.weight(1f)) {
            Text(label, style = SenfoType.heading, color = c.ink)
            Text(if (lat.isNaN()) (p.failed("lat") ?: "Finding you…") else "%.4f, %.4f".format(lat, lon), style = SenfoType.caption, color = c.muted)
        }
        Text("Open ›", style = SenfoType.caption, fontWeight = FontWeight.Bold, color = mood.seed)
    }
}

/** Loading placeholder that gently pulses. */
@Composable
fun Shimmer(m: Modifier, light: Boolean = false) {
    val t = rememberInfiniteTransition(label = "shimmer")
    val a by t.animateFloat(0.35f, 0.8f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    val base = if (light) Color.White else LocalSenfoColors.current.line
    Box(m.clip(S.item).background(base.copy(alpha = if (light) a * 0.4f else a)))
}
