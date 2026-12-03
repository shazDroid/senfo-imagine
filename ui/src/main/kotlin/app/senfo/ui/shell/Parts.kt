package app.senfo.ui.shell

import androidx.compose.animation.core.*
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import app.senfo.ui.theme.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.ui.theme.*

/** What the shell needs from the platform (voice input, back button, system insets). */
interface ShellPlatform {
    val hasMic: Boolean get() = false
    fun listen(onText: (String) -> Unit) {}
    @Composable fun BackHandler(enabled: Boolean, onBack: () -> Unit) {}
    @Composable fun insets(): PaddingValues = PaddingValues(0.dp)
}

object NoShellPlatform : ShellPlatform

val Brand = Brush.linearGradient(listOf(Color(0xFF6C4DFF), Color(0xFFFF5C8A), Color(0xFFFFB020)))

/** Material 3 icon button: 48dp touch target, 40dp state layer, 24dp icon. */
@Composable
fun IconBtn(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color? = null, container: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalSenfoColors.current
    Box(modifier.size(Senfo.Touch), contentAlignment = Alignment.Center) {
        Box(Modifier.size(40.dp).clip(CircleShape).then(if (container != null) Modifier.background(container) else Modifier)
            .clickable(remember { MutableInteractionSource() }, LocalIndication.current, enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
            contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = (tint ?: c.ink).copy(alpha = if (enabled) 1f else 0.38f), modifier = Modifier.size(24.dp))
        }
    }
}

/** Material 3 small top app bar: 64dp tall, 4dp edge inset so icons sit on the 16dp keyline. */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, leading: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val c = LocalSenfoColors.current
    Row(modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconBtn(SenfoIcons.Back, "Back", onClick = onBack) else Spacer(Modifier.width(12.dp))
        Spacer(Modifier.width(if (onBack != null) 4.dp else 0.dp))
        if (leading != null) { Glyph(leading, 22.dp, LocalMood.current.seed); Spacer(Modifier.width(10.dp)) }
        Text(title, style = SenfoType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        actions()
    }
}

/** The ask bar, shaped like a Material 3 search bar: 56dp, full radius, tonal surface. */
@Composable
fun PromptBar(hint: String, busy: Boolean, platform: ShellPlatform, modifier: Modifier = Modifier, initial: String = "", onSend: (String) -> Unit) {
    val c = LocalSenfoColors.current
    var text by remember { mutableStateOf(initial) }
    fun send() { val t = text.trim(); if (t.isNotEmpty() && !busy) { onSend(t); text = "" } }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).lifted(Senfo.PillShape, c.dark, 6.dp).clip(Senfo.PillShape)
            .background(if (c.dark) Color(0xFF26252D) else c.surface).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(SenfoIcons.Sparkle, contentDescription = null, tint = Color(0xFF6C4DFF).takeIf { !c.dark } ?: Color(0xFFA394FF), modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Box(Modifier.weight(1f).padding(vertical = 16.dp)) {
            if (text.isEmpty()) Text(hint, style = SenfoType.body, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                text, { text = it.take(2000) }, Modifier.fillMaxWidth(), textStyle = SenfoType.body.copy(color = c.ink), cursorBrush = SolidColor(Color(0xFF6C4DFF)),
                maxLines = 4, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
            )
        }
        if (platform.hasMic && text.isEmpty() && !busy) IconBtn(SenfoIcons.Mic, "Speak", tint = c.muted) { platform.listen { text = it } }
        Box(Modifier.size(Senfo.Touch), contentAlignment = Alignment.Center) {
            val ready = text.isNotBlank() && !busy
            Box(Modifier.size(40.dp).clip(CircleShape).background(if (busy) Brand else if (ready) SolidColor(c.ink) else SolidColor(c.line))
                .clickable(remember { MutableInteractionSource() }, LocalIndication.current, enabled = ready, role = Role.Button, onClickLabel = "Send") { send() },
                contentAlignment = Alignment.Center) {
                if (busy) Spinner(18.dp, Color.White)
                else Icon(SenfoIcons.ArrowUp, contentDescription = "Send", tint = if (ready) c.bg else c.muted, modifier = Modifier.size(20.dp))
            }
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
    val brush = Brush.horizontalGradient(listOf(Color(0xFF6C4DFF), Color(0xFFFF5C8A), Color(0xFFFFB020)), startX = -300f + 600f * shift, endX = 300f + 600f * shift)
    Row(modifier.height(40.dp).clip(Senfo.PillShape).background(brush).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Spinner(16.dp, Color.White)
        Spacer(Modifier.width(8.dp))
        Text(if (lines > 0) "$text · $lines line" + (if (lines == 1) "" else "s") else "$text…", color = Color.White, style = SenfoType.label)
    }
}

/** Material 3 snackbar: inverse surface, 4dp corners, 48dp minimum height. */
@Composable
fun Snack(text: String, modifier: Modifier = Modifier) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().heightIn(min = 48.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).background(cs.inverseSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.CenterStart) { Text(text, style = SenfoType.bodySmall, color = cs.inverseOnSurface) }
}

