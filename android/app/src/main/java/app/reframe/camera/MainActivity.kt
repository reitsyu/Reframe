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
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import app.reframe.camera.engine.PhotoFormat
import app.reframe.camera.engine.ReframeMode
import app.reframe.camera.engine.VideoAspect
import app.reframe.camera.engine.VideoProfile
import app.reframe.camera.storage.MediaStorage
import app.reframe.camera.storage.PersistedAppState
import app.reframe.camera.storage.PreferencesStore
import app.reframe.camera.storage.SavedMediaItem
import app.reframe.camera.ui.AspectIcon
import app.reframe.camera.ui.ChevronIcon
import app.reframe.camera.ui.ClippingIcon
import app.reframe.camera.ui.ExposureBadgeIcon
import app.reframe.camera.ui.FlashAutoIcon
import app.reframe.camera.ui.FlashIcon
import app.reframe.camera.ui.FlipCameraIcon
import app.reframe.camera.ui.FormatIcon
import app.reframe.camera.ui.GalleryAppOption
import app.reframe.camera.ui.GridIcon
import app.reframe.camera.ui.GridMode
import app.reframe.camera.ui.LevelIcon
import app.reframe.camera.ui.LookIcon
import app.reframe.camera.ui.PeakingIcon
import app.reframe.camera.ui.ProControlsBar
import app.reframe.camera.ui.ProParameter
import app.reframe.camera.ui.ReframeAccent
import app.reframe.camera.ui.ReframeHaptics
import app.reframe.camera.ui.SettingsGearIcon
import app.reframe.camera.ui.SettingsSheet
import app.reframe.camera.ui.SunIcon
import app.reframe.camera.ui.TorchIcon
import app.reframe.camera.ui.ViewfinderAssistsOverlay
import app.reframe.camera.ui.ZoomControlDeck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private object ReframeColors {
    val Black = Color(0xFF161619)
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
                // Same layout on narrow or zoomed displays: shrink slightly below 392dp wide
                // and cap very large system fonts, which pushed controls into each other.
                val base = androidx.compose.ui.platform.LocalDensity.current
                val widthDp = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp
                val shrink = (widthDp / 392f).coerceIn(0.85f, 1f)
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                        density = base.density * shrink,
                        fontScale = base.fontScale.coerceAtMost(1.15f)
                    )
                ) {
                    ReframeCameraApp(engine = cameraEngine, prefs = prefsStore, activity = this@MainActivity)
                }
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
 * Lists installed gallery/photos apps (requires <queries> in AndroidManifest.xml on Android 11+).
 * Combines CATEGORY_APP_GALLERY, known OEM gallery packages, and MATCH_ALL image viewers while
 * filtering out document scanners, office suites, PDF tools, chats, browsers, and file managers.
 */
private fun queryGalleryApps(context: Context): List<GalleryAppOption> {
    val result = mutableListOf(GalleryAppOption(null, "System default"))
    val knownGalleryPackages = listOf(
        "com.miui.gallery",
        "com.sec.android.gallery3d",
        "com.google.android.apps.photos",
        "com.google.android.apps.photosgo",
        "com.coloros.gallery3d",
        "com.oplus.gallery",
        "com.oneplus.gallery",
        "com.vivo.gallery",
        "com.android.gallery3d",
        "com.huawei.photos",
        "com.sonyericsson.album",
        "com.asus.gallery",
        "com.hmdglobal.gallery",
        "com.transsion.gallery",
        "com.motorola.gallery",
        "com.simplemobiletools.gallery.pro",
        "com.simplemobiletools.gallery",
        "org.fossify.gallery",
        "com.alensw.PicFolder"
    )
    val excludedTokens = listOf(
        "camscanner", "onlyoffice", "wps", "adobe.scan", "microsoft.office",
        "office", "pdf", "scanner", "document", "reader", "whatsapp", "telegram",
        "instagram", "facebook", "snapchat", "tiktok", "twitter", "discord",
        "chrome", "firefox", "opera", "brave", "browser", "drive", "dropbox",
        "onedrive", "fileexplorer", "filemanager", "files", "print", "google.ar",
        "lens", "docs", "sheets", "slides", "keep", "note", "mail", "gmail",
        "messaging", "mms", "contacts", "dialer", "settings"
    )
    val allowTokens = listOf("gallery", "photos", "album", "picfolder", "quickpic", "aves")

    fun isExcluded(pkg: String, label: String): Boolean {
        val pkgL = pkg.lowercase(Locale.US)
        val lblL = label.lowercase(Locale.US)
        if (knownGalleryPackages.any { pkgL.equals(it, ignoreCase = true) }) return false
        if (allowTokens.any { pkgL.contains(it) || lblL.contains(it) } &&
            !pkgL.contains("camscanner") && !pkgL.contains("onlyoffice")
        ) return false
        return excludedTokens.any { pkgL.contains(it) || lblL.contains(it) }
    }

    try {
        val pm = context.packageManager
        val seen = mutableSetOf<String>()
        val preferred = mutableListOf<GalleryAppOption>()
        val others = mutableListOf<GalleryAppOption>()

        val addCandidate: (String, String, Boolean) -> Unit = { pkg, label, isKnownGallery ->
            if (pkg != context.packageName && !isExcluded(pkg, label) && seen.add(pkg)) {
                val option = GalleryAppOption(pkg, label)
                if (isKnownGallery) preferred.add(option) else others.add(option)
            }
        }

        // 1. Explicit OEM & popular gallery package check
        knownGalleryPackages.forEach { pkg ->
            try {
                val appInfo = pm.getApplicationInfo(pkg, 0)
                val label = pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                addCandidate(pkg, label, true)
            } catch (_: Throwable) {
                // Not installed on this device
            }
        }

        // 2. Android standard APP_GALLERY category
        val catIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)
        pm.queryIntentActivities(catIntent, PackageManager.MATCH_ALL).forEach { info ->
            val pkg = info.activityInfo?.packageName ?: return@forEach
            val label = try {
                info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            } catch (_: Throwable) { pkg }
            addCandidate(pkg, label, true)
        }

        // 3. Fallback image/* viewers (filtered strictly against scanners/office/docs)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply { type = "image/*" }
        pm.queryIntentActivities(viewIntent, PackageManager.MATCH_ALL).forEach { info ->
            val pkg = info.activityInfo?.packageName ?: return@forEach
            val label = try {
                info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            } catch (_: Throwable) { pkg }
            val looksGallery = allowTokens.any {
                pkg.lowercase(Locale.US).contains(it) || label.lowercase(Locale.US).contains(it)
            }
            addCandidate(pkg, label, looksGallery)
        }

        preferred.sortBy { it.label.lowercase(Locale.US) }
        others.sortBy { it.label.lowercase(Locale.US) }
        result.addAll(preferred)
        result.addAll(others)
    } catch (_: Throwable) {
        // Keep System default if query fails
    }
    return result
}

/**
 * Opens the user's preferred external Gallery/Photos app (or system default) pointing at the latest Reframe capture.
 */
