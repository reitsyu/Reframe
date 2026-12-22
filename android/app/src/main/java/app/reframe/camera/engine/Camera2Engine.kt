package app.reframe.camera.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.TonemapCurve
import android.media.ImageReader
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.core.content.ContextCompat
import app.reframe.camera.storage.MediaStorage
import java.io.File
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

enum class ReframeMode { PHOTO, RAW, VIDEO }

enum class PhotoAspect(val label: String, val landscapeRatio: Float?) {
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_1_1("1:1", 1f),
    RATIO_FULL("Full", null);

    /** Portrait-mode container ratio (width / height) for vertical viewfinder framing. */
    val portraitViewRatio: Float?
        get() = landscapeRatio?.let { 1f / it }
}

enum class OpenGatePreset(
    val shortLabel: String,
    val outputWidth: Int,
    val outputHeight: Int,
    val baseBitrateMbps: Int,
    val isDownscaledFrom4K: Boolean,
    val isOpenGate: Boolean = true
) {
    OG_4K("4K OG", 3840, 2880, 145, false, true),
    OG_32K("3.2K OG", 3200, 2400, 105, true, true),
    OG_28K("2.8K OG", 2816, 2112, 82, true, true),
    OG_2K("2K OG", 2048, 1536, 54, true, true),
    OG_1440("1440 OG", 1920, 1440, 42, true, true),
    OG_1080("1080 OG", 1440, 1080, 26, true, true),
    CROP_4K_169("4K 16:9", 3840, 2160, 112, false, false),
    VID_1440_169("1440p 16:9", 2560, 1440, 68, false, false),
    VID_1080_169("1080p 16:9", 1920, 1080, 38, false, false),
    VID_720_169("720p 16:9", 1280, 720, 18, false, false)
}

enum class VideoProfile(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String
) {
    STANDARD("standard", "Standard 709", "709", "Natural Rec.709 contrast ready to share straight away."),
    FLAT("flat", "Flat Neutral", "FLAT", "Lifted shadows and softened contrast for light grading."),
    DIRECT_LOG("direct_log", "DirectLog", "LOG", "Wide-latitude logarithmic curve built for color grading."),
    S_LOG_STYLE("s_log", "Cinema Log", "C-LOG", "Deep toe with soft highlight rolloff for cinema LUTs."),
    HLG10("hlg10", "HLG 10-bit", "HLG10", "Hardware 10-bit HDR curve on Android 13+ supported lenses.")
}

enum class IspLevel(val shortLabel: String) {
    OFF("OFF"),
    MINIMAL("MIN"),
    FAST("FAST"),
    HIGH_QUALITY("HQ")
}

enum class ProcessingPreset(
    val label: String,
    val shortLabel: String,
    val description: String,
    val nr: IspLevel,
    val edge: IspLevel,
    val shading: IspLevel,
    val distortion: IspLevel,
    val hotPixel: IspLevel,
    val aberration: IspLevel,
    val color: IspLevel
) {
    NATURAL(
        label = "Natural (Open Camera)",
        shortLabel = "NATURAL",
        description = "Clean native ISP tones without forced HD sharpening or manual tone darkening.",
        nr = IspLevel.FAST,
        edge = IspLevel.OFF,
        shading = IspLevel.FAST,
        distortion = IspLevel.FAST,
        hotPixel = IspLevel.FAST,
        aberration = IspLevel.FAST,
        color = IspLevel.FAST
    ),
    BALANCED(
        label = "Balanced Daily",
        shortLabel = "DAILY",
        description = "Gentle noise reduction and light sharpness for everyday photos.",
        nr = IspLevel.FAST,
        edge = IspLevel.FAST,
        shading = IspLevel.FAST,
        distortion = IspLevel.FAST,
        hotPixel = IspLevel.FAST,
        aberration = IspLevel.FAST,
        color = IspLevel.FAST
    ),
    RAW_LOOK(
        label = "Low Processing",
        shortLabel = "RAW LOOK",
        description = "Minimal noise smoothing with sharpening off for organic sensor grain.",
        nr = IspLevel.MINIMAL,
        edge = IspLevel.OFF,
        shading = IspLevel.FAST,
        distortion = IspLevel.OFF,
        hotPixel = IspLevel.FAST,
        aberration = IspLevel.OFF,
        color = IspLevel.FAST
    ),
    CRISP(
        label = "Crisp HQ",
        shortLabel = "CRISP",
        description = "Uses High Quality only where supported by this lens; unavailable modes fall back.",
        nr = IspLevel.HIGH_QUALITY,
        edge = IspLevel.HIGH_QUALITY,
        shading = IspLevel.HIGH_QUALITY,
        distortion = IspLevel.HIGH_QUALITY,
        hotPixel = IspLevel.HIGH_QUALITY,
        aberration = IspLevel.HIGH_QUALITY,
        color = IspLevel.HIGH_QUALITY
    )
}

data class DetectedLens(
    val key: String,
    val cameraId: String,
    val physicalCameraId: String?,
    val facing: Int,
    val focalLengthMm: Float,
    val eq35mm: Int,
    val opticalMult: Float,
    val aperture: Float,
    val zoomLabel: String,
    val sensorOrientation: Int,
    val minZoom: Float,
    val maxZoom: Float,
    val supportedFps: List<Int>,
    val supportsRaw: Boolean,
    val supportsManualSensor: Boolean,
    val supportsManualFocus: Boolean,
    val supportsManualWhiteBalance: Boolean,
    val supportsEvCompensation: Boolean,
    val supportsOis: Boolean,
    val supportsFlash: Boolean,
    val supportsToneMapCurve: Boolean,
    val supportsHlg10: Boolean,
    val supportsFaceDetect: Boolean,
    val maxFaceDetectMode: Int,
    val supportedNrModes: IntArray,
    val supportedEdgeModes: IntArray,
    val supportedShadingModes: IntArray,
    val supportedDistortionModes: IntArray,
    val supportedHotPixelModes: IntArray,
    val supportedAberrationModes: IntArray,
    val supportedColorModes: IntArray,
    val supportedEffectModes: IntArray,
    val supportedSceneModes: IntArray,
    val supportedAntibandingModes: IntArray,
    val recommendedVideoProfile: VideoProfile,
    val maxOpenGateSize: Size,
    val maxStillSize: Size,
    val availablePhotoSizes: List<Size>,
    val availableVideoSizes: List<Size>,
    val activeArraySize: Size,
    val hardwareLevelLabel: String,
    val isProbed: Boolean,
    val isLogicalMultiCam: Boolean,
    val physicalIds: Set<String>
) {
    override fun equals(other: Any?): Boolean = other is DetectedLens && other.key == key
    override fun hashCode(): Int = key.hashCode()
}

data class ManualExposureState(
    val iso: Int = 400,
    val isoAuto: Boolean = true,
    val shutterAngleDeg: Float = 180f,
    val shutterSpeedDenom: Int = 48,
    val shutterAuto: Boolean = true,
    val fps: Int = 30,
    val evStepIndex: Int = 0,
    val kelvin: Int = 5200,
    val tint: Int = 0,
    val wbAuto: Boolean = true,
    val focusDistanceNormalized: Float = 0.65f,
    val manualFocus: Boolean = false,
    val aeLocked: Boolean = false,
    val afLocked: Boolean = false,
    val flashMode: Int = 0, // 0=Off, 1=Auto, 2=On/Torch
    val zoomRatio: Float = 1f,
    val oisEnabled: Boolean = true,
    val audioEnabled: Boolean = true,
    val videoProfile: VideoProfile = VideoProfile.STANDARD,
    val videoBitrateMbps: Int = 30,
    // Photo aspect ratio & chosen resolution ("WxH", null = largest supported for aspect)
    val photoAspect: PhotoAspect = PhotoAspect.RATIO_4_3,
    val selectedPhotoSizeKey: String? = null,
    // Natural Open Camera–style Camera2 ISP processing (strictly capability-gated)
    val processingPreset: ProcessingPreset = ProcessingPreset.NATURAL,
    val noiseReductionMode: IspLevel = IspLevel.FAST,
    val edgeMode: IspLevel = IspLevel.OFF,
    val shadingMode: IspLevel = IspLevel.FAST,
    val distortionMode: IspLevel = IspLevel.FAST,
    val hotPixelMode: IspLevel = IspLevel.FAST,
    val aberrationMode: IspLevel = IspLevel.FAST,
    val colorCorrectionMode: IspLevel = IspLevel.FAST,
    val jpegQuality: Int = 96
)

/**
 * Full native Camera2 engine for Reframe.
 * Features multi-lens discovery with auxiliary OEM probing (for Xiaomi/HyperOS/MIUI 0.6x),
 * true OrientationEventListener math, long-press AE/AF lock, WYSIWYG Camera2 ISP pipeline
 * (TonemapCurve, NR, Edge, Shading, Distortion, HotPixel, Aberration), and persistent settings.
 */
