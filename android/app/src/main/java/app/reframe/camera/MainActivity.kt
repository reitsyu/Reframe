package app.reframe.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.reframe.camera.engine.Camera2Engine
import app.reframe.camera.engine.DetectedLens
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.OpenGatePreset
import app.reframe.camera.engine.ReframeMode
import app.reframe.camera.engine.VideoProfile
import app.reframe.camera.storage.MediaStorage
import app.reframe.camera.storage.SavedMediaItem
import app.reframe.camera.ui.ChevronIcon
import app.reframe.camera.ui.CloseIcon
import app.reframe.camera.ui.FlashIcon
import app.reframe.camera.ui.FlipCameraIcon
import app.reframe.camera.ui.FrameGuide
import app.reframe.camera.ui.GridIcon
import app.reframe.camera.ui.GridMode
import app.reframe.camera.ui.SettingsGearIcon
import app.reframe.camera.ui.SettingsSheet
import app.reframe.camera.ui.SunIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class ActiveControlDial { EV, SHUT, ISO, WB, MF }

private object IosColors {
    val Black = Color(0xFF000000)
    val BarScrim = Color(0xFF000000)
    val Glass = Color(0x70000000)
    val Circle = Color(0x28FFFFFF)
    val Ink = Color(0xFFFFFFFF)
    val InkMuted = Color(0x99FFFFFF)
    val Yellow = Color(0xFFFFD60A)
    val RecordRed = Color(0xFFFF3B30)
}

class MainActivity : ComponentActivity() {
    private lateinit var cameraEngine: Camera2Engine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraEngine = Camera2Engine(this)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Keep status bar visible or safely padded around display cutouts / notches!
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        setContent {
            ReframeIosCameraApp(engine = cameraEngine)
        }
    }

    override fun onDestroy() {
        cameraEngine.stopThread()
        super.onDestroy()
    }
}

private fun getDisplayRotationDeg(context: Context): Int {
    val rotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.display?.rotation ?: Surface.ROTATION_0
    } else {
        @Suppress("DEPRECATION")
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.rotation
    }
    return when (rotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }
}

/**
 * Computes exact TextureView Matrix transform so Camera2 preview is upright and undistorted
 * on every Android sensor orientation (90°/270° portrait & landscape).
 */
private fun configureTextureTransform(
    textureView: TextureView,
    viewWidth: Int,
    viewHeight: Int,
    bufferWidth: Int,
    bufferHeight: Int,
    displayRotationDeg: Int,
    isFront: Boolean
) {
    if (viewWidth == 0 || viewHeight == 0 || bufferWidth == 0 || bufferHeight == 0) return
    val matrix = Matrix()
    val viewRect = RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
    val bufferRect = RectF(0f, 0f, bufferHeight.toFloat(), bufferWidth.toFloat())
    val cx = viewRect.centerX()
    val cy = viewRect.centerY()

    if (displayRotationDeg == 90 || displayRotationDeg == 270) {
        bufferRect.offset(cx - bufferRect.centerX(), cy - bufferRect.centerY())
        matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
        val scale = maxOf(
            viewHeight.toFloat() / bufferHeight.toFloat(),
            viewWidth.toFloat() / bufferWidth.toFloat()
        )
        matrix.postScale(scale, scale, cx, cy)
        matrix.postRotate((displayRotationDeg - 90).toFloat(), cx, cy)
    } else if (displayRotationDeg == 180) {
        matrix.postRotate(180f, cx, cy)
    }

    if (isFront) {
        matrix.postScale(-1f, 1f, cx, cy)
    }
    textureView.setTransform(matrix)
}

