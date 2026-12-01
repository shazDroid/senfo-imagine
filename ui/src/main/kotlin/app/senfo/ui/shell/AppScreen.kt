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
    onSaveKey: (String, String) -> Boolean, onOpenUrl: (String) -> Unit, pinned: Boolean = false, onSettings: () -> Unit = {}, onKeep: () -> Unit = {},
) {
    val working = gen as? Gen.Working
    // the app's skin (e.g. "fluent", "neon") restyles the whole screen, not just the app's cards
    SkinScope(open?.program?.meta?.extra?.get("skin")?.toString(), open?.program?.meta?.extra?.get("font")?.toString()) { backdrop ->
    val c = LocalSenfoColors.current
    Box(Modifier.fillMaxSize().then(backdrop)) {
        Column(Modifier.fillMaxSize()) {
            TopBar(open?.program?.meta?.title ?: working?.ask ?: "New app", onBack = onBack, leading = open?.program?.meta?.icon ?: "✨") {
                if (open?.canUndo == true && working == null) IconBtn(SenfoIcons.Undo, "Undo last change", onClick = onUndo)
                if (open != null && open.id == null && !open.draft && working == null) SmallButton("Keep", filled = true, onClick = onKeep)
                if (open?.id != null && working == null) IconBtn(SenfoIcons.Pin, if (pinned) "Unpin" else "Pin to top", tint = if (pinned) androidx.compose.material3.MaterialTheme.colorScheme.primary else c.muted, onClick = onPin)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Senfo.Margin).padding(top = 4.dp, bottom = 112.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                open?.missingKeys?.forEach { KeyCard(it, onSaveKey, onOpenUrl) }
                if (!open?.denied.isNullOrEmpty()) DeniedNote(open!!.denied)
                if (open != null) {
                    // play the morph once an app finishes building or changing, not on every streamed line
                    val morphKey = if (working != null) null else Pair(System.identityHashCode(open.runtime), open.program.sources.values.joinToString("\n").hashCode())
                    app.senfo.ui.render.MorphReveal(morphKey, Modifier.fillMaxWidth()) { SenfoAppView(open.runtime, Modifier.fillMaxWidth()) }
                }
                else if (working != null) { Shimmer(Modifier.fillMaxWidth().height(200.dp)); Shimmer(Modifier.fillMaxWidth().height(120.dp)); Shimmer(Modifier.fillMaxWidth().height(90.dp)) }
            }
        }
        AnimatedVisibility(working != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 88.dp), enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
            working?.let { w -> Row(verticalAlignment = Alignment.CenterVertically) { StatusPill(w.status, w.lines); Spacer(Modifier.width(4.dp)); IconBtn(SenfoIcons.Close, "Stop", container = c.surface, onClick = onCancel) } }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(110.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(c.bg.copy(alpha = 0f), c.bg))))
        Column(Modifier.align(Alignment.BottomCenter).padding(Senfo.Margin), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (gen as? Gen.Failed)?.let { f -> ErrorCard(f, onRetry = { onDismiss(); onEdit(f.ask) }, onDismiss = onDismiss, onSettings = { onDismiss(); onSettings() }) }
            PromptBar(if (open?.id != null) "Change anything… “make it pink”, “add a chart”" else "Describe your app…", working != null, platform, onSend = onEdit)
        }
    }
}
}

@Composable
fun ErrorCard(f: Gen.Failed, onRetry: () -> Unit, onDismiss: () -> Unit, onSettings: () -> Unit = {}) {
    val c = LocalSenfoColors.current
    Column(Modifier.fillMaxWidth().clip(Senfo.ItemShape).background(if (c.dark) Color(0xFF3A1F27) else Color(0xFFFFE8EC)).padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text("😕", fontSize = 20.sp)
            Spacer(Modifier.width(12.dp))
            Text(f.message, style = SenfoType.bodySmall, color = c.ink, modifier = Modifier.weight(1f).padding(end = 8.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (f.code != "not_configured" && f.code != "refusal") SmallButton("Retry", text = true, onClick = onRetry)
            SmallButton("OK", text = true, onClick = onDismiss)
            if (f.code == "not_configured" || f.code == "auth" || f.code == "budget") SmallButton(if (f.code == "not_configured") "Add a key" else "Open Settings", filled = true, onClick = onSettings)
        }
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
        g.steps.forEachIndexed { i, s -> Text("${i + 1}. $s", style = SenfoType.bodySmall, color = LocalSenfoColors.current.ink) }
        Text(g.free + " · stored encrypted on this phone, never sent to the AI", style = SenfoType.caption, color = LocalSenfoColors.current.muted)
        Field("Paste key", key, { key = it; bad = false }, hint = "your ${g.name} key", secret = true)
        if (bad) Text("That doesn't look like a ${g.name} key. Check you copied all of it.", style = SenfoType.caption, color = Senfo.Bad)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            SmallButton("Get a key", text = true, onClick = { onOpenUrl(g.url) })
            SmallButton("Save key", filled = true, onClick = { bad = !onSave(service, key) })
        }
    }
}

@Composable
private fun DeniedNote(denied: List<String>) {
    val c = LocalSenfoColors.current
    Row(Modifier.fillMaxWidth().clip(Senfo.ItemShape).background(c.surface).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("🔒", fontSize = 18.sp); Spacer(Modifier.width(12.dp))
        Text("Some parts are off because ${denied.joinToString(", ") { it.removePrefix("sensor:") }} access wasn't allowed. You can allow it in the phone's settings.", style = SenfoType.caption, color = c.muted)
    }
}
