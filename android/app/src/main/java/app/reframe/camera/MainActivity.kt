package app.reframe.camera

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

private object ReframeColors {
    val Chassis = Color(0xFF08080A)
    val Deck = Color(0xFF101013)
    val Hairline = Color(0x1AFFFFFF)
    val Ink = Color(0xFFF2F2F3)
    val InkMuted = Color(0xFF9A9AA4)
    val Amber = Color(0xFFE5A93C)
    val Tally = Color(0xFFDC3B3B)
}

/**
 * Intentionally avoids Material 3 components, pill badges, and rounded surfaces.
 * Uses pure matte-obsidian machined geometry inspired by ARRI / MotionCam Pro.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setContent {
            ReframeInstrumentShell()
        }
    }
}

@Composable
private fun ReframeInstrumentShell() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ReframeColors.Chassis)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Telemetry Rail
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ReframeColors.Deck)
                    .border(width = 1.dp, color = ReframeColors.Hairline)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicText(
                    text = "REFRAME",
                    style = TextStyle(
                        color = ReframeColors.Ink,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        letterSpacing = 1.6.sp
                    )
                )
                BasicText(
                    text = "2.8K OG · 2816×2112 · 24 FPS · 180°",
                    style = TextStyle(
                        color = ReframeColors.Amber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                )
            }

            // Unobstructed 4:3 Open Gate Viewfinder Surface
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                BasicText(
                    text = "Bind SurfaceView / TextureView -> Camera2Engine.openCamera()",
                    style = TextStyle(
                        color = ReframeColors.InkMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                )
            }

            // Bottom Exposure Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ReframeColors.Deck)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicText(
                    text = "SHUTTER 180°   ISO 400   WB 5200K",
                    style = TextStyle(
                        color = ReframeColors.Ink,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                )
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .border(2.dp, ReframeColors.Ink)
                        .padding(6.dp)
                        .background(ReframeColors.Tally)
                )
            }
        }
    }
}
