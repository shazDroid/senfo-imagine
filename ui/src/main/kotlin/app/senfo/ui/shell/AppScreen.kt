package app.senfo.ui.shell

import androidx.compose.animation.*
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.shell.Gen
import app.senfo.shell.KeyGuides
import app.senfo.shell.OpenApp
import app.senfo.ui.render.SenfoAppView
import app.senfo.ui.render.Shimmer
import app.senfo.ui.theme.*

@Composable
fun AppScreen(
    open: OpenApp?, gen: Gen, platform: ShellPlatform,
    onBack: () -> Unit, onEdit: (String) -> Unit, onUndo: () -> Unit, onPin: () -> Unit, onDismiss: () -> Unit, onCancel: () -> Unit,
    onSaveKey: (String, String) -> Boolean, onOpenUrl: (String) -> Unit, pinned: Boolean = false,
) {
    val c = LocalSenfoColors.current
    val working = gen as? Gen.Working
    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            // top bar
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIcon("←", onClick = onBack)
                Spacer(Modifier.width(12.dp))
                Text((open?.program?.meta?.icon ?: "✨") + "  " + (open?.program?.meta?.title ?: working?.ask ?: "New app"), style = SenfoType.heading, color = c.ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (open?.canUndo == true && working == null) { RoundIcon("↶", onClick = onUndo); Spacer(Modifier.width(8.dp)) }
                if (open?.id != null && working == null) RoundIcon(if (pinned) "📌" else "📍", onClick = onPin)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 110.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                open?.missingKeys?.forEach { KeyCard(it, onSaveKey, onOpenUrl) }
                if (!open?.denied.isNullOrEmpty()) DeniedNote(open!!.denied)
                if (open != null) SenfoAppView(open.runtime, Modifier.fillMaxWidth())
                else if (working != null) { Shimmer(Modifier.fillMaxWidth().height(200.dp)); Shimmer(Modifier.fillMaxWidth().height(120.dp)); Shimmer(Modifier.fillMaxWidth().height(90.dp)) }
            }
        }
        AnimatedVisibility(working != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp), enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
            working?.let { w -> Row(verticalAlignment = Alignment.CenterVertically) { StatusPill(w.status, w.lines); Spacer(Modifier.width(8.dp)); RoundIcon("✕", onClick = onCancel) } }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(110.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(c.bg.copy(alpha = 0f), c.bg))))
        Column(Modifier.align(Alignment.BottomCenter).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            (gen as? Gen.Failed)?.let { f -> ErrorCard(f, onRetry = { onDismiss(); onEdit(f.ask) }, onDismiss = onDismiss) }
            PromptBar(if (open?.id != null) "Change anything… “make it pink”, “add a chart”" else "Describe your app…", working != null, platform, onSend = onEdit)
        }
    }
}

@Composable
fun ErrorCard(f: Gen.Failed, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val c = LocalSenfoColors.current
    Row(Modifier.fillMaxWidth().clip(Senfo.ItemShape).background(if (c.dark) Color(0xFF3A1F27) else Color(0xFFFFE8EC)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("😕", fontSize = 22.sp)
        Spacer(Modifier.width(10.dp))
        Text(f.message, style = SenfoType.body, color = c.ink, modifier = Modifier.weight(1f))
        if (f.code != "not_configured" && f.code != "refusal") { SmallButton("Retry", onClick = onRetry); Spacer(Modifier.width(6.dp)) }
        SmallButton("OK", onClick = onDismiss)
    }
}

/** Asks for an API key the app needs, with plain steps on how to get one. */
@Composable
fun KeyCard(service: String, onSave: (String, String) -> Boolean, onOpenUrl: (String) -> Unit) {
    val g = remember(service) { KeyGuides.forService(service) }
    var key by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    Panel(tint = LocalMood.current.soft) {
        Text("🔑  This app needs a ${g.name} key", style = SenfoType.heading, color = LocalSenfoColors.current.ink)
        g.steps.forEachIndexed { i, s -> Text("${i + 1}. $s", style = SenfoType.body, color = LocalSenfoColors.current.ink) }
        Text(g.free + " · stored encrypted on this phone, never sent to the AI", style = SenfoType.caption, color = LocalSenfoColors.current.muted)
        Field("Paste key", key, { key = it; bad = false }, hint = "your ${g.name} key", secret = true)
        if (bad) Text("That doesn't look like a ${g.name} key. Check you copied all of it.", style = SenfoType.caption, color = Senfo.Bad)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallButton("Get a key ↗", onClick = { onOpenUrl(g.url) })
            SmallButton("Save key", filled = true, onClick = { bad = !onSave(service, key) })
        }
    }
}

@Composable
private fun DeniedNote(denied: List<String>) {
    val c = LocalSenfoColors.current
    Row(Modifier.fillMaxWidth().clip(Senfo.ItemShape).background(c.surface).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("🔒", fontSize = 18.sp); Spacer(Modifier.width(10.dp))
        Text("Some parts are off because ${denied.joinToString(", ") { it.removePrefix("sensor:") }} access wasn't allowed. You can allow it in the phone's settings.", style = SenfoType.caption, color = c.muted)
    }
}
