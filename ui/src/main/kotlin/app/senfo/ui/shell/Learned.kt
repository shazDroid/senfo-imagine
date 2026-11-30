package app.senfo.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.harness.Lesson
import app.senfo.memory.Fact
import app.senfo.ui.theme.*

data class UsageStats(val requests: Int, val instant: Int, val medianTokens: Int, val repairs: Int)

/** "What Senfo learned": every lesson and remembered fact in plain words, each with undo. */
@Composable
fun LearnedScreen(lessons: List<Lesson>, facts: List<Fact>, stats: UsageStats, onBack: () -> Unit, onUndoLesson: (String) -> Unit, onApprove: (String) -> Unit, onForget: (Long) -> Unit) {
    val c = LocalSenfoColors.current
    Column(Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { RoundIcon("←", onClick = onBack); Spacer(Modifier.width(12.dp)); Text("What Senfo learned", style = SenfoType.title, color = c.ink) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Apps made", stats.requests.toString(), Senfo.Palette[0], Modifier.weight(1f))
            StatTile("Instant", stats.instant.toString(), Senfo.Palette[2], Modifier.weight(1f))
            StatTile("Tokens / app", if (stats.medianTokens == 0) "0" else "${stats.medianTokens}", Senfo.Palette[1], Modifier.weight(1f))
        }
        SectionTitle("Lessons", Modifier.padding(top = 8.dp), trailing = "${lessons.size} of 40")
        if (lessons.isEmpty()) Panel { Text("Nothing yet. When you correct an app, Senfo writes a short lesson so next time it gets it right first.", style = SenfoType.body, color = c.muted) }
        lessons.forEach { l ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (label, col) = when (l.status) { "active" -> "Learned" to Senfo.Good; "pending" -> "Needs your OK" to Senfo.Warn; else -> "Trying out" to Senfo.Palette[4] }
                    Text(label, color = Color.White, style = SenfoType.caption, fontWeight = FontWeight.Bold, modifier = Modifier.clip(Senfo.PillShape).background(col).padding(horizontal = 10.dp, vertical = 4.dp))
                    Spacer(Modifier.weight(1f))
                    Text("👍 ${l.wins}  👎 ${l.losses}", style = SenfoType.caption, color = c.muted)
                }
                Text(l.text, style = SenfoType.body, color = c.ink)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (l.status == "pending") SmallButton("Allow", filled = true, onClick = { onApprove(l.id) })
                    SmallButton("Undo", onClick = { onUndoLesson(l.id) })
                }
            }
        }
        SectionTitle("Remembered about you", Modifier.padding(top = 8.dp), trailing = "${facts.size}")
        if (facts.isEmpty()) Panel { Text("Senfo keeps your apps and their data on this phone. Facts you share (like your currency or diet) show up here.", style = SenfoType.body, color = c.muted) }
        facts.take(50).forEach { f ->
            Row(Modifier.fillMaxWidth().clip(Senfo.ItemShape).background(c.surface).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("•  " + f.fact, style = SenfoType.body, color = c.ink, modifier = Modifier.weight(1f))
                SmallButton("Forget", onClick = { onForget(f.id) })
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
fun StatTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    val mood = Mood.from(null, LocalSenfoColors.current.dark).copy()
    val c = LocalSenfoColors.current
    Column(modifier.clip(Senfo.CardShape).background(if (c.dark) color.copy(alpha = 0.2f) else color.copy(alpha = 0.13f)).padding(16.dp)) {
        Text(value, style = SenfoType.title, color = c.ink)
        Text(label, style = SenfoType.caption, color = c.muted)
    }
}
