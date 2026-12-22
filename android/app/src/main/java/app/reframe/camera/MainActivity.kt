package app.reframe.camera

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.reframe.camera.engine.Camera2Engine
import app.reframe.camera.engine.DetectedLens
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.OpenGatePreset
import app.reframe.camera.engine.PhotoAspect
import app.reframe.camera.engine.ProcessingPreset
import app.reframe.camera.engine.ReframeMode
import app.reframe.camera.engine.VideoProfile
import app.reframe.camera.storage.MediaStorage
import app.reframe.camera.storage.PersistedAppState
import app.reframe.camera.storage.PreferencesStore
import app.reframe.camera.storage.SavedMediaItem
import app.reframe.camera.ui.ChevronIcon
import app.reframe.camera.ui.FlashIcon
import app.reframe.camera.ui.FlipCameraIcon
import app.reframe.camera.ui.FrameGuide
import app.reframe.camera.ui.GridIcon
import app.reframe.camera.ui.GridMode
import app.reframe.camera.ui.ProControlsBar
import app.reframe.camera.ui.ProParameter
import app.reframe.camera.ui.SettingsGearIcon
import app.reframe.camera.ui.SettingsSheet
import app.reframe.camera.ui.SunIcon
import app.reframe.camera.ui.ZoomControlDeck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private object ReframeColors {
    val Black = Color(0xFF000000)
    val Glass = Color(0x8A000000)
    val Circle = Color(0x28FFFFFF)
    val Ink = Color(0xFFFFFFFF)
    val InkMuted = Color(0x99FFFFFF)
    val Yellow = Color(0xFFFFD60A)
    val RecordRed = Color(0xFFFF3B30)
}

class MainActivity : ComponentActivity() {
    private lateinit var cameraEngine: Camera2Engine
    private lateinit var prefsStore: PreferencesStore

    var volumeShutterEnabled: Boolean = true
    var onVolumeShutter: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        installCrashGuard(applicationContext)
        super.onCreate(savedInstanceState)

        val previousCrash = readLastCrash(applicationContext)
        cameraEngine = Camera2Engine(this)
        prefsStore = PreferencesStore(this)

        try {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        } catch (_: Throwable) {
            // Ignore edge-to-edge OEM quirks
        }

