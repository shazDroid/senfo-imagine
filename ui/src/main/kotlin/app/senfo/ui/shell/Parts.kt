package app.senfo.ui.shell

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import app.senfo.ui.theme.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.ui.render.Pressable
import app.senfo.ui.theme.*

/** What the shell needs from the platform (voice input, back button, system insets). */
interface ShellPlatform {
    val hasMic: Boolean get() = false
    fun listen(onText: (String) -> Unit) {}
    @Composable fun BackHandler(enabled: Boolean, onBack: () -> Unit) {}
    @Composable fun insets(): PaddingValues = PaddingValues(0.dp)
}

object NoShellPlatform : ShellPlatform

val Brand = Brush.linearGradient(listOf(Color(0xFF6C5CE7), Color(0xFFFF5C8A), Color(0xFFFFB020)))

/** The bottom bar where you ask for anything. */
@Composable
fun PromptBar(hint: String, busy: Boolean, platform: ShellPlatform, modifier: Modifier = Modifier, initial: String = "", onSend: (String) -> Unit) {
    val c = LocalSenfoColors.current
    var text by remember { mutableStateOf(initial) }
    fun send() { val t = text.trim(); if (t.isNotEmpty() && !busy) { onSend(t); text = "" } }
    Row(
        modifier.fillMaxWidth().lifted(Senfo.PillShape, c.dark, 18.dp).clip(Senfo.PillShape).background(c.surface)
            .then(if (c.dark) Modifier.border(1.dp, c.line, Senfo.PillShape) else Modifier).padding(start = 8.dp, end = 7.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(LocalMood.current.soft), contentAlignment = Alignment.Center) {
            Text("✦", style = SenfoType.heading.copy(brush = Brand), fontSize = 18.sp)
        }
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
            if (text.isEmpty()) Text(hint, style = SenfoType.body, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                text, { text = it.take(2000) }, Modifier.fillMaxWidth(), textStyle = SenfoType.body.copy(color = c.ink), cursorBrush = SolidColor(Color(0xFF6C5CE7)),
                maxLines = 4, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
            )
        }
        if (platform.hasMic && text.isEmpty()) {
            Pressable(Modifier.size(46.dp).clip(CircleShape).background(c.bg), onClick = { platform.listen { text = it } }) { Text("🎙️", fontSize = 18.sp) }
            Spacer(Modifier.width(6.dp))
        }
        Pressable(Modifier.size(46.dp).clip(CircleShape).background(if (busy) Brand else if (text.isBlank()) SolidColor(c.ink) else Brand), enabled = text.isNotBlank() && !busy, onClick = { send() }) {
            if (busy) Spinner(18.dp, Color.White) else Text("↑", color = if (text.isBlank()) c.bg else Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun Spinner(size: Dp, color: Color) {
    val t = rememberInfiniteTransition(label = "spin")
    val a by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "a")
    Box(Modifier.size(size).rotate(a).clip(CircleShape).border(2.5.dp, Brush.sweepGradient(listOf(Color.Transparent, color)), CircleShape))
}

/** Animated pill showing what Senfo is doing while an app streams in. */
@Composable
fun StatusPill(text: String, lines: Int, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "pill")
    val shift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Reverse), label = "s")
    val brush = Brush.horizontalGradient(listOf(Color(0xFF6C5CE7), Color(0xFFFF5C8A), Color(0xFFFFB020)), startX = -300f + 600f * shift, endX = 300f + 600f * shift)
    Row(modifier.clip(Senfo.PillShape).background(brush).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Spinner(14.dp, Color.White)
        Spacer(Modifier.width(10.dp))
        Text(if (lines > 0) "$text · $lines line" + (if (lines == 1) "" else "s") else "$text…", color = Color.White, style = SenfoType.caption, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Chip(label: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalSenfoColors.current
    val bg = if (c.dark) color.copy(alpha = 0.22f) else color.copy(alpha = 0.16f)
    val fg = if (c.dark) Hsl.of(color).copy(l = 0.8f).toColor() else Hsl.of(color).copy(l = 0.3f).toColor()
    Pressable(modifier.clip(Senfo.PillShape).background(bg).padding(horizontal = 14.dp, vertical = 10.dp), onClick = onClick) {
        Text(label, color = fg, style = SenfoType.caption.copy(fontSize = 14.sp), fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun RoundIcon(icon: String, modifier: Modifier = Modifier, bg: Color? = null, onClick: () -> Unit) {
    val c = LocalSenfoColors.current
    Pressable(modifier.size(44.dp).lifted(CircleShape, c.dark, 6.dp).clip(CircleShape).background(bg ?: c.surface), onClick = onClick) { Text(icon, fontSize = 18.sp, color = c.ink) }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    val c = LocalSenfoColors.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text(text, style = SenfoType.heading, color = c.ink, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = SenfoType.caption, color = c.muted) }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, tint: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalSenfoColors.current
    Column(modifier.fillMaxWidth().then(if (tint == null) Modifier.lifted(Senfo.CardShape, c.dark) else Modifier).clip(Senfo.CardShape).background(tint ?: c.surface).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
fun SmallButton(label: String, modifier: Modifier = Modifier, filled: Boolean = false, color: Color = Color(0xFF6C5CE7), onClick: () -> Unit) {
    val c = LocalSenfoColors.current
    Pressable(modifier.clip(Senfo.PillShape).background(if (filled) color else c.bg).padding(horizontal = 16.dp, vertical = 9.dp), onClick = onClick) {
        Text(label, color = if (filled) Mood.onColor(color) else c.ink, style = SenfoType.caption.copy(fontSize = 14.sp), fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, hint: String = "", secret: Boolean = false) {
    val c = LocalSenfoColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = SenfoType.caption, color = c.muted)
        Box(Modifier.fillMaxWidth().clip(Senfo.ItemShape).background(c.bg).padding(horizontal = 14.dp, vertical = 13.dp)) {
            if (value.isEmpty()) Text(hint, style = SenfoType.body, color = c.muted.copy(alpha = 0.7f))
            BasicTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true, textStyle = SenfoType.body.copy(color = c.ink), cursorBrush = SolidColor(Color(0xFF6C5CE7)),
                visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
        }
    }
}

fun greeting(hour: Int) = when (hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..21 -> "Good evening"; else -> "Hey, night owl" }

fun ago(ms: Long): String = when {
    ms < 60_000 -> "just now"
    ms < 3_600_000 -> "${ms / 60_000}m ago"
    ms < 86_400_000 -> "${ms / 3_600_000}h ago"
    else -> "${ms / 86_400_000}d ago"
}

@Composable
fun SToggleRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalSenfoColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = SenfoType.body, color = c.ink, modifier = Modifier.weight(1f))
        androidx.compose.material3.Switch(on, onChange, colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = Color(0xFF6C5CE7), uncheckedTrackColor = c.line, uncheckedBorderColor = c.line))
    }
}
