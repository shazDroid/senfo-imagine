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

/** Section label above a group, like Android's own Settings app. */
@Composable
fun GroupLabel(text: String) {
    Text(text, style = SenfoType.label, color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp))
}

@Composable
fun SettingsScreen(s: Settings, keys: List<String>, onBack: () -> Unit, onSave: (Settings) -> Unit, onRemoveKey: (String) -> Unit) {
    val c = LocalSenfoColors.current
    var url by remember { mutableStateOf(s.proxyUrl) }
    var token by remember { mutableStateOf(s.appToken) }
    fun current() = s.copy(proxyUrl = url, appToken = token)
    Column(Modifier.fillMaxSize().background(c.bg)) {
        TopBar("Settings", onBack = { onSave(current()); onBack() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Senfo.Margin).padding(bottom = 24.dp)) {
            GroupLabel("Senfo server")
            Panel {
                Text("Your small server holds the Anthropic and OpenRouter keys, so they never sit on the phone. Ready-made apps work without it.", style = SenfoType.bodySmall, color = c.muted)
                Field("Server URL", url, { url = it }, hint = "https://your-senfo-proxy.onrender.com")
                Field("App token (optional)", token, { token = it }, hint = "matches SENFO_APP_TOKENS", secret = true)
                if (url.isNotBlank() && !s.copy(proxyUrl = url).configured) Text("Use an https:// address.", style = SenfoType.caption, color = Senfo.Bad)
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
            GroupLabel("API keys on this phone")
            Group {
                if (keys.isEmpty()) ListRow("None yet", supporting = "Apps ask when they need one")
                keys.forEach { k -> ListRow(k, leading = "🔑", supporting = "Stored encrypted") { SmallButton("Remove", text = true, onClick = { onRemoveKey(k) }) } }
            }
            GroupLabel("Privacy")
            Group {
                ListRow("Stays on this phone", supporting = "Your apps, their data and Senfo's memory. Only your request and a short memory summary go to the AI.", leading = "🔒")
            }
        }
    }
}