@Composable
private fun ReframeIosCameraApp(engine: Camera2Engine) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    var hasPermissions by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasPermissions = result[Manifest.permission.CAMERA] == true
    }

    LaunchedEffect(Unit) {
        if (!hasPermissions) {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
        }
    }

    val detectedLenses = remember(hasPermissions) {
        if (hasPermissions) engine.detectAllLenses() else emptyList()
    }
    val backLenses = remember(detectedLenses) {
        detectedLenses.filter { it.facing == CameraCharacteristics.LENS_FACING_BACK }
    }
    val frontLens = remember(detectedLenses) {
        detectedLenses.firstOrNull { it.facing == CameraCharacteristics.LENS_FACING_FRONT }
    }

    var selectedLens by remember(detectedLenses) {
        mutableStateOf<DetectedLens?>(
            backLenses.firstOrNull { it.zoomLabel == "1×" } ?: backLenses.firstOrNull() ?: frontLens
        )
    }

    val supportsRaw = selectedLens?.supportsRaw == true
    val availableModes = remember(supportsRaw) {
        if (supportsRaw) listOf(ReframeMode.RAW, ReframeMode.PHOTO, ReframeMode.VIDEO)
        else listOf(ReframeMode.PHOTO, ReframeMode.VIDEO)
    }

    var mode by remember { mutableStateOf(ReframeMode.PHOTO) }
    var preset by remember { mutableStateOf(OpenGatePreset.OG_28K) }
    var exposure by remember { mutableStateOf(ManualExposureState()) }
    var userPickedProfile by remember { mutableStateOf(false) }
    var frameGuide by remember { mutableStateOf(FrameGuide.OFF) }
    var gridMode by remember { mutableStateOf(GridMode.THIRDS) }
    var showHistogram by remember { mutableStateOf(false) }
    var showLevel by remember { mutableStateOf(true) }
    var animationsEnabled by remember { mutableStateOf(true) }
    var drawerExpanded by remember { mutableStateOf(false) }
    var activeDial by remember { mutableStateOf<ActiveControlDial?>(null) }
    var showZoomSlider by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }

    var isRecording by remember { mutableStateOf(false) }
    var recordStartMs by remember { mutableStateOf(0L) }
    var recordElapsedSec by remember { mutableStateOf(0) }
    var shutterFlash by remember { mutableStateOf(false) }
    var toastText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var viewfinderSize by remember { mutableStateOf(IntSize.Zero) }
    var previewSurface by remember { mutableStateOf<Surface?>(null) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }

    var recentMedia by remember { mutableStateOf<List<SavedMediaItem>>(emptyList()) }
    var latestThumb by remember { mutableStateOf<Bitmap?>(null) }

    // Load recent MediaStore thumbnail
    LaunchedEffect(hasPermissions) {
        if (!hasPermissions) return@LaunchedEffect
        val list = withContext(Dispatchers.IO) { MediaStorage.loadRecentReframeMedia(context, 16) }
        recentMedia = list
        list.firstOrNull()?.let { item ->
            latestThumb = withContext(Dispatchers.IO) { MediaStorage.decodeThumbnail(context, item.uri) }
        }
    }

    LaunchedEffect(availableModes) {
        if (mode !in availableModes) mode = ReframeMode.PHOTO
    }

    LaunchedEffect(toastText) {
        if (toastText != null) {
            delay(1600)
            toastText = null
        }
    }

    LaunchedEffect(isRecording) {
        if (!isRecording) {
            recordElapsedSec = 0
            return@LaunchedEffect
        }
        recordStartMs = SystemClock.elapsedRealtime()
        while (isRecording) {
            recordElapsedSec = ((SystemClock.elapsedRealtime() - recordStartMs) / 1000L).toInt()
            delay(250)
        }
    }

    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(2600)
            focusPoint = null
        }
    }

    // Open / switch active Camera2 lens (re-configures session if HLG10 HDR toggled)
    val useHlg10Session = exposure.videoProfile == VideoProfile.HLG10
    LaunchedEffect(selectedLens, previewSurface, mode, hasPermissions, useHlg10Session) {
        val lens = selectedLens ?: return@LaunchedEffect
        val surface = previewSurface ?: return@LaunchedEffect
        if (!hasPermissions || isRecording) return@LaunchedEffect
        errorText = null
        val autoProfile = if (!userPickedProfile) lens.recommendedVideoProfile else exposure.videoProfile
        val resetZoom = exposure.copy(
            zoomRatio = exposure.zoomRatio.coerceIn(lens.minZoom, lens.maxZoom),
            fps = if (exposure.fps in lens.supportedFps) exposure.fps else lens.supportedFps.first(),
            videoProfile = autoProfile
        )
        exposure = resetZoom
        engine.openLens(
            lens = lens,
            mode = mode,
            previewSurface = surface,
            exposure = resetZoom,
            onReady = { ogSize ->
                errorText = null
                textureViewRef?.let { tv ->
                    configureTextureTransform(
                        textureView = tv,
                        viewWidth = tv.width,
                        viewHeight = tv.height,
                        bufferWidth = ogSize.width,
                        bufferHeight = ogSize.height,
                        displayRotationDeg = getDisplayRotationDeg(context),
                        isFront = lens.facing == CameraCharacteristics.LENS_FACING_FRONT
                    )
                }
            },
            onError = { err -> errorText = err }
        )
    }

    val flashAlpha by animateFloatAsState(
        targetValue = if (shutterFlash) 0.55f else 0f,
        animationSpec = tween(if (animationsEnabled) 130 else 0),
        finishedListener = { shutterFlash = false },
        label = "flash"
    )
    val shutterScale by animateFloatAsState(
        targetValue = if (isRecording) 0.48f else 1f,
        animationSpec = tween(if (animationsEnabled) 170 else 0),
        label = "shutter"
    )

    val applyExposure: (ManualExposureState) -> Unit = { next ->
        exposure = next
        selectedLens?.let { engine.updateExposure(next, mode, it) }
    }

    val scope = rememberCoroutineScope()
    val refreshMedia: () -> Unit = {
        scope.launch {
            val items = withContext(Dispatchers.IO) { MediaStorage.loadRecentReframeMedia(context, 16) }
            recentMedia = items
            val first = items.firstOrNull()
            if (first != null) {
                latestThumb = withContext(Dispatchers.IO) { MediaStorage.decodeThumbnail(context, first.uri) }
            }
        }
    }

    val isVideo = mode == ReframeMode.VIDEO

    // Main Root Column with REAL safe-area insets (fixes status bar / punch-hole / gesture overlap!)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Black)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
    ) {
        // ---- TOP BAR (Clean iOS Camera Bar — Never overlaps status bar!) ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .background(IosColors.BarScrim)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val flashSupported = selectedLens?.supportsFlash == true
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .alpha(if (flashSupported) 1f else 0.25f)
                        .clip(CircleShape)
                        .background(
                            if (flashSupported && exposure.flashMode > 0) IosColors.Yellow
                            else Color.Transparent
                        )
                        .clickable(enabled = flashSupported) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            applyExposure(exposure.copy(flashMode = (exposure.flashMode + 1) % 3))
                        },
                    contentAlignment = Alignment.Center
                ) {
                    FlashIcon(
                        modifier = Modifier.size(18.dp),
                        color = if (flashSupported && exposure.flashMode > 0) Color.Black else Color.White,
                        slashed = exposure.flashMode == 0
                    )
                }

                // Settings Gear (Open Gate, Guides, Grid, ISP, Hardware Report)
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { showSettings = true },
                    contentAlignment = Alignment.Center
                ) {
                    SettingsGearIcon(modifier = Modifier.size(18.dp), color = Color(0xCCFFFFFF))
                }
            }

            // Center iOS Chevron Pill
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(IosColors.Circle)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        drawerExpanded = !drawerExpanded
                        if (!drawerExpanded) activeDial = null
                    },
                contentAlignment = Alignment.Center
            ) {
                ChevronIcon(
                    modifier = Modifier.size(16.dp),
                    color = Color.White,
                    down = drawerExpanded
                )
            }

            // Right: Live REC timer OR crisp Open Gate & FPS readout
            if (isRecording) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(IosColors.RecordRed)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicText(
                        text = String.format("%02d:%02d", recordElapsedSec / 60, recordElapsedSec % 60),
                        style = TextStyle(
                            color = Color.White,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BasicText(
                        text = if (isVideo) {
                            "${preset.shortLabel} · ${exposure.fps} · ${exposure.videoProfile.shortLabel}"
                        } else {
                            preset.shortLabel
                        },
                        modifier = Modifier.clickable { showSettings = true },
                        style = TextStyle(
                            color = Color.White,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
            }
        }

        // ---- UNOBSTRUCTED 4:3 OPEN GATE VIEWFINDER ----
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(IosColors.Black),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f)
                    .clip(RoundedCornerShape(2.dp))
                    .onSizeChanged { viewfinderSize = it }
                    .background(Color.Black)
                    .pointerInput(selectedLens, exposure, mode) {
                        detectTransformGestures { _, _, zoomChange, _ ->
                            val lens = selectedLens ?: return@detectTransformGestures
                            if (abs(zoomChange - 1f) > 0.01f) {
                                val nextZoom = (exposure.zoomRatio * zoomChange).coerceIn(lens.minZoom, lens.maxZoom)
                                showZoomSlider = true
                                applyExposure(exposure.copy(zoomRatio = nextZoom))
                            }
                        }
                    }
                    .pointerInput(selectedLens, exposure, mode) {
                        detectTapGestures { offset ->
                            val lens = selectedLens ?: return@detectTapGestures
                            focusPoint = offset
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val nx = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val ny = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                            engine.triggerTapFocus(nx, ny, exposure, mode, lens)
                        }
                    }
            ) {
                if (hasPermissions) {
                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                textureViewRef = this
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(
                                        st: SurfaceTexture,
                                        width: Int,
                                        height: Int
                                    ) {
                                        selectedLens?.maxOpenGateSize?.let {
                                            st.setDefaultBufferSize(it.width, it.height)
                                            configureTextureTransform(
                                                textureView = this@apply,
                                                viewWidth = width,
                                                viewHeight = height,
                                                bufferWidth = it.width,
                                                bufferHeight = it.height,
                                                displayRotationDeg = getDisplayRotationDeg(ctx),
                                                isFront = selectedLens?.facing == CameraCharacteristics.LENS_FACING_FRONT
                                            )
                                        }
                                        previewSurface = Surface(st)
                                    }

                                    override fun onSurfaceTextureSizeChanged(
                                        st: SurfaceTexture,
                                        width: Int,
                                        height: Int
                                    ) {
                                        selectedLens?.maxOpenGateSize?.let {
                                            configureTextureTransform(
                                                textureView = this@apply,
                                                viewWidth = width,
                                                viewHeight = height,
                                                bufferWidth = it.width,
                                                bufferHeight = it.height,
                                                displayRotationDeg = getDisplayRotationDeg(ctx),
                                                isFront = selectedLens?.facing == CameraCharacteristics.LENS_FACING_FRONT
                                            )
                                        }
                                    }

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
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Composition Grid Overlay
                if (gridMode != GridMode.OFF) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val lineColor = Color(0x45FFFFFF)
                        when (gridMode) {
                            GridMode.THIRDS -> {
                                drawLine(lineColor, Offset(w / 3f, 0f), Offset(w / 3f, h), 1f)
                                drawLine(lineColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), 1f)
                                drawLine(lineColor, Offset(0f, h / 3f), Offset(w, h / 3f), 1f)
                                drawLine(lineColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), 1f)
                            }
                            GridMode.GOLDEN -> {
                                val g = Color(0x50FFD60A)
                                drawLine(g, Offset(w * 0.382f, 0f), Offset(w * 0.382f, h), 1f)
                                drawLine(g, Offset(w * 0.618f, 0f), Offset(w * 0.618f, h), 1f)
                                drawLine(g, Offset(0f, h * 0.382f), Offset(w, h * 0.382f), 1f)
                                drawLine(g, Offset(0f, h * 0.618f), Offset(w, h * 0.618f), 1f)
                            }
                            GridMode.CROSS -> {
                                drawLine(lineColor, Offset(w / 2f - 18f, h / 2f), Offset(w / 2f + 18f, h / 2f), 1.5f)
                                drawLine(lineColor, Offset(w / 2f, h / 2f - 18f), Offset(w / 2f, h / 2f + 18f), 1.5f)
                            }
                            GridMode.OFF -> Unit
                        }
                    }
                }

                // Framing Guide Mask
                frameGuide.ratio?.let { targetRatio ->
                    val sensorAspect = 3f / 4f // Portrait 4:3 Open Gate
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val maskColor = Color(0x99000000)
                        if (targetRatio > sensorAspect) {
                            val guideH = w / targetRatio
                            val pad = ((h - guideH) / 2f).coerceAtLeast(0f)
                            drawRect(maskColor, Offset.Zero, androidx.compose.ui.geometry.Size(w, pad))
                            drawRect(maskColor, Offset(0f, h - pad), androidx.compose.ui.geometry.Size(w, pad))
                        } else {
                            val guideW = h * targetRatio
                            val pad = ((w - guideW) / 2f).coerceAtLeast(0f)
                            drawRect(maskColor, Offset.Zero, androidx.compose.ui.geometry.Size(pad, h))
                            drawRect(maskColor, Offset(w - pad, 0f), androidx.compose.ui.geometry.Size(pad, h))
                        }
                    }
                }

                // Horizon Level Line
                if (showLevel) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(modifier = Modifier.width(20.dp).height(1.dp).background(Color(0x55FFFFFF)))
                        Box(modifier = Modifier.width(34.dp).height(1.5.dp).background(Color(0x88FFFFFF)))
                        Box(modifier = Modifier.width(20.dp).height(1.dp).background(Color(0x55FFFFFF)))
                    }
                }

                // iOS Yellow Focus Reticle + Draggable Sun Exposure Slider!
                focusPoint?.let { pt ->
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset((pt.x - 36.dp.toPx()).roundToInt(), (pt.y - 36.dp.toPx()).roundToInt())
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .border(1.5.dp, IosColors.Yellow)
                        )
                        if (selectedLens?.supportsEvCompensation == true) {
                            Column(
                                modifier = Modifier
                                    .offset(x = 80.dp, y = (-8).dp)
                                    .width(28.dp)
                                    .height(88.dp)
                                    .pointerInput(selectedLens, exposure) {
                                        detectDragGestures { _, dragAmount ->
                                            val delta = (-dragAmount.y / 14f).roundToInt()
                                            if (delta != 0) {
                                                val nextEv = (exposure.evStepIndex + delta)
                                                    .coerceIn(engine.evRange.lower, engine.evRange.upper)
                                                applyExposure(exposure.copy(evStepIndex = nextEv, isoAuto = true, shutterAuto = true))
                                            }
                                        }
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Box(modifier = Modifier.width(1.dp).weight(1f).background(Color(0x88FFD60A)))
                                SunIcon(modifier = Modifier.size(16.dp), color = IosColors.Yellow)
                                Box(modifier = Modifier.width(1.dp).weight(1f).background(Color(0x88FFD60A)))
                            }
                        }
                    }
                }

                // Live toast / error inside viewfinder
                val notice = toastText ?: errorText
                if (notice != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xAA000000))
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        BasicText(
                            text = notice,
                            style = TextStyle(
                                color = if (errorText != null) IosColors.RecordRed else IosColors.Yellow,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }
                }

                // Optional mini Histogram corner
                if (showHistogram) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0x99000000))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        BasicText(
                            text = "HISTO · ${String.format("%.1f", exposure.zoomRatio)}×",
                            style = TextStyle(color = Color(0xCCFFFFFF), fontFamily = FontFamily.Monospace, fontSize = 9.sp)
                        )
                    }
                }

                // Shutter flash
                if (flashAlpha > 0f) {
                    Box(modifier = Modifier.fillMaxSize().alpha(flashAlpha).background(Color.Black))
                }

                // ---- ICONIC iOS ZOOM PILL (TAP TO JUMP OR DRAG TO SCRUB ARC SLIDER) ----
                selectedLens?.let { activeLens ->
                    val latestExposure by rememberUpdatedState(exposure)
                    val latestApply by rememberUpdatedState(applyExposure)
                    val zoomSpan = (activeLens.maxZoom - activeLens.minZoom).coerceAtLeast(0.5f)
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AnimatedVisibility(
                            visible = showZoomSlider,
                            enter = fadeIn(tween(if (animationsEnabled) 150 else 0)),
                            exit = fadeOut(tween(if (animationsEnabled) 120 else 0))
                        ) {
                            IosZoomRulerSlider(
                                currentZoom = exposure.zoomRatio,
                                minZoom = activeLens.minZoom,
                                maxZoom = activeLens.maxZoom,
                                onZoomChange = { z -> latestApply(latestExposure.copy(zoomRatio = z)) },
                                onDismiss = { showZoomSlider = false }
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(IosColors.Glass)
                                .border(0.5.dp, Color(0x28FFFFFF), CircleShape)
                                .pointerInput(activeLens.key, activeLens.minZoom, activeLens.maxZoom) {
                                    detectHorizontalDragGestures(
                                        onDragStart = { showZoomSlider = true },
                                        onHorizontalDrag = { change, dragAmount ->
                                            change.consume()
                                            val deltaRatio = (dragAmount / 170f) * zoomSpan * 0.45f
                                            val nextZ = (latestExposure.zoomRatio + deltaRatio)
                                                .coerceIn(activeLens.minZoom, activeLens.maxZoom)
                                            latestApply(latestExposure.copy(zoomRatio = nextZ))
                                        }
                                    )
                                }
                                .padding(horizontal = 5.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val stops = buildZoomStops(backLenses, activeLens)
                            stops.forEach { stop ->
                                val isActive = abs(exposure.zoomRatio - stop.ratio) < 0.22f
                                val scale by animateFloatAsState(
                                    targetValue = if (isActive) 1.06f else 0.92f,
                                    animationSpec = tween(if (animationsEnabled) 150 else 0),
                                    label = "zScale"
                                )
                                Box(
                                    modifier = Modifier
                                        .size(if (isActive) 36.dp else 30.dp)
                                        .scale(scale)
                                        .clip(CircleShape)
                                        .background(if (isActive) Color(0x38FFFFFF) else Color.Transparent)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            if (isActive) {
                                                showZoomSlider = !showZoomSlider
                                            } else if (stop.lens != null && stop.lens.key != activeLens.key) {
                                                selectedLens = stop.lens
                                            } else {
                                                applyExposure(exposure.copy(zoomRatio = stop.ratio))
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    BasicText(
                                        text = if (isActive) "${formatZoomNumber(exposure.zoomRatio)}×" else stop.label,
                                        style = TextStyle(
                                            color = if (isActive) IosColors.Yellow else Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- ACTIVE HORIZONTAL RULER DIAL (EV / SHUTTER / ISO / WB / MF) ----
        AnimatedVisibility(
            visible = activeDial != null,
            enter = fadeIn(tween(if (animationsEnabled) 140 else 0)),
            exit = fadeOut(tween(if (animationsEnabled) 100 else 0))
        ) {
            activeDial?.let { dial ->
                ActiveParameterRuler(
                    dial = dial,
                    exposure = exposure,
                    engine = engine,
                    onChange = applyExposure,
                    onClose = { activeDial = null }
                )
            }
        }

        // ---- EXPANDABLE iOS QUICK DRAWER ----
        AnimatedVisibility(
            visible = drawerExpanded,
            enter = fadeIn(tween(if (animationsEnabled) 150 else 0)),
            exit = fadeOut(tween(if (animationsEnabled) 110 else 0))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0A0A0C))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                QuickDrawerItem(
                    label = "EV",
                    value = String.format("%+.1f", exposure.evStepIndex * engine.evStep),
                    supported = selectedLens?.supportsEvCompensation == true,
                    active = activeDial == ActiveControlDial.EV || exposure.evStepIndex != 0
                ) { activeDial = if (activeDial == ActiveControlDial.EV) null else ActiveControlDial.EV }

                QuickDrawerItem(
                    label = "SHUT",
                    value = if (exposure.shutterAuto) "AUTO" else "1/${exposure.shutterSpeedDenom}",
                    supported = selectedLens?.supportsManualSensor == true,
                    active = activeDial == ActiveControlDial.SHUT || !exposure.shutterAuto
                ) { activeDial = if (activeDial == ActiveControlDial.SHUT) null else ActiveControlDial.SHUT }

                QuickDrawerItem(
                    label = "ISO",
                    value = if (exposure.isoAuto) "AUTO" else "${exposure.iso}",
                    supported = selectedLens?.supportsManualSensor == true,
                    active = activeDial == ActiveControlDial.ISO || !exposure.isoAuto
                ) { activeDial = if (activeDial == ActiveControlDial.ISO) null else ActiveControlDial.ISO }

                QuickDrawerItem(
                    label = "WB",
                    value = if (exposure.wbAuto) "AWB" else "${exposure.kelvin}K",
                    supported = selectedLens?.supportsManualWhiteBalance == true,
                    active = activeDial == ActiveControlDial.WB || !exposure.wbAuto
                ) { activeDial = if (activeDial == ActiveControlDial.WB) null else ActiveControlDial.WB }

                QuickDrawerItem(
                    label = "MF",
                    value = if (exposure.manualFocus) "${(exposure.focusDistanceNormalized * 100).roundToInt()}%" else "AF",
                    supported = selectedLens?.supportsManualFocus == true,
                    active = activeDial == ActiveControlDial.MF || exposure.manualFocus
                ) { activeDial = if (activeDial == ActiveControlDial.MF) null else ActiveControlDial.MF }

                QuickDrawerItem(
                    label = "PRO",
                    value = exposure.videoProfile.shortLabel,
                    supported = true,
                    active = exposure.videoProfile != VideoProfile.STANDARD
                ) {
                    val list = VideoProfile.entries
                    val next = list[(list.indexOf(exposure.videoProfile) + 1) % list.size]
                    userPickedProfile = true
                    applyExposure(exposure.copy(videoProfile = next))
                    toastText = "${next.label}"
                }

                QuickDrawerItem(
                    label = "GRID",
                    value = gridMode.label,
                    supported = true,
                    active = gridMode != GridMode.OFF
                ) {
                    val list = GridMode.entries
                    gridMode = list[(list.indexOf(gridMode) + 1) % list.size]
                }

                QuickDrawerItem(
                    label = "GUIDE",
                    value = frameGuide.label,
                    supported = true,
                    active = frameGuide != FrameGuide.OFF
                ) {
                    val list = FrameGuide.entries
                    frameGuide = list[(list.indexOf(frameGuide) + 1) % list.size]
                }

                QuickDrawerItem(
                    label = "MOTION",
                    value = if (animationsEnabled) "ON" else "OFF",
                    supported = true,
                    active = animationsEnabled
                ) { animationsEnabled = !animationsEnabled }
            }
        }

        // ---- BOTTOM iOS CAMERA DECK ----
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Black)
                .padding(top = 10.dp, bottom = 18.dp, start = 28.dp, end = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Centered Mode Carousel
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                availableModes.forEach { m ->
                    val active = m == mode
                    BasicText(
                        text = m.name,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (!isRecording) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                mode = m
                            }
                        },
                        style = TextStyle(
                            color = if (active) IosColors.Yellow else IosColors.InkMuted,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            letterSpacing = 0.8.sp
                        )
                    )
                }
            }

            // Thumbnail · Shutter · Flip Camera
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Real Film Roll Thumbnail
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1C1C1E))
                        .border(1.dp, Color(0x30FFFFFF), RoundedCornerShape(10.dp))
                        .clickable { showGallery = true },
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = latestThumb
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Latest photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        GridIcon(modifier = Modifier.size(18.dp), color = Color(0x55FFFFFF))
                    }
                }

                // Iconic Apple Shutter Button
                Box(
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .border(3.5.dp, Color.White, CircleShape)
                        .padding(5.dp)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            val rotDeg = getDisplayRotationDeg(context)
                            if (isVideo) {
                                if (!isRecording) {
                                    engine.startRecording(
                                        preset = preset,
                                        exposure = exposure,
                                        displayRotationDeg = rotDeg,
                                        onSaved = { _, _, msg ->
                                            scope.launch { toastText = msg }
                                            refreshMedia()
                                        },
                                        onStarted = { scope.launch { isRecording = true } },
                                        onError = { err -> scope.launch { toastText = err } }
                                    )
                                } else {
                                    isRecording = false
                                    engine.stopRecording(exposure, mode) { _, _, msg ->
                                        scope.launch { toastText = msg }
                                        refreshMedia()
                                    }
                                }
                            } else {
                                shutterFlash = true
                                engine.captureStill(
                                    mode = mode,
                                    exposure = exposure,
                                    displayRotationDeg = rotDeg,
                                    onSaved = { _, _, msg ->
                                        scope.launch { toastText = msg }
                                        refreshMedia()
                                    },
                                    onError = { err -> scope.launch { toastText = err } }
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .scale(shutterScale)
                            .clip(if (isRecording) RoundedCornerShape(8.dp) else CircleShape)
                            .background(if (isVideo) IosColors.RecordRed else Color.White)
                    )
                }

                // Circular Flip Camera Button
                val canFlip = frontLens != null && backLenses.isNotEmpty()
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .alpha(if (canFlip) 1f else 0.28f)
                        .clip(CircleShape)
                        .background(IosColors.Circle)
                        .clickable(enabled = canFlip) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val onFront = selectedLens?.facing == CameraCharacteristics.LENS_FACING_FRONT
                            selectedLens = if (onFront) {
                                backLenses.firstOrNull { it.zoomLabel == "1×" } ?: backLenses.firstOrNull()
                            } else {
                                frontLens
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    FlipCameraIcon(modifier = Modifier.size(22.dp), color = Color.White)
                }
            }
        }
    }

    // ---- SETTINGS SHEET ----
    if (showSettings) {
        SettingsSheet(
            activeLens = selectedLens,
            allLenses = detectedLenses,
            preset = preset,
            frameGuide = frameGuide,
            gridMode = gridMode,
            showHistogram = showHistogram,
            showLevel = showLevel,
            animationsEnabled = animationsEnabled,
            exposure = exposure,
            onSelectPreset = { preset = it },
            onSelectVideoProfile = { p ->
                userPickedProfile = true
                applyExposure(exposure.copy(videoProfile = p))
                toastText = p.label
            },
            onSelectBitrateMbps = { mbps ->
                applyExposure(exposure.copy(videoBitrateMbps = mbps.coerceIn(10, 200)))
            },
            onSelectGuide = { frameGuide = it },
            onSelectGrid = { gridMode = it },
            onToggleHistogram = { showHistogram = !showHistogram },
            onToggleLevel = { showLevel = !showLevel },
            onToggleAnimations = { animationsEnabled = !animationsEnabled },
            onToggleNoiseReduction = { applyExposure(exposure.copy(noiseReductionOff = !exposure.noiseReductionOff)) },
            onToggleSharpening = { applyExposure(exposure.copy(edgeSharpeningOff = !exposure.edgeSharpeningOff)) },
            onToggleOis = { applyExposure(exposure.copy(oisEnabled = !exposure.oisEnabled)) },
            onClose = { showSettings = false }
        )
    }

    // ---- IN-APP FILM ROLL VIEWER ----
    if (showGallery) {
        GalleryViewerOverlay(
            items = recentMedia,
            onClose = { showGallery = false }
        )
    }
}

