package app.senfo.ui.shell

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.senfo.ui.theme.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.memory.SavedApp
import app.senfo.ui.render.Pressable
import app.senfo.ui.theme.*

data class Suggestion(val icon: String, val label: String, val ask: String)

val Suggestions = listOf(
    Suggestion("⛅", "Weather", "weather"),
    Suggestion("💸", "Month spends", "month spends"),
    Suggestion("🐱", "Cat & fish game", "make a game where a cat catches falling fish"),
    Suggestion("🪐", "Teach me planets", "teach my kid the planets of the solar system"),
    Suggestion("🧮", "Calculator", "calculator"),
    Suggestion("✅", "To-do list", "todo list"),
    Suggestion("⏱️", "Focus timer", "focus timer"),
    Suggestion("📐", "Spirit level", "spirit level"),
    Suggestion("🃏", "Spanish cards", "flashcards to learn 10 Spanish words"),
    Suggestion("🔗", "Combine my apps", "combine my month spends with my to-do app into one dashboard"),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(apps: List<SavedApp>, now: Long, hour: Int, busy: Boolean, platform: ShellPlatform, onAsk: (String) -> Unit, onOpen: (String) -> Unit, onLearned: () -> Unit, onSettings: () -> Unit, onLongPress: (SavedApp) -> Unit = {}, needsSetup: Boolean = false) {
    val c = LocalSenfoColors.current
    Box(Modifier.fillMaxSize().background(c.bg)) {
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = Senfo.Margin, end = Senfo.Margin, top = 0.dp, bottom = 112.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalItemSpacing = 12.dp,
        ) {
            item(span = StaggeredGridItemSpan.FullLine) { Header(hour, onLearned, onSettings) }
            if (needsSetup) item(span = StaggeredGridItemSpan.FullLine) { SetupCard(onSettings) }
            item(span = StaggeredGridItemSpan.FullLine) { SectionTitle("Try something", Modifier.padding(top = 8.dp)) }
            item(span = StaggeredGridItemSpan.FullLine) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Suggestions.forEachIndexed { i, s -> IdeaCard(s, Senfo.Palette[i % Senfo.Palette.size]) { onAsk(s.ask) } }
                }
            }
            if (apps.isEmpty()) item(span = StaggeredGridItemSpan.FullLine) { EmptyHome() }
            else {
                item(span = StaggeredGridItemSpan.FullLine) { SectionTitle("Your apps", Modifier.padding(top = 16.dp), trailing = "${apps.size} saved") }
                items(apps, key = { it.id }) { a -> AppTile(a, now, onClick = { onOpen(a.id) }) }
            }
        }
        // fade the grid out under the prompt bar
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(110.dp).background(Brush.verticalGradient(listOf(c.bg.copy(alpha = 0f), c.bg))))
        PromptBar("Make anything…", busy, platform, Modifier.align(Alignment.BottomCenter).padding(Senfo.Margin), onSend = onAsk)
    }
}

@Composable
private fun Header(hour: Int, onLearned: () -> Unit, onSettings: () -> Unit) {
    val c = LocalSenfoColors.current
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(Brand), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Icon(SenfoIcons.Sparkle, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text("senfo", style = SenfoType.title, color = c.ink, modifier = Modifier.weight(1f))
            IconBtn(SenfoIcons.Bulb, "What Senfo learned", tint = c.muted, onClick = onLearned)
            IconBtn(SenfoIcons.Settings, "Settings", tint = c.muted, modifier = Modifier.offset(x = 4.dp), onClick = onSettings)
        }
        Spacer(Modifier.height(16.dp))
        Text(greeting(hour) + " 👋", style = SenfoType.body, color = c.muted)
        Spacer(Modifier.height(4.dp))
        val title = buildAnnotatedString {
            append("What should we\n")
            withStyle(SpanStyle(color = if (c.dark) Color(0xFFA394FF) else Color(0xFF6C4DFF))) { append("make") }
            append(" today?")
        }
        androidx.compose.material3.Text(title, style = SenfoType.display, color = c.ink)
    }
}

