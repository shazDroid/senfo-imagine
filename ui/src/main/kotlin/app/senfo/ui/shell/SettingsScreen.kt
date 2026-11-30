package app.senfo.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.senfo.shell.Settings

import app.senfo.ui.theme.*

@Composable
fun SettingsScreen(s: Settings, keys: List<String>, onBack: () -> Unit, onSave: (Settings) -> Unit, onRemoveKey: (String) -> Unit) {
    val c = LocalSenfoColors.current
    var url by remember { mutableStateOf(s.proxyUrl) }
    var token by remember { mutableStateOf(s.appToken) }
    Column(Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { RoundIcon("←", onClick = { onSave(s.copy(proxyUrl = url, appToken = token)); onBack() }); Spacer(Modifier.width(12.dp)); Text("Settings", style = SenfoType.title, color = c.ink) }
        Panel {
            Text("Senfo server", style = SenfoType.heading, color = c.ink)
            Text("Your small server holds the Anthropic / OpenRouter keys, so they never sit on the phone. Ready-made apps work without it.", style = SenfoType.caption, color = c.muted)
            Field("Server URL", url, { url = it }, hint = "https://your-senfo-proxy.onrender.com")
            Field("App token (optional)", token, { token = it }, hint = "matches SENFO_APP_TOKENS on the server", secret = true)
            if (url.isNotBlank() && !s.copy(proxyUrl = url).configured) Text("Use an https:// address.", style = SenfoType.caption, color = Senfo.Bad)
            SmallButton("Save", filled = true, onClick = { onSave(s.copy(proxyUrl = url, appToken = token)) })
        }
        Panel {
            Text("Look", style = SenfoType.heading, color = c.ink)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("System" to null, "Light" to false, "Dark" to true).forEach { (label, v) ->
                    SmallButton(label, filled = s.dark == v, onClick = { onSave(s.copy(dark = v, proxyUrl = url, appToken = token)) })
                }
            }
            SToggleRow("Kid mode (simple words, no outside links)", s.kidMode) { onSave(s.copy(kidMode = it, proxyUrl = url, appToken = token)) }
        }
        Panel {
            Text("API keys on this phone", style = SenfoType.heading, color = c.ink)
            if (keys.isEmpty()) Text("None yet. Apps ask when they need one.", style = SenfoType.caption, color = c.muted)
            keys.forEach { k -> Row(verticalAlignment = Alignment.CenterVertically) { Text("🔑  $k", style = SenfoType.body, color = c.ink, modifier = Modifier.weight(1f)); SmallButton("Remove", onClick = { onRemoveKey(k) }) } }
        }
        Panel {
            Text("Privacy", style = SenfoType.heading, color = c.ink)
            Text("Your apps, their data and Senfo's memory stay on this phone. Only your request and a short memory summary go to the AI.", style = SenfoType.caption, color = c.muted)
        }
    }
}