        setContent {
            var crashReport by remember { mutableStateOf(previousCrash) }
            val report = crashReport
            if (report != null) {
                CrashReportScreen(
                    report = report,
                    onCopy = {
                        try {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Reframe Crash", report))
                        } catch (_: Throwable) {
                            // ignore
                        }
                    },
                    onContinue = {
                        clearLastCrash(applicationContext)
                        crashReport = null
                    }
                )
            } else {
                ReframeCameraApp(engine = cameraEngine, prefs = prefsStore, activity = this)
            }
        }
    }

    companion object {
        private const val CRASH_FILE = "last_crash.txt"
        @Volatile
        private var crashGuardInstalled = false

        private fun installCrashGuard(appCtx: Context) {
            if (crashGuardInstalled) return
            crashGuardInstalled = true
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                    val body = buildString {
                        append("Reframe crash · ").append(ts).append('\n')
                        append("Thread: ").append(thread.name).append("\n\n")
                        append(Log.getStackTraceString(throwable))
                    }
                    File(appCtx.filesDir, CRASH_FILE).writeText(body)
                } catch (_: Throwable) {
                    // ignore write failure
                }
                prev?.uncaughtException(thread, throwable)
            }
        }

        private fun readLastCrash(appCtx: Context): String? {
            return try {
                val f = File(appCtx.filesDir, CRASH_FILE)
                if (f.exists() && f.length() > 0L) f.readText() else null
            } catch (_: Throwable) {
                null
            }
        }

        private fun clearLastCrash(appCtx: Context) {
            try {
                val f = File(appCtx.filesDir, CRASH_FILE)
                if (f.exists()) f.delete()
            } catch (_: Throwable) {
                // ignore
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeShutterEnabled &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            if (event?.repeatCount == 0) {
                onVolumeShutter?.invoke()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        onVolumeShutter = null
        cameraEngine.stopThread()
        super.onDestroy()
    }
}

/**
 * Computes upright center-crop transform for a portrait-locked 3:4 Open Gate TextureView.
 * NOTE: Android's TextureView ALREADY mirrors the front camera HAL buffer automatically;
 * multiplying scaleX by -1 would double-flip and invert the selfie viewfinder!
 */
private fun configureTextureTransform(
    textureView: TextureView,
    viewWidth: Int,
    viewHeight: Int,
    bufferWidth: Int,
    bufferHeight: Int
) {
    if (viewWidth == 0 || viewHeight == 0 || bufferWidth == 0 || bufferHeight == 0) return
    val matrix = Matrix()
    val cx = viewWidth / 2f
    val cy = viewHeight / 2f

    // Camera2 delivers landscape buffers (e.g. 1440x1080); portrait view maps them as (height x width).
    val effBufW = bufferHeight.toFloat()
    val effBufH = bufferWidth.toFloat()
    val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
    val bufAspect = effBufW / effBufH

    var scaleX = 1f
    var scaleY = 1f
    if (bufAspect > viewAspect) {
        scaleX = bufAspect / viewAspect
    } else {
        scaleY = viewAspect / bufAspect
    }

    matrix.setScale(scaleX, scaleY, cx, cy)
    textureView.setTransform(matrix)
}

/**
 * Opens the device's built-in Gallery/Photos app pointing directly at the latest Reframe capture.
 */
private fun openSystemGallery(context: Context, latest: SavedMediaItem?, onFallbackMessage: (String) -> Unit) {
    if (latest != null) {
        try {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(latest.uri, latest.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(viewIntent)
            return
        } catch (_: ActivityNotFoundException) {
            // Fall through to generic gallery intent
        } catch (_: Exception) {
            // Fall through to generic gallery intent
        }
    }

    try {
        val mediaIntent = Intent(Intent.ACTION_VIEW).apply {
            type = "image/*"
        }
        context.startActivity(mediaIntent)
        return
    } catch (_: Exception) {
        // Fall through to MediaStore collection
    }

    try {
        val storeIntent = Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        context.startActivity(storeIntent)
    } catch (_: Exception) {
        onFallbackMessage("No gallery app found")
    }
}

private fun formatModeLabel(mode: ReframeMode): String = when (mode) {
    ReframeMode.RAW -> "RAW"
    ReframeMode.PHOTO -> "PHOTO"
    ReframeMode.VIDEO -> "VIDEO"
}

private fun shortestAngleDelta(fromDeg: Float, toDeg: Float): Float {
    var diff = (toDeg - fromDeg) % 360f
    if (diff > 180f) diff -= 360f
    if (diff < -180f) diff += 360f
    return diff
}

@Composable
private fun ReframeCameraApp(
    engine: Camera2Engine,
    prefs: PreferencesStore,
    activity: MainActivity
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val initial = remember { prefs.load() }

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

    // Detect all official, physical, and probed OEM auxiliary Camera2 lenses safely
    var detectError by remember { mutableStateOf<String?>(null) }
    val detectedLenses = remember(hasPermissions) {
        if (!hasPermissions) {
            emptyList()
        } else {
            try {
                engine.detectAllLenses()
            } catch (e: Throwable) {
                detectError = "Lens scan failed: ${e.message ?: e.javaClass.simpleName}"
                emptyList()
            }
        }
    }
    val rawDiagnostics = remember(detectedLenses) { engine.rawCameraDiagnostics }
    val reportedCameraIds = remember(detectedLenses) { engine.reportedCameraIds }

    val backLenses = remember(detectedLenses) {
        detectedLenses.filter { it.facing == CameraCharacteristics.LENS_FACING_BACK }
    }
    val frontLens = remember(detectedLenses) {
        detectedLenses.firstOrNull { it.facing == CameraCharacteristics.LENS_FACING_FRONT }
    }

    var selectedLens by remember(detectedLenses) {
        // Only auto-restore official non-probed lenses on launch to avoid bad vendor IDs
        val restored = initial.lastLensKey?.let { key ->
            detectedLenses.firstOrNull { it.key == key && !it.isProbed }
        }
        mutableStateOf(
            restored
                ?: backLenses.firstOrNull { abs(it.opticalMult - 1f) < 0.08f }
                ?: backLenses.firstOrNull()
                ?: frontLens
        )
    }

    val supportsRaw = selectedLens?.supportsRaw == true
    val availableModes = remember(supportsRaw) {
        if (supportsRaw) listOf(ReframeMode.RAW, ReframeMode.PHOTO, ReframeMode.VIDEO)
        else listOf(ReframeMode.PHOTO, ReframeMode.VIDEO)
    }

    var mode by remember { mutableStateOf(initial.mode) }
    var preset by remember { mutableStateOf(initial.preset) }
    var exposure by remember { mutableStateOf(initial.exposure) }
    var userPickedProfile by remember { mutableStateOf(initial.userPickedProfile) }

    var frameGuide by remember { mutableStateOf(initial.frameGuide) }
    var gridMode by remember { mutableStateOf(initial.gridMode) }
    var showHistogram by remember { mutableStateOf(initial.showHistogram) }
    var showLevel by remember { mutableStateOf(initial.showLevel) }
    var animationsEnabled by remember { mutableStateOf(initial.animationsEnabled) }
    var showProBarInPhoto by remember { mutableStateOf(initial.showProBarInPhoto) }
    var volumeShutterEnabled by remember { mutableStateOf(initial.volumeShutterEnabled) }
    var keepScreenOn by remember { mutableStateOf(initial.keepScreenOn) }

    var drawerExpanded by remember { mutableStateOf(false) }
    var selectedProParam by remember { mutableStateOf<ProParameter?>(null) }
    var showZoomArc by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var settingsOpenVideoTab by remember { mutableStateOf(false) }

    var isRecording by remember { mutableStateOf(false) }
    var recordStartMs by remember { mutableStateOf(0L) }
    var recordElapsedSec by remember { mutableStateOf(0) }
    var shutterFlash by remember { mutableStateOf(false) }
    var noticeText by remember { mutableStateOf<String?>(null) }
    var errorText by remember(detectError) { mutableStateOf(detectError) }

    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusLocked by remember { mutableStateOf(false) }
    var viewfinderSize by remember { mutableStateOf(IntSize.Zero) }
    var previewBufferSize by remember { mutableStateOf(IntSize(1440, 1080)) }
    var previewSurface by remember { mutableStateOf<Surface?>(null) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }

    var recentMedia by remember { mutableStateOf<List<SavedMediaItem>>(emptyList()) }
    var latestThumb by remember { mutableStateOf<Bitmap?>(null) }

    // Lifecycle resume trigger to eliminate Camera error (3) after backgrounding
    var resumeTrigger by remember { mutableStateOf(0) }
    var hadPaused by remember { mutableStateOf(false) }

    // True physical orientation from OrientationEventListener (0, 90, 180, 270)
    var physicalOrientationDeg by remember { mutableStateOf(0) }
    var tiltAngleDeg by remember { mutableStateOf(0f) }

    var accumIconRotation by remember { mutableStateOf(0f) }
    val targetIconRotation = when (physicalOrientationDeg) {
        90 -> -90f
        180 -> 180f
        270 -> 90f
        else -> 0f
    }
    LaunchedEffect(targetIconRotation) {
        accumIconRotation += shortestAngleDelta(accumIconRotation, targetIconRotation)
    }
    val iconRotationDeg by animateFloatAsState(
        targetValue = accumIconRotation,
        animationSpec = tween(durationMillis = if (animationsEnabled) 220 else 0),
        label = "iconRot"
    )

    val latestExposure by rememberUpdatedState(exposure)
    val latestMode by rememberUpdatedState(mode)
    val latestPreset by rememberUpdatedState(preset)
    val latestIsRecording by rememberUpdatedState(isRecording)
    val latestSelectedLens by rememberUpdatedState(selectedLens)
    val latestPhysicalOrientation by rememberUpdatedState(physicalOrientationDeg)

    // Persist ALL applied settings immediately whenever they change
    LaunchedEffect(
        mode, preset, frameGuide, gridMode, showHistogram, showLevel,
        animationsEnabled, showProBarInPhoto, volumeShutterEnabled, keepScreenOn,
        userPickedProfile, selectedLens?.key, exposure
    ) {
        prefs.save(
            PersistedAppState(
                mode = mode,
                preset = preset,
                frameGuide = frameGuide,
                gridMode = gridMode,
                showHistogram = showHistogram,
                showLevel = showLevel,
                animationsEnabled = animationsEnabled,
                showProBarInPhoto = showProBarInPhoto,
                volumeShutterEnabled = volumeShutterEnabled,
                keepScreenOn = keepScreenOn,
                userPickedProfile = userPickedProfile,
                lastLensKey = selectedLens?.key,
                exposure = exposure
            )
        )
    }

    // Keep screen awake toggle
    DisposableEffect(keepScreenOn) {
        if (keepScreenOn) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Physical orientation listener (accurate rotation for EXIF, MP4 metadata, and HUD icons)
    DisposableEffect(context) {
        val listener = object : OrientationEventListener(context, SensorManager.SENSOR_DELAY_UI) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val snapped = ((orientation + 45) / 90 * 90) % 360
                if (snapped != physicalOrientationDeg) {
                    physicalOrientationDeg = snapped
                }
                val tiltDelta = when (snapped) {
                    0 -> if (orientation > 180) orientation - 360 else orientation
                    else -> orientation - snapped
                }
                tiltAngleDeg = tiltDelta.toFloat().coerceIn(-45f, 45f)
            }
        }
        if (listener.canDetectOrientation()) {
            listener.enable()
        }
        onDispose { listener.disable() }
    }

    val refreshMedia: () -> Unit = {
        scope.launch {
            val list = withContext(Dispatchers.IO) { MediaStorage.loadRecentReframeMedia(context, 12) }
            recentMedia = list
            latestThumb = list.firstOrNull()?.let { item ->
                withContext(Dispatchers.IO) { MediaStorage.decodeThumbnail(context, item.uri) }
            }
        }
    }

    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    hadPaused = true
                    if (latestIsRecording) {
                        isRecording = false
                        engine.stopRecording(latestExposure, latestMode) { _, _, msg ->
                            scope.launch {
                                noticeText = msg
                                refreshMedia()
                            }
                        }
                    }
                    engine.closeCamera()
                }
                Lifecycle.Event.ON_RESUME -> {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    hasPermissions = granted
                    if (granted && hadPaused) {
                        hadPaused = false
                        errorText = null
                        resumeTrigger++
                        refreshMedia()
                    }
                }
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(hasPermissions) {
        if (hasPermissions) refreshMedia()
    }

    LaunchedEffect(availableModes) {
        if (mode !in availableModes) mode = ReframeMode.PHOTO
    }

    LaunchedEffect(selectedLens?.key) {
        val lens = selectedLens ?: return@LaunchedEffect
        var next = Camera2Engine.clampExposureToLens(exposure, lens)
        if (!userPickedProfile) {
            next = next.copy(videoProfile = lens.recommendedVideoProfile)
        }
        if (next.fps !in lens.supportedFps) {
            next = next.copy(fps = lens.supportedFps.first())
        }
        exposure = next
    }

    LaunchedEffect(noticeText) {
        if (noticeText != null) {
            delay(1600)
            noticeText = null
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

    val applyExposure: (ManualExposureState) -> Unit = { next ->
        exposure = next
        selectedLens?.let { engine.updateExposure(next, mode, it) }
    }

    val switchLensSafely: (DetectedLens, Float) -> Unit = { target, targetLocalZoom ->
        val clampedLocal = targetLocalZoom.coerceIn(target.minZoom, target.maxZoom)
        focusLocked = false
        focusPoint = null
        val updated = exposure.copy(
            zoomRatio = clampedLocal,
            aeLocked = false,
            afLocked = false,
            fps = if (exposure.fps in target.supportedFps) exposure.fps else target.supportedFps.first(),
            videoProfile = if (userPickedProfile) exposure.videoProfile else target.recommendedVideoProfile
        )
        exposure = updated
        if (target.key == selectedLens?.key) {
            engine.updateExposure(updated, mode, target)
        } else {
            selectedLens = target
        }
    }

    val activeAspect = if (mode == ReframeMode.VIDEO) {
        if (preset.isOpenGate) PhotoAspect.RATIO_4_3 else PhotoAspect.RATIO_16_9
    } else {
        exposure.photoAspect
    }

    // Reopen camera when lens, mode, surface, permission, photo aspect/size, or resumeTrigger changes
    LaunchedEffect(hasPermissions, selectedLens?.key, mode, previewSurface, resumeTrigger, exposure.photoAspect, exposure.selectedPhotoSizeKey) {
        val lens = selectedLens ?: return@LaunchedEffect
        val surface = previewSurface ?: return@LaunchedEffect
        if (!hasPermissions || !surface.isValid) return@LaunchedEffect
        errorText = null
        val optimalSize = engine.pickOptimalPreviewSize(lens, activeAspect)
        try {
            textureViewRef?.surfaceTexture?.setDefaultBufferSize(optimalSize.width, optimalSize.height)
            previewBufferSize = IntSize(optimalSize.width, optimalSize.height)
            textureViewRef?.let { tv ->
                configureTextureTransform(tv, tv.width, tv.height, optimalSize.width, optimalSize.height)
            }
        } catch (_: Throwable) {
            // ignore transient surface race
        }

        engine.openLens(
            lens = lens,
            mode = mode,
            previewSurface = surface,
            exposure = latestExposure,
            onReady = { size ->
                scope.launch {
                    previewBufferSize = IntSize(size.width, size.height)
                    textureViewRef?.let { tv ->
                        configureTextureTransform(tv, tv.width, tv.height, size.width, size.height)
                    }
                }
            },
            onError = { msg ->
                scope.launch { errorText = msg }
            }
        )
    }

    val triggerShutterAction: () -> Unit = {
        val lens = latestSelectedLens
        if (lens != null && !showSettings) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (latestMode == ReframeMode.VIDEO) {
                if (latestIsRecording) {
                    isRecording = false
                    engine.stopRecording(latestExposure, latestMode) { _, _, msg ->
                        scope.launch {
                            noticeText = msg
                            refreshMedia()
                        }
                    }
                } else {
                    engine.startRecording(
                        preset = latestPreset,
                        exposure = latestExposure,
                        physicalOrientationDeg = latestPhysicalOrientation,
                        onSaved = { _, _, msg ->
                            scope.launch {
                                noticeText = msg
                                refreshMedia()
                            }
                        },
                        onStarted = {
                            scope.launch { isRecording = true }
                        },
                        onError = { msg ->
                            scope.launch { errorText = msg }
                        }
                    )
                }
            } else {
                shutterFlash = true
                scope.launch {
                    delay(85)
                    shutterFlash = false
                }
                engine.captureStill(
                    mode = latestMode,
                    exposure = latestExposure,
                    physicalOrientationDeg = latestPhysicalOrientation,
                    onSaved = { _, _, msg ->
                        scope.launch {
                            noticeText = msg
                            refreshMedia()
                        }
                    },
                    onError = { msg ->
                        scope.launch { errorText = msg }
                    }
                )
            }
        }
    }

    LaunchedEffect(volumeShutterEnabled, showSettings) {
        activity.volumeShutterEnabled = volumeShutterEnabled && !showSettings
        activity.onVolumeShutter = { triggerShutterAction() }
    }

    val activeLens = selectedLens
    val showProBar = activeLens != null && (mode == ReframeMode.RAW || mode == ReframeMode.VIDEO || showProBarInPhoto)

    Box(modifier = Modifier.fillMaxSize().background(ReframeColors.Black)) {
        if (!hasPermissions) {
            PermissionGate(
                onGrant = {
                    permissionLauncher.launch(
                        arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                    )
                }
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // 1. Minimal Top Bar (always stays crisp above viewfinder with solid black backdrop)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(2f)
                        .background(ReframeColors.Black)
                        .height(50.dp)
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val flashSupported = activeLens?.supportsFlash == true
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(if (exposure.flashMode > 0 && flashSupported) Color(0x33FFD60A) else ReframeColors.Circle)
                                .alpha(if (flashSupported) 1f else 0.30f)
                                .clickable(enabled = flashSupported) {
                                    applyExposure(exposure.copy(flashMode = (exposure.flashMode + 1) % 3))
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            FlashIcon(
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer { rotationZ = iconRotationDeg },
                                color = when {
                                    !flashSupported -> ReframeColors.InkMuted
                                    exposure.flashMode == 2 -> ReframeColors.Yellow
                                    exposure.flashMode == 1 -> ReframeColors.Ink
                                    else -> ReframeColors.InkMuted
                                },
                                slashed = exposure.flashMode == 0
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(ReframeColors.Circle)
                                .clickable {
                                    settingsOpenVideoTab = (mode == ReframeMode.VIDEO)
                                    showSettings = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            SettingsGearIcon(
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer { rotationZ = iconRotationDeg },
                                color = ReframeColors.Ink
                            )
                        }
                    }

                    // Expandable Quick Tools Chevron
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (drawerExpanded) Color(0x30FFFFFF) else ReframeColors.Circle)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                drawerExpanded = !drawerExpanded
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        ChevronIcon(
                            modifier = Modifier
                                .size(15.dp)
                                .graphicsLayer { rotationZ = iconRotationDeg },
                            color = ReframeColors.Ink,
                            down = drawerExpanded
                        )
                    }

                    // Right readout: live REC timer OR clickable Format/Profile badge
                    if (isRecording) {
                        val mins = recordElapsedSec / 60
                        val secs = recordElapsedSec % 60
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(ReframeColors.RecordRed)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(Color.White))
                            BasicText(
                                text = String.format("%02d:%02d", mins, secs),
                                style = TextStyle(
                                    color = Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                        }
                    } else {
                        val badgeLabel = if (mode == ReframeMode.VIDEO) {
                            "${preset.shortLabel.replace(" OG", "")}·${exposure.fps}·${exposure.videoProfile.shortLabel}"
                        } else {
                            "${exposure.photoAspect.label}·${exposure.processingPreset.shortLabel}"
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(ReframeColors.Circle)
                                .clickable {
                                    settingsOpenVideoTab = (mode == ReframeMode.VIDEO)
                                    showSettings = true
                                }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            BasicText(
                                text = badgeLabel,
                                style = TextStyle(
                                    color = if (mode == ReframeMode.VIDEO) ReframeColors.Yellow else ReframeColors.Ink,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                        }
                    }
                }

                // Optional Quick Utility Strip (solid black backdrop + zIndex so viewfinder never bleeds over it)
                AnimatedVisibility(
                    visible = drawerExpanded,
                    modifier = Modifier.zIndex(2f).background(ReframeColors.Black),
                    enter = fadeIn(tween(if (animationsEnabled) 130 else 0)),
                    exit = fadeOut(tween(if (animationsEnabled) 100 else 0))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ReframeColors.Black)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (mode != ReframeMode.VIDEO) {
                            QuickChip(
                                label = exposure.photoAspect.label,
                                active = exposure.photoAspect != PhotoAspect.RATIO_4_3
                            ) {
                                val all = PhotoAspect.entries
                                val next = all[(all.indexOf(exposure.photoAspect) + 1) % all.size]
                                applyExposure(exposure.copy(photoAspect = next, selectedPhotoSizeKey = null))
                            }
                            QuickChip(
                                label = exposure.processingPreset.shortLabel,
                                active = exposure.processingPreset != ProcessingPreset.NATURAL
                            ) {
                                val all = ProcessingPreset.entries
                                val nextPreset = all[(all.indexOf(exposure.processingPreset) + 1) % all.size]
                                applyExposure(Camera2Engine.resolvePresetForLens(nextPreset, activeLens, exposure))
                            }
                        }
                        QuickChip(
                            label = "GRID ${gridMode.label}",
                            active = gridMode != GridMode.OFF
                        ) {
                            val all = GridMode.entries
                            gridMode = all[(all.indexOf(gridMode) + 1) % all.size]
                        }
                        QuickChip(
                            label = "GUIDE ${frameGuide.label}",
                            active = frameGuide != FrameGuide.OFF
                        ) {
                            val all = FrameGuide.entries
                            frameGuide = all[(all.indexOf(frameGuide) + 1) % all.size]
                        }
                        QuickChip(
                            label = "LEVEL",
                            active = showLevel
                        ) { showLevel = !showLevel }
                        QuickChip(
                            label = "HIST",
                            active = showHistogram
                        ) { showHistogram = !showHistogram }
                        if (mode == ReframeMode.VIDEO) {
                            QuickChip(
                                label = exposure.videoProfile.shortLabel,
                                active = exposure.videoProfile != VideoProfile.STANDARD
                            ) {
                                userPickedProfile = true
                                val all = VideoProfile.entries
                                val next = all[(all.indexOf(exposure.videoProfile) + 1) % all.size]
                                applyExposure(exposure.copy(videoProfile = next))
                            }
                            QuickChip(
                                label = "${exposure.videoBitrateMbps} Mbps",
                                active = exposure.videoBitrateMbps >= 80
                            ) {
                                settingsOpenVideoTab = true
                                showSettings = true
                            }
                        }
                        QuickChip(
                            label = if (animationsEnabled) "MOTION ON" else "MOTION OFF",
                            active = animationsEnabled
                        ) { animationsEnabled = !animationsEnabled }
                    }
                }

                // 2. Centered Viewfinder — BoxWithConstraints guarantees ZERO overflow over top quick strip!
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clipToBounds()
                        .padding(vertical = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val targetRatio = activeAspect.portraitViewRatio
                    val frameModifier = if (targetRatio == null) {
                        Modifier.fillMaxSize()
                    } else {
                        val availW = maxWidth
                        val availH = maxHeight
                        val fitsByWidthH = availW / targetRatio
                        if (fitsByWidthH <= availH) {
                            Modifier.width(availW).height(fitsByWidthH)
                        } else {
                            Modifier.width(availH * targetRatio).height(availH)
                        }
                    }

                    Box(
                        modifier = frameModifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0A0A0C))
                            .onSizeChanged { viewfinderSize = it }
                            .pointerInput(activeLens?.key, mode) {
                                detectTransformGestures { _, _, zoomChange, _ ->
                                    val lens = activeLens ?: return@detectTransformGestures
                                    if (abs(zoomChange - 1f) > 0.01f) {
                                        val nextZ = (exposure.zoomRatio * zoomChange)
                                            .coerceIn(lens.minZoom, lens.maxZoom)
                                        applyExposure(exposure.copy(zoomRatio = nextZ))
                                    }
                                }
                            }
                            .pointerInput(activeLens?.key, mode) {
                                detectTapGestures(
                                    onTap = { offset ->
                                        showZoomArc = false
                                        selectedProParam = null
                                        val lens = activeLens ?: return@detectTapGestures
                                        if (focusLocked) {
                                            focusLocked = false
                                            focusPoint = null
                                            exposure = exposure.copy(aeLocked = false, afLocked = false)
                                            engine.unlockFocusAndExposure(exposure, mode, lens)
                                        } else {
                                            focusPoint = offset
                                            if (viewfinderSize.width > 0 && viewfinderSize.height > 0) {
                                                engine.triggerTapFocus(
                                                    normX = offset.x / viewfinderSize.width,
                                                    normY = offset.y / viewfinderSize.height,
                                                    lock = false,
                                                    exposure = exposure,
                                                    mode = mode,
                                                    lens = lens
                                                )
                                            }
                                        }
                                    },
                                    onLongPress = { offset ->
                                        showZoomArc = false
                                        selectedProParam = null
                                        val lens = activeLens ?: return@detectTapGestures
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        focusLocked = true
                                        focusPoint = offset
                                        val lockedState = exposure.copy(aeLocked = true, afLocked = true)
                                        exposure = lockedState
                                        if (viewfinderSize.width > 0 && viewfinderSize.height > 0) {
                                            engine.triggerTapFocus(
                                                normX = offset.x / viewfinderSize.width,
                                                normY = offset.y / viewfinderSize.height,
                                                lock = true,
                                                exposure = lockedState,
                                                mode = mode,
                                                lens = lens
                                            )
                                        }
                                    }
                                )
                            }
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    textureViewRef = this
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(
                                            surface: SurfaceTexture,
                                            width: Int,
                                            height: Int
                                        ) {
                                            try {
                                                surface.setDefaultBufferSize(previewBufferSize.width, previewBufferSize.height)
                                                previewSurface = Surface(surface)
                                                configureTextureTransform(
                                                    textureView = this@apply,
                                                    viewWidth = width,
                                                    viewHeight = height,
                                                    bufferWidth = previewBufferSize.width,
                                                    bufferHeight = previewBufferSize.height
                                                )
                                            } catch (e: Throwable) {
                                                errorText = "Preview init failed: ${e.message}"
                                            }
                                        }

                                        override fun onSurfaceTextureSizeChanged(
                                            surface: SurfaceTexture,
                                            width: Int,
                                            height: Int
                                        ) {
                                            try {
                                                configureTextureTransform(
                                                    textureView = this@apply,
                                                    viewWidth = width,
                                                    viewHeight = height,
                                                    bufferWidth = previewBufferSize.width,
                                                    bufferHeight = previewBufferSize.height
                                                )
                                            } catch (_: Throwable) {
                                                // ignore transient layout race
                                            }
                                        }

                                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                            previewSurface?.release()
                                            previewSurface = null
                                            return true
                                        }

                                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                                    }
                                }
                            }
                        )

                        CompositionOverlay(gridMode = gridMode, frameGuide = frameGuide)

                        if (showLevel) {
                            HorizonLevelOverlay(tiltDeg = tiltAngleDeg)
                        }

                        if (showHistogram) {
                            MiniExposureBadge(
                                exposure = exposure,
                                engine = engine,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp)
                            )
                        }

                        // AE/AF LOCK Banner (iOS/HyperOS style!)
                        if (focusLocked) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 12.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(ReframeColors.Yellow)
                                    .clickable {
                                        focusLocked = false
                                        focusPoint = null
                                        val lens = activeLens
                                        if (lens != null) {
                                            exposure = exposure.copy(aeLocked = false, afLocked = false)
                                            engine.unlockFocusAndExposure(exposure, mode, lens)
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                BasicText(
                                    text = "AE/AF LOCK · TAP TO UNLOCK",
                                    style = TextStyle(
                                        color = Color.Black,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.6.sp
                                    )
                                )
                            }
                        }

                        // Tap / Long-Press Focus Reticle + Draggable Sun EV Slider
                        focusPoint?.let { pt ->
                            FocusReticleWithEv(
                                point = pt,
                                locked = focusLocked,
                                containerSize = viewfinderSize,
                                evRatio = run {
                                    val span = (engine.evRange.upper - engine.evRange.lower).coerceAtLeast(1)
                                    (exposure.evStepIndex - engine.evRange.lower).toFloat() / span.toFloat()
                                },
                                onDragEvDelta = { deltaY ->
                                    val deltaStep = (-deltaY / 28f).roundToInt()
                                    if (deltaStep != 0) {
                                        val nextEv = (exposure.evStepIndex + deltaStep)
                                            .coerceIn(engine.evRange.lower, engine.evRange.upper)
                                        applyExposure(exposure.copy(evStepIndex = nextEv, isoAuto = true, shutterAuto = true))
                                    }
                                },
                                onTimeout = {
                                    if (!focusLocked) {
                                        focusPoint = null
                                        // Smoothly return to full-frame continuous auto-metering
                                        activeLens?.let { lens ->
                                            engine.unlockFocusAndExposure(exposure, mode, lens)
                                        }
                                    }
                                }
                            )
                        }

                        if (shutterFlash) {
                            Box(modifier = Modifier.fillMaxSize().background(Color(0x99FFFFFF)))
                        }

                        // Inside-viewfinder transient notice / error pill (only when AE/AF lock pill isn't occupying top center)
                        val banner = errorText ?: noticeText
                        if (banner != null && !focusLocked) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 12.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (errorText != null) Color(0xCC5C1612) else ReframeColors.Glass)
                                    .clickable { errorText = null; noticeText = null }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                BasicText(
                                    text = banner,
                                    style = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                )
                            }
                        }

                        if (activeLens != null) {
                            ZoomControlDeck(
                                backLenses = backLenses,
                                activeLens = activeLens,
                                localZoomRatio = exposure.zoomRatio,
                                showArc = showZoomArc,
                                animationsEnabled = animationsEnabled,
                                iconRotationDeg = iconRotationDeg,
                                onSelectStop = { stop ->
                                    showZoomArc = false
                                    switchLensSafely(stop.targetLens, stop.localZoomRatio)
                                },
                                onScrubEffectiveZoom = { _, targetLens, localZoom ->
                                    switchLensSafely(targetLens, localZoom)
                                },
                                onToggleArc = { showZoomArc = it },
                                modifier = Modifier.align(Alignment.BottomCenter)
                            )
                        }
                    }
                }

                // 3. Stacked 5-Column Pro Parameter Bar (EV | S/ANG | ISO | WB | AF/MF)
                if (showProBar && activeLens != null) {
                    ProControlsBar(
                        activeLens = activeLens,
                        mode = mode,
                        exposure = exposure,
                        engine = engine,
                        selectedParam = selectedProParam,
                        animationsEnabled = animationsEnabled,
                        iconRotationDeg = iconRotationDeg,
                        onSelectParam = { selectedProParam = it },
                        onChangeExposure = { next -> applyExposure(next) }
                    )
                }

                // 4. Bottom Mode Carousel & Shutter Deck
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ReframeColors.Black)
                        .padding(top = 6.dp, bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(22.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 14.dp)
                    ) {
                        availableModes.forEach { m ->
                            val active = m == mode
                            BasicText(
                                text = formatModeLabel(m),
                                modifier = Modifier
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        enabled = !isRecording
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        mode = m
                                        selectedProParam = null
                                        if (m == ReframeMode.VIDEO && !userPickedProfile && activeLens != null) {
                                            exposure = exposure.copy(videoProfile = activeLens.recommendedVideoProfile)
                                        }
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                style = TextStyle(
                                    color = if (active) ReframeColors.Yellow else ReframeColors.InkMuted,
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    letterSpacing = 1.1.sp
                                )
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 36.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1C1C1E))
                                .border(0.75.dp, Color(0x38FFFFFF), RoundedCornerShape(12.dp))
                                .graphicsLayer { rotationZ = iconRotationDeg }
                                .clickable {
                                    openSystemGallery(
                                        context = context,
                                        latest = recentMedia.firstOrNull(),
                                        onFallbackMessage = { msg -> noticeText = msg }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            val bmp = latestThumb
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Open Gallery",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                GridIcon(modifier = Modifier.size(18.dp), color = ReframeColors.InkMuted)
                            }
                        }

                        val isVideo = mode == ReframeMode.VIDEO
                        val innerSize by animateDpAsState(
                            targetValue = if (isRecording) 30.dp else 60.dp,
                            animationSpec = tween(if (animationsEnabled) 170 else 0),
                            label = "shutterSize"
                        )
                        val innerCorner by animateDpAsState(
                            targetValue = if (isRecording) 7.dp else 30.dp,
                            animationSpec = tween(if (animationsEnabled) 170 else 0),
                            label = "shutterCorner"
                        )
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .border(3.5.dp, Color.White, CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = triggerShutterAction
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(innerSize)
                                    .clip(RoundedCornerShape(innerCorner))
                                    .background(if (isVideo) ReframeColors.RecordRed else Color.White)
                            )
                        }

                        val canFlip = frontLens != null && backLenses.isNotEmpty()
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(ReframeColors.Circle)
                                .alpha(if (canFlip && !isRecording) 1f else 0.35f)
                                .clickable(enabled = canFlip && !isRecording) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val isCurrentlyFront = activeLens?.facing == CameraCharacteristics.LENS_FACING_FRONT
                                    val nextLens = if (isCurrentlyFront) {
                                        backLenses.firstOrNull { abs(it.opticalMult - 1f) < 0.08f } ?: backLenses.first()
                                    } else {
                                        frontLens!!
                                    }
                                    showZoomArc = false
                                    switchLensSafely(nextLens, 1f)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            FlipCameraIcon(
                                modifier = Modifier
                                    .size(22.dp)
                                    .graphicsLayer { rotationZ = iconRotationDeg },
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showSettings,
            enter = fadeIn(tween(if (animationsEnabled) 150 else 0)),
            exit = fadeOut(tween(if (animationsEnabled) 120 else 0))
        ) {
            SettingsSheet(
                initialVideoTab = settingsOpenVideoTab,
                activeLens = activeLens,
                allLenses = detectedLenses,
                rawDiagnostics = rawDiagnostics,
                reportedCameraIds = reportedCameraIds,
                preset = preset,
                frameGuide = frameGuide,
                gridMode = gridMode,
                showHistogram = showHistogram,
                showLevel = showLevel,
                animationsEnabled = animationsEnabled,
                showProBarInPhoto = showProBarInPhoto,
                volumeShutterEnabled = volumeShutterEnabled,
                keepScreenOn = keepScreenOn,
                exposure = exposure,
                onSelectPreset = { preset = it },
                onSelectFps = { fps -> applyExposure(exposure.copy(fps = fps)) },
                onSelectVideoProfile = { p ->
                    userPickedProfile = true
                    applyExposure(exposure.copy(videoProfile = p))
                },
                onSelectBitrateMbps = { mbps ->
                    applyExposure(exposure.copy(videoBitrateMbps = mbps.coerceIn(10, 200)))
                },
                onSelectGuide = { frameGuide = it },
                onSelectGrid = { gridMode = it },
                onToggleHistogram = { showHistogram = !showHistogram },
                onToggleLevel = { showLevel = !showLevel },
                onToggleAnimations = { animationsEnabled = !animationsEnabled },
                onToggleProBarInPhoto = { showProBarInPhoto = !showProBarInPhoto },
                onToggleVolumeShutter = { volumeShutterEnabled = !volumeShutterEnabled },
                onToggleKeepScreenOn = { keepScreenOn = !keepScreenOn },
                onUpdateExposure = { next -> applyExposure(next) },
                onToggleOis = { applyExposure(exposure.copy(oisEnabled = !exposure.oisEnabled)) },
                onToggleAudio = { applyExposure(exposure.copy(audioEnabled = !exposure.audioEnabled)) },
                onForceSelectLens = { lens -> switchLensSafely(lens, 1f) },
                onClose = { showSettings = false }
            )
        }
    }
}