/** A small colourful card for a starter idea. */
@Composable
private fun IdeaCard(s: Suggestion, color: Color, onClick: () -> Unit) {
    val c = LocalSenfoColors.current
    val hsl = Hsl.of(color)
    val bg = if (c.dark) hsl.copy(s = hsl.s * 0.5f, l = 0.2f).toColor() else hsl.copy(s = (hsl.s * 0.9f).coerceAtMost(0.85f), l = 0.92f).toColor()
    val fg = if (c.dark) hsl.copy(l = 0.86f).toColor() else hsl.copy(s = hsl.s * 0.8f, l = 0.22f).toColor()
    Pressable(Modifier.width(120.dp).height(128.dp).clip(Senfo.CardShape).background(bg), onClick = onClick) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = if (c.dark) 0.12f else 0.75f)), contentAlignment = Alignment.Center) { Text(s.icon, fontSize = 20.sp) }
            Spacer(Modifier.weight(1f))
            Text(s.label, color = fg, style = SenfoType.label, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** First run: ready-made apps work now; new apps need a model key. One card, one button, no wizard. */
@Composable
fun SetupCard(onSettings: () -> Unit) {
    val c = LocalSenfoColors.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).lifted(Senfo.CardShape, c.dark).clip(Senfo.CardShape).background(c.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Glyph("key-round", 22.dp, Color(0xFF6C4DFF))
            Text("Connect a model to make new apps", style = SenfoType.heading, color = c.ink)
        }
        Text("Paste an Anthropic or OpenRouter key in Settings. It stays encrypted on this phone and apps never see it. Ready-made apps like Weather and Calculator already work.", style = SenfoType.bodySmall, color = c.muted)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SmallButton("Add a key", filled = true, onClick = onSettings) }
    }
}

@Composable
private fun EmptyHome() {
    val c = LocalSenfoColors.current
    Column(Modifier.fillMaxWidth().padding(top = 16.dp).lifted(Senfo.CardShape, c.dark).clip(Senfo.CardShape).background(c.surface).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("🪄", fontSize = 48.sp)
        Spacer(Modifier.height(8.dp))
        Text("Your apps will live here", style = SenfoType.heading, color = c.ink)
        Text("Ask for anything below, or tap an idea above. Senfo remembers every app you make and can combine them.", style = SenfoType.body, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
    }
}

/** A Pinterest-style pastel tile. Its height follows what the app is, so the grid feels hand-made. */
@Composable
fun AppTile(a: SavedApp, now: Long, onClick: () -> Unit) {
    val c = LocalSenfoColors.current
    val mood = remember(a.color, c.dark) { Mood.from(a.color, c.dark, a.title.hashCode()) }
    val tall = (a.title.hashCode() and 3)
    val linked = a.signature.contains("ports:")
    Pressable(Modifier.fillMaxWidth().heightIn(min = (152 + tall * 32).dp).clip(Senfo.HeroShape).background(mood.container).drawBehind {
        drawCircle(mood.seed.copy(alpha = 0.16f), radius = size.width * 0.42f, center = Offset(size.width * 0.98f, size.height * 0.02f))
        drawCircle(Color.White.copy(alpha = if (c.dark) 0.04f else 0.35f), radius = size.width * 0.22f, center = Offset(size.width * 0.86f, size.height * 0.16f))
    }, onClick = onClick) {
        Column(Modifier.fillMaxWidth().heightIn(min = (152 + tall * 32).dp).padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(48.dp).lifted(RoundedCornerShape(16.dp), c.dark, 2.dp).clip(RoundedCornerShape(16.dp)).background(if (c.dark) c.surface else Color.White), contentAlignment = Alignment.Center) {
                    Glyph(a.icon ?: "✨", 26.dp, LocalSenfoColors.current.ink)
                }
                Spacer(Modifier.weight(1f))
                if (a.pinned) Text("📌", fontSize = 14.sp)
            }
            Spacer(Modifier.weight(1f).heightIn(min = 16.dp))
            Text(a.title, color = mood.onContainer, style = SenfoType.heading, maxLines = 2, overflow = TextOverflow.Ellipsis)
            a.request?.takeIf { tall >= 2 && it.isNotBlank() && !it.trim().equals(a.title, ignoreCase = true) }?.let {
                Text("“${it.trim()}”", color = mood.onContainer.copy(alpha = 0.62f), style = SenfoType.caption, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(ago(now - a.used), color = mood.onContainer.copy(alpha = 0.7f), style = SenfoType.caption)
                if (linked) Text("🔗 linked", color = mood.onContainer, style = SenfoType.caption.copy(fontSize = 11.sp), fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(Senfo.PillShape).background(Color.White.copy(alpha = if (c.dark) 0.1f else 0.6f)).padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
    }
}