private fun openSystemGallery(
    context: Context,
    latest: SavedMediaItem?,
    preferredPackage: String?,
    onFallbackMessage: (String) -> Unit
) {
    val tryLaunch: (Intent) -> Boolean = { intent ->
        try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    if (latest != null) {
        val direct = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(latest.uri, latest.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (preferredPackage != null) {
            val targeted = Intent(direct).setPackage(preferredPackage)
            if (tryLaunch(targeted)) return
        }
        if (tryLaunch(direct)) return
    }

    val mediaIntent = Intent(Intent.ACTION_VIEW).apply { type = "image/*" }
    if (preferredPackage != null && tryLaunch(Intent(mediaIntent).setPackage(preferredPackage))) return
    if (tryLaunch(mediaIntent)) return

    if (preferredPackage != null) {
        val launchPkg = try { context.packageManager.getLaunchIntentForPackage(preferredPackage) } catch (_: Throwable) { null }
        if (launchPkg != null && tryLaunch(launchPkg)) return
    }

    val storeIntent = Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
    if (!tryLaunch(storeIntent)) {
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
    val view = LocalView.current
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
    val frontLenses = remember(detectedLenses) {
        detectedLenses.filter { it.facing == CameraCharacteristics.LENS_FACING_FRONT }
    }
    val frontLens = remember(frontLenses) {
        frontLenses.firstOrNull { it.opticalMult >= 0.92f } ?: frontLenses.firstOrNull()
    }
    val frontWideLens = remember(frontLenses) {
        frontLenses.firstOrNull { it.opticalMult < 0.92f }
    }
    val frontWideAvailable = remember(frontLenses, frontLens, frontWideLens) {
        frontWideLens != null ||
            (frontLens?.minZoom ?: 1f) < 0.96f ||
            (frontLens != null && frontLens.supportsFaceDetect && frontLens.eq35mm <= 24 && frontLens.maxZoom > 1.15f)
    }

    var selectedLens by remember(detectedLenses) {
        // Only auto-restore official non-probed lenses on launch to avoid bad vendor IDs
        val restored = initial.lastLensKey?.let { key ->
            detectedLenses.firstOrNull { it.key == key && !it.isProbed }
        }
        val bestMainBack = backLenses
            .filter { abs(it.opticalMult - 1f) < 0.08f }
            .sortedWith(
                compareBy<DetectedLens> { it.isProbed }
                    .thenByDescending { it.supportsManualFocus }
            )
            .firstOrNull()
            ?: backLenses.sortedWith(
                compareBy<DetectedLens> { it.isProbed }
                    .thenByDescending { it.supportsManualFocus }
            ).firstOrNull()
        mutableStateOf(
            restored
                ?: bestMainBack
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
    // Move people off profiles that no longer exist
    LaunchedEffect(exposure.videoProfile) {
        if (exposure.videoProfile !in listOf(VideoProfile.STANDARD, VideoProfile.FLAT, VideoProfile.LOG_MEDIUM, VideoProfile.HLG10)) exposure = exposure.copy(videoProfile = VideoProfile.LOG_MEDIUM)
    }
    var userPickedProfile by remember { mutableStateOf(initial.userPickedProfile) }

    var gridMode by remember { mutableStateOf(initial.gridMode) }
    var showHistogram by remember { mutableStateOf(initial.showHistogram) }
    var showLevel by remember { mutableStateOf(initial.showLevel) }
    var showFocusPeaking by remember { mutableStateOf(initial.showFocusPeaking) }
    var showClippingZebras by remember { mutableStateOf(initial.showClippingZebras) }
    var autoPeakingInMf by remember { mutableStateOf(initial.autoPeakingInMf) }
    var animationsEnabled by remember { mutableStateOf(initial.animationsEnabled) }
    var showProBarInPhoto by remember { mutableStateOf(initial.showProBarInPhoto) }
    var volumeShutterEnabled by remember { mutableStateOf(initial.volumeShutterEnabled) }
    var keepScreenOn by remember { mutableStateOf(initial.keepScreenOn) }
    val viewPrefs = remember { context.getSharedPreferences("viewfinder", 0) }
    var wysiwyg by remember { mutableStateOf(viewPrefs.getBoolean("wysiwyg", true)) }
    SideEffect { engine.matchPreview = wysiwyg }
    var autoWideSelfie by remember { mutableStateOf(initial.autoWideSelfie) }
    var accentTheme by remember { mutableStateOf(initial.accentTheme) }
    var preferredGalleryPackage by remember { mutableStateOf(initial.preferredGalleryPackage) }
    var fallbackTriedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    val galleryApps = remember(context) { queryGalleryApps(context) }

    // Face detection auto-wide state (never overrides manual front zoom selection)
    var detectedFaceCount by remember { mutableStateOf(0) }
    var frontManualOverride by remember { mutableStateOf(false) }
    var autoWideActive by remember { mutableStateOf(false) }

    // Clean brief fade state for camera reopen (no stale frozen frame or motion blur)
    var lensTransitionDip by remember { mutableStateOf(false) }
    // Cover the viewfinder until the new camera session delivers real frames
    var previewSwitching by remember { mutableStateOf(false) }
    val framesToReveal = remember { intArrayOf(0) }
    LaunchedEffect(previewSwitching) {
        if (previewSwitching) {
            delay(1500L) // safety net so the preview never stays black
            previewSwitching = false
        }
    }
    var zoomAnimJob by remember { mutableStateOf<Job?>(null) }
    val lastZoomHalMs = remember { mutableStateOf(0L) }
    val lastEvAccumY = remember { mutableFloatStateOf(0f) }

    var drawerExpanded by remember { mutableStateOf(false) }
    var showFlashBar by remember { mutableStateOf(false) }
    var selectedProParam by remember { mutableStateOf<ProParameter?>(null) }
    var showZoomArc by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var settingsOpenVideoTab by remember { mutableStateOf(false) }

    var isRecording by remember { mutableStateOf(false) }
    var recordStartMs by remember { mutableStateOf(0L) }
    var recordElapsedSec by remember { mutableStateOf(0) }
    var recordFileSizeBytes by remember { mutableStateOf(0L) }
    var freeStorageBytes by remember { mutableStateOf(0L) }
    var shutterFlash by remember { mutableStateOf(false) }
    var noticeText by remember { mutableStateOf<String?>(null) }
    var errorText by remember(detectError) { mutableStateOf(detectError) }

    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusLocked by remember { mutableStateOf(false) }
    var viewfinderSize by remember { mutableStateOf(IntSize.Zero) }
    var previewBufferSize by remember { mutableStateOf(IntSize(1440, 1080)) }
    var previewSurface by remember { mutableStateOf<Surface?>(null) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    val lastAppliedPreviewDims = remember { IntArray(4) }

    var recentMedia by remember { mutableStateOf<List<SavedMediaItem>>(emptyList()) }
    var latestThumb by remember { mutableStateOf<Bitmap?>(null) }

    // Lifecycle resume trigger to eliminate Camera error (3) after backgrounding
    var resumeTrigger by remember { mutableStateOf(0) }
    var hadPaused by remember { mutableStateOf(false) }
    var isAppResumed by remember { mutableStateOf(true) }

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
    val latestPreviewBuf by rememberUpdatedState(previewBufferSize)

    // Wire hardware face detection count callback from Camera2Engine
    DisposableEffect(engine) {
        engine.onFaceCountChanged = { count ->
            activity.runOnUiThread {
                detectedFaceCount = count
            }
        }
        onDispose {
            engine.onFaceCountChanged = null
        }
    }

    // Debounce & key SharedPreferences persistence strictly on persisted fields so 60fps zoom animations
    // and focus scrubbing NEVER trigger disk writes!
    val persistedExposureKey = remember(exposure) {
        listOf(
            exposure.iso, exposure.isoAuto, exposure.shutterAngleDeg, exposure.shutterSpeedDenom,
            exposure.shutterAuto, exposure.videoShutterAsSpeed, exposure.fps, exposure.kelvin, exposure.tint, exposure.wbAuto,
            exposure.manualFocus, exposure.flashMode, exposure.oisEnabled, exposure.audioEnabled,
            exposure.vocalClarityAudio, exposure.lockWbExposureOnRecord, exposure.videoProfile,
            exposure.logLift, exposure.videoCodec, exposure.videoBitrateMbps, exposure.photoFormat,
            exposure.filePrefix, exposure.photoAspect, exposure.selectedPhotoSizeKey,
            exposure.videoAspect, exposure.selectedVideoSizeKey,
            exposure.processingPreset, exposure.noiseReductionMode, exposure.edgeMode,
            exposure.shadingMode, exposure.distortionMode, exposure.hotPixelMode,
            exposure.aberrationMode, exposure.colorCorrectionMode, exposure.jpegQuality
        )
    }
    LaunchedEffect(
        mode, preset, gridMode, showHistogram, showLevel,
        showFocusPeaking, showClippingZebras, autoPeakingInMf,
        animationsEnabled, showProBarInPhoto, volumeShutterEnabled, keepScreenOn,
        autoWideSelfie, accentTheme, preferredGalleryPackage, userPickedProfile,
        selectedLens?.key, persistedExposureKey
    ) {
        delay(250L)
        prefs.save(
            PersistedAppState(
                mode = mode,
                preset = preset,
                gridMode = gridMode,
                showHistogram = showHistogram,
                showLevel = showLevel,
                showFocusPeaking = showFocusPeaking,
                showClippingZebras = showClippingZebras,
                autoPeakingInMf = autoPeakingInMf,
                animationsEnabled = animationsEnabled,
                showProBarInPhoto = showProBarInPhoto,
                volumeShutterEnabled = volumeShutterEnabled,
                keepScreenOn = keepScreenOn,
                autoWideSelfie = autoWideSelfie,
                accentTheme = accentTheme,
                userPickedProfile = userPickedProfile,
                lastLensKey = selectedLens?.key,
                preferredGalleryPackage = preferredGalleryPackage,
                exposure = exposure
            )
        )
    }

    val currentPersistedState: () -> PersistedAppState = {
        PersistedAppState(
            mode = mode,
            preset = preset,
            gridMode = gridMode,
            showHistogram = showHistogram,
            showLevel = showLevel,
            showFocusPeaking = showFocusPeaking,
            showClippingZebras = showClippingZebras,
            autoPeakingInMf = autoPeakingInMf,
            animationsEnabled = animationsEnabled,
            showProBarInPhoto = showProBarInPhoto,
            volumeShutterEnabled = volumeShutterEnabled,
            keepScreenOn = keepScreenOn,
            autoWideSelfie = autoWideSelfie,
            accentTheme = accentTheme,
            userPickedProfile = userPickedProfile,
            lastLensKey = selectedLens?.key,
            preferredGalleryPackage = preferredGalleryPackage,
            exposure = exposure
        )
    }

    val applyPersistedState: (PersistedAppState) -> Unit = { loaded ->
        mode = loaded.mode
        preset = loaded.preset
        gridMode = loaded.gridMode
        showHistogram = loaded.showHistogram
        showLevel = loaded.showLevel
        showFocusPeaking = loaded.showFocusPeaking
        showClippingZebras = loaded.showClippingZebras
        autoPeakingInMf = loaded.autoPeakingInMf
        animationsEnabled = loaded.animationsEnabled
        showProBarInPhoto = loaded.showProBarInPhoto
        volumeShutterEnabled = loaded.volumeShutterEnabled
        keepScreenOn = loaded.keepScreenOn
        autoWideSelfie = loaded.autoWideSelfie
        accentTheme = loaded.accentTheme
        userPickedProfile = loaded.userPickedProfile
        preferredGalleryPackage = loaded.preferredGalleryPackage
        val clamped = selectedLens?.let { Camera2Engine.clampExposureToLens(loaded.exposure, it) } ?: loaded.exposure
        exposure = clamped
        selectedLens?.let { engine.updateExposure(clamped, loaded.mode, it) }
    }

    val exportPresetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        val json = prefs.exportToJson(currentPersistedState())
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                        }
                        true
                    } catch (_: Throwable) {
                        false
                    }
                }
                noticeText = if (ok) "Preset exported" else "Export failed"
            }
        }
    }

    val importPresetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val imported = withContext(Dispatchers.IO) {
                    try {
                        val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: return@withContext null
                        prefs.importFromJson(raw, currentPersistedState())
                    } catch (_: Throwable) {
                        null
                    }
                }
                if (imported != null) {
                    applyPersistedState(imported)
                    noticeText = "Preset imported"
                } else {
                    errorText = "Invalid preset JSON"
                }
            }
        }
    }

    // Keep screen awake while actively recording, or while framing with the toggle enabled (saves battery in Settings)
    DisposableEffect(keepScreenOn, showSettings, isRecording) {
        val stayAwake = isRecording || (keepScreenOn && !showSettings)
        if (stayAwake) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Pause orientation sensor in background / Settings, and slow polling when Horizon Level is off to save battery
    DisposableEffect(context, isAppResumed, showSettings, showLevel) {
        if (!isAppResumed || showSettings) {
            return@DisposableEffect onDispose { }
        }
        val sensorDelay = if (showLevel) SensorManager.SENSOR_DELAY_UI else SensorManager.SENSOR_DELAY_NORMAL
        val listener = object : OrientationEventListener(context, sensorDelay) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val snapped = ((orientation + 45) / 90 * 90) % 360
                if (snapped != physicalOrientationDeg) {
                    physicalOrientationDeg = snapped
                }
                if (showLevel) {
                    val tiltDelta = when (snapped) {
                        0 -> if (orientation > 180) orientation - 360 else orientation
                        else -> orientation - snapped
                    }
                    val clamped = tiltDelta.toFloat().coerceIn(-45f, 45f)
                    if (abs(clamped - tiltAngleDeg) >= 0.4f) {
                        tiltAngleDeg = clamped
                    }
                }
            }
        }
        if (listener.canDetectOrientation()) {
            listener.enable()
        }
        onDispose { listener.disable() }
    }

    // Only run hardware face detection when on front camera with Group Selfie Auto-Wide enabled (saves ISP power on back cam)
    LaunchedEffect(isAppResumed, showSettings, isRecording, selectedLens?.facing, autoWideSelfie) {
        val shouldDetect = isAppResumed &&
            !showSettings &&
            !isRecording &&
            autoWideSelfie &&
            selectedLens?.facing == CameraCharacteristics.LENS_FACING_FRONT
        if (engine.faceDetectActive != shouldDetect) {
            engine.faceDetectActive = shouldDetect
            if (!shouldDetect) detectedFaceCount = 0
            selectedLens?.let { lens ->
                if (!showSettings && isAppResumed) {
                    engine.updateExposure(latestExposure, latestMode, lens)
                }
            }
        }
    }

    val refreshMedia: () -> Unit = {
        scope.launch {
            val (list, freeBytes) = withContext(Dispatchers.IO) {
                MediaStorage.loadRecentReframeMedia(context, 12) to
                    MediaStorage.getAvailableStorageBytes(context)
            }
            recentMedia = list
            freeStorageBytes = freeBytes
            latestThumb = list.firstOrNull()?.let { item ->
                withContext(Dispatchers.IO) { MediaStorage.decodeThumbnail(context, item.uri) }
            }
        }
    }

    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    isAppResumed = false
                    hadPaused = true
                    if (latestIsRecording) {
                        isRecording = false
                        engine.stopRecording(latestExposure, latestMode, latestPreset) { _, _, msg ->
                            scope.launch {
                                noticeText = msg
                                refreshMedia()
                            }
                        }
                    }
                    engine.closeCamera()
                }
                Lifecycle.Event.ON_RESUME -> {
                    isAppResumed = true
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
        if (next.selectedVideoSizeKey != null &&
            lens.availableVideoSizes.none { "${it.width}x${it.height}" == next.selectedVideoSizeKey }
        ) {
            next = next.copy(selectedVideoSizeKey = null)
        }
        val supportedAspects = Camera2Engine.supportedVideoAspects(lens)
        if (next.videoAspect !in supportedAspects) {
            next = next.copy(videoAspect = supportedAspects.first(), selectedVideoSizeKey = null)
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
            recordFileSizeBytes = 0L
            return@LaunchedEffect
        }
        recordStartMs = SystemClock.elapsedRealtime()
        recordFileSizeBytes = 0L
        var lastSizePollMs = 0L
        while (isRecording) {
            val nowMs = SystemClock.elapsedRealtime()
            recordElapsedSec = ((nowMs - recordStartMs) / 1000L).toInt()
            if (nowMs - lastSizePollMs >= 1000L) {
                lastSizePollMs = nowMs
                recordFileSizeBytes = withContext(Dispatchers.IO) {
                    engine.getCurrentVideoFileSizeBytes()
                }
            }
            delay(500)
        }
    }

    val applyExposure: (ManualExposureState) -> Unit = { next ->
        exposure = next
        selectedLens?.let { engine.updateExposure(next, mode, it) }
    }

    val animateZoomTo: (DetectedLens, Float) -> Unit = { target, destLocalZoom ->
        zoomAnimJob?.cancel()
        val startZoom = exposure.zoomRatio.coerceIn(target.minZoom, target.maxZoom)
        val endZoom = destLocalZoom.coerceIn(target.minZoom, target.maxZoom)
        val needsAfReset = abs(endZoom - startZoom) >= 0.45f || (startZoom >= 1.8f && endZoom <= 1.25f)
        if (!animationsEnabled || abs(endZoom - startZoom) < 0.02f) {
            val next = exposure.copy(zoomRatio = endZoom)
            exposure = next
            if (needsAfReset) {
                engine.resetContinuousAf(next, mode, target)
            } else {
                engine.updateExposure(next, mode, target)
            }
        } else {
            zoomAnimJob = scope.launch {
                val durationMs = 240L
                val startTime = SystemClock.uptimeMillis()
                while (true) {
                    val elapsed = (SystemClock.uptimeMillis() - startTime).coerceAtLeast(0L)
                    val t = (elapsed.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    // Smooth 60fps cubic ease-out for both Photo and Video optical/digital zoom
                    val eased = 1f - (1f - t).pow(3)
                    val current = startZoom + (endZoom - startZoom) * eased
                    val updated = latestExposure.copy(zoomRatio = current)
                    exposure = updated
                    engine.updateExposure(updated, latestMode, target)
                    if (t >= 1f) break
                    delay(16L)
                }
                if (needsAfReset) {
                    engine.resetContinuousAf(latestExposure, latestMode, target)
                }
            }
        }
    }

    val switchLensSafely: (DetectedLens, Float, Boolean, Boolean) -> Unit =
        { target, targetLocalZoom, animateSameLens, isManual ->
            val current = selectedLens
            val clampedLocal = targetLocalZoom.coerceIn(target.minZoom, target.maxZoom)
            if (isManual && target.facing == CameraCharacteristics.LENS_FACING_FRONT) {
                frontManualOverride = true
                autoWideActive = false
            }
            focusLocked = false
            focusPoint = null

            val baseUpdated = exposure.copy(
                aeLocked = false,
                afLocked = false,
                fps = if (exposure.fps in target.supportedFps) exposure.fps else target.supportedFps.first(),
                videoProfile = if (userPickedProfile) exposure.videoProfile else target.recommendedVideoProfile
            )

            if (current != null && target.key == current.key) {
                exposure = baseUpdated
                if (animateSameLens) {
                    animateZoomTo(target, clampedLocal)
                } else {
                    zoomAnimJob?.cancel()
                    val instant = baseUpdated.copy(zoomRatio = clampedLocal)
                    exposure = instant
                    // Throttle repeating requests during rapid scrubbing so Camera2 HAL stays smooth
                    val now = SystemClock.uptimeMillis()
                    if (now - lastZoomHalMs.value >= 22L || abs(clampedLocal - target.minZoom) < 0.02f || abs(clampedLocal - target.maxZoom) < 0.02f) {
                        lastZoomHalMs.value = now
                        engine.updateExposure(instant, mode, target)
                    }
                }
            } else {
                zoomAnimJob?.cancel()
                if (animateSameLens) showZoomArc = false
                // Brief clean dip avoids any stale frozen previous-lens frame or motion blur
                if (animationsEnabled && animateSameLens) {
                    lensTransitionDip = true
                }
                exposure = baseUpdated.copy(zoomRatio = clampedLocal)
                selectedLens = target
            }
        }

    // Safety release so the clean transition fade always clears rapidly
    LaunchedEffect(lensTransitionDip) {
        if (lensTransitionDip) {
            delay(130L)
            lensTransitionDip = false
        }
    }

    // Smart Face-Detection Auto-Wide on Front Camera (strictly yields to manual selection!)
    LaunchedEffect(
        detectedFaceCount,
        autoWideSelfie,
        frontManualOverride,
        selectedLens?.key,
        frontWideLens?.key,
        frontLens?.key,
        frontWideAvailable
    ) {
        val lens = selectedLens ?: return@LaunchedEffect
        if (lens.facing != CameraCharacteristics.LENS_FACING_FRONT ||
            !autoWideSelfie ||
            frontManualOverride ||
            !frontWideAvailable
        ) {
            if (!autoWideSelfie || lens.facing != CameraCharacteristics.LENS_FACING_FRONT) {
                autoWideActive = false
            }
            return@LaunchedEffect
        }

        val isSingleSensorWide = frontWideLens == null &&
            lens.minZoom >= 0.96f &&
            lens.eq35mm <= 24 &&
            lens.maxZoom > 1.15f
        val isWideNow = (frontWideLens != null && lens.key == frontWideLens.key) ||
            (lens.minZoom < 0.96f && exposure.zoomRatio < 0.94f) ||
            (isSingleSensorWide && exposure.zoomRatio <= 1.08f)

        if (detectedFaceCount >= 2 && !isWideNow) {
            delay(750L)
            if (detectedFaceCount >= 2 && !frontManualOverride && autoWideSelfie) {
                autoWideActive = true
                if (frontWideLens != null) {
                    switchLensSafely(frontWideLens, 1f, true, false)
                } else if (frontLens != null && frontLens.minZoom < 0.96f) {
                    switchLensSafely(frontLens, frontLens.minZoom, true, false)
                } else if (frontLens != null && isSingleSensorWide) {
                    switchLensSafely(frontLens, 1.0f, true, false)
                }
            }
        } else if (detectedFaceCount <= 1 && isWideNow && autoWideActive) {
            delay(1500L)
            if (detectedFaceCount <= 1 && !frontManualOverride && autoWideSelfie && frontLens != null) {
                autoWideActive = false
                val normalZoom = if (isSingleSensorWide) 1.25f.coerceAtMost(frontLens.maxZoom) else 1f
                switchLensSafely(frontLens, normalZoom, true, false)
            }
        }
    }

    val isRawCapture = mode == ReframeMode.RAW || exposure.photoFormat == PhotoFormat.DNG
    val activeAspect = when {
        mode == ReframeMode.VIDEO -> exposure.videoAspect.toPhotoAspect()
        isRawCapture -> PhotoAspect.RATIO_4_3
        else -> exposure.photoAspect
    }

    // Keep TextureView buffer & center-crop matrix synced immediately across Photo <-> Video & aspect changes
    LaunchedEffect(previewBufferSize, viewfinderSize, activeAspect, mode) {
        val tv = textureViewRef ?: return@LaunchedEffect
        val w = if (viewfinderSize.width > 0) viewfinderSize.width else tv.width
        val h = if (viewfinderSize.height > 0) viewfinderSize.height else tv.height
        if (w <= 0 || h <= 0 || previewBufferSize.width <= 0 || previewBufferSize.height <= 0) return@LaunchedEffect
        try {
            tv.surfaceTexture?.setDefaultBufferSize(previewBufferSize.width, previewBufferSize.height)
            configureTextureTransform(
                textureView = tv,
                viewWidth = w,
                viewHeight = h,
                bufferWidth = previewBufferSize.width,
                bufferHeight = previewBufferSize.height
            )
        } catch (_: Throwable) {
            // ignore transient surface race
        }
    }

    val useNativeHlgSession = mode == ReframeMode.VIDEO &&
        exposure.videoProfile == VideoProfile.HLG10 &&
        selectedLens?.supportsHlg10 == true

    // Reopen camera when lens, mode, surface, permission, photo/video format/aspect/size, native HLG10, or resumeTrigger changes
    LaunchedEffect(
        hasPermissions,
        selectedLens?.key,
        mode,
        previewSurface,
        resumeTrigger,
        exposure.photoFormat,
        exposure.photoAspect,
        exposure.selectedPhotoSizeKey,
        exposure.videoAspect,
        exposure.selectedVideoSizeKey,
        useNativeHlgSession
    ) {
        val lens = selectedLens ?: return@LaunchedEffect
        val surface = previewSurface ?: return@LaunchedEffect
        if (!hasPermissions || !surface.isValid) return@LaunchedEffect
        errorText = null
        framesToReveal[0] = 0
        previewSwitching = !showZoomArc
        val optimalSize = if (mode == ReframeMode.VIDEO) {
            val eff = Camera2Engine.pickEffectiveVideoSize(
                lens = lens,
                preset = preset,
                aspect = latestExposure.videoAspect,
                selectedKey = latestExposure.selectedVideoSizeKey
            )
            val ratio = if (eff.height > 0) {
                eff.width.toDouble() / eff.height.toDouble()
            } else {
                latestExposure.videoAspect.landscapeRatio.toDouble()
            }
            engine.pickOptimalPreviewSizeForRatio(lens, ratio)
        } else {
            engine.pickOptimalPreviewSize(lens, activeAspect)
        }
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
            activeAspect = activeAspect,
            onReady = { size ->
                scope.launch {
                    framesToReveal[0] = 2
                    previewBufferSize = IntSize(size.width, size.height)
                    textureViewRef?.let { tv ->
                        if (tv.width > 0 && tv.height > 0) {
                            tv.surfaceTexture?.setDefaultBufferSize(size.width, size.height)
                            configureTextureTransform(tv, tv.width, tv.height, size.width, size.height)
                            lastAppliedPreviewDims[0] = tv.width
                            lastAppliedPreviewDims[1] = tv.height
                            lastAppliedPreviewDims[2] = size.width
                            lastAppliedPreviewDims[3] = size.height
                        }
                    }
                    lensTransitionDip = false
                }
            },
            onError = { msg ->
                scope.launch {
                    val physId = lens.physicalCameraId
                    val standaloneFallback = if (physId != null && lens.key !in fallbackTriedKeys) {
                        rawDiagnostics.firstOrNull { it.physicalCameraId == null && it.cameraId == physId }
                    } else {
                        null
                    }
                    if (standaloneFallback != null) {
                        fallbackTriedKeys = fallbackTriedKeys + lens.key
                        errorText = null
                        selectedLens = standaloneFallback
                    } else {
                        errorText = msg
                        lensTransitionDip = false
                    }
                }
            }
        )
    }

    val triggerShutterAction: () -> Unit = {
        val lens = latestSelectedLens
        if (lens != null && !showSettings) {
            ReframeHaptics.heavy(context, view)
            if (latestMode == ReframeMode.VIDEO) {
                if (latestIsRecording) {
                    isRecording = false
                    engine.stopRecording(latestExposure, latestMode, latestPreset) { _, _, msg ->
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
                        },
                        onNotice = { msg ->
                            scope.launch { noticeText = msg }
                        }
                    )
                }
            } else {
                val useFrontFillPulse =
                    latestSelectedLens?.facing == CameraCharacteristics.LENS_FACING_FRONT &&
                        (latestExposure.flashMode == 1 || latestExposure.flashMode == 2)
                if (useFrontFillPulse) {
                    // Let screen reach max brightness before capturing so the fill light illuminates the selfie
                    shutterFlash = true
                    scope.launch {
                        delay(140L)
                        engine.captureStill(
                            mode = latestMode,
                            exposure = latestExposure,
                            physicalOrientationDeg = latestPhysicalOrientation,
                            onSaved = { _, _, msg ->
                                scope.launch {
                                    shutterFlash = false
                                    noticeText = msg
                                    refreshMedia()
                                }
                            },
                            onError = { msg ->
                                scope.launch {
                                    shutterFlash = false
                                    errorText = msg
                                }
                            }
                        )
                        // Safety release so screen never stays pinned bright on an unexpected HAL drop
                        delay(1400L)
                        shutterFlash = false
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
    }

    LaunchedEffect(volumeShutterEnabled, showSettings) {
        activity.volumeShutterEnabled = volumeShutterEnabled && !showSettings
        activity.onVolumeShutter = { triggerShutterAction() }
    }

    val activeLens = selectedLens
    val isFrontCamera = activeLens?.facing == CameraCharacteristics.LENS_FACING_FRONT
    val frontFillLightActive = isFrontCamera &&
        (exposure.flashMode == 3 || (shutterFlash && (exposure.flashMode == 1 || exposure.flashMode == 2)))
    val showProBar = activeLens != null && (mode == ReframeMode.RAW || mode == ReframeMode.VIDEO || showProBarInPhoto)
    val isSideways = physicalOrientationDeg == 90 || physicalOrientationDeg == 270
    var recordLockOn by remember(isRecording) { mutableStateOf(exposure.lockWbExposureOnRecord) }

    // Temporarily boost screen brightness when using front-camera screen fill light
    DisposableEffect(frontFillLightActive) {
        val lp = activity.window.attributes
        val prevBrightness = lp.screenBrightness
        if (frontFillLightActive) {
            lp.screenBrightness = 1.0f
            activity.window.attributes = lp
        }
        onDispose {
            if (frontFillLightActive) {
                val restoreLp = activity.window.attributes
                restoreLp.screenBrightness = prevBrightness
                activity.window.attributes = restoreLp
            }
        }
    }

    // System Back button / gesture closes active overlays & unlocks AF/AE before exiting app
    val hasActiveOverlay = !showSettings && (
        showFlashBar || drawerExpanded || selectedProParam != null || showZoomArc || focusLocked
    )
    BackHandler(enabled = hasActiveOverlay) {
        when {
            showFlashBar -> showFlashBar = false
            drawerExpanded -> drawerExpanded = false
            selectedProParam != null -> selectedProParam = null
            showZoomArc -> showZoomArc = false
            focusLocked -> {
                focusLocked = false
                focusPoint = null
                val next = exposure.copy(aeLocked = false, afLocked = false)
                exposure = next
                activeLens?.let { engine.unlockFocusAndExposure(next, mode, it) }
            }
        }
    }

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
                        val flashSupported = (activeLens?.supportsFlash == true) || isFrontCamera
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        showFlashBar -> accentTheme.primary
                                        exposure.flashMode > 0 && flashSupported -> accentTheme.container
                                        else -> ReframeColors.Circle
                                    }
                                )
                                .alpha(if (flashSupported) 1f else 0.30f)
                                .semantics {
                                    role = Role.Button
                                    contentDescription = when (exposure.flashMode) {
                                        1 -> "Flash Auto"
                                        2 -> "Flash On"
                                        3 -> if (isFrontCamera) "Screen Fill Light On" else "Torch On"
                                        else -> "Flash Off"
                                    }
                                }
                                .clickable(enabled = flashSupported) {
                                    drawerExpanded = false
                                    showFlashBar = !showFlashBar
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            val flashTint = when {
                                showFlashBar -> accentTheme.onPrimary
                                !flashSupported -> ReframeColors.InkMuted
                                exposure.flashMode == 3 || exposure.flashMode == 2 -> accentTheme.primary
                                exposure.flashMode == 1 -> ReframeColors.Ink
                                else -> ReframeColors.InkMuted
                            }
                            when (exposure.flashMode) {
                                1 -> FlashAutoIcon(
                                    modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = iconRotationDeg },
                                    color = flashTint
                                )
                                3 -> TorchIcon(
                                    modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = iconRotationDeg },
                                    color = flashTint
                                )
                                else -> FlashIcon(
                                    modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = iconRotationDeg },
                                    color = flashTint,
                                    slashed = exposure.flashMode == 0
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(ReframeColors.Circle)
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "Open settings"
                                }
                                .clickable {
                                    showFlashBar = false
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
                    Spacer(modifier = Modifier.size(34.dp))

                    // Right readout: live REC timer + MB in portrait (in landscape, keep top bar clean with a tiny dot
                    // and float the rotated pill neatly inside the viewfinder edge so it NEVER clips the status bar!)
                    if (isRecording) {
                        if (isSideways) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(ReframeColors.RecordRed)
                            )
                        } else {
                            val mins = recordElapsedSec / 60
                            val secs = recordElapsedSec % 60
                            val mbLabel = MediaStorage.formatBytesMb(recordFileSizeBytes)
                            Row(
                                modifier = Modifier
                                    .graphicsLayer { rotationZ = iconRotationDeg }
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
                                        fontFamily = FontFamily.SansSerif,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                                if (recordFileSizeBytes > 0L) {
                                    BasicText(
                                        text = "· $mbLabel",
                                        style = TextStyle(
                                            color = Color(0xE0FFFFFF),
                                            fontFamily = FontFamily.SansSerif,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    )
                                }
                                BasicText(
                                    text = if (recordLockOn) "LOCKED" else "LOCK",
                                    style = TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(Color(if (recordLockOn) 0x66000000 else 0x33FFFFFF))
                                        .clickable {
                                            recordLockOn = !recordLockOn
                                            engine.setRecordLock(recordLockOn)
                                        }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    } else {
                        val storageLabel = remember(freeStorageBytes, mode, exposure.videoBitrateMbps, exposure.photoFormat, exposure.jpegQuality, activeLens?.maxOpenGateSize) {
                            if (freeStorageBytes <= 0L) {
                                null
                            } else if (mode == ReframeMode.VIDEO) {
                                val remSec = MediaStorage.estimateRemainingVideoSeconds(freeStorageBytes, exposure.videoBitrateMbps)
                                MediaStorage.formatDurationShort(remSec)
                            } else {
                                val maxSize = activeLens?.maxOpenGateSize
                                val estBytes = MediaStorage.estimatePhotoSizeBytes(
                                    ext = if (mode == ReframeMode.RAW) "dng" else exposure.photoFormat.ext,
                                    width = maxSize?.width ?: 4000,
                                    height = maxSize?.height ?: 3000,
                                    jpegQuality = exposure.jpegQuality
                                )
                                "~${MediaStorage.estimateRemainingShots(freeStorageBytes, estBytes)}"
                            }
                        }
                        val badgeLabel = if (mode == ReframeMode.VIDEO) {
                            val resTag = when {
                                exposure.selectedVideoSizeKey != null -> exposure.selectedVideoSizeKey!!.replace("x", "×")
                                exposure.videoAspect != VideoAspect.RATIO_4_3 && exposure.videoAspect != VideoAspect.RATIO_16_9 -> exposure.videoAspect.label
                                else -> preset.shortLabel.replace(" OG", "")
                            }
                            "$resTag·${exposure.fps}·${exposure.videoProfile.shortLabel}"
                        } else if (isRawCapture) {
                            "4:3·DNG"
                        } else {
                            "${exposure.photoAspect.label}·${exposure.photoFormat.shortLabel}"
                        }
                        val sideways = kotlin.math.abs(kotlin.math.sin(Math.toRadians(iconRotationDeg.toDouble()))) > 0.7
                        Row(
                            modifier = Modifier
                                .graphicsLayer { rotationZ = iconRotationDeg }
                                .clip(RoundedCornerShape(7.dp))
                                .background(ReframeColors.Circle)
                                .clickable {
                                    showFlashBar = false
                                    settingsOpenVideoTab = (mode == ReframeMode.VIDEO)
                                    showSettings = true
                                }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            BasicText(
                                // "1080p·24·S-LOG3" becomes "1080p\n24" when the phone is sideways
                                text = if (sideways) badgeLabel.split("·").take(2).joinToString("\n") else badgeLabel,
                                style = TextStyle(
                                    color = if (mode == ReframeMode.VIDEO) accentTheme.primary else ReframeColors.Ink,
                                    fontFamily = FontFamily.SansSerif,
                                    fontSize = 10.sp,
                                    lineHeight = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                            )
                            if (storageLabel != null && !sideways) {
                                BasicText(
                                    text = "· $storageLabel",
                                    style = TextStyle(
                                        color = ReframeColors.InkMuted,
                                        fontFamily = FontFamily.SansSerif,
                                        fontSize = 9.5.sp
                                    )
                                )
                            }
                        }
                    }
                }

                // 2. Centered Viewfinder — Flash & Quick Tools float as translucent overlays so viewfinder NEVER shrinks!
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
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF0A0A0C))
                            .onSizeChanged { viewfinderSize = it }
                            .pointerInput(activeLens?.key, mode) {
                                detectTransformGestures { _, _, zoomChange, _ ->
                                    val lens = activeLens ?: return@detectTransformGestures
                                    if (abs(zoomChange - 1f) > 0.01f) {
                                        if (lens.facing == CameraCharacteristics.LENS_FACING_FRONT) {
                                            frontManualOverride = true
                                            autoWideActive = false
                                        }
                                        zoomAnimJob?.cancel()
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
                                        showFlashBar = false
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
                                        ReframeHaptics.heavy(context, view)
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
                                    // Recompute the crop from the REAL view size after every layout change
                                    addOnLayoutChangeListener { _, l, t, rt, b, _, _, _, _ ->
                                        val buf = latestPreviewBuf
                                        post { configureTextureTransform(this, rt - l, b - t, buf.width, buf.height) }
                                    }
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(
                                            surface: SurfaceTexture,
                                            width: Int,
                                            height: Int
                                        ) {
                                            try {
                                                val buf = latestPreviewBuf
                                                surface.setDefaultBufferSize(buf.width, buf.height)
                                                previewSurface = Surface(surface)
                                                configureTextureTransform(
                                                    textureView = this@apply,
                                                    viewWidth = width,
                                                    viewHeight = height,
                                                    bufferWidth = buf.width,
                                                    bufferHeight = buf.height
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
                                                val buf = latestPreviewBuf
                                                surface.setDefaultBufferSize(buf.width, buf.height)
                                                configureTextureTransform(
                                                    textureView = this@apply,
                                                    viewWidth = width,
                                                    viewHeight = height,
                                                    bufferWidth = buf.width,
                                                    bufferHeight = buf.height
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

                                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                                            if (framesToReveal[0] > 0 && --framesToReveal[0] == 0) {
                                                val buf = latestPreviewBuf
                                                configureTextureTransform(this@apply, width, height, buf.width, buf.height)
                                                previewSwitching = false
                                                lensTransitionDip = false
                                            }
                                        }
                                    }
                                }
                            },
                            update = { tv ->
                                textureViewRef = tv
                                val buf = latestPreviewBuf
                                val w = tv.width
                                val h = tv.height
                                if (w > 0 && h > 0 && buf.width > 0 && buf.height > 0 &&
                                    (lastAppliedPreviewDims[0] != w ||
                                        lastAppliedPreviewDims[1] != h ||
                                        lastAppliedPreviewDims[2] != buf.width ||
                                        lastAppliedPreviewDims[3] != buf.height)
                                ) {
                                    try {
                                        tv.surfaceTexture?.setDefaultBufferSize(buf.width, buf.height)
                                        configureTextureTransform(
                                            textureView = tv,
                                            viewWidth = w,
                                            viewHeight = h,
                                            bufferWidth = buf.width,
                                            bufferHeight = buf.height
                                        )
                                        lastAppliedPreviewDims[0] = w
                                        lastAppliedPreviewDims[1] = h
                                        lastAppliedPreviewDims[2] = buf.width
                                        lastAppliedPreviewDims[3] = buf.height
                                    } catch (_: Throwable) {
                                        // ignore transient layout race
                                    }
                                }
                            }
                        )

                        // Brief clean black fade during camera reopen (eliminates stale previous-lens frames with no motion blur)
                        if (previewSwitching) {
                            Box(modifier = Modifier.fillMaxSize().background(Color.Black))
                        }
                        val dipAlpha by animateFloatAsState(
                            targetValue = if (lensTransitionDip) 0.72f else 0f,
                            animationSpec = tween(durationMillis = if (lensTransitionDip) 0 else if (animationsEnabled) 110 else 0),
                            label = "dipAlpha"
                        )
                        if (dipAlpha > 0.01f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = dipAlpha))
                            )
                        }

                        val peakingActive = showFocusPeaking || (autoPeakingInMf && exposure.manualFocus)
                        app.reframe.camera.ui.FaceBoxOverlay(engine, previewBufferSize)
                        ViewfinderAssistsOverlay(
                            textureView = textureViewRef,
                            active = isAppResumed && !showSettings && !previewSwitching,
                            peakingEnabled = peakingActive,
                            clippingEnabled = showClippingZebras
                        )

                        CompositionOverlay(gridMode = gridMode)

                        if (showLevel) {
                            HorizonLevelOverlay(
                                tiltDeg = tiltAngleDeg,
                                accent = accentTheme,
                                iconRotationDeg = iconRotationDeg
                            )
                        }

                        if (showHistogram) {
                            MiniExposureBadge(
                                exposure = exposure,
                                engine = engine,
                                iconRotationDeg = iconRotationDeg,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(if (isSideways) 16.dp else 10.dp)
                            )
                        }

                        // Status banner & AE/AF lock overlay (portrait: top center; landscape: physical top edge with swapped bounds)
                        val banner = errorText ?: noticeText
                        val showAutoWideBadge = !focusLocked && autoWideActive &&
                            activeLens?.facing == CameraCharacteristics.LENS_FACING_FRONT
                        val statusStackContent: @Composable () -> Unit = {
                            if (isRecording && isSideways) {
                                val mins = recordElapsedSec / 60
                                val secs = recordElapsedSec % 60
                                val mbLabel = MediaStorage.formatBytesMb(recordFileSizeBytes)
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(ReframeColors.RecordRed)
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(Color.White))
                                    BasicText(
                                        text = String.format("%02d:%02d", mins, secs),
                                        style = TextStyle(
                                            color = Color.White,
                                            fontFamily = FontFamily.SansSerif,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    )
                                    if (recordFileSizeBytes > 0L) {
                                        BasicText(
                                            text = "· $mbLabel",
                                            style = TextStyle(
                                                color = Color(0xE6FFFFFF),
                                                fontFamily = FontFamily.SansSerif,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        )
                                    }
                                    BasicText(
                                        text = if (recordLockOn) "LOCKED" else "LOCK",
                                        style = TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(Color(if (recordLockOn) 0x66000000 else 0x33FFFFFF))
                                            .clickable {
                                                recordLockOn = !recordLockOn
                                                engine.setRecordLock(recordLockOn)
                                            }
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (focusLocked) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(ReframeColors.Yellow)
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = "AE and AF locked. Tap to unlock"
                                        }
                                        .clickable {
                                            focusLocked = false
                                            focusPoint = null
                                            val lens = activeLens
                                            if (lens != null) {
                                                exposure = exposure.copy(aeLocked = false, afLocked = false)
                                                engine.unlockFocusAndExposure(exposure, mode, lens)
                                            }
                                        }
                                        .padding(horizontal = 11.dp, vertical = 5.dp)
                                ) {
                                    BasicText(
                                        text = "AE/AF LOCK",
                                        maxLines = 1,
                                        style = TextStyle(
                                            color = Color(0xFF141100),
                                            fontFamily = FontFamily.SansSerif,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 0.6.sp
                                        )
                                    )
                                }
                            } else if (showAutoWideBadge) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ReframeColors.Glass)
                                        .border(0.75.dp, accentTheme.primary.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                        .padding(horizontal = 11.dp, vertical = 5.dp)
                                ) {
                                    BasicText(
                                        text = "$detectedFaceCount faces · Auto wide",
                                        maxLines = 1,
                                        style = TextStyle(
                                            color = accentTheme.primary,
                                            fontFamily = FontFamily.SansSerif,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    )
                                }
                            }
                            if (banner != null && !focusLocked) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (errorText != null) Color(0xCC5C1612) else ReframeColors.Glass)
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = "$banner. Tap to dismiss"
                                        }
                                        .clickable { errorText = null; noticeText = null }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    BasicText(
                                        text = banner,
                                        maxLines = 1,
                                        style = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    )
                                }
                            }
                        }

                        // One status stack for every orientation. Sideways, the whole frame is rotated
                        // (width and height swapped), so pills sit at the physical top and cannot clip.
                        val turn = when (physicalOrientationDeg) { 90 -> -90f; 270 -> 90f; 180 -> 180f; else -> 0f }
                        val statusFade = remember(turn) { androidx.compose.animation.core.Animatable(0f) }
                        LaunchedEffect(statusFade) {
                            statusFade.animateTo(1f, androidx.compose.animation.core.tween(220))
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(5f)
                                .layout { measurable, constraints ->
                                    val w = constraints.maxWidth
                                    val h = constraints.maxHeight
                                    val swap = turn == 90f || turn == -90f
                                    val frameW = if (swap) h else w
                                    val frameH = if (swap) w else h
                                    val placeable = measurable.measure(
                                        androidx.compose.ui.unit.Constraints.fixed(frameW, frameH)
                                    )
                                    layout(w, h) {
                                        placeable.placeWithLayer((w - frameW) / 2, (h - frameH) / 2) {
                                            rotationZ = turn
                                            alpha = statusFade.value
                                        }
                                    }
                                }
                                .padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            statusStackContent()
                        }

                        // Tap / Long-Press Focus Reticle + Draggable Sun EV Slider
                        focusPoint?.let { pt ->
                            FocusReticleWithEv(
                                point = pt,
                                locked = focusLocked,
                                containerSize = viewfinderSize,
                                accent = accentTheme,
                                iconRotationDeg = iconRotationDeg,
                                evRatio = run {
                                    val span = (engine.evRange.upper - engine.evRange.lower).coerceAtLeast(1)
                                    (exposure.evStepIndex - engine.evRange.lower).toFloat() / span.toFloat()
                                },
                                onDragEvDelta = { deltaY ->
                                    // Fractional accumulator prevents dropping slow smooth vertical drag deltas
                                    lastEvAccumY.floatValue += -deltaY
                                    val stepPx = 18f
                                    val steps = (lastEvAccumY.floatValue / stepPx).toInt()
                                    if (steps != 0) {
                                        lastEvAccumY.floatValue -= steps * stepPx
                                        val nextEv = (exposure.evStepIndex + steps)
                                            .coerceIn(engine.evRange.lower, engine.evRange.upper)
                                        if (nextEv != exposure.evStepIndex) {
                                            ReframeHaptics.tick(context, view)
                                            applyExposure(exposure.copy(evStepIndex = nextEv, isoAuto = true, shutterAuto = true))
                                        }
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

                        if (frontFillLightActive) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .border(22.dp, Color(0xF5FFFDF7), RoundedCornerShape(6.dp))
                                    .background(Color(0x28FFFDF7))
                            )
                        }

                        // (Landscape REC, AE/AF lock, auto-wide & notices are unified in the rotatedOverlay strip above so they never clip or overlap.)

                        // Frosted Translucent Overlay Flash Bar & Non-Scrolling 2×4 Icon Quick Tools Grid
                        // Placed INSIDE the viewfinder Box so opening them NEVER shrinks or shifts the preview!
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .zIndex(6f)
                        ) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = showFlashBar,
                                enter = fadeIn(tween(if (animationsEnabled) 120 else 0)),
                                exit = fadeOut(tween(if (animationsEnabled) 90 else 0))
                            ) {
                                val items = listOf(
                                    Triple(0, "OFF", "Off"),
                                    Triple(1, "AUTO", "Auto"),
                                    Triple(2, "ON", "On"),
                                    Triple(3, if (isFrontCamera) "FILL" else "TORCH", if (isFrontCamera) "Fill Light" else "Torch")
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xD80A0A0C))
                                        .border(0.75.dp, Color(0x1EFFFFFF))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    items.forEach { (flashId, label, toastLabel) ->
                                        val selected = exposure.flashMode == flashId
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(42.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (selected) accentTheme.container else Color(0x1EFFFFFF))
                                                .border(
                                                    width = if (selected) 1.dp else 0.dp,
                                                    color = if (selected) accentTheme.primary else Color.Transparent,
                                                    shape = RoundedCornerShape(8.dp)
                                                )
                                                .semantics {
                                                    role = Role.Button
                                                    contentDescription = "Flash $toastLabel"
                                                }
                                                .clickable {
                                                    applyExposure(exposure.copy(flashMode = flashId))
                                                    noticeText = "Flash: $toastLabel"
                                                    showFlashBar = false
                                                },
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            val iconColor = if (selected) accentTheme.primary else Color.White
                                            when (flashId) {
                                                1 -> FlashAutoIcon(
                                                    modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = iconRotationDeg },
                                                    color = iconColor
                                                )
                                                3 -> TorchIcon(
                                                    modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = iconRotationDeg },
                                                    color = iconColor
                                                )
                                                else -> FlashIcon(
                                                    modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = iconRotationDeg },
                                                    color = iconColor,
                                                    slashed = flashId == 0
                                                )
                                            }
                                            if (!isSideways) {
                                                Spacer(modifier = Modifier.width(5.dp))
                                                BasicText(
                                                    text = label,
                                                    style = TextStyle(
                                                        color = iconColor,
                                                        fontFamily = FontFamily.SansSerif,
                                                        fontSize = 10.sp,
                                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                            }


                        }

                        if (activeLens != null) {
                            ZoomControlDeck(
                                backLenses = backLenses,
                                frontLenses = frontLenses,
                                activeLens = activeLens,
                                localZoomRatio = exposure.zoomRatio,
                                showArc = showZoomArc,
                                accent = accentTheme,
                                animationsEnabled = animationsEnabled,
                                iconRotationDeg = iconRotationDeg,
                                onSelectStop = { stop ->
                                    showZoomArc = false
                                    switchLensSafely(stop.targetLens, stop.localZoomRatio, true, true)
                                },
                                onScrubEffectiveZoom = { _, targetLens, localZoom ->
                                    switchLensSafely(targetLens, localZoom, false, true)
                                },
                                onToggleArc = { showZoomArc = it },
                                modifier = Modifier.align(Alignment.BottomCenter)
                            )
                            androidx.compose.animation.AnimatedVisibility(
                                visible = drawerExpanded,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(start = 12.dp, end = 12.dp, bottom = 62.dp),
                                enter = fadeIn(tween(if (animationsEnabled) 130 else 0)),
                                exit = fadeOut(tween(if (animationsEnabled) 100 else 0))
                            ) {
                                // Calm frosted glass floating card — borderless inactive tiles keep viewfinder uncluttered
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color(0xCC111115))
                                        .border(0.5.dp, Color(0x22FFFFFF), RoundedCornerShape(16.dp))
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    // Row 1: Framing & Capture
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (mode != ReframeMode.VIDEO) {
                                            QuickToolTile(
                                                label = if (isRawCapture) "4:3" else exposure.photoAspect.label,
                                                active = !isRawCapture && exposure.photoAspect != PhotoAspect.RATIO_4_3,
                                                accent = accentTheme,
                                                iconRotationDeg = iconRotationDeg,
                                                isSideways = isSideways,
                                                modifier = Modifier.weight(1f),
                                                icon = { c -> AspectIcon(Modifier.size(16.dp), c) }
                                            ) {
                                                if (isRawCapture) {
                                                    noticeText = "RAW DNG always captures uncropped 4:3"
                                                } else {
                                                    val all = PhotoAspect.entries
                                                    val next = all[(all.indexOf(exposure.photoAspect) + 1) % all.size]
                                                    applyExposure(exposure.copy(photoAspect = next, selectedPhotoSizeKey = null))
                                                }
                                            }
                                            QuickToolTile(
                                                label = exposure.photoFormat.shortLabel,
                                                active = exposure.photoFormat != PhotoFormat.JPEG,
                                                accent = accentTheme,
                                                iconRotationDeg = iconRotationDeg,
                                                isSideways = isSideways,
                                                modifier = Modifier.weight(1f),
                                                icon = { c -> FormatIcon(Modifier.size(16.dp), c) }
                                            ) {
                                                val avail = PhotoFormat.entries.filter { fmt ->
                                                    when (fmt) {
                                                        PhotoFormat.HEIC -> activeLens?.supportsHeic == true
                                                        PhotoFormat.DNG -> activeLens?.supportsRaw == true
                                                        else -> true
                                                    }
                                                }
                                                val idx = avail.indexOf(exposure.photoFormat).coerceAtLeast(0)
                                                val next = avail[(idx + 1) % avail.size]
                                                applyExposure(exposure.copy(photoFormat = next, selectedPhotoSizeKey = null))
                                            }
                                        } else {
                                            QuickToolTile(
                                                label = exposure.videoProfile.shortLabel,
                                                active = exposure.videoProfile != VideoProfile.STANDARD,
                                                accent = accentTheme,
                                                iconRotationDeg = iconRotationDeg,
                                                isSideways = isSideways,
                                                modifier = Modifier.weight(1f),
                                                icon = { c -> LookIcon(Modifier.size(16.dp), c) }
                                            ) {
                                                userPickedProfile = true
                                                val all = listOf(VideoProfile.STANDARD, VideoProfile.FLAT, VideoProfile.LOG_MEDIUM, VideoProfile.HLG10)
                                                val next = all[(all.indexOf(exposure.videoProfile) + 1) % all.size]
                                                applyExposure(exposure.copy(videoProfile = next))
                                            }
                                            QuickToolTile(
                                                label = "${exposure.videoBitrateMbps}M",
                                                active = exposure.videoBitrateMbps >= 80,
                                                accent = accentTheme,
                                                iconRotationDeg = iconRotationDeg,
                                                isSideways = isSideways,
                                                modifier = Modifier.weight(1f),
                                                icon = { c -> FormatIcon(Modifier.size(16.dp), c) }
                                            ) {
                                                drawerExpanded = false
                                                settingsOpenVideoTab = true
                                                showSettings = true
                                            }
                                            QuickToolTile(
                                                label = "${exposure.fps}fps",
                                                active = exposure.fps >= 60,
                                                accent = accentTheme,
                                                iconRotationDeg = iconRotationDeg,
                                                isSideways = isSideways,
                                                modifier = Modifier.weight(1f),
                                                icon = { c -> AspectIcon(Modifier.size(16.dp), c) }
                                            ) {
                                                val list = activeLens?.supportedFps ?: listOf(24, 30, 60)
                                                val idx = list.indexOf(exposure.fps).coerceAtLeast(0)
                                                applyExposure(exposure.copy(fps = list[(idx + 1) % list.size]))
                                            }
                                        }
                                        QuickToolTile(
                                            label = if (gridMode == GridMode.OFF) "Grid" else gridMode.label,
                                            active = gridMode != GridMode.OFF,
                                            accent = accentTheme,
                                            iconRotationDeg = iconRotationDeg,
                                            isSideways = isSideways,
                                            modifier = Modifier.weight(1f),
                                            icon = { c -> GridIcon(Modifier.size(16.dp), c) }
                                        ) {
                                            val all = GridMode.entries
                                            gridMode = all[(all.indexOf(gridMode) + 1) % all.size]
                                        }
                                    }

                                    // Subtle hairline divider separates capture settings from live assists
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp)
                                            .height(0.5.dp)
                                            .background(Color(0x18FFFFFF))
                                    )

                                    // Row 2: Live Shooting Assists (color-coded dots match overlay hues!)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        val peakingNow = showFocusPeaking || (autoPeakingInMf && exposure.manualFocus)
                                        QuickToolTile(
                                            label = "Peak",
                                            active = peakingNow,
                                            accent = accentTheme,
                                            activeTint = Color(0xFF18FF6D),
                                            iconRotationDeg = iconRotationDeg,
                                            isSideways = isSideways,
                                            modifier = Modifier.weight(1f),
                                            icon = { c -> PeakingIcon(Modifier.size(16.dp), c) }
                                        ) {
                                            if (peakingNow && !showFocusPeaking && autoPeakingInMf && exposure.manualFocus) {
                                                autoPeakingInMf = false
                                                noticeText = "Auto-peak off"
                                            } else {
                                                showFocusPeaking = !showFocusPeaking
                                                if (!showFocusPeaking && autoPeakingInMf && exposure.manualFocus) {
                                                    autoPeakingInMf = false
                                                }
                                            }
                                        }
                                        QuickToolTile(
                                            label = "Clip",
                                            active = showClippingZebras,
                                            accent = accentTheme,
                                            activeTint = Color(0xFFFF453A),
                                            iconRotationDeg = iconRotationDeg,
                                            isSideways = isSideways,
                                            modifier = Modifier.weight(1f),
                                            icon = { c -> ClippingIcon(Modifier.size(16.dp), c) }
                                        ) { showClippingZebras = !showClippingZebras }
                                        QuickToolTile(
                                            label = "Level",
                                            active = showLevel,
                                            accent = accentTheme,
                                            iconRotationDeg = iconRotationDeg,
                                            isSideways = isSideways,
                                            modifier = Modifier.weight(1f),
                                            icon = { c -> LevelIcon(Modifier.size(16.dp), c) }
                                        ) { showLevel = !showLevel }
                                        QuickToolTile(
                                            label = "EV Info",
                                            active = showHistogram,
                                            accent = accentTheme,
                                            iconRotationDeg = iconRotationDeg,
                                            isSideways = isSideways,
                                            modifier = Modifier.weight(1f),
                                            icon = { c -> ExposureBadgeIcon(Modifier.size(16.dp), c) }
                                        ) { showHistogram = !showHistogram }
                                    }
                                }
                            }
                            val anyAssistOn = (showFocusPeaking || (autoPeakingInMf && exposure.manualFocus)) ||
                                showClippingZebras || showLevel || showHistogram
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(start = 12.dp, bottom = 16.dp)
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (drawerExpanded) Color(0x40FFFFFF) else ReframeColors.Circle)
                                    .border(
                                        width = if (anyAssistOn && !drawerExpanded) 0.75.dp else 0.dp,
                                        color = if (anyAssistOn && !drawerExpanded) accentTheme.primary.copy(alpha = 0.65f) else Color.Transparent,
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        showFlashBar = false
                                        drawerExpanded = !drawerExpanded
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                ChevronIcon(
                                    modifier = Modifier
                                        .size(15.dp)
                                        .graphicsLayer { rotationZ = iconRotationDeg },
                                    color = if (anyAssistOn) accentTheme.primary else ReframeColors.Ink,
                                    down = !drawerExpanded
                                )
                            }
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
                        accent = accentTheme,
                        animationsEnabled = animationsEnabled,
                        iconRotationDeg = iconRotationDeg,
                        onSelectParam = { selectedProParam = it },
                        onChangeExposure = { next -> applyExposure(next) },
                        onResetToAuto = {
                            focusLocked = false
                            focusPoint = null
                            val autoState = exposure.copy(
                                evStepIndex = 0,
                                isoAuto = true,
                                shutterAuto = true,
                                wbAuto = true,
                                manualFocus = false,
                                aeLocked = false,
                                afLocked = false
                            )
                            exposure = autoState
                            engine.resetAllManualToAuto(autoState, mode, activeLens)
                            noticeText = "Auto restored"
                        }
                    )
                }

                // 4. Bottom Mode Carousel & Shutter Deck (Mereframe / HyperOS pill indicator)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ReframeColors.Black)
                        .padding(top = 8.dp, bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(bottom = 14.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF141418))
                            .padding(horizontal = 4.dp, vertical = 3.dp)
                    ) {
                        availableModes.forEach { m ->
                            val active = m == mode
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (active) accentTheme.container else Color.Transparent)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        enabled = !isRecording
                                    ) {
                                        ReframeHaptics.tick(context, view)
                                        mode = m
                                        selectedProParam = null
                                        if (m == ReframeMode.VIDEO && !userPickedProfile && activeLens != null) {
                                            exposure = exposure.copy(videoProfile = activeLens.recommendedVideoProfile)
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                BasicText(
                                    text = formatModeLabel(m),
                                    style = TextStyle(
                                        color = if (active) accentTheme.primary else ReframeColors.InkMuted,
                                        fontSize = 11.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        letterSpacing = 1.0.sp
                                    )
                                )
                            }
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
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF1C1C1E))
                                .border(0.75.dp, Color(0x38FFFFFF), RoundedCornerShape(8.dp))
                                .graphicsLayer { rotationZ = iconRotationDeg }
                                .clickable {
                                    openSystemGallery(
                                        context = context,
                                        latest = recentMedia.firstOrNull(),
                                        preferredPackage = preferredGalleryPackage,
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
                        val shutterTapScale by animateFloatAsState(
                            targetValue = if (shutterFlash) 0.88f else 1f,
                            animationSpec = tween(if (animationsEnabled) 90 else 0),
                            label = "shutterScale"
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
                                    .graphicsLayer {
                                        scaleX = shutterTapScale
                                        scaleY = shutterTapScale
                                    }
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
                                    ReframeHaptics.tick(context, view)
                                    val isCurrentlyFront = activeLens?.facing == CameraCharacteristics.LENS_FACING_FRONT
                                    val nextLens = if (isCurrentlyFront) {
                                        backLenses
                                            .filter { abs(it.opticalMult - 1f) < 0.08f }
                                            .sortedWith(
                                                compareBy<DetectedLens> { it.isProbed }
                                                    .thenByDescending { it.supportsManualFocus }
                                            )
                                            .firstOrNull()
                                            ?: backLenses.sortedWith(
                                                compareBy<DetectedLens> { it.isProbed }
                                                    .thenByDescending { it.supportsManualFocus }
                                            ).first()
                                    } else {
                                        frontLens!!
                                    }
                                    showZoomArc = false
                                    if (!isCurrentlyFront) {
                                        frontManualOverride = false
                                        autoWideActive = false
                                    }
                                    switchLensSafely(nextLens, 1f, false, false)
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
                gridMode = gridMode,
                showHistogram = showHistogram,
                showLevel = showLevel,
                showFocusPeaking = showFocusPeaking,
                showClippingZebras = showClippingZebras,
                autoPeakingInMf = autoPeakingInMf,
                animationsEnabled = animationsEnabled,
                showProBarInPhoto = showProBarInPhoto,
                volumeShutterEnabled = volumeShutterEnabled,
                keepScreenOn = keepScreenOn,
                autoWideSelfie = autoWideSelfie,
                frontWideAvailable = frontWideAvailable,
                galleryApps = galleryApps,
                preferredGalleryPackage = preferredGalleryPackage,
                accent = accentTheme,
                exposure = exposure,
                onSelectPreset = { preset = it },
                onSelectFps = { fps ->
                    val nextDenom = if (exposure.videoShutterAsSpeed && !exposure.shutterAuto && exposure.shutterSpeedDenom < fps) {
                        fps
                    } else {
                        exposure.shutterSpeedDenom
                    }
                    applyExposure(exposure.copy(fps = fps, shutterSpeedDenom = nextDenom))
                },
                onSelectVideoProfile = { p ->
                    userPickedProfile = true
                    applyExposure(exposure.copy(videoProfile = p))
                },
                onSelectBitrateMbps = { mbps ->
                    applyExposure(exposure.copy(videoBitrateMbps = mbps.coerceIn(10, 200)))
                },
                onSelectGrid = { gridMode = it },
                onToggleHistogram = { showHistogram = !showHistogram },
                onToggleLevel = { showLevel = !showLevel },
                onToggleFocusPeaking = { showFocusPeaking = !showFocusPeaking },
                onToggleClippingZebras = { showClippingZebras = !showClippingZebras },
                onToggleAutoPeakingInMf = { autoPeakingInMf = !autoPeakingInMf },
                onToggleAnimations = { animationsEnabled = !animationsEnabled },
                onToggleProBarInPhoto = { showProBarInPhoto = !showProBarInPhoto },
                onToggleVolumeShutter = { volumeShutterEnabled = !volumeShutterEnabled },
                onToggleKeepScreenOn = { keepScreenOn = !keepScreenOn },
                wysiwyg = wysiwyg,
                onToggleWysiwyg = {
                    wysiwyg = !wysiwyg
                    viewPrefs.edit().putBoolean("wysiwyg", wysiwyg).apply()
                    engine.matchPreview = wysiwyg
                    activeLens?.let { engine.updateExposure(exposure, mode, it) }
                },
                onToggleAutoWideSelfie = {
                    autoWideSelfie = !autoWideSelfie
                    frontManualOverride = false
                    if (!autoWideSelfie) autoWideActive = false
                },
                onSelectGalleryApp = { pkg -> preferredGalleryPackage = pkg },
                onSelectAccent = { accentTheme = it },
                onUpdateExposure = { next -> applyExposure(next) },
                onToggleOis = { applyExposure(exposure.copy(oisEnabled = !exposure.oisEnabled)) },
                onToggleAudio = { applyExposure(exposure.copy(audioEnabled = !exposure.audioEnabled)) },
                onToggleVocalAudio = { applyExposure(exposure.copy(vocalClarityAudio = !exposure.vocalClarityAudio)) },
                onToggleLockWbExposureOnRecord = {
                    applyExposure(exposure.copy(lockWbExposureOnRecord = !exposure.lockWbExposureOnRecord))
                },
                onChangeLogLift = { lift ->
                    applyExposure(exposure.copy(logLift = lift.coerceIn(-0.25f, 0.70f)))
                },
                onForceSelectLens = { lens -> switchLensSafely(lens, 1f, false, true) },
                onExportPreset = {
                    val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                    exportPresetLauncher.launch("reframe_preset_$stamp.json")
                },
                onImportPreset = {
                    importPresetLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                onResetDefaults = {
                    val fresh = prefs.resetDefaults()
                    applyPersistedState(fresh)
                    noticeText = "Defaults restored"
                },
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
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFFF5F5F7))
                .clickable(onClick = onGrant)
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            BasicText(
                text = "Allow access",
                style = TextStyle(color = Color(0xFF111114), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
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
            style = TextStyle(color = Color(0xFFF5F5F7), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        )
        BasicText(
            text = "Copy this trace if you need to report a device-specific camera issue, then continue.",
            style = TextStyle(color = ReframeColors.InkMuted, fontSize = 12.sp)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF141416))
                .border(0.75.dp, Color(0x33FFFFFF), RoundedCornerShape(8.dp))
                .padding(12.dp)
                .verticalScroll(rememberScrollState())
        ) {
            BasicText(
                text = report,
                style = TextStyle(
                    color = Color(0xFFE5E5EA),
                    fontFamily = FontFamily.SansSerif,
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
                    .clip(RoundedCornerShape(8.dp))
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
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFFF5F5F7))
                    .clickable(onClick = onContinue)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                BasicText(
                    text = "Continue",
                    style = TextStyle(color = Color(0xFF111114), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                )
            }
        }
    }
}

