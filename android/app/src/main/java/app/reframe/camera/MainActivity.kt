package app.reframe.camera

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.os.Bundle
import android.view.Surface
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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

private object IosCameraColors {
    val Black = Color(0xFF000000)
    val BarScrim = Color(0xCC000000)
    val SurfaceTranslucent = Color(0x66000000)
    val ControlCircle = Color(0x28FFFFFF)
    val Ink = Color(0xFFFFFFFF)
    val InkMuted = Color(0x99FFFFFF)
    val InkDisabled = Color(0x40FFFFFF)
    val Yellow = Color(0xFFFFD60A)
    val RecordRed = Color(0xFFFF3B30)
}

/**
 * Built-in iOS Camera inspired layout (zero Material 3):
 * pure black canvas, minimal top bar with chevron quick-drawer, floating circular zoom pill
 * inside the viewfinder bottom, centered mode strip, thumbnail/shutter/flip bottom row,
 * and automatic hiding/graying of unsupported hardware settings per detected lens.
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
            IosCameraScreen(engine = cameraEngine)
        }
    }

    override fun onDestroy() {
        cameraEngine.stopThread()
        super.onDestroy()
    }
}

@Composable
private fun IosCameraScreen(engine: Camera2Engine) {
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
            detectedLenses.firstOrNull {
                it.facing == CameraCharacteristics.LENS_FACING_BACK && it.zoomLabel == "1×"
            } ?: detectedLenses.firstOrNull()
        )
    }

    val backLenses = remember(detectedLenses) {
        detectedLenses.filter { it.facing == CameraCharacteristics.LENS_FACING_BACK }
    }
    val hasFrontLens = remember(detectedLenses) {
        detectedLenses.any { it.facing == CameraCharacteristics.LENS_FACING_FRONT }
    }

    val supportsRaw = selectedLens?.supportsRaw == true
    val availableModes = remember(supportsRaw) {
        if (supportsRaw) listOf(ReframeMode.RAW, ReframeMode.PHOTO, ReframeMode.VIDEO, ReframeMode.MCRAW)
        else listOf(ReframeMode.PHOTO, ReframeMode.VIDEO)
    }

    var mode by remember { mutableStateOf(ReframeMode.VIDEO) }
    var preset by remember { mutableStateOf(OpenGatePreset.OG_28K) }
    var exposure by remember { mutableStateOf(ManualExposureState()) }
    var drawerExpanded by remember { mutableStateOf(false) }
    var animationsEnabled by remember { mutableStateOf(true) }
    var isRecording by remember { mutableStateOf(false) }
    var shutterFlash by remember { mutableStateOf(false) }
    var previewSurface by remember { mutableStateOf<Surface?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(availableModes) {
        if (mode !in availableModes) mode = ReframeMode.PHOTO
    }

    val flashAlpha by animateFloatAsState(
        targetValue = if (shutterFlash) 0.5f else 0f,
        animationSpec = tween(durationMillis = if (animationsEnabled) 130 else 0),
        finishedListener = { shutterFlash = false },
        label = "flash"
    )
    val shutterScale by animateFloatAsState(
        targetValue = if (isRecording) 0.50f else 1f,
        animationSpec = tween(durationMillis = if (animationsEnabled) 170 else 0),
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
            .background(IosCameraColors.Black)
    ) {
        // Minimal iOS Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosCameraColors.BarScrim)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Flash button (grayed out if active lens has no flash)
            val flashSupported = selectedLens?.supportsFlash == true
            BasicText(
                text = if (exposure.flashOn && flashSupported) "FLASH ON" else "FLASH",
                modifier = Modifier
                    .alpha(if (flashSupported) 1f else 0.28f)
                    .clickable(enabled = flashSupported) {
                        val next = exposure.copy(flashOn = !exposure.flashOn)
                        exposure = next
                        selectedLens?.let { engine.updateExposure(next, mode, it) }
                    },
                style = TextStyle(
                    color = if (exposure.flashOn && flashSupported) IosCameraColors.Yellow else IosCameraColors.Ink,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.5.sp
                )
            )

            // Signature iOS center chevron toggle for quick controls drawer
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(IosCameraColors.ControlCircle)
                    .clickable { drawerExpanded = !drawerExpanded },
                contentAlignment = Alignment.Center
            ) {
                BasicText(
                    text = if (drawerExpanded) "⌄" else "⌃",
                    style = TextStyle(color = IosCameraColors.Ink, fontSize = 16.sp)
                )
            }

            // Open Gate downscale readout (plain iOS-style text cycler)
            val maxW = selectedLens?.maxOpenGateSize?.width ?: 4000
            val supportedPresets = remember(maxW) {
                OpenGatePreset.entries.filter { it.outputWidth <= maxW }.ifEmpty {
                    listOf(OpenGatePreset.OG_1080)
                }
            }
            BasicText(
                text = preset.shortLabel,
                modifier = Modifier.clickable {
                    val idx = supportedPresets.indexOf(preset).coerceAtLeast(0)
                    preset = supportedPresets[(idx + 1) % supportedPresets.size]
                },
                style = TextStyle(
                    color = IosCameraColors.Ink,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
        }

        // Unobstructed 4:3 Open Gate Viewfinder
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(IosCameraColors.Black),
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
                                    selectedLens?.maxOpenGateSize?.let {
                                        st.setDefaultBufferSize(it.width, it.height)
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
                        .pointerInput(mode, exposure, selectedLens) {
                            detectTapGestures { offset ->
                                val lens = selectedLens ?: return@detectTapGestures
                                val nx = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                val ny = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                engine.triggerTapFocus(nx, ny, exposure, mode, lens)
                            }
                        }
                )
            } else {
                BasicText(
                    text = "Allow Camera access to start Reframe",
                    style = TextStyle(color = IosCameraColors.InkMuted, fontSize = 13.sp)
                )
            }

            if (errorMessage != null) {
                BasicText(
                    text = errorMessage ?: "",
                    style = TextStyle(
                        color = IosCameraColors.Yellow,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                )
            }

            if (flashAlpha > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(flashAlpha)
                        .background(IosCameraColors.Black)
                )
            }

            // Iconic iOS Camera circular zoom pill at bottom center of preview
            if (backLenses.size > 1 && selectedLens?.facing == CameraCharacteristics.LENS_FACING_BACK) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp)
                        .clip(CircleShape)
                        .background(IosCameraColors.SurfaceTranslucent)
                        .padding(horizontal = 5.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    backLenses.forEach { lens ->
                        val active = lens.key == selectedLens?.key
                        val scale by animateFloatAsState(
                            targetValue = if (active) 1.05f else 0.92f,
                            animationSpec = tween(durationMillis = if (animationsEnabled) 160 else 0),
                            label = "zoomScale"
                        )
                        Box(
                            modifier = Modifier
                                .size(if (active) 36.dp else 30.dp)
                                .scale(scale)
                                .clip(CircleShape)
                                .background(if (active) Color(0x38FFFFFF) else Color.Transparent)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { selectedLens = lens },
                            contentAlignment = Alignment.Center
                        ) {
                            BasicText(
                                text = if (active) lens.zoomLabel else lens.zoomLabel.replace("×", ""),
                                style = TextStyle(
                                    color = if (active) IosCameraColors.Yellow else IosCameraColors.Ink,
                                    fontSize = if (active) 11.sp else 10.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                )
                            )
                        }
                    }
                }
            }
        }

        // Expandable iOS Quick Controls Strip (hides/grays unsupported hardware controls)
        AnimatedVisibility(
            visible = drawerExpanded,
            enter = fadeIn(tween(if (animationsEnabled) 160 else 0)),
            exit = fadeOut(tween(if (animationsEnabled) 120 else 0))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xE60B0B0D))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CapabilityToggle(
                    label = if (exposure.isoAuto) "ISO A" else "ISO ${exposure.iso}",
                    supported = selectedLens?.supportsManualSensor == true,
                    active = !exposure.isoAuto
                ) {
                    val next = exposure.copy(isoAuto = !exposure.isoAuto, shutterAuto = !exposure.isoAuto)
                    exposure = next
                    selectedLens?.let { engine.updateExposure(next, mode, it) }
                }

                CapabilityToggle(
                    label = if (exposure.wbAuto) "AWB" else "${exposure.kelvin}K",
                    supported = selectedLens?.supportsManualWhiteBalance == true,
                    active = !exposure.wbAuto
                ) {
                    val next = exposure.copy(wbAuto = !exposure.wbAuto)
                    exposure = next
                    selectedLens?.let { engine.updateExposure(next, mode, it) }
                }

                CapabilityToggle(
                    label = if (exposure.manualFocus) "MF" else "AF",
                    supported = selectedLens?.supportsManualFocus == true,
                    active = exposure.manualFocus
                ) {
                    val next = exposure.copy(manualFocus = !exposure.manualFocus)
                    exposure = next
                    selectedLens?.let { engine.updateExposure(next, mode, it) }
                }

                CapabilityToggle(
                    label = "OIS",
                    supported = selectedLens?.supportsOis == true,
                    active = exposure.oisEnabled
                ) {
                    val next = exposure.copy(oisEnabled = !exposure.oisEnabled)
                    exposure = next
                    selectedLens?.let { engine.updateExposure(next, mode, it) }
                }

                CapabilityToggle(
                    label = if (animationsEnabled) "MOTION" else "STATIC",
                    supported = true,
                    active = animationsEnabled
                ) {
                    animationsEnabled = !animationsEnabled
                }
            }
        }

        // Bottom iOS Camera Control Deck
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosCameraColors.Black)
                .padding(top = 12.dp, bottom = 28.dp, start = 28.dp, end = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Centered Mode Carousel
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                availableModes.forEach { m ->
                    val active = m == mode
                    BasicText(
                        text = m.name,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { mode = m },
                        style = TextStyle(
                            color = if (active) IosCameraColors.Yellow else IosCameraColors.InkMuted,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            letterSpacing = 0.8.sp
                        )
                    )
                }
            }

            // Iconic 3-Slot Action Row: Thumbnail · Shutter · Flip Camera
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Rounded square gallery thumbnail placeholder
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1C1C1E))
                        .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(10.dp))
                )

                // Iconic thick white outer ring shutter button
                val isVideo = mode == ReframeMode.VIDEO || mode == ReframeMode.MCRAW
                Box(
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .border(3.5.dp, IosCameraColors.Ink, CircleShape)
                        .padding(5.dp)
                        .clickable {
                            if (isVideo) isRecording = !isRecording
                            else shutterFlash = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .scale(shutterScale)
                            .clip(if (isRecording) RoundedCornerShape(8.dp) else CircleShape)
                            .background(if (isVideo) IosCameraColors.RecordRed else IosCameraColors.Ink)
                    )
                }

                // Translucent circular Flip camera button (grayed out if only rear or front exists)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .alpha(if (hasFrontLens && backLenses.isNotEmpty()) 1f else 0.3f)
                        .clip(CircleShape)
                        .background(IosCameraColors.ControlCircle)
                        .clickable(enabled = hasFrontLens && backLenses.isNotEmpty()) {
                            val isFront = selectedLens?.facing == CameraCharacteristics.LENS_FACING_FRONT
                            selectedLens = if (isFront) {
                                backLenses.firstOrNull { it.zoomLabel == "1×" } ?: backLenses.firstOrNull()
                            } else {
                                detectedLenses.firstOrNull {
                                    it.facing == CameraCharacteristics.LENS_FACING_FRONT
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    BasicText(
                        text = "↻",
                        style = TextStyle(color = IosCameraColors.Ink, fontSize = 20.sp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CapabilityToggle(
    label: String,
    supported: Boolean,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .alpha(if (supported) 1f else 0.28f)
            .clickable(enabled = supported) { onClick() }
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(if (active && supported) IosCameraColors.Yellow else IosCameraColors.ControlCircle),
            contentAlignment = Alignment.Center
        ) {
            BasicText(
                text = if (supported) label.take(3) else "—",
                style = TextStyle(
                    color = if (active && supported) Color.Black else IosCameraColors.Ink,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        BasicText(
            text = label,
            style = TextStyle(
                color = if (supported) {
                    if (active) IosCameraColors.Yellow else IosCameraColors.InkMuted
                } else {
                    IosCameraColors.InkDisabled
                },
                fontSize = 9.sp
            )
        )
    }
}
