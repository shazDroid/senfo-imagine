package app.senfo.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.senfo.runtime.AppRuntime
import app.senfo.ui.theme.*

/** Platform pieces the shared renderer can't draw itself (game WebView, camera). Android provides real ones. */
interface PlatformUi {
    @Composable fun GameSurface(rt: AppRuntime, height: Double, modifier: Modifier)
    @Composable fun CameraButton(label: String, front: Boolean, onPhoto: (String) -> Unit)
    @Composable fun Image(src: String, alt: String?, scale: androidx.compose.ui.layout.ContentScale, modifier: Modifier)
}

object PreviewPlatformUi : PlatformUi {
    @Composable override fun Image(src: String, alt: String?, scale: androidx.compose.ui.layout.ContentScale, modifier: Modifier) {
        Box(modifier, contentAlignment = Alignment.Center) { Text("🖼️", fontSize = 40.sp) }
    }
    @Composable override fun GameSurface(rt: AppRuntime, height: Double, modifier: Modifier) {
        val mood = LocalMood.current
        Box(modifier.fillMaxWidth().height(height.dp).clip(Senfo.CardShape).background(mood.gradient), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🎮", fontSize = 56.sp)
                Text(rt.program.meta.title ?: "Game", color = mood.onSeed, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("Plays on the phone", color = mood.onSeed.copy(alpha = 0.8f), fontSize = 13.sp)
            }
        }
    }
    @Composable override fun CameraButton(label: String, front: Boolean, onPhoto: (String) -> Unit) {
        val mood = LocalMood.current
        Pressable(Modifier.fillMaxWidth().height(120.dp).clip(Senfo.CardShape).background(mood.soft), onClick = {}) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("📷", fontSize = 36.sp); Text(label, color = mood.onContainer, fontWeight = FontWeight.SemiBold) }
        }
    }
}

val LocalPlatformUi = staticCompositionLocalOf<PlatformUi> { PreviewPlatformUi }