@Composable
private fun QuickToolTile(
    label: String,
    active: Boolean,
    accent: ReframeAccent,
    activeTint: Color? = null,
    iconRotationDeg: Float = 0f,
    isSideways: Boolean = false,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit
) {
    val activeColor = activeTint ?: accent.primary
    val fg = if (active) activeColor else Color(0xE0FFFFFF)
    val bg = when {
        active && activeTint != null -> activeTint.copy(alpha = 0.16f)
        active -> accent.container
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .height(if (isSideways) 48.dp else 44.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.graphicsLayer { rotationZ = iconRotationDeg },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            icon(fg)
            Spacer(modifier = Modifier.height(if (isSideways) 2.dp else 3.dp))
            BasicText(
                text = label,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(
                    color = fg,
                    fontFamily = FontFamily.SansSerif,
                    fontSize = if (isSideways) 8.5.sp else 9.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
            )
        }
        if (active && activeTint != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 6.dp)
                    .size(4.5.dp)
                    .clip(CircleShape)
                    .background(activeTint)
            )
        }
    }
}

@Composable
private fun CompositionOverlay(gridMode: GridMode) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val lineColor = Color(0x48FFFFFF)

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
    }
}

@Composable
private fun HorizonLevelOverlay(
    tiltDeg: Float,
    accent: ReframeAccent,
    iconRotationDeg: Float = 0f
) {
    val isLevel = abs(tiltDeg) < 1.8f
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { rotationZ = iconRotationDeg }
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val halfSpan = minOf(size.width, size.height) * 0.16f
        val color = if (isLevel) accent.primary else Color(0x70FFFFFF)
        val rad = Math.toRadians((-tiltDeg).toDouble())
        val dx = (kotlin.math.cos(rad) * halfSpan).toFloat()
        val dy = (kotlin.math.sin(rad) * halfSpan).toFloat()

        val gap = 6.dp.toPx()
        val tick = 10.dp.toPx()
        drawLine(color, Offset(cx - halfSpan - gap - tick, cy), Offset(cx - halfSpan - gap, cy), 1.5.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(cx + halfSpan + gap, cy), Offset(cx + halfSpan + gap + tick, cy), 1.5.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(cx - dx, cy - dy), Offset(cx + dx, cy + dy), (if (isLevel) 2.2.dp else 1.4.dp).toPx(), StrokeCap.Round)
    }
}

