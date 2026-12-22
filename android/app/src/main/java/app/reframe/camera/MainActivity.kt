package app.reframe.camera

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.view.Surface
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.reframe.camera.engine.Camera2Engine
import app.reframe.camera.engine.DetectedLens
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.OpenGatePreset
import app.reframe.camera.engine.ReframeMode

private object ReframePalette {
    val Black = Color(0xFF000000)
    val BarGlass = Color(0xCC0D0D10)
    val ControlPill = Color(0x66FFFFFF)
    val ControlBg = Color(0x28FFFFFF)
    val Ink = Color(0xFFF5F5F7)
    val InkMuted = Color(0xFFA0A0AA)
    val Yellow = Color(0xFFFFD60A)
    val Tally = Color(0xFFFF3B30)
}

/**
 * Reframe native Android Camera2 UI.
 * Built without Material 3 — leans into the clean, balanced Apple Camera layout
 * with lightweight GPU-friendly animations and an instant motion toggle.
 */
class MainActivity : ComponentActivity() {
    private lateinit var cameraEngine: Camera2Engine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraEngine = Camera2Engine(this)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setContent {
            ReframeCameraScreen(engine = cameraEngine)
        }
    }

    override fun onDestroy() {
        cameraEngine.stopThread()
        super.onDestroy()
    }
}