@Composable
private fun PermissionGate(onGrant: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ReframeColors.Black)
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        BasicText(
            text = "Reframe",
            style = TextStyle(color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        )
        Spacer(modifier = Modifier.height(8.dp))
        BasicText(
            text = "Camera and microphone access are required to shoot Open Gate photos and video.",
            style = TextStyle(color = ReframeColors.InkMuted, fontSize = 14.sp)
        )
        Spacer(modifier = Modifier.height(22.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(ReframeColors.Yellow)
                .clickable(onClick = onGrant)
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            BasicText(
                text = "Allow access",
                style = TextStyle(color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

@Composable
private fun CrashReportScreen(
    report: String,
    onCopy: () -> Unit,
    onContinue: () -> Unit
) {
    var copied by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ReframeColors.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        BasicText(
            text = "Previous session crashed",
            style = TextStyle(color = ReframeColors.Yellow, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        )
        BasicText(
            text = "Copy this trace if you need to report a device-specific camera issue, then continue.",
            style = TextStyle(color = ReframeColors.InkMuted, fontSize = 12.sp)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF141416))
                .border(0.75.dp, Color(0x33FFFFFF), RoundedCornerShape(10.dp))
                .padding(12.dp)
                .verticalScroll(rememberScrollState())
        ) {
            BasicText(
                text = report,
                style = TextStyle(
                    color = Color(0xFFE5E5EA),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x28FFFFFF))
                    .clickable {
                        onCopy()
                        copied = true
                    }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                BasicText(
                    text = if (copied) "Copied" else "Copy trace",
                    style = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ReframeColors.Yellow)
                    .clickable(onClick = onContinue)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                BasicText(
                    text = "Continue",
                    style = TextStyle(color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                )
            }
        }
    }
}

@Composable
private fun QuickChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) Color(0x28FFD60A) else Color(0x1CFFFFFF))
            .border(0.75.dp, if (active) ReframeColors.Yellow else Color.Transparent, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        BasicText(
            text = label,
            style = TextStyle(
                color = if (active) ReframeColors.Yellow else Color.White,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            )
        )
    }
}