@Composable
private fun MiniExposureBadge(
    exposure: ManualExposureState,
    engine: Camera2Engine,
    iconRotationDeg: Float = 0f,
    modifier: Modifier = Modifier
) {
    val ev = exposure.evStepIndex * engine.evStep
    Box(
        modifier = modifier
            .graphicsLayer { rotationZ = iconRotationDeg }
            .clip(RoundedCornerShape(7.dp))
            .background(Color(0x9E000000))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        BasicText(
            text = String.format("EV %+.1f · %s", ev, if (exposure.isoAuto) "ISO A" else "ISO ${exposure.iso}"),
            maxLines = 1,
            softWrap = false,
            style = TextStyle(color = Color.White, fontFamily = FontFamily.SansSerif, fontSize = 9.sp, fontWeight = FontWeight.Medium)
        )
    }
}

@Composable
private fun FocusReticleWithEv(
    point: Offset,
    locked: Boolean,
    containerSize: IntSize,
    accent: ReframeAccent,
    iconRotationDeg: Float = 0f,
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
    val density = androidx.compose.ui.platform.LocalDensity.current
    val boxSize = if (locked) 72.dp else 68.dp
    val boxPx = with(density) { boxSize.toPx() }
    val totalWPx = with(density) { (boxSize + 24.dp).toPx() }
    val padPx = with(density) { 8.dp.toPx() }
    val leftPx = (point.x - boxPx / 2f).roundToInt()
        .coerceIn(padPx.roundToInt(), (containerSize.width - totalWPx).roundToInt().coerceAtLeast(padPx.roundToInt()))
    val topPx = (point.y - boxPx / 2f).roundToInt()
        .coerceIn(padPx.roundToInt(), (containerSize.height - boxPx).roundToInt().coerceAtLeast(padPx.roundToInt()))
    val latestOnDrag by rememberUpdatedState(onDragEvDelta)

    Row(
        modifier = Modifier
            .offset { IntOffset(leftPx, topPx) }
            .graphicsLayer { rotationZ = iconRotationDeg }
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
                .border(if (locked) 2.dp else 1.3.dp, ReframeColors.Yellow),
            contentAlignment = Alignment.Center
        ) {
            if (locked) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .border(1.dp, ReframeColors.Yellow.copy(alpha = 0.72f))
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
                    .background(ReframeColors.Yellow.copy(alpha = 0.65f))
            )
            SunIcon(modifier = Modifier.size(16.dp), color = ReframeColors.Yellow)
            Box(
                modifier = Modifier
                    .width(1.5.dp)
                    .weight(evRatio.coerceAtLeast(0.05f))
                    .background(ReframeColors.Yellow.copy(alpha = 0.65f))
            )
        }
    }
}
