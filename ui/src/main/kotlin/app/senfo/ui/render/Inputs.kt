package app.senfo.ui.render

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.sul.NodeValue
import app.senfo.sul.Values
import app.senfo.ui.theme.*

/** A press-to-shrink, haptic-tick tappable surface used by buttons and keys. */
@Composable
fun Pressable(modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.96f else 1f, spring(dampingRatio = 0.6f, stiffness = 700f), label = "press")
    val haptic = LocalHapticFeedback.current
    // Material state layer (ripple) plus a small springy squeeze
    Box(modifier.graphicsLayer { scaleX = s; scaleY = s }.clickable(src, indication = androidx.compose.foundation.LocalIndication.current, enabled = enabled, role = androidx.compose.ui.semantics.Role.Button) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick()
    }, contentAlignment = Alignment.Center, content = content)
}

@Composable
fun SButton(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val style = p.str("style", "primary")
    val enabled = !p.bool("disabled") && p.has("on")
    val (bg, fg) = when (style) {
        "tonal", "secondary", "soft" -> mood.container to mood.onContainer
        "outline", "outlined" -> Color.Transparent to mood.seed
        "ghost", "text", "link" -> Color.Transparent to mood.seed
        "danger", "delete" -> Senfo.Bad to Color.White
        "dark" -> c.ink to c.bg
        else -> mood.seed to mood.onSeed
    }
    var mod = if (p.bool("full")) m.fillMaxWidth() else m
    val skin = LocalSkin.current
    mod = mod.heightIn(min = skin.buttonHeight).clip(S.button).background(if (enabled) bg else c.line)
    if (style.startsWith("outline")) mod = mod.border(1.5.dp, mood.seed, S.button)
    else if (skin.border > 1.dp && bg != Color.Transparent) mod = mod.border(skin.border, skin.borderColor ?: c.ink, S.button)
    Pressable(mod, enabled, onClick = { p.fire("on") }) {
        Row(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            p.strOrNull("icon")?.let { Glyph(it, 18.dp, if (enabled) fg else c.muted) }
            Text(p.str("label", "OK"), style = SenfoType.label.copy(fontSize = 15.sp), fontWeight = FontWeight.Bold, color = if (enabled) fg else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun FieldShell(label: String?, m: Modifier, content: @Composable () -> Unit) {
    val c = LocalSenfoColors.current
    Column(m.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!label.isNullOrBlank()) Text(label, style = SenfoType.caption, color = c.muted)
        content()
    }
}

@Composable
fun SInput(p: Props, m: Modifier) {
    val c = LocalSenfoColors.current; val mood = LocalMood.current
    val type = p.str("type", "text")
    val bound = p.bound()
    val external = if (bound == null) "" else Values.str(bound)
    var text by remember { mutableStateOf(external) }
    // follow outside changes (e.g. cleared after "Add")
    LaunchedEffect(external) { if (type == "number") { if (Values.numOrNull(text) != Values.numOrNull(external)) text = external } else if (text != external) text = external }
    FieldShell(p.strOrNull("label"), m) {
        BasicTextField(
            value = text,
            onValueChange = { v ->
                val clean = if (type == "number") v.filter { it.isDigit() || it == '.' || it == '-' || it == ',' } else v
                text = clean
                p.assignBind(if (type == "number") (clean.replace(",", "").toDoubleOrNull() ?: if (clean.isEmpty()) null else return@BasicTextField) else clean)
            },
            textStyle = SenfoType.body.copy(color = c.ink),
            cursorBrush = SolidColor(mood.seed),
            singleLine = type != "multiline",
            minLines = if (type == "multiline") 3 else 1,
            visualTransformation = if (type == "password") PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = when (type) { "number" -> KeyboardType.Decimal; "email" -> KeyboardType.Email; "password" -> KeyboardType.Password; "phone" -> KeyboardType.Phone; else -> KeyboardType.Text },
                imeAction = if (type == "multiline") ImeAction.Default else ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { p.fire("onSubmit") }),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(S.control).background(mood.soft).padding(horizontal = 16.dp, vertical = 16.dp),
            decorationBox = { inner ->
                Box { if (text.isEmpty()) Text(p.str("hint", if (type == "number") "0" else "Type here…"), style = SenfoType.body, color = c.muted.copy(alpha = 0.7f)); inner() }
            },
        )
    }
}

@Composable
fun SToggle(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val on = Values.truthy(p.bound())
    Row(m.fillMaxWidth().clip(S.item).clickable { p.assignBind(!on); p.fire("on", mapOf("value" to !on)) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(p.str("label"), style = SenfoType.body, color = inkColor(), modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = { p.assignBind(it); p.fire("on", mapOf("value" to it)) },
            colors = SwitchDefaults.colors(checkedTrackColor = mood.seed, checkedThumbColor = mood.onSeed, checkedBorderColor = mood.seed, uncheckedTrackColor = mood.container, uncheckedBorderColor = mood.container, uncheckedThumbColor = Color.White))
    }
}

@Composable
fun SSlider(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val min = p.num("min", 0.0); val max = p.num("max", 100.0).let { if (it <= min) min + 1 else it }
    val step = p.num("step", 1.0)
    val v = Values.num(p.bound()).coerceIn(min, max)
    FieldShell(null, m) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(p.str("label"), style = SenfoType.caption, color = c.muted)
            Text(Values.fmtNum(v), style = SenfoType.caption, fontWeight = FontWeight.Bold, color = mood.seed)
        }
        Slider(value = v.toFloat(), onValueChange = { f ->
            val snapped = if (step > 0) (Math.round((f - min) / step) * step + min) else f.toDouble()
            p.assignBind(snapped.coerceIn(min, max))
        }, onValueChangeFinished = { p.fire("on") }, valueRange = min.toFloat()..max.toFloat(),
            colors = SliderDefaults.colors(thumbColor = mood.seed, activeTrackColor = mood.seed, inactiveTrackColor = mood.container))
    }
}

@Composable
fun SSelect(p: Props, m: Modifier) {
    val c = LocalSenfoColors.current
    val opts = p.list("options")
    val cur = p.bound()
    var open by remember { mutableStateOf(false) }
    FieldShell(p.strOrNull("label"), m) {
        Box {
            Row(Modifier.fillMaxWidth().clip(S.item).background(LocalMood.current.soft).clickable { open = true }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (cur == null || Values.str(cur).isEmpty()) "Choose…" else optionLabel(cur), style = SenfoType.body, color = if (cur == null) c.muted else c.ink, modifier = Modifier.weight(1f))
                Text("▾", color = c.muted)
            }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                opts.forEach { o -> DropdownMenuItem(text = { Text(optionLabel(o)) }, onClick = { open = false; p.assignBind(optionValue(o)); p.fire("on", mapOf("value" to optionValue(o))) }) }
            }
        }
    }
}