@Composable
private fun CompositionOverlay(gridMode: GridMode, frameGuide: FrameGuide) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val lineColor = Color(0x55FFFFFF)

        when (gridMode) {
            GridMode.THIRDS -> {
                drawLine(lineColor, Offset(w / 3f, 0f), Offset(w / 3f, h), 1f)
                drawLine(lineColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), 1f)
                drawLine(lineColor, Offset(0f, h / 3f), Offset(w, h / 3f), 1f)
                drawLine(lineColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), 1f)
            }
            GridMode.GOLDEN -> {
                val p = 0.382f
                drawLine(lineColor, Offset(w * p, 0f), Offset(w * p, h), 1f)
                drawLine(lineColor, Offset(w * (1f - p), 0f), Offset(w * (1f - p), h), 1f)
                drawLine(lineColor, Offset(0f, h * p), Offset(w, h * p), 1f)
                drawLine(lineColor, Offset(0f, h * (1f - p)), Offset(w, h * (1f - p)), 1f)
            }
            GridMode.CROSS -> {
                drawLine(lineColor, Offset(w / 2f - 18f, h / 2f), Offset(w / 2f + 18f, h / 2f), 1.4f)
                drawLine(lineColor, Offset(w / 2f, h / 2f - 18f), Offset(w / 2f, h / 2f + 18f), 1.4f)
            }
            GridMode.OFF -> Unit
        }

        frameGuide.ratio?.let { targetRatio ->
            val currentRatio = w / h
            val maskColor = Color(0x70000000)
            if (targetRatio > currentRatio) {
                val boxH = w / targetRatio
                val bar = (h - boxH) / 2f
                drawRect(maskColor, Offset(0f, 0f), androidx.compose.ui.geometry.Size(w, bar))
                drawRect(maskColor, Offset(0f, h - bar), androidx.compose.ui.geometry.Size(w, bar))
            } else {
                val boxW = h * targetRatio
                val bar = (w - boxW) / 2f
                drawRect(maskColor, Offset(0f, 0f), androidx.compose.ui.geometry.Size(bar, h))
                drawRect(maskColor, Offset(w - bar, 0f), androidx.compose.ui.geometry.Size(bar, h))
            }
        }
    }
}