@Composable
private fun ReframeCameraScreen(engine: Camera2Engine) {
    val context = LocalContext.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasCameraPermission = result[Manifest.permission.CAMERA] == true
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
        }
    }

    val detectedLenses = remember(hasCameraPermission) {
        if (hasCameraPermission) engine.detectAllLenses() else emptyList()
    }

    var selectedLens by remember(detectedLenses) {
        mutableStateOf<DetectedLens?>(
            detectedLenses.firstOrNull { it.zoomLabel == "1×" } ?: detectedLenses.firstOrNull()
        )
    }
    var mode by remember { mutableStateOf(ReframeMode.VIDEO) }
    var preset by remember { mutableStateOf(OpenGatePreset.OG_28K) }
    var exposure by remember { mutableStateOf(ManualExposureState()) }
    var animationsEnabled by remember { mutableStateOf(true) }
    var isRecording by remember { mutableStateOf(false) }
    var shutterFlash by remember { mutableStateOf(false) }
    var previewSurface by remember { mutableStateOf<Surface?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val flashAlpha by animateFloatAsState(
        targetValue = if (shutterFlash) 0.55f else 0f,
        animationSpec = tween(durationMillis = if (animationsEnabled) 140 else 0),
        finishedListener = { shutterFlash = false },
        label = "shutterFlash"
    )

    val shutterInnerScale by animateFloatAsState(
        targetValue = if (isRecording) 0.52f else 1f,
        animationSpec = tween(durationMillis = if (animationsEnabled) 180 else 0),
        label = "shutterScale"
    )

    LaunchedEffect(selectedLens, previewSurface, mode, hasCameraPermission) {
        val lens = selectedLens ?: return@LaunchedEffect
        val surface = previewSurface ?: return@LaunchedEffect
        if (!hasCameraPermission) return@LaunchedEffect
        errorMessage = null
        engine.openLens(
            lens = lens,
            mode = mode,
            previewSurface = surface,
            encoderSurface = null,
            exposure = exposure,
            onReady = { errorMessage = null },
            onError = { err -> errorMessage = err }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ReframePalette.Black)
    ) {
        // Minimal Apple-style Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ReframePalette.BarGlass)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicText(
                text = "REFRAME",
                style = TextStyle(
                    color = ReframePalette.Ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.4.sp
                )
            )

            // Open Gate downscale cycler
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(ReframePalette.ControlBg)
                    .clickable {
                        val list = OpenGatePreset.entries
                        preset = list[(list.indexOf(preset) + 1) % list.size]
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                BasicText(
                    text = "${preset.shortLabel} · ${preset.outputWidth}×${preset.outputHeight}",
                    style = TextStyle(
                        color = ReframePalette.Yellow,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
            }

            // Lightweight Animations On/Off Toggle
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (animationsEnabled) ReframePalette.ControlBg else Color(0x18FFFFFF)
                    )
                    .clickable { animationsEnabled = !animationsEnabled }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            ) {
                BasicText(
                    text = if (animationsEnabled) "MOTION ON" else "MOTION OFF",
                    style = TextStyle(
                        color = if (animationsEnabled) ReframePalette.Ink else ReframePalette.InkMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp
                    )
                )
            }
        }

        // Unobstructed 4:3 Open Gate Camera Preview
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(ReframePalette.Black),
            contentAlignment = Alignment.Center
        ) {
            if (hasCameraPermission) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(
                                    st: SurfaceTexture,
                                    width: Int,
                                    height: Int
                                ) {
                                    val ogSize = selectedLens?.maxOpenGateSize
                                    if (ogSize != null) {
                                        st.setDefaultBufferSize(ogSize.width, ogSize.height)
                                    }
                                    previewSurface = Surface(st)
                                }

                                override fun onSurfaceTextureSizeChanged(
                                    st: SurfaceTexture,
                                    width: Int,
                                    height: Int
                                ) {}

                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    previewSurface?.release()
                                    previewSurface = null
                                    engine.closeCamera()
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                        .pointerInput(mode, exposure) {
                            detectTapGestures { offset ->
                                val nx = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                val ny = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                engine.triggerTapFocus(nx, ny, exposure, mode)
                            }
                        }
                )
            } else {
                BasicText(
                    text = "Grant Camera permission to preview live lenses",
                    style = TextStyle(color = ReframePalette.InkMuted, fontSize = 13.sp)
                )
            }

            if (errorMessage != null) {
                BasicText(
                    text = errorMessage ?: "",
                    style = TextStyle(
                        color = ReframePalette.Yellow,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                )
            }

            // Shutter flash overlay
            if (flashAlpha > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(flashAlpha)
                        .background(ReframePalette.Black)
                )
            }

            // Apple-style floating Multi-Lens Switcher inside bottom edge of preview
            if (detectedLenses.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp)
                        .clip(CircleShape)
                        .background(Color(0x88000000))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    detectedLenses.forEach { lens ->
                        val active = lens.key == selectedLens?.key
                        val scale by animateFloatAsState(
                            targetValue = if (active) 1.06f else 0.94f,
                            animationSpec = tween(durationMillis = if (animationsEnabled) 170 else 0),
                            label = "lensScale"
                        )
                        Box(
                            modifier = Modifier
                                .size(if (active) 36.dp else 32.dp)
                                .scale(scale)
                                .clip(CircleShape)
                                .background(
                                    if (active) Color(0x36FFFFFF) else Color.Transparent
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    selectedLens = lens
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            BasicText(
                                text = lens.zoomLabel,
                                style = TextStyle(
                                    color = if (active) ReframePalette.Yellow else ReframePalette.Ink,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = if (active) 11.sp else 10.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                )
                            )
                        }
                    }
                }
            }
        }

        // Bottom Apple-inspired Control Deck
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ReframePalette.BarGlass)
                .padding(top = 12.dp, bottom = 24.dp, start = 20.dp, end = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Mode ribbon
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                ReframeMode.entries.forEach { m ->
                    val active = m == mode
                    BasicText(
                        text = m.name,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { mode = m },
                        style = TextStyle(
                            color = if (active) ReframePalette.Yellow else ReframePalette.InkMuted,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            letterSpacing = 0.8.sp
                        )
                    )
                }
            }

            // Shutter Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicText(
                    text = "${selectedLens?.eq35mm ?: 24}mm · ${selectedLens?.hardwareLevelLabel ?: ""}",
                    style = TextStyle(
                        color = ReframePalette.InkMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                )

                val isVideo = mode == ReframeMode.VIDEO || mode == ReframeMode.MCRAW
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(3.dp, ReframePalette.Ink, CircleShape)
                        .padding(5.dp)
                        .clickable {
                            if (isVideo) {
                                isRecording = !isRecording
                            } else {
                                shutterFlash = true
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .scale(shutterInnerScale)
                            .clip(if (isRecording) RoundedCornerShape(8.dp) else CircleShape)
                            .background(if (isVideo) ReframePalette.Tally else ReframePalette.Ink)
                    )
                }

                BasicText(
                    text = if (detectedLenses.isEmpty()) "0 lenses" else "${detectedLenses.size} lenses",
                    style = TextStyle(
                        color = ReframePalette.InkMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                )
            }
        }
    }
}