private fun optionLabel(o: Any?): String = if (o is Map<*, *>) Values.str(o["label"] ?: o["name"] ?: o["title"] ?: o.values.firstOrNull()) else Values.str(o)
private fun optionValue(o: Any?): Any? = if (o is Map<*, *>) (o["value"] ?: o["id"] ?: o["label"] ?: o["name"]) else o

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SChips(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val multi = p.bool("multi")
    val cur = p.bound()
    val selected: List<Any?> = if (multi) Values.list(cur) else listOf(cur)
    FlowRow(m.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        p.list("options").forEach { o ->
            val v = optionValue(o)
            val on = selected.any { Values.equal(it, v) }
            // Material 3 filter chip: 32dp, 8dp corners, outlined until selected, then tonal with a check
            Pressable(Modifier.height(32.dp).clip(S.chip).background(if (on) mood.container else Color.Transparent)
                .border(1.dp, if (on) mood.container else androidx.compose.material3.MaterialTheme.colorScheme.outline, S.chip), onClick = {
                val nv: Any? = if (multi) (if (on) selected.filterNot { Values.equal(it, v) } else selected + v) else v
                p.assignBind(nv); p.fire("on", mapOf("value" to v))
            }) {
                Row(Modifier.padding(start = if (on) 8.dp else 16.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (on) { androidx.compose.material3.Icon(app.senfo.ui.theme.SenfoIcons.Check, null, tint = mood.onContainer, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
                    Text(optionLabel(o), style = SenfoType.label, color = if (on) mood.onContainer else c.ink)
                }
            }
        }
    }
}

@Composable
fun SStepper(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val v = Values.num(p.bound()); val step = p.num("step", 1.0)
    val min = p.num("min", Double.NEGATIVE_INFINITY); val max = p.num("max", Double.POSITIVE_INFINITY)
    Row(m.fillMaxWidth().heightIn(min = 64.dp).clip(S.item).background(LocalMood.current.soft).padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(p.str("label"), style = SenfoType.body, color = c.ink, modifier = Modifier.weight(1f).padding(start = 8.dp))
        Pressable(Modifier.size(48.dp).clip(CircleShape).background(mood.container), enabled = v - step >= min, onClick = { p.assignBind((v - step).coerceAtLeast(min)) }) { Text("−", fontSize = 22.sp, color = mood.onContainer) }
        Text(Values.fmtNum(v), style = SenfoType.title, color = c.ink, modifier = Modifier.widthIn(min = 56.dp), textAlign = TextAlign.Center)
        Pressable(Modifier.size(48.dp).clip(CircleShape).background(mood.seed), enabled = v + step <= max, onClick = { p.assignBind((v + step).coerceAtMost(max)) }) { Text("+", fontSize = 22.sp, color = mood.onSeed) }
    }
}

@Composable
fun SKeypad(p: Props, m: Modifier) {
    val mood = LocalMood.current; val c = LocalSenfoColors.current
    val keys = p.list("keys").map { Values.str(it) }
    val cols = p.num("cols", if (keys.size % 4 == 0) 4.0 else 3.0).toInt().coerceIn(1, 6)
    val ops = setOf("+", "-", "−", "×", "*", "÷", "/", "%", "^", "(", ")", "√")
    Column(m.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        keys.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { k ->
                    val (bg, fg) = when {
                        k == "=" || k.equals("ok", true) || k == "↵" -> mood.seed to mood.onSeed
                        k in ops -> mood.container to mood.onContainer
                        k.equals("C", true) || k == "AC" || k == "⌫" || k == "DEL" -> Senfo.Bad.copy(alpha = 0.14f) to Senfo.Bad
                        else -> c.surface to c.ink
                    }
                    Pressable(Modifier.weight(1f).aspectRatio(if (p.bool("big", true)) 1.15f else 1.6f).then(if (bg == c.surface) Modifier.skinSurface(S.item) else Modifier.clip(S.item).background(bg)),
                        onClick = { p.fire("on", mapOf("key" to k, "value" to k)) }) {
                        Text(k, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = fg)
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

fun RoundedCornerShapeDp(r: Int) = androidx.compose.foundation.shape.RoundedCornerShape(r.dp)

@Composable
fun SRating(p: Props, m: Modifier) {
    val max = p.num("max", 5.0).toInt().coerceIn(1, 10)
    val v = Values.num(p.bound()).toInt()
    val icon = p.str("icon", "⭐")
    Row(m, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (1..max).forEach { i ->
            Pressable(Modifier.size(40.dp), onClick = { p.assignBind(i.toDouble()) }) {
                Glyph(icon, 30.dp, if (LineIcons.vector(icon) != null && i > v) LocalSenfoColors.current.line else LocalMood.current.seed, Modifier.graphicsLayer { alpha = if (i <= v || LineIcons.vector(icon) != null) 1f else 0.25f })
            }
        }
    }
}

// ------------------------------------------------------------------ collections

private const val LIST_PAGE = 60

@Composable
fun SList(p: Props, m: Modifier) {
    val c = LocalSenfoColors.current
    if (p.loading("items")) { Column(m, verticalArrangement = Arrangement.spacedBy(10.dp)) { repeat(3) { Shimmer(Modifier.fillMaxWidth().height(56.dp)) } }; return }
    val items = p.list("items")
    if (items.isEmpty()) { SEmpty(p.str("empty", p.failed("items") ?: "Nothing here yet"), p.str("icon", "🌱"), m); return }
    var shown by remember { mutableIntStateOf(LIST_PAGE) }
    val template = p.expr("item")
    Column(m.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(p.num("gap", 8.0).dp)) {
        items.take(shown).forEachIndexed { i, it ->
            val locals = p.ctx.rt.itemLocals(p.expr("items"), i, it, p.locals)
            val rowCtx = p.ctx.with(locals)
            val rowMod = Modifier.fillMaxWidth().let { mm -> if (p.has("onTap")) mm.clip(S.item).clickable { p.ctx.rt.fire(p.expr("onTap"), locals) } else mm }
            if (template != null) {
                val v = p.ctx.rt.safe { p.ctx.rt.evaluator(locals).eval(template) }
                Box(rowMod) { CompositionLocalProvider(LocalInList provides true) { RenderValue(v, rowCtx) } }
            } else DefaultRow(it, rowMod)
        }
        if (items.size > shown) Text("Show ${minOf(LIST_PAGE, items.size - shown)} more", style = SenfoType.caption, fontWeight = FontWeight.Bold, color = LocalMood.current.seed,
            modifier = Modifier.clip(Senfo.PillShape).clickable { shown += LIST_PAGE }.padding(10.dp))
    }
}

@Composable
private fun DefaultRow(it: Any?, m: Modifier) {
    val c = LocalSenfoColors.current
    Row(m.clip(S.item).background(LocalMood.current.soft).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (it is Map<*, *>) {
            val title = it["title"] ?: it["name"] ?: it["text"] ?: it["label"] ?: it.values.firstOrNull()
            val sub = it.entries.filter { e -> e.value !== title && e.key != "id" && e.key != "ts" }.take(2).joinToString(" · ") { e -> Values.str(e.value) }
            Column(Modifier.weight(1f)) {
                Text(Values.str(title), style = SenfoType.body, fontWeight = FontWeight.SemiBold, color = c.ink)
                if (sub.isNotBlank()) Text(sub, style = SenfoType.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else Text(Values.str(it), style = SenfoType.body, color = c.ink)
    }
}

@Composable
fun STable(p: Props, m: Modifier) {
    val c = LocalSenfoColors.current; val mood = LocalMood.current
    if (p.loading("data")) { Shimmer(m.fillMaxWidth().height(160.dp)); return }
    val rows = p.list("data")
    if (rows.isEmpty()) { SEmpty(p.failed("data") ?: "No rows yet", "📄", m); return }
    val cols = p.list("cols").map { Values.str(it) }.ifEmpty {
        (rows.first() as? Map<*, *>)?.keys?.map { it.toString() }?.filter { it != "id" && it != "ts" }?.take(5) ?: listOf("value")
    }
    val headers = p.list("headers").map { Values.str(it) }.ifEmpty { cols.map { h -> h.replace('_', ' ').replaceFirstChar { it.uppercase() } } }
    var sortCol by remember { mutableStateOf<String?>(null) }; var desc by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    val pageSize = p.num("max", 25.0).toInt().coerceIn(5, 200)
    val sorted = sortCol?.let { sc -> rows.sortedWith { a, b -> Values.compare((a as? Map<*, *>)?.get(sc), (b as? Map<*, *>)?.get(sc)) }.let { if (desc) it.reversed() else it } } ?: rows
    val pages = (sorted.size + pageSize - 1) / pageSize
    val wide = cols.size > 3
    Column(m.fillMaxWidth().skinSurface(S.card)) {
        Column(if (wide) Modifier.horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()) {
            Row(Modifier.background(mood.soft).padding(horizontal = 14.dp, vertical = 10.dp)) {
                cols.forEachIndexed { i, col ->
                    Text(headers.getOrElse(i) { col } + if (sortCol == col) (if (desc) " ↓" else " ↑") else "", style = SenfoType.caption, fontWeight = FontWeight.Bold, color = mood.onContainer,
                        modifier = cellMod(wide).clickable { if (sortCol == col) desc = !desc else { sortCol = col; desc = false } })
                }
            }
            sorted.drop(page * pageSize).take(pageSize).forEachIndexed { i, r ->
                val locals = p.locals + mapOf("it" to r, "row" to r, "index" to (page * pageSize + i).toDouble())
                Row(Modifier.then(if (p.has("onRow")) Modifier.clickable { p.ctx.rt.fire(p.expr("onRow"), locals) } else Modifier)
                    .background(if (i % 2 == 1) c.bg.copy(alpha = 0.5f) else Color.Transparent).padding(horizontal = 14.dp, vertical = 10.dp)) {
                    cols.forEach { col ->
                        val v = (r as? Map<*, *>)?.get(col) ?: if (cols.size == 1) r else null
                        Text(if (v is Double && kotlin.math.abs(v) >= 1000) Values.fmtNum(Math.round(v * 100) / 100.0) else Values.str(v), style = SenfoType.body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textAlign = if (v is Number) TextAlign.End else TextAlign.Start, modifier = cellMod(wide))
                    }
                }
            }
        }
        if (pages > 1) Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("‹ Prev", color = if (page > 0) mood.seed else c.muted, style = SenfoType.caption, fontWeight = FontWeight.Bold, modifier = Modifier.clip(Senfo.PillShape).clickable(enabled = page > 0) { page-- }.padding(8.dp))
            Text("${page + 1} / $pages · ${rows.size} rows", style = SenfoType.caption, color = c.muted)
            Text("Next ›", color = if (page < pages - 1) mood.seed else c.muted, style = SenfoType.caption, fontWeight = FontWeight.Bold, modifier = Modifier.clip(Senfo.PillShape).clickable(enabled = page < pages - 1) { page++ }.padding(8.dp))
        }
    }
}

@Composable
private fun RowScope.cellMod(wide: Boolean): Modifier = if (wide) Modifier.width(120.dp).padding(end = 8.dp) else Modifier.weight(1f).padding(end = 8.dp)