@Composable
private fun HorizonLevelOverlay(tiltDeg: Float) {
    val isLevel = abs(tiltDeg) < 1.8f
    Canvas(modifier = Modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val halfSpan = size.width * 0.14f
        val color = if (isLevel) ReframeColors.Yellow else Color(0x66FFFFFF)
        val rad = Math.toRadians((-tiltDeg).toDouble())
        val dx = (kotlin.math.cos(rad) * halfSpan).toFloat()
        val dy = (kotlin.math.sin(rad) * halfSpan).toFloat()

        drawLine(color, Offset(cx - halfSpan - 18f, cy), Offset(cx - halfSpan - 6f, cy), 1.5f, StrokeCap.Round)
        drawLine(color, Offset(cx + halfSpan + 6f, cy), Offset(cx + halfSpan + 18f, cy), 1.5f, StrokeCap.Round)
        drawLine(color, Offset(cx - dx, cy - dy), Offset(cx + dx, cy + dy), if (isLevel) 2.4f else 1.5f, StrokeCap.Round)
    }
}

@Composable
private fun MiniExposureBadge(exposure: ManualExposureState, engine: Camera2Engine, modifier: Modifier = Modifier) {
    val ev = exposure.evStepIndex * engine.evStep
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0x90000000))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        BasicText(
            text = String.format("EV %+.1f · %s", ev, if (exposure.isoAuto) "ISO A" else "ISO ${exposure.iso}"),
            style = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 9.sp)
        )
    }
}