/** Material 3 segmented button: 40dp tall, outlined, the selected segment tonal with a check. */
@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val c = LocalSenfoColors.current
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().height(40.dp).clip(Senfo.PillShape).border(1.dp, cs.outline, Senfo.PillShape)) {
        options.forEachIndexed { i, label ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(cs.outline))
            val on = i == selected
            Row(Modifier.weight(1f).fillMaxHeight().background(if (on) cs.secondaryContainer else Color.Transparent)
                .clickable(remember { MutableInteractionSource() }, LocalIndication.current, role = Role.Tab) { onSelect(i) }.padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                if (on) { Icon(SenfoIcons.Check, null, tint = cs.onSecondaryContainer, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
                Text(label, style = SenfoType.label, color = if (on) cs.onSecondaryContainer else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Material 3 list item: 56dp one-line, 72dp two-line, 16dp side padding. */
@Composable
fun ListRow(headline: String, modifier: Modifier = Modifier, supporting: String? = null, leading: String? = null, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val c = LocalSenfoColors.current
    Row(modifier.fillMaxWidth().heightIn(min = if (supporting == null) 56.dp else 72.dp)
        .then(if (onClick != null) Modifier.clickable(remember { MutableInteractionSource() }, LocalIndication.current, onClick = onClick) else Modifier)
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) { Box(Modifier.size(40.dp).clip(CircleShape).background(LocalMood.current.soft), contentAlignment = Alignment.Center) { Glyph(leading, 20.dp, LocalMood.current.seed) }; Spacer(Modifier.width(16.dp)) }
        Column(Modifier.weight(1f)) {
            Text(headline, style = SenfoType.body, color = c.ink)
            supporting?.let { Text(it, style = SenfoType.bodySmall, color = c.muted) }
        }
        if (trailing != null) { Spacer(Modifier.width(16.dp)); trailing() }
    }
}

/** A card-shaped group of list rows, like grouped Android settings. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalSenfoColors.current
    Column(modifier.fillMaxWidth().clip(Senfo.CardShape).background(c.surface).padding(vertical = 8.dp), content = content)
}

@Composable
fun Chip(label: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalSenfoColors.current
    val bg = if (c.dark) color.copy(alpha = 0.22f) else color.copy(alpha = 0.16f)
    val fg = if (c.dark) Hsl.of(color).copy(l = 0.8f).toColor() else Hsl.of(color).copy(l = 0.3f).toColor()
    Box(modifier.height(32.dp).clip(Senfo.ChipShape).background(bg).clickable(remember { MutableInteractionSource() }, LocalIndication.current, onClick = onClick).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(label, color = fg, style = SenfoType.label, maxLines = 1)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    val c = LocalSenfoColors.current
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = SenfoType.heading.copy(fontSize = 18.sp), color = c.ink, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = SenfoType.caption, color = c.muted) }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, tint: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalSenfoColors.current
    Column(modifier.fillMaxWidth().clip(Senfo.CardShape).background(tint ?: c.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

/** Material 3 buttons: filled (primary), tonal, or text; 40dp tall inside a 48dp target. */
@Composable
fun SmallButton(label: String, modifier: Modifier = Modifier, filled: Boolean = false, color: Color = Color(0xFF6C4DFF), text: Boolean = false, onClick: () -> Unit) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    val bg = when { filled -> color; text -> Color.Transparent; else -> cs.secondaryContainer }
    val fg = when { filled -> Mood.onColor(color); text -> cs.primary; else -> cs.onSecondaryContainer }
    Box(modifier.heightIn(min = Senfo.Touch), contentAlignment = Alignment.Center) {
        Box(Modifier.height(40.dp).clip(Senfo.PillShape).background(bg).clickable(remember { MutableInteractionSource() }, LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (text) 12.dp else 24.dp), contentAlignment = Alignment.Center) {
            Text(label, color = fg, style = SenfoType.label)
        }
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, hint: String = "", secret: Boolean = false) {
    val c = LocalSenfoColors.current
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = SenfoType.caption, color = c.muted, modifier = Modifier.padding(start = 4.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(Senfo.SmallShape).background(cs.surfaceVariant).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(hint, style = SenfoType.body, color = c.muted.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true, textStyle = SenfoType.body.copy(color = c.ink), cursorBrush = SolidColor(cs.primary),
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
fun SToggleRow(label: String, on: Boolean, supporting: String? = null, onChange: (Boolean) -> Unit) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    ListRow(label, supporting = supporting, onClick = { onChange(!on) }) {
        androidx.compose.material3.Switch(on, onChange, colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = cs.primary, checkedBorderColor = cs.primary))
    }
}
