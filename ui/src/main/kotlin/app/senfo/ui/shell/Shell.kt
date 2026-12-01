package app.senfo.ui.shell

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import app.senfo.ui.theme.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.senfo.agent.Intent
import app.senfo.shell.Gen
import app.senfo.shell.Session
import app.senfo.ui.theme.*
import kotlinx.coroutines.delay

enum class Screen { Home, App, Learned, Settings }

/** The whole Senfo UI on top of a [Session]. Shared by Android and the desktop preview. */
@Composable
fun SenfoShell(session: Session, platform: ShellPlatform = NoShellPlatform, clock: () -> Long = System::currentTimeMillis, hourOfDay: () -> Int = { java.time.LocalTime.now().hour }, openUrl: (String) -> Unit = {}) {
    val settings by session.settings.collectAsState()
    val apps by session.apps.collectAsState()
    val open by session.open.collectAsState()
    val gen by session.gen.collectAsState()
    var screen by remember { mutableStateOf(if (open != null) Screen.App else Screen.Home) }
    var notice by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { session.notices.collect { notice = it; delay(2500); notice = null } }
    LaunchedEffect(gen) { if (gen is Gen.Working && screen != Screen.App && (gen as Gen.Working).intent != null) screen = Screen.App }

    SenfoTheme(dark = settings.dark ?: isSystemInDarkTheme()) {
        val c = LocalSenfoColors.current
        platform.BackHandler(screen != Screen.Home) {
            if (screen == Screen.App) session.close()
            screen = Screen.Home
        }
        Box(Modifier.fillMaxSize().background(c.bg).padding(platform.insets())) {
            AnimatedContent(screen, transitionSpec = { (fadeIn(tween(220)) + scaleIn(initialScale = 0.97f)) togetherWith fadeOut(tween(160)) }, label = "screen") { s ->
                when (s) {
                    Screen.Home -> HomeScreen(apps, clock(), hourOfDay(), gen is Gen.Working, platform,
                        onAsk = { session.ask(it); screen = Screen.App }, onOpen = { session.openApp(it); screen = Screen.App },
                        onLearned = { screen = Screen.Learned }, onSettings = { screen = Screen.Settings })
                    Screen.App -> AppScreen(open, gen, platform,
                        onBack = { session.close(); screen = Screen.Home }, onEdit = { session.ask(it) }, onUndo = { session.undoLast() },
                        onPin = { open?.id?.let { id -> session.pin(id, apps.firstOrNull { it.id == id }?.pinned != true) } },
                        onDismiss = { session.dismissError(); if (open == null) screen = Screen.Home }, onCancel = { session.cancel(); if (session.open.value == null) screen = Screen.Home },
                        onSaveKey = session::saveKey, onOpenUrl = openUrl, pinned = apps.firstOrNull { it.id == open?.id }?.pinned == true)
                    Screen.Learned -> {
                        val traces = remember(tick) { session.recentTraces(200) }
                        val stats = UsageStats(traces.size, traces.count { (it["intent"] as? String) == Intent.INSTANT.name },
                            traces.map { (it["tokens"] as? Number)?.toInt() ?: 0 }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }, 0)
                        LearnedScreen(remember(tick) { session.lessonsForScreen() }, remember(tick) { session.factsForScreen() }, stats, onBack = { screen = Screen.Home },
                            onUndoLesson = { session.undoLesson(it); tick++ }, onApprove = { session.approveLesson(it); tick++ }, onForget = { session.forgetFact(it); tick++ },
                            timeline = remember(tick) { session.timeline() }, onUndoChange = { id -> session.undoChange(id).onFailure { e -> session.notify(e.message ?: "Could not undo") }; tick++ })
                    }
                    Screen.Settings -> SettingsScreen(settings, remember(tick) { session.vault.names() }, onBack = { screen = Screen.Home }, onSave = { session.updateSettings(it) },
                        onRemoveKey = { session.vault.remove(it); tick++ })
                }
            }
            notice?.let { n ->
                Snack(n, Modifier.align(Alignment.BottomCenter).padding(start = Senfo.Margin, end = Senfo.Margin, bottom = 88.dp))
            }
        }
    }
}
