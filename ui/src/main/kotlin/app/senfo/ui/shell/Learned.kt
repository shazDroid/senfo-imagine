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
import app.senfo.harness.ChangeKind
import app.senfo.harness.ChangeRow
import app.senfo.harness.ChangeStatus
import app.senfo.harness.Lesson
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import app.senfo.memory.Fact
import app.senfo.ui.theme.*

data class UsageStats(val requests: Int, val instant: Int, val medianTokens: Int, val repairs: Int)

/** "What Senfo learned": every lesson and remembered fact in plain words, each with undo. */
@Composable
fun LearnedScreen(lessons: List<Lesson>, facts: List<Fact>, stats: UsageStats, onBack: () -> Unit, onUndoLesson: (String) -> Unit, onApprove: (String) -> Unit, onForget: (Long) -> Unit,
                  timeline: List<ChangeRow> = emptyList(), onUndoChange: (String) -> Unit = {}, startTab: Int = 0) {
    val c = LocalSenfoColors.current
    var tab by remember { mutableStateOf(startTab) }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        TopBar("What Senfo learned", onBack = onBack)
        Segmented(listOf("Learned", "Timeline"), tab, Modifier.padding(horizontal = Senfo.Margin).padding(bottom = 8.dp)) { tab = it }
        if (tab == 1) { Timeline(timeline, onUndoChange, Modifier.weight(1f)); return@Column }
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

/** Every change Senfo made to itself, newest first, each with Undo while it is live. Undo adds a row, it never erases one. */
@Composable
fun Timeline(rows: List<ChangeRow>, onUndo: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalSenfoColors.current
    val fmt = remember { SimpleDateFormat("MMM d, h:mm a", Locale.US) }
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = Senfo.Margin).padding(top = 8.dp, bottom = 24.dp)) {
        if (rows.isEmpty()) Panel { Text("Nothing yet. Every time Senfo changes itself (a new skill, a lesson, a plugin, a repair) it shows up here with Undo.", style = SenfoType.bodySmall, color = c.muted) }
        rows.forEachIndexed { i, r ->
            val (label, col) = when {
                r.kind == ChangeKind.REVERT -> "Undone" to Senfo.Palette[3]
                r.status == ChangeStatus.LIVE -> "Live" to Senfo.Good
                r.status == ChangeStatus.REJECTED -> "Blocked" to Senfo.Bad
                r.status == ChangeStatus.ROLLED_BACK -> "Rolled back" to Senfo.Warn
                r.status == ChangeStatus.SUPERSEDED -> "Replaced" to c.muted
                else -> "Testing" to Senfo.Palette[4]
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                // rail with a dot per change
                Box(Modifier.width(24.dp).fillMaxHeight()) {
                    Box(Modifier.width(2.dp).fillMaxHeight().align(Alignment.TopCenter).padding(top = if (i == 0) 22.dp else 0.dp).background(c.line))
                    Box(Modifier.padding(top = 18.dp).size(10.dp).align(Alignment.TopCenter).clip(CircleShape).background(col))
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f).padding(vertical = 6.dp).clip(Senfo.CardShape).background(c.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmt.format(Date(r.ts)), style = SenfoType.caption, color = c.muted)
                        Spacer(Modifier.weight(1f))
                        Text(label, color = Hsl.of(col).copy(l = if (c.dark) 0.75f else 0.32f).toColor(), style = SenfoType.caption,
                            modifier = Modifier.clip(Senfo.ChipShape).background(col.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                    Text(r.summary, style = SenfoType.body, color = c.ink)
                    val undoable = r.status == ChangeStatus.LIVE && r.kind != ChangeKind.REVERT
                    if (r.gate != null || undoable) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(r.gate?.replaceFirstChar { ch -> ch.uppercase() } ?: "", style = SenfoType.caption, color = c.muted, modifier = Modifier.weight(1f))
                        if (undoable) SmallButton("Undo", text = true, onClick = { onUndo(r.id) })
                    }
                }
            }
        }
    }
}
