package app.senfo.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.senfo.ui.theme.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.senfo.shell.Settings
import app.senfo.ui.theme.*
import kotlinx.coroutines.launch

/** Section label above a group, like Android's own Settings app. */
@Composable
fun GroupLabel(text: String) {
    Text(text, style = SenfoType.label, color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp))
}

@Composable
fun SettingsScreen(s: Settings, keys: List<String>, onBack: () -> Unit, onSave: (Settings) -> Unit, onRemoveKey: (String) -> Unit,
                   modelKeys: Map<String, String?> = emptyMap(), onSetModelKey: (provider: String, key: String) -> String? = { _, _ -> null },
                   onTestModelKey: suspend (provider: String) -> String? = { null }) {
    val c = LocalSenfoColors.current
    var url by remember { mutableStateOf(s.proxyUrl) }
    var token by remember { mutableStateOf(s.appToken) }
    fun current() = s.copy(proxyUrl = url, appToken = token)
    Column(Modifier.fillMaxSize().background(c.bg)) {
        TopBar("Settings", onBack = { onSave(current()); onBack() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Senfo.Margin).padding(bottom = 24.dp)) {
            GroupLabel("AI models")
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ModelKeyCard("anthropic", "Anthropic", "sk-ant-…", "Claude models. Used first.", modelKeys["anthropic"], onSetModelKey, onTestModelKey)
                ModelKeyCard("openrouter", "OpenRouter", "sk-or-…", "Backup when Anthropic is busy, or use it on its own.", modelKeys["openrouter"], onSetModelKey, onTestModelKey)
                Text(if (s.proxyConfigured) "A Senfo server is set below, so requests go through it and these keys wait as a backup."
                    else "Keys are stored encrypted on this phone and sent only to Anthropic or OpenRouter. Apps Senfo makes can never read them.",
                    style = SenfoType.caption, color = c.muted, modifier = Modifier.padding(horizontal = 4.dp))
            }
            GroupLabel("Senfo server (optional)")
            Panel {
                Text("Instead of keys on the phone, a small server you run can hold them. Leave this empty to use your own keys above.", style = SenfoType.bodySmall, color = c.muted)
                Field("Server URL", url, { url = it }, hint = "https://your-senfo-proxy.onrender.com")
                Field("App token (optional)", token, { token = it }, hint = "matches SENFO_APP_TOKENS", secret = true)
                if (url.isNotBlank() && !s.copy(proxyUrl = url).proxyConfigured) Text("Use an https:// address.", style = SenfoType.caption, color = Senfo.Bad)
                SmallButton("Save", filled = true, onClick = { onSave(current()) })
            }
            GroupLabel("Appearance")
            Group {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Theme", style = SenfoType.body, color = c.ink)
                    val opts = listOf(null, false, true)
                    Segmented(listOf("System", "Light", "Dark"), opts.indexOf(s.dark).coerceAtLeast(0)) { onSave(current().copy(dark = opts[it])) }
                }
                SToggleRow("Kid mode", s.kidMode, supporting = "Simple words, no outside links") { onSave(current().copy(kidMode = it)) }
            }
            GroupLabel("Keys apps asked for")
            Group {
                if (keys.none { !it.startsWith("senfo.model.") }) ListRow("None yet", supporting = "Apps ask when they need one")
                keys.filterNot { it.startsWith("senfo.model.") }.forEach { k -> ListRow(k, leading = "🔑", supporting = "Stored encrypted") { SmallButton("Remove", text = true, onClick = { onRemoveKey(k) }) } }
            }
            GroupLabel("Privacy")
            Group {
                ListRow("Stays on this phone", supporting = "Your apps, their data and Senfo's memory. Only your request and a short memory summary go to the AI.", leading = "🔒")
            }
        }
    }
}

/** One provider: paste a key, or see the saved one (masked) with Test and Remove. */
@Composable
fun ModelKeyCard(provider: String, name: String, hint: String, about: String, saved: String?, onSet: (String, String) -> String?, onTest: suspend (String) -> String?) {
    val c = LocalSenfoColors.current
    var draft by remember(saved) { mutableStateOf("") }
    var status by remember(saved) { mutableStateOf<Pair<String, Boolean>?>(null) } // message, ok
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Panel {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Glyph(if (saved != null) "key-round" else "key", 22.dp, if (saved != null) Senfo.Good else c.muted)
            Column(Modifier.weight(1f)) {
                Text(name, style = SenfoType.heading, color = c.ink)
                Text(if (saved != null) "Saved · $saved" else about, style = SenfoType.caption, color = c.muted)
            }
        }
        if (saved == null) {
            Field("$name API key", draft, { draft = it }, hint = hint, secret = true)
            SmallButton("Save key", filled = true, onClick = {
                val err = onSet(provider, draft)
                status = if (err == null) "Saved" to true else err to false
            })
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
                SmallButton("Remove", text = true, onClick = { onSet(provider, "") })
                SmallButton(if (testing) "Testing…" else "Test key", onClick = {
                    if (!testing) { testing = true; scope.launch { val err = onTest(provider); status = if (err == null) "Works" to true else err to false; testing = false } }
                })
            }
        }
        status?.let { (m, ok) -> Text(m, style = SenfoType.caption, color = if (ok) Senfo.Good else Senfo.Bad) }
    }
}
