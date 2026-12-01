package app.senfo.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.senfo.ui.theme.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.senfo.harness.Lesson
import app.senfo.memory.Fact
import app.senfo.ui.theme.*

data class UsageStats(val requests: Int, val instant: Int, val medianTokens: Int, val repairs: Int)

/** "What Senfo learned": every lesson and remembered fact in plain words, each with undo. */
@Composable
fun LearnedScreen(lessons: List<Lesson>, facts: List<Fact>, stats: UsageStats, onBack: () -> Unit, onUndoLesson: (String) -> Unit, onApprove: (String) -> Unit, onForget: (Long) -> Unit) {
    val c = LocalSenfoColors.current
    Column(Modifier.fillMaxSize().background(c.bg)) {
        TopBar("What Senfo learned", onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Senfo.Margin).padding(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Apps made", stats.requests.toString(), Senfo.Palette[0], Modifier.weight(1f))
                StatTile("Instant", stats.instant.toString(), Senfo.Palette[2], Modifier.weight(1f))
                StatTile("Tokens / app", stats.medianTokens.toString(), Senfo.Palette[1], Modifier.weight(1f))
            }
            SectionTitle("Lessons", Modifier.padding(top = 8.dp), trailing = "${lessons.size} of 40")
            if (lessons.isEmpty()) Panel { Text("Nothing yet. When you correct an app, Senfo writes a short lesson so next time it gets it right first.", style = SenfoType.bodySmall, color = c.muted) }
            lessons.forEach { l ->
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val (label, col) = when (l.status) { "active" -> "Learned" to Senfo.Good; "pending" -> "Needs your OK" to Senfo.Warn; else -> "Trying out" to Senfo.Palette[4] }
                        Text(label, color = Hsl.of(col).copy(l = if (c.dark) 0.75f else 0.3f).toColor(), style = SenfoType.caption,
                            modifier = Modifier.clip(Senfo.ChipShape).background(col.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 4.dp))
                        Spacer(Modifier.weight(1f))
                        Text("👍 ${l.wins}   👎 ${l.losses}", style = SenfoType.caption, color = c.muted)
                    }
                    Text(l.text, style = SenfoType.body, color = c.ink)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        SmallButton("Undo", text = true, onClick = { onUndoLesson(l.id) })
                        if (l.status == "pending") SmallButton("Allow", filled = true, onClick = { onApprove(l.id) })
                    }
                }
            }
            SectionTitle("Remembered about you", Modifier.padding(top = 8.dp), trailing = "${facts.size}")
            if (facts.isEmpty()) Panel { Text("Facts you share (like your currency or diet) show up here.", style = SenfoType.bodySmall, color = c.muted) }
            else Group { facts.take(50).forEach { f -> ListRow(f.fact) { SmallButton("Forget", text = true, onClick = { onForget(f.id) }) } } }
        }
    }
}

@Composable
fun StatTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    val c = LocalSenfoColors.current
    Column(modifier.clip(Senfo.CardShape).background(if (c.dark) color.copy(alpha = 0.2f) else color.copy(alpha = 0.13f)).padding(16.dp)) {
        Text(value, style = SenfoType.headline, color = c.ink)
        Text(label, style = SenfoType.caption, color = c.muted, maxLines = 1)
    }
}