@Composable
private fun FocusReticleWithEv(
    point: Offset,
    locked: Boolean,
    containerSize: IntSize,
    evRatio: Float,
    onDragEvDelta: (Float) -> Unit,
    onTimeout: () -> Unit
) {
    LaunchedEffect(point, locked) {
        if (!locked) {
            delay(3200)
            onTimeout()
        }
    }
    val boxSize = if (locked) 76.dp else 72.dp
    val leftPx = (point.x - 108f).roundToInt().coerceIn(8, (containerSize.width - 220).coerceAtLeast(8))
    val topPx = (point.y - 108f).roundToInt().coerceIn(8, (containerSize.height - 220).coerceAtLeast(8))
    val latestOnDrag by rememberUpdatedState(onDragEvDelta)

    Row(
        modifier = Modifier
            .offset { IntOffset(leftPx, topPx) }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    latestOnDrag(dragAmount.y)
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(boxSize)
                .border(if (locked) 2.2.dp else 1.4.dp, ReframeColors.Yellow),
            contentAlignment = Alignment.Center
        ) {
            if (locked) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .border(1.dp, Color(0xAAFFD60A))
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.height(boxSize)
        ) {
            Box(
                modifier = Modifier
                    .width(1.5.dp)
                    .weight((1f - evRatio).coerceAtLeast(0.05f))
                    .background(Color(0x99FFD60A))
            )
            SunIcon(modifier = Modifier.size(16.dp), color = ReframeColors.Yellow)
            Box(
                modifier = Modifier
                    .width(1.5.dp)
                    .weight(evRatio.coerceAtLeast(0.05f))
                    .background(Color(0x99FFD60A))
            )
        }
    }
}
