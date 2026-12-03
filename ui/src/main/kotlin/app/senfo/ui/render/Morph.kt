package app.senfo.ui.render

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.abs
import kotlin.math.sin

/**
 * The "morph" played whenever an app is built or changed: a field of glowing blue dots fills the
 * screen, a wave front sweeps from top to bottom, and behind it the dots dissolve into the new UI.
 * [fixedProgress] freezes it at one point (screenshots and previews).
 */
@Composable
fun MorphReveal(key: Any?, modifier: Modifier = Modifier, durationMs: Int = 1500, fixedProgress: Float? = null, content: @Composable () -> Unit) {
    val anim = remember { Animatable(if (fixedProgress != null) fixedProgress else 1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(key) {
        if (fixedProgress != null) return@LaunchedEffect
        if (key == null) { anim.snapTo(1f); return@LaunchedEffect }
        anim.snapTo(0f)
        anim.animateTo(1f, tween(durationMs, easing = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)))
        first = false
    }
    val shimmer = rememberInfiniteTransition(label = "shimmer")
    val phase by shimmer.animateFloat(0f, 6.2832f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "phase")
    Box(modifier.drawWithContent {
        val prog = fixedProgress ?: anim.value
        if (prog >= 1f) { drawContent(); return@drawWithContent }
        val d = density
        val band = 140 * d                      // height of the glowing band ahead of the front
        val dissolve = 70 * d                   // dots fading into the UI behind the front
        val front = (size.height + band + dissolve) * prog - dissolve
        val wave = { x: Float -> front + sin(x / (46 * d) + phase) * 14 * d + sin(x / (17 * d) - phase * 2) * 5 * d }

        // 1. the new UI, revealed behind the wave
        clipRect(bottom = (front - 6 * d).coerceIn(0f, size.height)) { this@drawWithContent.drawContent() }

        // 2. the dark field ahead of the wave
        val top = (front - 6 * d).coerceAtLeast(0f)
        if (top < size.height) drawRect(Brush.verticalGradient(listOf(Color(0xE60A0F24), Color(0xF2060814)), startY = top, endY = size.height),
            Offset(0f, top), Size(size.width, size.height - top))

        // 3. dots
        val step = 11 * d
        var y = step / 2
        while (y < size.height) {
            var x = step / 2
            val rowShift = if (((y / step).toInt() and 1) == 1) step / 2 else 0f
            while (x < size.width) {
                val px = x + rowShift
                if (px > size.width - step / 4) { x += step; continue }
                val dist = y - wave(px)                         // > 0: ahead of the front
                val jitter = sin(px * 0.13f + y * 0.07f + phase * 3) // twinkle
                when {
                    dist < -dissolve -> {}
                    dist < 0 -> {                               // dissolving into the UI
                        val a = 1f + dist / dissolve
                        drawCircle(Color(0xFF7DF9FF).copy(alpha = 0.85f * a), 1.6f * d * a + 0.4f * d, Offset(px, y))
                    }
                    dist < band -> {                            // the bright band
                        val k = 1f - dist / band
                        val r = (1.2f + 2.2f * k * k + 0.4f * jitter) * d
                        val c = if (k > 0.82f) Color(0xFFE6FDFF) else Color(0xFF38BDF8).copy(alpha = 0.35f + 0.65f * k)
                        if (k > 0.55f) drawCircle(Color(0xFF22D3EE).copy(alpha = 0.18f * k), r * 3.2f, Offset(px, y))
                        drawCircle(c, r.coerceAtLeast(0.6f * d), Offset(px, y))
                    }
                    else -> drawCircle(Color(0xFF3B82F6).copy(alpha = 0.16f + 0.08f * jitter), 1.1f * d, Offset(px, y))
                }
                x += step
            }
            y += step
        }

        // 4. the scan line riding the front, with a magenta ghost for the cyberpunk edge
        val fy = front.coerceIn(0f, size.height)
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0x6622D3EE), Color.Transparent), startY = fy - 26 * d, endY = fy + 26 * d), Offset(0f, fy - 26 * d), Size(size.width, 52 * d))
        drawLine(Color(0xCCFF2BD6), Offset(0f, fy + 3 * d), Offset(size.width, fy + 3 * d), 1 * d)
        drawLine(Color(0xFFE6FDFF), Offset(0f, fy), Offset(size.width, fy), 1.6f * d)
        // a few glitch slices
        repeat(4) { i ->
            val gy = fy + (abs(sin(phase * 2 + i * 1.7f)) * 90 - 20) * d
            if (gy in 0f..size.height) drawRect(Color(0x5538BDF8), Offset(size.width * (0.1f + 0.2f * i), gy), Size(size.width * 0.18f, 2 * d))
        }
    }) { content() }
}
