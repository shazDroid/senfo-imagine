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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.memory.SavedApp
import app.senfo.ui.render.Pressable
import app.senfo.ui.theme.*

data class Suggestion(val label: String, val ask: String)

val Suggestions = listOf(
    Suggestion("⛅ Weather", "weather"),
    Suggestion("💸 Month spends", "month spends"),
    Suggestion("🐱 Cat catches fish game", "make a game where a cat catches falling fish"),
    Suggestion("🪐 Teach me the planets", "teach my kid the planets of the solar system"),
    Suggestion("🧮 Calculator", "calculator"),
    Suggestion("✅ To-do", "todo list"),
    Suggestion("⏱️ Focus timer", "focus timer"),
    Suggestion("📐 Spirit level", "spirit level"),
    Suggestion("🃏 Spanish flashcards", "flashcards to learn 10 Spanish words"),
    Suggestion("🔗 Combine my apps", "combine my month spends with my to-do app into one dashboard"),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(apps: List<SavedApp>, now: Long, hour: Int, busy: Boolean, platform: ShellPlatform, onAsk: (String) -> Unit, onOpen: (String) -> Unit, onLearned: () -> Unit, onSettings: () -> Unit, onLongPress: (SavedApp) -> Unit = {}) {
    val c = LocalSenfoColors.current
    Box(Modifier.fillMaxSize().background(c.bg)) {
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 120.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalItemSpacing = 12.dp,
        ) {
            item(span = StaggeredGridItemSpan.FullLine) { Header(hour, onLearned, onSettings) }
            item(span = StaggeredGridItemSpan.FullLine) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Suggestions.forEachIndexed { i, s -> Chip(s.label, Senfo.Palette[i % Senfo.Palette.size]) { onAsk(s.ask) } }
                }
            }
            if (apps.isEmpty()) item(span = StaggeredGridItemSpan.FullLine) { EmptyHome() }
            else {
                item(span = StaggeredGridItemSpan.FullLine) { SectionTitle("Your apps", Modifier.padding(top = 10.dp), trailing = "${apps.size}") }
                items(apps, key = { it.id }) { a -> AppTile(a, now, onClick = { onOpen(a.id) }) }
            }
        }
        PromptBar("Make anything… a game, a tracker, a lesson", busy, platform, Modifier.align(Alignment.BottomCenter).padding(16.dp), onSend = onAsk)
    }
}

@Composable
private fun Header(hour: Int, onLearned: () -> Unit, onSettings: () -> Unit) {
    val c = LocalSenfoColors.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(Senfo.ItemShape).background(Brand), contentAlignment = Alignment.Center) { Text("✦", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Text("Senfo", style = SenfoType.heading, color = c.ink, modifier = Modifier.weight(1f))
            RoundIcon("🧠", onClick = onLearned)
            Spacer(Modifier.width(8.dp))
            RoundIcon("⚙️", onClick = onSettings)
        }
        Spacer(Modifier.height(22.dp))
        Text(greeting(hour), style = SenfoType.body, color = c.muted)
        Text("What should we\nmake today?", style = SenfoType.display, color = c.ink)
    }
}

@Composable
private fun EmptyHome() {
    val c = LocalSenfoColors.current
    Column(Modifier.fillMaxWidth().padding(top = 16.dp).clip(Senfo.CardShape).background(c.surface).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("🪄", fontSize = 48.sp)
        Spacer(Modifier.height(8.dp))
        Text("Your apps will live here", style = SenfoType.heading, color = c.ink)
        Text("Ask for anything below, or tap an idea above. Senfo remembers every app you make and can combine them.", style = SenfoType.body, color = c.muted, modifier = Modifier.padding(top = 6.dp))
    }
}

/** A Pinterest-style tile; height varies with the app so the grid feels hand-made. */
@Composable
fun AppTile(a: SavedApp, now: Long, onClick: () -> Unit) {
    val c = LocalSenfoColors.current
    val mood = remember(a.color, c.dark) { Mood.from(a.color, c.dark, a.title.hashCode()) }
    val tall = (a.title.hashCode() and 3)
    val h = 132 + tall * 24
    val tileBrush = remember(mood) { androidx.compose.ui.graphics.Brush.linearGradient(listOf(mood.seed, Hsl.of(mood.seed).let { it.copy(l = (it.l - 0.1f).coerceAtLeast(0.2f), h = (it.h + 12f) % 360f) }.toColor())) }
    Pressable(Modifier.fillMaxWidth().height(h.dp).clip(Senfo.CardShape).background(tileBrush).drawBehind {
        drawCircle(Color.White.copy(alpha = 0.13f), radius = size.width * 0.55f, center = Offset(size.width * 1.0f, 0f))
        drawCircle(Color.White.copy(alpha = 0.08f), radius = size.width * 0.35f, center = Offset(0f, size.height))
    }, onClick = onClick) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Text(a.icon ?: "✨", fontSize = (34 + tall * 4).sp)
            Spacer(Modifier.weight(1f))
            Text(a.title, color = mood.onSeed, style = SenfoType.heading, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (a.pinned) Text("📌 ", fontSize = 11.sp)
                Text(ago(now - a.used), color = mood.onSeed.copy(alpha = 0.78f), style = SenfoType.caption)
                if (a.signature.contains("ports:")) {
                    Spacer(Modifier.width(6.dp))
                    Text("🔗", fontSize = 11.sp)
                }
            }
        }
    }
}