private data class ZoomStop(val label: String, val ratio: Float, val lens: DetectedLens?)

private fun buildZoomStops(backLenses: List<DetectedLens>, active: DetectedLens): List<ZoomStop> {
    if (active.facing == CameraCharacteristics.LENS_FACING_FRONT) {
        return listOf(ZoomStop("1×", 1f, active))
    }
    val stops = mutableListOf<ZoomStop>()
    if (active.minZoom < 0.8f) {
        stops.add(ZoomStop(".5", active.minZoom, null))
    }
    stops.add(ZoomStop("1", 1f, backLenses.firstOrNull { it.zoomLabel == "1×" }))
    if (active.maxZoom >= 2f) stops.add(ZoomStop("2", 2f, null))
    if (active.maxZoom >= 3f) stops.add(ZoomStop("3", 3f, backLenses.firstOrNull { it.zoomLabel == "3×" }))
    if (active.maxZoom >= 5f) stops.add(ZoomStop("5", 5f, null))
    return stops
}

private fun formatZoomNumber(z: Float): String {
    return if (abs(z - z.roundToInt()) < 0.08f) "${z.roundToInt()}" else String.format("%.1f", z)
}

@Composable
private fun IosZoomRulerSlider(
    currentZoom: Float,
    minZoom: Float,
    maxZoom: Float,
    onZoomChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val span = (maxZoom - minZoom).coerceAtLeast(0.5f)
    val latestZoom by rememberUpdatedState(currentZoom)
    val latestOnChange by rememberUpdatedState(onZoomChange)

    Column(
        modifier = Modifier
            .width(292.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xC2000000))
            .border(0.5.dp, Color(0x28FFFFFF), RoundedCornerShape(22.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicText(
                text = "${formatZoomNumber(currentZoom)}×",
                style = TextStyle(
                    color = IosColors.Yellow,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
            BasicText(
                text = "Drag dial",
                style = TextStyle(color = Color(0x66FFFFFF), fontSize = 10.sp)
            )
            BasicText(
                text = "Done",
                modifier = Modifier.clickable(onClick = onDismiss),
                style = TextStyle(color = Color(0xDDFFFFFF), fontSize = 11.sp, fontWeight = FontWeight.Medium)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .pointerInput(minZoom, maxZoom) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        val next = (latestZoom - (dragAmount / size.width.toFloat()) * span * 0.9f)
                            .coerceIn(minZoom, maxZoom)
                        latestOnChange(next)
                    }
                }
                .pointerInput(minZoom, maxZoom) {
                    detectTapGestures { offset ->
                        val norm = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        latestOnChange((minZoom + norm * span).coerceIn(minZoom, maxZoom))
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val centerX = w / 2f
                val norm = ((currentZoom - minZoom) / span).coerceIn(0f, 1f)

                // Subtle curved iOS arc guide path
                val arcPath = Path().apply {
                    moveTo(0f, h * 0.86f)
                    quadraticTo(centerX, h * 0.14f, w, h * 0.86f)
                }
                drawPath(
                    path = arcPath,
                    color = Color(0x28FFFFFF),
                    style = Stroke(width = 1.5f, cap = StrokeCap.Round)
                )

                // Sliding tick marks anchored relative to current zoom along the arc
                val totalTicks = 32
                for (i in 0..totalTicks) {
                    val tNorm = i.toFloat() / totalTicks.toFloat()
                    val delta = tNorm - norm
                    if (abs(delta) > 0.56f) continue
                    val u = (delta / 0.56f) // -1..1 from center
                    val x = centerX + u * (w * 0.48f)
                    val arcDrop = (u * u) * (h * 0.42f)
                    val major = i % 4 == 0
                    val tickTop = h * 0.24f + arcDrop
                    val tickBot = tickTop + if (major) h * 0.44f else h * 0.24f
                    val edgeAlpha = (1f - abs(u)).coerceIn(0.18f, 1f)
                    drawLine(
                        color = if (major) Color.White.copy(alpha = 0.88f * edgeAlpha)
                        else Color.White.copy(alpha = 0.42f * edgeAlpha),
                        start = Offset(x, tickTop),
                        end = Offset(x, tickBot),
                        strokeWidth = if (major) 2.2f else 1.2f,
                        cap = StrokeCap.Round
                    )
                }

                // Fixed center yellow iOS indicator needle
                drawLine(
                    color = IosColors.Yellow,
                    start = Offset(centerX, 2f),
                    end = Offset(centerX, h * 0.82f),
                    strokeWidth = 3f,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
private fun ActiveParameterRuler(
    dial: ActiveControlDial,
    exposure: ManualExposureState,
    engine: Camera2Engine,
    onChange: (ManualExposureState) -> Unit,
    onClose: () -> Unit
) {
    val label = when (dial) {
        ActiveControlDial.EV -> "EXPOSURE  ${String.format("%+.1f EV", exposure.evStepIndex * engine.evStep)}"
        ActiveControlDial.SHUT -> if (exposure.shutterAuto) "SHUTTER  AUTO" else "SHUTTER  1/${exposure.shutterSpeedDenom}"
        ActiveControlDial.ISO -> if (exposure.isoAuto) "ISO  AUTO" else "ISO  ${exposure.iso}"
        ActiveControlDial.WB -> if (exposure.wbAuto) "WB  AUTO" else "WB  ${exposure.kelvin}K"
        ActiveControlDial.MF -> if (exposure.manualFocus) "FOCUS  ${(exposure.focusDistanceNormalized * 100).roundToInt()}%" else "FOCUS  AF"
    }

    val isoStops = listOf(50, 64, 100, 160, 200, 320, 400, 640, 800, 1250, 1600, 3200, 6400)
    val shutterStops = listOf(24, 30, 48, 50, 60, 100, 125, 250, 500, 1000, 2000, 4000)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0E0E10))
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicText(
                text = label,
                style = TextStyle(
                    color = IosColors.Yellow,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BasicText(
                    text = "AUTO",
                    modifier = Modifier.clickable {
                        when (dial) {
                            ActiveControlDial.EV -> onChange(exposure.copy(evStepIndex = 0))
                            ActiveControlDial.SHUT -> onChange(exposure.copy(shutterAuto = true))
                            ActiveControlDial.ISO -> onChange(exposure.copy(isoAuto = true))
                            ActiveControlDial.WB -> onChange(exposure.copy(wbAuto = true))
                            ActiveControlDial.MF -> onChange(exposure.copy(manualFocus = false))
                        }
                    },
                    style = TextStyle(color = Color(0xAAFFFFFF), fontSize = 11.sp)
                )
                CloseIcon(modifier = Modifier.size(16.dp).clickable(onClick = onClose), color = Color.White)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (dial) {
                ActiveControlDial.EV -> {
                    for (step in engine.evRange.lower..engine.evRange.upper) {
                        val active = step == exposure.evStepIndex
                        RulerStopChip(String.format("%+.1f", step * engine.evStep), active) {
                            onChange(exposure.copy(evStepIndex = step, isoAuto = true, shutterAuto = true))
                        }
                    }
                }
                ActiveControlDial.ISO -> {
                    isoStops.filter { it in engine.isoRange.lower..engine.isoRange.upper }.forEach { iso ->
                        val active = !exposure.isoAuto && exposure.iso == iso
                        RulerStopChip("$iso", active) {
                            onChange(exposure.copy(iso = iso, isoAuto = false, shutterAuto = false))
                        }
                    }
                }
                ActiveControlDial.SHUT -> {
                    shutterStops.forEach { s ->
                        val active = !exposure.shutterAuto && exposure.shutterSpeedDenom == s
                        RulerStopChip("1/$s", active) {
                            onChange(exposure.copy(shutterSpeedDenom = s, shutterAuto = false, isoAuto = false))
                        }
                    }
                }
                ActiveControlDial.WB -> {
                    listOf(2800, 3200, 4000, 4600, 5200, 5600, 6200, 7000, 8000).forEach { k ->
                        val active = !exposure.wbAuto && exposure.kelvin == k
                        RulerStopChip("${k}K", active) {
                            onChange(exposure.copy(kelvin = k, wbAuto = false))
                        }
                    }
                }
                ActiveControlDial.MF -> {
                    listOf(0f, 0.15f, 0.3f, 0.45f, 0.6f, 0.75f, 0.9f, 1f).forEach { d ->
                        val active = exposure.manualFocus && abs(exposure.focusDistanceNormalized - d) < 0.05f
                        RulerStopChip(if (d >= 0.98f) "∞" else "${(d * 100).roundToInt()}%", active) {
                            onChange(exposure.copy(focusDistanceNormalized = d, manualFocus = true))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RulerStopChip(text: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) IosColors.Yellow else Color(0x1CFFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        BasicText(
            text = text,
            style = TextStyle(
                color = if (active) Color.Black else Color.White,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
            )
        )
    }
}

@Composable
private fun QuickDrawerItem(
    label: String,
    value: String,
    supported: Boolean,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .alpha(if (supported) 1f else 0.25f)
            .clickable(enabled = supported, onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (active && supported) IosColors.Yellow else IosColors.Circle),
            contentAlignment = Alignment.Center
        ) {
            BasicText(
                text = label.take(3),
                style = TextStyle(
                    color = if (active && supported) Color.Black else Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        BasicText(
            text = if (supported) value else "N/A",
            style = TextStyle(
                color = if (active && supported) IosColors.Yellow else IosColors.InkMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp
            )
        )
    }
}

@Composable
private fun GalleryViewerOverlay(
    items: List<SavedMediaItem>,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var selected by remember(items) { mutableStateOf(items.firstOrNull()) }
    var previewBmp by remember(selected) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(selected) {
        previewBmp = selected?.let { item ->
            withContext(Dispatchers.IO) { MediaStorage.decodeThumbnail(context, item.uri, 1080) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicText(
                text = "Reframe Roll (${items.size})",
                style = TextStyle(color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            )
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(IosColors.Circle)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                CloseIcon(modifier = Modifier.size(16.dp), color = Color.White)
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            val bmp = previewBmp
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = selected?.name ?: "Captured photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                BasicText(
                    text = if (items.isEmpty()) "No captures yet — saved to DCIM/Reframe" else "Loading preview…",
                    style = TextStyle(color = IosColors.InkMuted, fontSize = 13.sp)
                )
            }
        }

        if (items.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items.forEach { item ->
                    val isSel = item.uri == selected?.uri
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSel) Color(0x30FFD60A) else Color(0x18FFFFFF))
                            .border(
                                width = if (isSel) 1.dp else 0.dp,
                                color = if (isSel) IosColors.Yellow else Color.Transparent,
                                shape = RoundedCornerShape(8.dp)
                            )
                            .clickable { selected = item }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        BasicText(
                            text = if (item.isVideo) "CLIP ${item.name.takeLast(9)}" else item.name.takeLast(12),
                            style = TextStyle(
                                color = if (isSel) IosColors.Yellow else Color.White,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                        )
                    }
                }
            }
        }
    }
}