class Camera2Engine(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var characteristics: CameraCharacteristics? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var jpegReader: ImageReader? = null
    private var rawReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var tempVideoFile: File? = null
    private var currentActiveRect: Rect? = null
    private var currentPreviewSurface: Surface? = null
    private var currentLens: DetectedLens? = null
    private var isRecordingVideo: Boolean = false

    @Volatile
    private var sessionGeneration: Int = 0
    @Volatile
    private var onCaptureSavedCallback: ((Uri, Boolean, String) -> Unit)? = null
    @Volatile
    var onFaceCountChanged: ((Int) -> Unit)? = null
    @Volatile
    private var lastFaceCount: Int = -1
    @Volatile
    private var lastFaceReportMs: Long = 0L
    @Volatile
    private var maxToneMapCurvePoints: Int = 32
    @Volatile
    private var pendingRawCaptureResult: TotalCaptureResult? = null
    @Volatile
    private var pendingRawImage: android.media.Image? = null

    var activeArraySize: Size = Size(4000, 3000)
        private set
    var isoRange: Range<Int> = Range(50, 6400)
        private set
    var evRange: Range<Int> = Range(-6, 6)
        private set
    var evStep: Float = 1f / 3f
        private set
    var minFocusDistance: Float = 0f
        private set

    /** Complete diagnostic list of every camera ID seen (including probed OEM IDs). */
    var rawCameraDiagnostics: List<DetectedLens> = emptyList()
        private set

    var reportedCameraIds: List<String> = emptyList()
        private set

    fun startThread() {
        if (backgroundThread != null) return
        backgroundThread = HandlerThread("ReframeCamera2").also { it.start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    fun stopThread() {
        closeCamera()
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join(500)
        } catch (_: InterruptedException) {
            // ignore
        }
        backgroundThread = null
        backgroundHandler = null
    }

    fun closeCamera() {
        sessionGeneration++
        if (isRecordingVideo) {
            try {
                mediaRecorder?.stop()
            } catch (_: Exception) {
                // ignore
            }
            isRecordingVideo = false
        }
        try {
            mediaRecorder?.release()
        } catch (_: Exception) {
            // ignore
        }
        mediaRecorder = null

        try {
            captureSession?.stopRepeating()
        } catch (_: Exception) {
            // ignore
        }
        captureSession?.close()
        captureSession = null
        cameraDevice?.close()
        cameraDevice = null
        jpegReader?.close()
        jpegReader = null
        rawReader?.close()
        rawReader = null
        pendingRawImage?.close()
        pendingRawImage = null
        pendingRawCaptureResult = null
        previewRequestBuilder = null
        lastFaceCount = -1
        onFaceCountChanged?.invoke(0)
    }

    /**
     * Enumerates ALL accessible lenses across:
     * 1. Official cameraManager.cameraIdList
     * 2. Physical sub-cameras via characteristics.physicalCameraIds
     * 3. Probed auxiliary OEM IDs (Xiaomi/Redmi/POCO/Oppo/Vivo often expose 0.6x as "2", "3", "21"
     *    outside cameraIdList when the HAL allows opening them).
     */
    fun detectAllLenses(): List<DetectedLens> {
        val officialIds = try {
            cameraManager.cameraIdList.toList()
        } catch (_: Throwable) {
            emptyList()
        }
        reportedCameraIds = officialIds

        val probeCandidates = listOf("0", "1", "2", "3", "4", "5", "6", "20", "21", "22", "23", "24", "25")
        val allIds = (officialIds + probeCandidates).distinct()

        val standaloneList = mutableListOf<DetectedLens>()
        val physicalFallback = mutableListOf<DetectedLens>()
        val seenKeys = mutableSetOf<String>()

        for (logicalId in allIds) {
            val isProbed = logicalId !in officialIds
            val logicalChars = try {
                cameraManager.getCameraCharacteristics(logicalId)
            } catch (_: Throwable) {
                continue
            }
            val facing = safeCharGet(logicalChars, CameraCharacteristics.LENS_FACING) ?: continue
            try {
                buildLensDescriptor(
                    cameraId = logicalId,
                    physicalCameraId = null,
                    chars = logicalChars,
                    facing = facing,
                    isProbed = isProbed
                )?.let { desc ->
                    if (seenKeys.add(desc.key)) standaloneList.add(desc)
                }
            } catch (_: Throwable) {
                // Skip malformed/restricted vendor IDs safely
            }

            // Inspect discrete physical sub-cameras when exposed under logical multi-camera
            val physicalIds = try {
                logicalChars.physicalCameraIds
            } catch (_: Throwable) {
                emptySet()
            }
            for (physId in physicalIds) {
                if (physId in officialIds) continue
                val physChars = try {
                    cameraManager.getCameraCharacteristics(physId)
                } catch (_: Throwable) {
                    continue
                }
                val physFacing = safeCharGet(physChars, CameraCharacteristics.LENS_FACING) ?: facing
                try {
                    buildLensDescriptor(
                        cameraId = logicalId,
                        physicalCameraId = physId,
                        chars = physChars,
                        facing = physFacing,
                        isProbed = false
                    )?.let { desc ->
                        if (seenKeys.add(desc.key)) physicalFallback.add(desc)
                    }
                } catch (_: Throwable) {
                    // Skip malformed/restricted physical sub-camera
                }
            }
        }

        // Keep full diagnostic list BEFORE deduplication for Settings -> Info
        val allFound = standaloneList + physicalFallback
        val backCandidates = allFound.filter { it.facing == CameraCharacteristics.LENS_FACING_BACK }

        // Determine main back lens (21..32mm eq with highest still resolution, preferring official non-probed)
        val mainBack = backCandidates
            .filter { it.eq35mm in 21..32 }
            .sortedWith(compareBy<DetectedLens> { it.isProbed }.thenBy { it.physicalCameraId != null })
            .firstOrNull()
            ?: backCandidates.minByOrNull { abs(it.eq35mm - 25) }
        val mainEq = (mainBack?.eq35mm ?: 25).toFloat().coerceAtLeast(18f)

        fun labelBack(lens: DetectedLens): DetectedLens {
            val rawMult = (lens.eq35mm / mainEq).coerceIn(0.4f, 12f)
            val roundedMult = when {
                rawMult < 0.56f -> 0.5f
                rawMult < 0.78f -> 0.6f
                rawMult in 0.88f..1.16f -> 1.0f
                else -> (rawMult * 10f).roundToInt() / 10f
            }
            val label = when {
                abs(roundedMult - roundedMult.roundToInt()) < 0.05f -> "${roundedMult.roundToInt()}×"
                else -> String.format("%.1f×", roundedMult)
            }
            return lens.copy(opticalMult = roundedMult, zoomLabel = label)
        }

        rawCameraDiagnostics = allFound.map {
            if (it.facing == CameraCharacteristics.LENS_FACING_BACK) labelBack(it)
            else it.copy(opticalMult = 1f, zoomLabel = "F")
        }

        // Prefer official non-probed standalone IDs; keep distinct focal lengths including 0.6x (<20mm)
        val orderedBack = backCandidates.sortedWith(
            compareBy<DetectedLens> { it.isProbed }
                .thenBy { it.physicalCameraId != null }
                .thenByDescending { it.minZoom < 0.8f }
                .thenByDescending { it.maxOpenGateSize.width * it.maxOpenGateSize.height }
        )

        val uniqueBack = mutableListOf<DetectedLens>()
        for (lens in orderedBack) {
            // Only skip true duplicates within 2mm IF they share the same physical/standalone tier
            val dup = uniqueBack.any { existing ->
                abs(existing.eq35mm - lens.eq35mm) <= 2 &&
                    !(lens.minZoom < 0.8f && existing.minZoom >= 0.8f) &&
                    !(lens.eq35mm <= 18 && existing.eq35mm >= 20)
            }
            if (!dup) uniqueBack.add(lens)
        }

        val labeledBack = uniqueBack.sortedBy { it.eq35mm }.map(::labelBack)

        // Preserve distinct front lenses (e.g., 0.8x/0.6x wide selfie + 1.0x standard)
        val frontCandidates = allFound
            .filter { it.facing == CameraCharacteristics.LENS_FACING_FRONT }
            .sortedWith(
                compareBy<DetectedLens> { it.isProbed }
                    .thenBy { it.physicalCameraId != null }
                    .thenByDescending { it.minZoom < 0.96f }
                    .thenByDescending { it.maxOpenGateSize.width * it.maxOpenGateSize.height }
            )
        val uniqueFront = mutableListOf<DetectedLens>()
        for (fl in frontCandidates) {
            val dup = uniqueFront.any { existing ->
                abs(existing.eq35mm - fl.eq35mm) <= 2 &&
                    !(fl.minZoom < 0.96f && existing.minZoom >= 0.96f)
            }
            if (!dup) uniqueFront.add(fl)
        }
        val mainFrontEq = (uniqueFront.maxByOrNull { it.eq35mm }?.eq35mm ?: 24).toFloat().coerceAtLeast(16f)
        val labeledFront = uniqueFront.sortedBy { it.eq35mm }.map { fl ->
            if (uniqueFront.size <= 1) {
                fl.copy(opticalMult = 1f, zoomLabel = "F")
            } else {
                val ratio = (fl.eq35mm / mainFrontEq).coerceIn(0.45f, 1.0f)
                val rounded = when {
                    ratio < 0.68f -> 0.6f
                    ratio < 0.90f -> 0.8f
                    else -> 1.0f
                }
                val lbl = if (rounded >= 0.95f) "1×" else String.format("%.1f×", rounded)
                fl.copy(opticalMult = rounded, zoomLabel = lbl)
            }
        }

        return labeledBack + labeledFront
    }

    private fun <T> safeCharGet(chars: CameraCharacteristics, key: CameraCharacteristics.Key<T>): T? {
        return try {
            chars.get(key)
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildLensDescriptor(
        cameraId: String,
        physicalCameraId: String?,
        chars: CameraCharacteristics,
        facing: Int,
        isProbed: Boolean
    ): DetectedLens? {
        val focalMm = safeCharGet(chars, CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.firstOrNull() ?: return null
        val sensorSize = safeCharGet(chars, CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val eq35 = if (sensorSize != null && sensorSize.width > 0f && sensorSize.height > 0f) {
            val diag = sqrt(
                sensorSize.width * sensorSize.width + sensorSize.height * sensorSize.height
            )
            if (diag > 0.01f) (focalMm * (43.266f / diag)).roundToInt().coerceIn(10, 400) else 24
        } else {
            24
        }

        val aperture = safeCharGet(chars, CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
            ?.firstOrNull() ?: 1.8f
        val caps = safeCharGet(chars, CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        // Skip monochrome-only auxiliary/depth sensors so 0.6x/1x/2x never land on a B&W sensor
        val isMonoCap = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME)
        val isMonoFilter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val colorFilter = safeCharGet(chars, CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)
            colorFilter == CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_MONO ||
                colorFilter == CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_NIR
        } else {
            false
        }
        if (isMonoCap || isMonoFilter) return null

        val supportsRaw = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val supportsManual = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        val isLogicalMultiCam = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
        val physicalIds = try { chars.physicalCameraIds } catch (_: Throwable) { emptySet() }

        val minFocus = safeCharGet(chars, CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val supportsManualFocus = minFocus > 0f

        val awbModes = safeCharGet(chars, CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: IntArray(0)
        val supportsManualWb = awbModes.contains(CameraCharacteristics.CONTROL_AWB_MODE_OFF)

        val evCompRange = safeCharGet(chars, CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0)
        val supportsEv = evCompRange.upper > evCompRange.lower

        val oisModes = safeCharGet(chars, CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?: IntArray(0)
        val supportsOis = oisModes.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)

        val supportsFlash = safeCharGet(chars, CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        val sensorOrientation = safeCharGet(chars, CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

        val toneMapModes = safeCharGet(chars, CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: IntArray(0)
        val supportsToneMapCurve = toneMapModes.contains(CameraCharacteristics.TONEMAP_MODE_CONTRAST_CURVE)
        val supportsHlg10 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val drProfiles = safeCharGet(chars, CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)
                drProfiles?.supportedProfiles?.contains(DynamicRangeProfiles.HLG10) == true
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }
        val recommendedProfile = when {
            supportsHlg10 -> VideoProfile.HLG10
            supportsToneMapCurve -> VideoProfile.DIRECT_LOG
            else -> VideoProfile.STANDARD
        }

        val faceDetectModes = safeCharGet(chars, CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: IntArray(0)
        val maxFaceMode = when {
            faceDetectModes.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL) -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL
            faceDetectModes.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE) -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE
            else -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF
        }
        val supportsFaceDetect = maxFaceMode != CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF

        val nrModes = safeCharGet(chars, CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: IntArray(0)
        val edgeModes = safeCharGet(chars, CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: IntArray(0)
        val shadingModes = safeCharGet(chars, CameraCharacteristics.SHADING_AVAILABLE_MODES) ?: IntArray(0)
        val distortionModes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            safeCharGet(chars, CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES) ?: IntArray(0)
        } else {
            IntArray(0)
        }
        val hotPixelModes = safeCharGet(chars, CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES) ?: IntArray(0)
        val aberrationModes = safeCharGet(chars, CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES) ?: IntArray(0)
        val colorModes = intArrayOf(
            CameraMetadata.COLOR_CORRECTION_MODE_FAST,
            CameraMetadata.COLOR_CORRECTION_MODE_HIGH_QUALITY
        )
        val effectModes = safeCharGet(chars, CameraCharacteristics.CONTROL_AVAILABLE_EFFECTS) ?: IntArray(0)
        val sceneModes = safeCharGet(chars, CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES) ?: IntArray(0)
        val antibandingModes = safeCharGet(chars, CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES) ?: IntArray(0)

        val rawZoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            safeCharGet(chars, CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: Range(1f, 8f)
        } else {
            val maxDigital = safeCharGet(chars, CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4f
            Range(1f, maxDigital.coerceAtLeast(1f))
        }
        val safeMinZoom = rawZoomRange.lower.coerceIn(0.45f, 10f)
        val safeMaxZoom = rawZoomRange.upper.coerceIn(safeMinZoom, 20f)

        val fpsRanges = safeCharGet(chars, CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: emptyArray()
        val fpsList = buildList {
            listOf(24, 25, 30, 60).forEach { target ->
                if (fpsRanges.any { it.upper >= target && it.lower <= target }) add(target)
            }
            if (isEmpty()) add(30)
        }

        val rect = safeCharGet(chars, CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val activeSize = if (rect != null && rect.width() > 0 && rect.height() > 0) {
            Size(rect.width(), rect.height())
        } else {
            Size(4000, 3000)
        }

        val map = safeCharGet(chars, CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val previewSizes = try {
            map?.getOutputSizes(SurfaceTexture::class.java)?.filter { it.width > 0 && it.height > 0 }?.toTypedArray()
                ?: emptyArray()
        } catch (_: Throwable) {
            emptyArray()
        }
        val openGate43 = previewSizes.filter { s ->
            val ratio = s.width.toDouble() / s.height.toDouble()
            abs(ratio - (4.0 / 3.0)) < 0.05
        }
        val maxOg = (openGate43.ifEmpty { previewSizes.toList() })
            .filter { it.width <= 4096 }
            .maxByOrNull { it.width * it.height } ?: Size(1920, 1440)

        val jpegSizes = try {
            map?.getOutputSizes(ImageFormat.JPEG)
                ?.filter { it.width >= 640 && it.height >= 480 }
                ?.distinctBy { "${it.width}x${it.height}" }
                ?.sortedByDescending { it.width.toLong() * it.height.toLong() }
                ?.toTypedArray()
                ?: emptyArray()
        } catch (_: Throwable) {
            emptyArray()
        }
        val videoSizes = try {
            map?.getOutputSizes(MediaRecorder::class.java)
                ?.filter { it.width >= 640 && it.height >= 480 }
                ?.distinctBy { "${it.width}x${it.height}" }
                ?.sortedByDescending { it.width.toLong() * it.height.toLong() }
                ?.toList()
                ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
        val jpeg43 = jpegSizes.filter { s ->
            val ratio = s.width.toDouble() / s.height.toDouble()
            abs(ratio - (4.0 / 3.0)) < 0.05
        }
        val maxStill = (jpeg43.ifEmpty { jpegSizes.toList() })
            .filter { it.width <= 4608 && it.height <= 3456 }
            .maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: jpeg43.ifEmpty { jpegSizes.toList() }.minByOrNull { abs(it.width - 4000) }
            ?: maxOg

        val hwLevel = when (safeCharGet(chars, CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL 3"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            else -> "LEGACY"
        }

        return DetectedLens(
            key = if (physicalCameraId != null) "$cameraId:$physicalCameraId" else cameraId,
            cameraId = cameraId,
            physicalCameraId = physicalCameraId,
            facing = facing,
            focalLengthMm = focalMm,
            eq35mm = eq35,
            opticalMult = 1f,
            aperture = aperture,
            zoomLabel = "${eq35}mm",
            sensorOrientation = sensorOrientation,
            minZoom = safeMinZoom,
            maxZoom = safeMaxZoom,
            supportedFps = fpsList,
            supportsRaw = supportsRaw,
            supportsManualSensor = supportsManual,
            supportsManualFocus = supportsManualFocus,
            supportsManualWhiteBalance = supportsManualWb,
            supportsEvCompensation = supportsEv,
            supportsOis = supportsOis,
            supportsFlash = supportsFlash,
            supportsToneMapCurve = supportsToneMapCurve,
            supportsHlg10 = supportsHlg10,
            supportsFaceDetect = supportsFaceDetect,
            maxFaceDetectMode = maxFaceMode,
            supportedNrModes = nrModes,
            supportedEdgeModes = edgeModes,
            supportedShadingModes = shadingModes,
            supportedDistortionModes = distortionModes,
            supportedHotPixelModes = hotPixelModes,
            supportedAberrationModes = aberrationModes,
            supportedColorModes = colorModes,
            supportedEffectModes = effectModes,
            supportedSceneModes = sceneModes,
            supportedAntibandingModes = antibandingModes,
            recommendedVideoProfile = recommendedProfile,
            maxOpenGateSize = maxOg,
            maxStillSize = maxStill,
            availablePhotoSizes = jpegSizes.toList(),
            availableVideoSizes = videoSizes,
            activeArraySize = activeSize,
            hardwareLevelLabel = hwLevel,
            isProbed = isProbed,
            isLogicalMultiCam = isLogicalMultiCam,
            physicalIds = physicalIds
        )
    }

    /** Picks an optimal preview buffer size matching the selected aspect ratio for smooth framing. */
    fun pickOptimalPreviewSize(lens: DetectedLens, aspect: PhotoAspect = PhotoAspect.RATIO_4_3): Size {
        return try {
            val activeId = lens.physicalCameraId ?: lens.cameraId
            val chars = try {
                cameraManager.getCameraCharacteristics(activeId)
            } catch (_: Throwable) {
                cameraManager.getCameraCharacteristics(lens.cameraId)
            }
            val map = safeCharGet(chars, CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: return Size(1440, 1080)
            val sizes = map.getOutputSizes(SurfaceTexture::class.java)
                ?.filter { it.width > 0 && it.height > 0 }
                ?: return Size(1440, 1080)
            val targetAspect = aspect.landscapeRatio?.toDouble() ?: (16.0 / 9.0)
            val matched = sizes.filter { abs((it.width.toDouble() / it.height.toDouble()) - targetAspect) < 0.06 }
            val pool = matched.ifEmpty { sizes }
            pool.filter { it.width in 1080..1920 }.maxByOrNull { it.width * it.height }
                ?: pool.minByOrNull { abs(it.width - 1440) }
                ?: Size(1440, 1080)
        } catch (_: Throwable) {
            Size(1440, 1080)
        }
    }

    /** Returns actual JPEG resolutions supported by this lens matching the chosen aspect ratio. */
    fun photoSizesForAspect(lens: DetectedLens, aspect: PhotoAspect): List<Size> =
        companionPhotoSizesForAspect(lens, aspect)

    /** Picks the active JPEG capture size from user preference or highest supported size for aspect. */
    fun pickPhotoCaptureSize(lens: DetectedLens, aspect: PhotoAspect, preferredKey: String?): Size {
        val pool = companionPhotoSizesForAspect(lens, aspect)
        if (preferredKey != null) {
            pool.firstOrNull { "${it.width}x${it.height}" == preferredKey }?.let { return it }
        }
        return pool.firstOrNull() ?: lens.maxStillSize
    }

    /** Checks if a Video preset size is genuinely supported by this lens's MediaRecorder outputs. */
    fun isVideoPresetSupported(lens: DetectedLens, preset: OpenGatePreset): Boolean {
        val sizes = lens.availableVideoSizes
        if (sizes.isEmpty()) return preset.outputWidth <= lens.maxOpenGateSize.width + 160
        val targetAspect = if (preset.isOpenGate) 4.0 / 3.0 else 16.0 / 9.0
        val matching = sizes.filter {
            it.width > 0 && it.height > 0 &&
                abs((it.width.toDouble() / it.height.toDouble()) - targetAspect) < 0.08
        }
        if (matching.isEmpty()) return false
        return matching.any { it.width >= preset.outputWidth - 120 }
    }

    @SuppressLint("MissingPermission")
    fun openLens(
        lens: DetectedLens,
        mode: ReframeMode,
        previewSurface: Surface,
        exposure: ManualExposureState,
        retryAttempt: Int = 0,
        onReady: (Size) -> Unit,
        onError: (String) -> Unit
    ) {
        if (retryAttempt == 0) {
            closeCamera()
        }
        startThread()
        val gen = sessionGeneration
        currentPreviewSurface = previewSurface
        currentLens = lens

        val activeId = lens.physicalCameraId ?: lens.cameraId
        val chars = try {
            cameraManager.getCameraCharacteristics(activeId)
        } catch (_: Exception) {
            try {
                cameraManager.getCameraCharacteristics(lens.cameraId)
            } catch (e: Exception) {
                onError("Lens unavailable: ${e.message}")
                return
            }
        }

        characteristics = chars
        currentActiveRect = safeCharGet(chars, CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        activeArraySize = lens.activeArraySize
        isoRange = safeCharGet(chars, CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(50, 6400)
        evRange = safeCharGet(chars, CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0)
        val rawStep = safeCharGet(chars, CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: (1f / 3f)
        evStep = if (rawStep > 0.001f) rawStep else (1f / 3f)
        minFocusDistance = safeCharGet(chars, CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        maxToneMapCurvePoints = (safeCharGet(chars, CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS) ?: 32).coerceIn(16, 64)

        val optimalPreview = pickOptimalPreviewSize(lens, exposure.photoAspect)

        try {
            cameraManager.openCamera(
                lens.cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (gen != sessionGeneration) {
                            try { camera.close() } catch (_: Throwable) {}
                            return
                        }
                        cameraDevice = camera
                        createPreviewSession(
                            camera = camera,
                            gen = gen,
                            lens = lens,
                            mode = mode,
                            previewSurface = previewSurface,
                            previewSize = optimalPreview,
                            exposure = exposure,
                            recorderSurface = null,
                            onReady = onReady,
                            onError = onError
                        )
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (gen == sessionGeneration) {
                            cameraDevice = null
                        }
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (gen != sessionGeneration) return
                        cameraDevice = null
                        if ((error == CameraDevice.StateCallback.ERROR_CAMERA_IN_USE ||
                                error == CameraDevice.StateCallback.ERROR_CAMERA_DISABLED) &&
                            retryAttempt < 3
                        ) {
                            backgroundHandler?.postDelayed({
                                if (gen == sessionGeneration && previewSurface.isValid) {
                                    openLens(lens, mode, previewSurface, exposure, retryAttempt + 1, onReady, onError)
                                }
                            }, 350L * (retryAttempt + 1))
                        } else {
                            onError("Camera error ($error)")
                        }
                    }
                },
                backgroundHandler
            )
        } catch (e: Exception) {
            if (retryAttempt < 2) {
                backgroundHandler?.postDelayed({
                    if (gen == sessionGeneration && previewSurface.isValid) {
                        openLens(lens, mode, previewSurface, exposure, retryAttempt + 1, onReady, onError)
                    }
                }, 400L)
            } else {
                onError("Cannot open camera: ${e.message}")
            }
        }
    }

    private fun createPreviewSession(
        camera: CameraDevice,
        gen: Int,
        lens: DetectedLens,
        mode: ReframeMode,
        previewSurface: Surface,
        previewSize: Size,
        exposure: ManualExposureState,
        recorderSurface: Surface?,
        onReady: (Size) -> Unit,
        onError: (String) -> Unit
    ) {
        if (gen != sessionGeneration || !previewSurface.isValid) return
        try {
            val outputs = mutableListOf<OutputConfiguration>()
            val useHlg10 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                mode == ReframeMode.VIDEO &&
                exposure.videoProfile == VideoProfile.HLG10 &&
                lens.supportsHlg10

            val previewOut = OutputConfiguration(previewSurface).apply {
                if (lens.physicalCameraId != null) {
                    try { setPhysicalCameraId(lens.physicalCameraId) } catch (_: Throwable) {}
                }
                if (useHlg10 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    try { setDynamicRangeProfile(DynamicRangeProfiles.HLG10) } catch (_: Throwable) {}
                }
            }
            outputs.add(previewOut)

            if (recorderSurface == null) {
                jpegReader?.close()
                val captureSize = pickPhotoCaptureSize(lens, exposure.photoAspect, exposure.selectedPhotoSizeKey)
                jpegReader = ImageReader.newInstance(
                    captureSize.width.coerceAtLeast(640),
                    captureSize.height.coerceAtLeast(480),
                    ImageFormat.JPEG,
                    2
                ).apply {
                    setOnImageAvailableListener({ reader ->
                        val image = try { reader.acquireLatestImage() } catch (_: Throwable) { null }
                            ?: return@setOnImageAvailableListener
                        try {
                            val buffer = image.planes[0].buffer
                            val bytes = ByteArray(buffer.remaining())
                            buffer.get(bytes)
                            val name = MediaStorage.timestampName("REFRAME", "jpg")
                            val uri = MediaStorage.saveBytes(context, bytes, name, "image/jpeg")
                            if (uri != null) {
                                onCaptureSavedCallback?.invoke(uri, false, "Saved $name")
                            }
                        } catch (_: Throwable) {
                            // ignore save error
                        } finally {
                            image.close()
                        }
                    }, backgroundHandler)
                }
                outputs.add(OutputConfiguration(jpegReader!!.surface).apply {
                    if (lens.physicalCameraId != null) {
                        try { setPhysicalCameraId(lens.physicalCameraId) } catch (_: Throwable) {}
                    }
                })
            }

            if (recorderSurface == null && mode == ReframeMode.RAW && lens.supportsRaw) {
                val map = characteristics?.let { safeCharGet(it, CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) }
                val rawSize = try {
                    map?.getOutputSizes(ImageFormat.RAW_SENSOR)
                        ?.filter { it.width > 0 && it.height > 0 }
                        ?.maxByOrNull { it.width * it.height }
                } catch (_: Throwable) {
                    null
                }
                if (rawSize != null) {
                    rawReader?.close()
                    rawReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2).apply {
                        setOnImageAvailableListener({ reader ->
                            val image = try { reader.acquireLatestImage() } catch (_: Throwable) { null }
                                ?: return@setOnImageAvailableListener
                            pendingRawImage?.close()
                            pendingRawImage = image
                            tryFlushRawDng()
                        }, backgroundHandler)
                    }
                    outputs.add(OutputConfiguration(rawReader!!.surface).apply {
                        if (lens.physicalCameraId != null) {
                            try { setPhysicalCameraId(lens.physicalCameraId) } catch (_: Throwable) {}
                        }
                    })
                }
            }

            if (recorderSurface != null) {
                outputs.add(OutputConfiguration(recorderSurface).apply {
                    if (lens.physicalCameraId != null) {
                        try { setPhysicalCameraId(lens.physicalCameraId) } catch (_: Throwable) {}
                    }
                    if (useHlg10 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        try { setDynamicRangeProfile(DynamicRangeProfiles.HLG10) } catch (_: Throwable) {}
                    }
                })
            }

            val template = if (recorderSurface != null || mode == ReframeMode.VIDEO) {
                CameraDevice.TEMPLATE_RECORD
            } else {
                CameraDevice.TEMPLATE_PREVIEW
            }

            val builder = camera.createCaptureRequest(template).apply {
                addTarget(previewSurface)
                if (recorderSurface != null) addTarget(recorderSurface)
            }
            previewRequestBuilder = builder
            applyManualControls(builder, exposure, mode, lens)

            val sessionConfig = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                { runnable -> backgroundHandler?.post(runnable) },
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (gen != sessionGeneration) {
                            try { session.close() } catch (_: Throwable) {}
                            return
                        }
                        captureSession = session
                        try {
                            val repeatingCb = if (lens.supportsFaceDetect && lens.facing == CameraCharacteristics.LENS_FACING_FRONT) {
                                faceDetectCallback
                            } else {
                                null
                            }
                            session.setRepeatingRequest(builder.build(), repeatingCb, backgroundHandler)
                            onReady(previewSize)
                        } catch (e: Throwable) {
                            onError("Preview start failed: ${e.message}")
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (gen != sessionGeneration) return
                        onError("Session failed for ID ${lens.cameraId}")
                    }
                }
            )

            camera.createCaptureSession(sessionConfig)
        } catch (e: Throwable) {
            onError("Cannot create session: ${e.message}")
        }
    }

    private fun tryFlushRawDng() {
        val img = pendingRawImage ?: return
        val res = pendingRawCaptureResult ?: return
        val chars = characteristics ?: return
        pendingRawImage = null
        pendingRawCaptureResult = null
        try {
            val name = MediaStorage.timestampName("REFRAME_RAW", "dng")
            val uri = MediaStorage.createOutputStreamUri(context, name, "image/x-adobe-dng", isVideo = false)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    DngCreator(chars, res).use { creator ->
                        creator.writeImage(out, img)
                    }
                }
                MediaStorage.finalizePendingUri(context, uri)
                onCaptureSavedCallback?.invoke(uri, false, "Saved DNG")
            }
        } catch (_: Exception) {
            // ignore
        } finally {
            img.close()
        }
    }

    fun captureStill(
        mode: ReframeMode,
        exposure: ManualExposureState,
        physicalOrientationDeg: Int,
        onSaved: (Uri, Boolean, String) -> Unit,
        onError: (String) -> Unit
    ) {
        val camera = cameraDevice ?: return onError("Camera not ready")
        val session = captureSession ?: return onError("Session not ready")
        val lens = currentLens ?: return onError("Lens not ready")
        val wantRaw = mode == ReframeMode.RAW && lens.supportsRaw && rawReader != null
        val targetSurface = (if (wantRaw) rawReader?.surface else jpegReader?.surface)
            ?: return onError("Capture output unavailable")

        onCaptureSavedCallback = onSaved

        try {
            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(targetSurface)
                safeSet(this, CaptureRequest.JPEG_ORIENTATION, computeJpegOrientation(lens, physicalOrientationDeg))
                safeSet(this, CaptureRequest.JPEG_QUALITY, exposure.jpegQuality.coerceIn(85, 100).toByte())
            }
            // Apply exact same ISP, tone curve, WB, zoom, NR, edge, shading, distortion -> TRUE WYSIWYG!
            // In NATURAL mode, still captures get HQ noise reduction (Open Camera–style clean low-light) when supported.
            applyManualControls(builder, exposure, mode, lens, isStillCapture = true)

            session.capture(
                builder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        if (wantRaw) {
                            pendingRawCaptureResult = result
                            tryFlushRawDng()
                        }
                    }

                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: CaptureFailure
                    ) {
                        onError("Capture failed (${failure.reason})")
                    }
                },
                backgroundHandler
            )
        } catch (e: Throwable) {
            onError("Capture error: ${e.message}")
        }
    }

    fun startRecording(
        preset: OpenGatePreset,
        exposure: ManualExposureState,
        physicalOrientationDeg: Int,
        onSaved: (Uri, Boolean, String) -> Unit,
        onStarted: () -> Unit,
        onError: (String) -> Unit
    ) {
        val camera = cameraDevice ?: return onError("Camera not ready")
        val lens = currentLens ?: return onError("Lens not ready")
        val previewSurface = currentPreviewSurface ?: return onError("Preview unavailable")
        onCaptureSavedCallback = onSaved

        val videoSize = pickSupportedVideoSize(lens, preset)
        val outFile = MediaStorage.createTempVideoFile(context)
        tempVideoFile = outFile

        val recordAudio = exposure.audioEnabled && ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val targetBitrateBps = exposure.videoBitrateMbps.coerceIn(10, 200) * 1_000_000

        try {
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder.apply {
                if (recordAudio) {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                }
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(outFile.absolutePath)
                setVideoEncodingBitRate(targetBitrateBps)
                setVideoFrameRate(exposure.fps.coerceIn(24, 60))
                setVideoSize(videoSize.width, videoSize.height)
                setVideoEncoder(MediaRecorder.VideoEncoder.HEVC)
                if (recordAudio) {
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioEncodingBitRate(192_000)
                    setAudioSamplingRate(48_000)
                }
                setOrientationHint(computeJpegOrientation(lens, physicalOrientationDeg))
                prepare()
            }
            mediaRecorder = recorder
            createPreviewSession(
                camera = camera,
                gen = sessionGeneration,
                lens = lens,
                mode = ReframeMode.VIDEO,
                previewSurface = previewSurface,
                previewSize = pickOptimalPreviewSize(lens, if (preset.isOpenGate) PhotoAspect.RATIO_4_3 else PhotoAspect.RATIO_16_9),
                exposure = exposure,
                recorderSurface = recorder.surface,
                onReady = {
                    try {
                        recorder.start()
                        isRecordingVideo = true
                        onStarted()
                    } catch (e: Exception) {
                        onError("Record start failed: ${e.message}")
                    }
                },
                onError = onError
            )
        } catch (e: Exception) {
            onError("Recorder setup failed: ${e.message}")
        }
    }

    fun stopRecording(
        exposure: ManualExposureState,
        mode: ReframeMode,
        onSaved: (Uri, Boolean, String) -> Unit
    ) {
        val recorder = mediaRecorder
        mediaRecorder = null
        val file = tempVideoFile
        tempVideoFile = null
        if (isRecordingVideo && recorder != null) {
            isRecordingVideo = false
            try {
                recorder.stop()
            } catch (_: Exception) {
                // ignore short clip stop
            }
            try {
                recorder.release()
            } catch (_: Exception) {
                // ignore
            }
            if (file != null) {
                val uri = MediaStorage.moveTempVideoToGallery(context, file)
                if (uri != null) onSaved(uri, true, "Saved clip")
            }
        }
        val camera = cameraDevice ?: return
        val lens = currentLens ?: return
        val previewSurface = currentPreviewSurface ?: return
        createPreviewSession(
            camera = camera,
            gen = sessionGeneration,
            lens = lens,
            mode = mode,
            previewSurface = previewSurface,
            previewSize = pickOptimalPreviewSize(lens, exposure.photoAspect),
            exposure = exposure,
            recorderSurface = null,
            onReady = {},
            onError = {}
        )
    }

    private fun pickSupportedVideoSize(lens: DetectedLens, preset: OpenGatePreset): Size {
        val sizes = lens.availableVideoSizes.ifEmpty {
            val map = characteristics?.let { safeCharGet(it, CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) }
            try {
                map?.getOutputSizes(MediaRecorder::class.java)?.toList() ?: emptyList()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        if (sizes.isEmpty()) return Size(preset.outputWidth, preset.outputHeight)
        val targetAspect = if (preset.isOpenGate) 4.0 / 3.0 else 16.0 / 9.0
        val matchingAspect = sizes.filter { s ->
            s.width > 0 && s.height > 0 &&
                abs((s.width.toDouble() / s.height.toDouble()) - targetAspect) < 0.08
        }.ifEmpty { sizes.filter { it.width > 0 && it.height > 0 } }.ifEmpty { listOf(Size(1920, 1440)) }

        return matchingAspect
            .filter { it.width <= preset.outputWidth + 64 }
            .maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: matchingAspect.minByOrNull { abs(it.width - preset.outputWidth) }
            ?: Size(1920, 1440)
    }

    /**
     * Official Android Camera2 formula for OrientationEventListener physical rotation (0, 90, 180, 270):
     *   Back camera:  (sensorOrientation + roundedDeviceOrientation) % 360
     *   Front camera: (sensorOrientation - roundedDeviceOrientation + 360) % 360
     */
    private fun computeJpegOrientation(lens: DetectedLens, physicalOrientationDeg: Int): Int {
        val rounded = (((physicalOrientationDeg % 360) + 360) % 360 + 45) / 90 * 90 % 360
        return if (lens.facing == CameraCharacteristics.LENS_FACING_FRONT) {
            (lens.sensorOrientation - rounded + 360) % 360
        } else {
            (lens.sensorOrientation + rounded) % 360
        }
    }

    fun triggerTapFocus(
        normX: Float,
        normY: Float,
        lock: Boolean,
        exposure: ManualExposureState,
        mode: ReframeMode,
        lens: DetectedLens
    ) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        val rect = currentActiveRect ?: return
        if (rect.width() <= 0 || rect.height() <= 0) return

        val cx = (normX.coerceIn(0.06f, 0.94f) * rect.width()).toInt()
        val cy = (normY.coerceIn(0.06f, 0.94f) * rect.height()).toInt()
        // Balanced 10% metering box avoids wild exposure jumps from tiny highlights/shadows
        val half = (minOf(rect.width(), rect.height()) * 0.10f).toInt().coerceAtLeast(1)
        val meterRect = Rect(
            (cx - half).coerceAtLeast(0),
            (cy - half).coerceAtLeast(0),
            (cx + half).coerceAtMost(rect.width()),
            (cy + half).coerceAtMost(rect.height())
        )
        val regions = arrayOf(MeteringRectangle(meterRect, MeteringRectangle.METERING_WEIGHT_MAX))

        val effectiveState = exposure.copy(aeLocked = lock, afLocked = lock)
        applyManualControls(builder, effectiveState, mode, lens)
        safeSet(builder, CaptureRequest.CONTROL_AF_REGIONS, regions)
        safeSet(builder, CaptureRequest.CONTROL_AE_REGIONS, regions)
        safeSet(
            builder,
            CaptureRequest.CONTROL_AF_MODE,
            if (lock) CaptureRequest.CONTROL_AF_MODE_AUTO
            else if (mode == ReframeMode.VIDEO) CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        )
        safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)

        try {
            session.capture(builder.build(), null, backgroundHandler)
            safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            // Keep AUTO AF + AE_LOCK active when long-pressed!
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (_: Throwable) {
            // ignore
        }
    }

    fun unlockFocusAndExposure(exposure: ManualExposureState, mode: ReframeMode, lens: DetectedLens) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        val unlocked = exposure.copy(aeLocked = false, afLocked = false)
        safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
        try {
            session.capture(builder.build(), null, backgroundHandler)
            safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            safeSet(builder, CaptureRequest.CONTROL_AF_REGIONS, null)
            safeSet(builder, CaptureRequest.CONTROL_AE_REGIONS, null)
            applyManualControls(builder, unlocked, mode, lens)
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (_: Throwable) {
            // ignore
        }
    }

    private val faceDetectCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            val cb = onFaceCountChanged ?: return
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastFaceReportMs < 220L) return
            val faces = try { result.get(CaptureResult.STATISTICS_FACES) } catch (_: Throwable) { null }
            val count = faces?.size ?: 0
            if (count != lastFaceCount) {
                lastFaceCount = count
                lastFaceReportMs = now
                cb(count)
            }
        }
    }

    fun updateExposure(exposure: ManualExposureState, mode: ReframeMode, lens: DetectedLens) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        applyManualControls(builder, exposure, mode, lens)
        try {
            val repeatingCb = if (lens.supportsFaceDetect && lens.facing == CameraCharacteristics.LENS_FACING_FRONT) {
                faceDetectCallback
            } else {
                null
            }
            session.setRepeatingRequest(builder.build(), repeatingCb, backgroundHandler)
        } catch (_: Throwable) {
            // ignore
        }
    }

    private fun mapNrMode(level: IspLevel): Int = when (level) {
        IspLevel.OFF -> CaptureRequest.NOISE_REDUCTION_MODE_OFF
        IspLevel.MINIMAL -> CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL
        IspLevel.FAST -> CaptureRequest.NOISE_REDUCTION_MODE_FAST
        IspLevel.HIGH_QUALITY -> CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
    }

    private fun mapEdgeMode(level: IspLevel): Int = when (level) {
        IspLevel.OFF -> CaptureRequest.EDGE_MODE_OFF
        IspLevel.MINIMAL, IspLevel.FAST -> CaptureRequest.EDGE_MODE_FAST
        IspLevel.HIGH_QUALITY -> CaptureRequest.EDGE_MODE_HIGH_QUALITY
    }

    private fun mapShadingMode(level: IspLevel): Int = when (level) {
        IspLevel.OFF -> CaptureRequest.SHADING_MODE_OFF
        IspLevel.MINIMAL, IspLevel.FAST -> CaptureRequest.SHADING_MODE_FAST
        IspLevel.HIGH_QUALITY -> CaptureRequest.SHADING_MODE_HIGH_QUALITY
    }

    private fun mapDistortionMode(level: IspLevel): Int = when (level) {
        IspLevel.OFF -> CaptureRequest.DISTORTION_CORRECTION_MODE_OFF
        IspLevel.MINIMAL, IspLevel.FAST -> CaptureRequest.DISTORTION_CORRECTION_MODE_FAST
        IspLevel.HIGH_QUALITY -> CaptureRequest.DISTORTION_CORRECTION_MODE_HIGH_QUALITY
    }

    private fun mapHotPixelMode(level: IspLevel): Int = when (level) {
        IspLevel.OFF -> CaptureRequest.HOT_PIXEL_MODE_OFF
        IspLevel.MINIMAL, IspLevel.FAST -> CaptureRequest.HOT_PIXEL_MODE_FAST
        IspLevel.HIGH_QUALITY -> CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY
    }

    private fun mapAberrationMode(level: IspLevel): Int = when (level) {
        IspLevel.OFF -> CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_OFF
        IspLevel.MINIMAL, IspLevel.FAST -> CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_FAST
        IspLevel.HIGH_QUALITY -> CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY
    }

    private fun applyIfSupported(
        builder: CaptureRequest.Builder,
        key: CaptureRequest.Key<Int>,
        desired: Int,
        supported: IntArray
    ) {
        if (supported.isEmpty()) return
        val chosen = if (desired in supported) desired else return
        try {
            builder.set(key, chosen)
        } catch (_: Exception) {
            // ignore unsupported vendor key
        }
    }

    private fun <T> safeSet(builder: CaptureRequest.Builder, key: CaptureRequest.Key<T>, value: T) {
        try {
            builder.set(key, value)
        } catch (_: Throwable) {
            // Ignore unsupported vendor key safely
        }
    }

    private fun applyManualControls(
        builder: CaptureRequest.Builder,
        state: ManualExposureState,
        mode: ReframeMode,
        lens: DetectedLens,
        isStillCapture: Boolean = false
    ) {
        val clampedZoom = state.zoomRatio.coerceIn(lens.minZoom, lens.maxZoom.coerceAtLeast(lens.minZoom))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            safeSet(builder, CaptureRequest.CONTROL_ZOOM_RATIO, clampedZoom)
        } else {
            currentActiveRect?.let { rect ->
                val z = clampedZoom.coerceAtLeast(1f)
                val cropW = (rect.width() / z).toInt().coerceAtLeast(1)
                val cropH = (rect.height() / z).toInt().coerceAtLeast(1)
                val left = (rect.width() - cropW) / 2
                val top = (rect.height() - cropH) / 2
                safeSet(
                    builder,
                    CaptureRequest.SCALER_CROP_REGION,
                    Rect(left, top, left + cropW, top + cropH)
                )
            }
        }

        if (mode == ReframeMode.VIDEO) {
            val fps = if (state.fps in lens.supportedFps) state.fps else (lens.supportedFps.firstOrNull() ?: 30)
            val availRanges = characteristics?.let {
                safeCharGet(it, CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            } ?: emptyArray()
            val chosenRange = availRanges.firstOrNull { it.lower == fps && it.upper == fps }
                ?: availRanges.firstOrNull { it.upper == fps }
                ?: availRanges.firstOrNull { fps in it.lower..it.upper }
            if (chosenRange != null) {
                safeSet(builder, CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, chosenRange)
            }
        }

        if (lens.supportsFlash) {
            when (state.flashMode) {
                2 -> {
                    safeSet(builder, CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    safeSet(builder, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                }
                1 -> {
                    safeSet(builder, CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
                    safeSet(builder, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
                else -> {
                    safeSet(builder, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
            }
        }

        if (lens.supportsManualSensor && (!state.isoAuto || !state.shutterAuto)) {
            safeSet(builder, CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_OFF_KEEP_STATE)
            safeSet(builder, CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            safeSet(
                builder,
                CaptureRequest.SENSOR_SENSITIVITY,
                state.iso.coerceIn(isoRange.lower, isoRange.upper.coerceAtLeast(isoRange.lower))
            )
            val exposureNs = if (mode == ReframeMode.VIDEO) {
                ((state.shutterAngleDeg / 360f) / state.fps.coerceAtLeast(24) * 1_000_000_000f).roundToLong()
            } else {
                (1_000_000_000.0 / state.shutterSpeedDenom.coerceAtLeast(1)).roundToLong()
            }
            safeSet(builder, CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs.coerceAtLeast(100_000L))
        } else {
            if (state.flashMode != 1) {
                safeSet(builder, CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }
            safeSet(builder, CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            if (lens.supportsEvCompensation) {
                safeSet(
                    builder,
                    CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                    state.evStepIndex.coerceIn(evRange.lower, evRange.upper.coerceAtLeast(evRange.lower))
                )
            }
            safeSet(builder, CaptureRequest.CONTROL_AE_LOCK, state.aeLocked)
        }

        // Always pin color effect OFF and scene mode DISABLED so switching lenses or zooming to 2x
        // can never inherit a stray monochrome/B&W vendor effect mode.
        applyIfSupported(builder, CaptureRequest.CONTROL_EFFECT_MODE, CameraMetadata.CONTROL_EFFECT_MODE_OFF, lens.supportedEffectModes)
        if (state.isoAuto && state.shutterAuto) {
            applyIfSupported(builder, CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_DISABLED, lens.supportedSceneModes)
        }
        applyIfSupported(builder, CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO, lens.supportedAntibandingModes)

        if (lens.supportsManualWhiteBalance && !state.wbAuto) {
            safeSet(builder, CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
            safeSet(
                builder,
                CaptureRequest.COLOR_CORRECTION_MODE,
                CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
            )
            safeSet(
                builder,
                CaptureRequest.COLOR_CORRECTION_GAINS,
                kelvinToRggb(state.kelvin, state.tint)
            )
        } else {
            safeSet(builder, CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            val ccMode = if (state.colorCorrectionMode == IspLevel.HIGH_QUALITY ||
                (isStillCapture && state.processingPreset == ProcessingPreset.NATURAL)
            ) {
                CaptureRequest.COLOR_CORRECTION_MODE_HIGH_QUALITY
            } else {
                CaptureRequest.COLOR_CORRECTION_MODE_FAST
            }
            safeSet(builder, CaptureRequest.COLOR_CORRECTION_MODE, ccMode)
        }

        when {
            lens.supportsManualFocus && state.manualFocus -> {
                safeSet(builder, CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                val diopters = (1f - state.focusDistanceNormalized.coerceIn(0f, 1f)) * minFocusDistance
                safeSet(builder, CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
            }
            state.afLocked -> {
                safeSet(builder, CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            }
            else -> {
                safeSet(
                    builder,
                    CaptureRequest.CONTROL_AF_MODE,
                    if (mode == ReframeMode.VIDEO)
                        CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                    else
                        CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                )
            }
        }

        // Enable hardware Face Detection on front camera for smart group-selfie auto-widen
        if (lens.supportsFaceDetect && lens.facing == CameraCharacteristics.LENS_FACING_FRONT) {
            safeSet(builder, CaptureRequest.STATISTICS_FACE_DETECT_MODE, lens.maxFaceDetectMode)
        } else {
            safeSet(builder, CaptureRequest.STATISTICS_FACE_DETECT_MODE, CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF)
        }

        // Clean Open Camera–style tone handling:
        // NEVER override the phone ISP's adaptive tone curve in Photo/RAW or Rec.709 Video.
        // In Video mode, apply mathematically researched Log transfer curves (LogC3 / S-Log3 / HLG)
        // anchored strictly from (0,0) to (1,1) with monotonic clamping to avoid HAL artifacts.
        val useVideoLogCurve = mode == ReframeMode.VIDEO &&
            lens.supportsToneMapCurve &&
            (state.videoProfile == VideoProfile.FLAT ||
                state.videoProfile == VideoProfile.DIRECT_LOG ||
                state.videoProfile == VideoProfile.S_LOG_STYLE ||
                (state.videoProfile == VideoProfile.HLG10 && !lens.supportsHlg10))

        if (useVideoLogCurve) {
            val curve = buildToneMapCurve(profile = state.videoProfile, maxPoints = maxToneMapCurvePoints)
            if (curve != null) {
                try {
                    builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE)
                    builder.set(CaptureRequest.TONEMAP_CURVE, curve)
                } catch (_: Throwable) {
                    // Fall back silently to native ISP tone mapping
                }
            }
        }

        // Strict hardware-gated Camera2 ISP pipeline controls (resolve against supported modes)
        // Open Camera–style clean low-light still processing: upgrade FAST NR to HQ on still capture in NATURAL mode
        val desiredNr = if (isStillCapture &&
            state.processingPreset == ProcessingPreset.NATURAL &&
            state.noiseReductionMode == IspLevel.FAST &&
            CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY in lens.supportedNrModes
        ) {
            IspLevel.HIGH_QUALITY
        } else {
            state.noiseReductionMode
        }
        val nrInt = mapNrMode(resolveSupportedIspLevel(desiredNr, lens.supportedNrModes, ::mapNrMode))
        // Keep edge sharpening OFF during Log video recording to prevent halo ringing in grading
        val desiredEdge = if (useVideoLogCurve) IspLevel.OFF else state.edgeMode
        val edgeInt = mapEdgeMode(resolveSupportedIspLevel(desiredEdge, lens.supportedEdgeModes, ::mapEdgeMode))
        val shadingInt = mapShadingMode(resolveSupportedIspLevel(state.shadingMode, lens.supportedShadingModes, ::mapShadingMode))
        val hotPixelInt = mapHotPixelMode(resolveSupportedIspLevel(state.hotPixelMode, lens.supportedHotPixelModes, ::mapHotPixelMode))
        val aberrationInt = mapAberrationMode(resolveSupportedIspLevel(state.aberrationMode, lens.supportedAberrationModes, ::mapAberrationMode))

        applyIfSupported(builder, CaptureRequest.NOISE_REDUCTION_MODE, nrInt, lens.supportedNrModes)
        applyIfSupported(builder, CaptureRequest.EDGE_MODE, edgeInt, lens.supportedEdgeModes)
        applyIfSupported(builder, CaptureRequest.SHADING_MODE, shadingInt, lens.supportedShadingModes)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val distInt = mapDistortionMode(resolveSupportedIspLevel(state.distortionMode, lens.supportedDistortionModes, ::mapDistortionMode))
            applyIfSupported(builder, CaptureRequest.DISTORTION_CORRECTION_MODE, distInt, lens.supportedDistortionModes)
        }
        applyIfSupported(builder, CaptureRequest.HOT_PIXEL_MODE, hotPixelInt, lens.supportedHotPixelModes)
        applyIfSupported(builder, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, aberrationInt, lens.supportedAberrationModes)

        if (lens.supportsOis) {
            safeSet(
                builder,
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (state.oisEnabled) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
                else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF
            )
        }
    }

    /**
     * Generates hardware-safe, strictly monotonic cinema transfer curves anchored at (0,0)->(1,1).
     * Samples are denser in the shadows (t^1.65) to prevent banding in the toe region.
     */
    private fun buildToneMapCurve(profile: VideoProfile, maxPoints: Int): TonemapCurve? {
        val count = maxPoints.coerceIn(16, 48)
        val points = FloatArray(count * 2)
        var prevY = 0f

        // Precompute normalization endpoints so every curve cleanly spans [0.0, 1.0]
        val rawEval: (Float) -> Float = { x ->
            when (profile) {
                VideoProfile.FLAT -> {
                    // Gentle filmic power curve with soft linear shadow toe (avoids milky gray blacks)
                    if (x < 0.025f) x * 2.1f else (0.0525f + 0.9475f * ((x - 0.025f) / 0.975f).pow(0.76f))
                }
                VideoProfile.DIRECT_LOG -> {
                    // Exact ARRI LogC3 (EI 800) C0-continuous linear toe + base-10 log segment
                    val cut = 0.010591f
                    if (x <= cut) {
                        5.367655f * x + 0.092809f
                    } else {
                        0.247190f * kotlin.math.log10(5.555556f * x + 0.052272f) + 0.385537f
                    }
                }
                VideoProfile.S_LOG_STYLE -> {
                    // Exact Sony S-Log3 C0-continuous linear toe + wide-latitude log segment
                    val cut = 0.01125f
                    if (x < cut) {
                        (x * (171.210295f - 95f) / 0.01125f + 95f) / 1023f
                    } else {
                        (420f + kotlin.math.log10((x + 0.01f) / 0.19f) * 261.5f) / 1023f
                    }
                }
                VideoProfile.HLG10 -> {
                    // Rec.2100 HLG OETF fallback for devices without native 10-bit HLG stream
                    val a = 0.17883277f
                    val b = 0.28466892f
                    val c = 0.55991073f
                    if (x <= 1f / 12f) sqrt(3f * x) else (a * ln((12f * x - b).coerceAtLeast(1e-4f)) + c)
                }
                else -> x
            }
        }

        val y0 = rawEval(0f)
        val y1 = rawEval(1f)
        val denom = (y1 - y0).coerceAtLeast(0.001f)

        for (i in 0 until count) {
            val t = i.toFloat() / (count - 1).toFloat()
            val x = when (i) {
                0 -> 0f
                count - 1 -> 1f
                else -> t.pow(1.65f)
            }
            val normY = ((rawEval(x) - y0) / denom).coerceIn(0f, 1f)
            val y = when (i) {
                0 -> 0f
                count - 1 -> 1f
                else -> normY.coerceAtLeast(prevY).coerceIn(0f, 1f)
            }
            prevY = y
            points[i * 2] = x
            points[i * 2 + 1] = y
        }
        return try {
            TonemapCurve(points, points, points)
        } catch (_: Exception) {
            null
        }
    }

    private fun kelvinToRggb(kelvin: Int, tint: Int): RggbChannelVector {
        val k = (kelvin.coerceIn(2500, 9000) - 5200f) / 3800f
        val rGain = (1.65f * 2f.pow(k * 0.45f)).coerceIn(0.8f, 3.2f)
        val bGain = (1.65f * 2f.pow(-k * 0.55f)).coerceIn(0.8f, 3.2f)
        val gShift = 1.0f - (tint / 200f)
        return RggbChannelVector(rGain, gShift, gShift, bGain)
    }

    companion object {
        fun companionPhotoSizesForAspect(lens: DetectedLens, aspect: PhotoAspect): List<Size> {
            val all = lens.availablePhotoSizes.ifEmpty { listOf(lens.maxStillSize) }
            val filtered = when (aspect) {
                PhotoAspect.RATIO_FULL -> all
                PhotoAspect.RATIO_4_3 -> all.filter { abs((it.width.toDouble() / it.height.toDouble()) - (4.0 / 3.0)) < 0.06 }
                PhotoAspect.RATIO_16_9 -> all.filter { abs((it.width.toDouble() / it.height.toDouble()) - (16.0 / 9.0)) < 0.06 }
                PhotoAspect.RATIO_1_1 -> all.filter { abs((it.width.toDouble() / it.height.toDouble()) - 1.0) < 0.06 }
            }
            return filtered.ifEmpty { all }
        }

        fun resolveSupportedIspLevel(
            desired: IspLevel,
            supported: IntArray,
            mapToInt: (IspLevel) -> Int
        ): IspLevel {
            if (supported.isEmpty()) return IspLevel.OFF
            if (mapToInt(desired) in supported) return desired
            val fallbackOrder = when (desired) {
                IspLevel.HIGH_QUALITY -> listOf(IspLevel.FAST, IspLevel.MINIMAL, IspLevel.OFF)
                IspLevel.FAST -> listOf(IspLevel.HIGH_QUALITY, IspLevel.MINIMAL, IspLevel.OFF)
                IspLevel.MINIMAL -> listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY)
                IspLevel.OFF -> listOf(IspLevel.MINIMAL, IspLevel.FAST, IspLevel.HIGH_QUALITY)
            }
            return fallbackOrder.firstOrNull { mapToInt(it) in supported } ?: desired
        }

        fun resolvePresetForLens(
            preset: ProcessingPreset,
            lens: DetectedLens?,
            current: ManualExposureState
        ): ManualExposureState {
            if (lens == null) {
                return current.copy(
                    processingPreset = preset,
                    noiseReductionMode = preset.nr,
                    edgeMode = preset.edge,
                    shadingMode = preset.shading,
                    distortionMode = preset.distortion,
                    hotPixelMode = preset.hotPixel,
                    aberrationMode = preset.aberration,
                    colorCorrectionMode = preset.color
                )
            }
            return current.copy(
                processingPreset = preset,
                noiseReductionMode = resolveSupportedIspLevel(preset.nr, lens.supportedNrModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.NOISE_REDUCTION_MODE_OFF
                        IspLevel.MINIMAL -> CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
                        IspLevel.FAST -> CameraMetadata.NOISE_REDUCTION_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
                    }
                },
                edgeMode = resolveSupportedIspLevel(preset.edge, lens.supportedEdgeModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.EDGE_MODE_OFF
                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.EDGE_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.EDGE_MODE_HIGH_QUALITY
                    }
                },
                shadingMode = resolveSupportedIspLevel(preset.shading, lens.supportedShadingModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.SHADING_MODE_OFF
                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.SHADING_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.SHADING_MODE_HIGH_QUALITY
                    }
                },
                distortionMode = resolveSupportedIspLevel(preset.distortion, lens.supportedDistortionModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.DISTORTION_CORRECTION_MODE_OFF
                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.DISTORTION_CORRECTION_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY
                    }
                },
                hotPixelMode = resolveSupportedIspLevel(preset.hotPixel, lens.supportedHotPixelModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.HOT_PIXEL_MODE_OFF
                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.HOT_PIXEL_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY
                    }
                },
                aberrationMode = resolveSupportedIspLevel(preset.aberration, lens.supportedAberrationModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF
                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY
                    }
                },
                colorCorrectionMode = preset.color
            )
        }

        fun clampExposureToLens(current: ManualExposureState, lens: DetectedLens): ManualExposureState {
            return current.copy(
                noiseReductionMode = resolveSupportedIspLevel(current.noiseReductionMode, lens.supportedNrModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.NOISE_REDUCTION_MODE_OFF
                        IspLevel.MINIMAL -> CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
                        IspLevel.FAST -> CameraMetadata.NOISE_REDUCTION_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
                    }
                },
                edgeMode = resolveSupportedIspLevel(current.edgeMode, lens.supportedEdgeModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.EDGE_MODE_OFF
                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.EDGE_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.EDGE_MODE_HIGH_QUALITY
                    }
                },
                shadingMode = resolveSupportedIspLevel(current.shadingMode, lens.supportedShadingModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.SHADING_MODE_OFF
                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.SHADING_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.SHADING_MODE_HIGH_QUALITY
                    }
                },
                distortionMode = resolveSupportedIspLevel(current.distortionMode, lens.supportedDistortionModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.DISTORTION_CORRECTION_MODE_OFF
                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.DISTORTION_CORRECTION_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY
                    }
                },
                hotPixelMode = resolveSupportedIspLevel(current.hotPixelMode, lens.supportedHotPixelModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.HOT_PIXEL_MODE_OFF
                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.HOT_PIXEL_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY
                    }
                },
                aberrationMode = resolveSupportedIspLevel(current.aberrationMode, lens.supportedAberrationModes) {
                    when (it) {
                        IspLevel.OFF -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF
                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST
                        IspLevel.HIGH_QUALITY -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY
                    }
                }
            )
        }
    }
}
