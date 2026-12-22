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

enum class OpenGatePreset(
    val shortLabel: String,
    val outputWidth: Int,
    val outputHeight: Int,
    val baseBitrateMbps: Int,
    val isDownscaledFrom4K: Boolean
) {
    OG_4K("4K OG", 3840, 2880, 145, false),
    OG_32K("3.2K OG", 3200, 2400, 105, true),
    OG_28K("2.8K OG", 2816, 2112, 82, true),
    OG_2K("2K OG", 2048, 1536, 54, true),
    OG_1440("1440 OG", 1920, 1440, 42, true),
    OG_1080("1080 OG", 1440, 1080, 26, true),
    CROP_4K_169("4K 16:9", 3840, 2160, 112, false)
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
    val color: IspLevel,
    val contrast: Float,
    val shadowLift: Float
) {
    NATURAL(
        label = "Zero-ISP Raw Look",
        shortLabel = "RAW LOOK",
        description = "Disables sharpening & noise smoothing for organic sensor texture.",
        nr = IspLevel.OFF,
        edge = IspLevel.OFF,
        shading = IspLevel.OFF,
        distortion = IspLevel.OFF,
        hotPixel = IspLevel.FAST,
        aberration = IspLevel.OFF,
        color = IspLevel.HIGH_QUALITY,
        contrast = 0f,
        shadowLift = 0.08f
    ),
    BALANCED(
        label = "Balanced Daily",
        shortLabel = "DAILY",
        description = "Minimal grain cleanup, zero halos, optical shading & distortion on.",
        nr = IspLevel.MINIMAL,
        edge = IspLevel.OFF,
        shading = IspLevel.FAST,
        distortion = IspLevel.FAST,
        hotPixel = IspLevel.FAST,
        aberration = IspLevel.FAST,
        color = IspLevel.HIGH_QUALITY,
        contrast = 0.08f,
        shadowLift = 0.06f
    ),
    FILM(
        label = "Film Curve",
        shortLabel = "FILM",
        description = "Soft highlight rolloff, lifted shadows, gentle micro-contrast.",
        nr = IspLevel.MINIMAL,
        edge = IspLevel.OFF,
        shading = IspLevel.HIGH_QUALITY,
        distortion = IspLevel.FAST,
        hotPixel = IspLevel.HIGH_QUALITY,
        aberration = IspLevel.HIGH_QUALITY,
        color = IspLevel.HIGH_QUALITY,
        contrast = -0.15f,
        shadowLift = 0.24f
    ),
    CRISP(
        label = "Crisp Detail",
        shortLabel = "CRISP",
        description = "Maximum Camera2 HQ noise reduction, lens correction, and contrast.",
        nr = IspLevel.HIGH_QUALITY,
        edge = IspLevel.HIGH_QUALITY,
        shading = IspLevel.HIGH_QUALITY,
        distortion = IspLevel.HIGH_QUALITY,
        hotPixel = IspLevel.HIGH_QUALITY,
        aberration = IspLevel.HIGH_QUALITY,
        color = IspLevel.HIGH_QUALITY,
        contrast = 0.28f,
        shadowLift = 0f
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
    val supportedNrModes: IntArray,
    val supportedEdgeModes: IntArray,
    val supportedShadingModes: IntArray,
    val supportedDistortionModes: IntArray,
    val supportedHotPixelModes: IntArray,
    val supportedAberrationModes: IntArray,
    val supportedColorModes: IntArray,
    val recommendedVideoProfile: VideoProfile,
    val maxOpenGateSize: Size,
    val maxStillSize: Size,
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
    val videoProfile: VideoProfile = VideoProfile.DIRECT_LOG,
    val videoBitrateMbps: Int = 50,
    // Full Camera2 ISP & WYSIWYG Processing
    val processingPreset: ProcessingPreset = ProcessingPreset.BALANCED,
    val noiseReductionMode: IspLevel = IspLevel.MINIMAL,
    val edgeMode: IspLevel = IspLevel.OFF,
    val shadingMode: IspLevel = IspLevel.FAST,
    val distortionMode: IspLevel = IspLevel.FAST,
    val hotPixelMode: IspLevel = IspLevel.FAST,
    val aberrationMode: IspLevel = IspLevel.FAST,
    val colorCorrectionMode: IspLevel = IspLevel.HIGH_QUALITY,
    val contrast: Float = 0.08f,
    val shadowLift: Float = 0.06f,
    val jpegQuality: Int = 96,
    val wysiwygEnabled: Boolean = true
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

        val frontLenses = allFound
            .filter { it.facing == CameraCharacteristics.LENS_FACING_FRONT }
            .sortedWith(compareBy<DetectedLens> { it.isProbed }.thenBy { it.physicalCameraId != null })
            .take(1)
            .map { it.copy(opticalMult = 1f, zoomLabel = "F") }

        return labeledBack + frontLenses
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
            map?.getOutputSizes(ImageFormat.JPEG)?.filter { it.width > 0 && it.height > 0 }?.toTypedArray()
                ?: emptyArray()
        } catch (_: Throwable) {
            emptyArray()
        }
        val jpeg43 = jpegSizes.filter { s ->
            val ratio = s.width.toDouble() / s.height.toDouble()
            abs(ratio - (4.0 / 3.0)) < 0.05
        }
        val maxStill = (jpeg43.ifEmpty { jpegSizes.toList() })
            .filter { it.width <= 4096 && it.height <= 3072 }
            .maxByOrNull { it.width * it.height }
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
            supportedNrModes = nrModes,
            supportedEdgeModes = edgeModes,
            supportedShadingModes = shadingModes,
            supportedDistortionModes = distortionModes,
            supportedHotPixelModes = hotPixelModes,
            supportedAberrationModes = aberrationModes,
            supportedColorModes = colorModes,
            recommendedVideoProfile = recommendedProfile,
            maxOpenGateSize = maxOg,
            maxStillSize = maxStill,
            activeArraySize = activeSize,
            hardwareLevelLabel = hwLevel,
            isProbed = isProbed,
            isLogicalMultiCam = isLogicalMultiCam,
            physicalIds = physicalIds
        )
    }

    /** Picks a crisp 4:3 preview buffer size around 1440-1920px wide for smooth 60fps viewfinder. */
    fun pickOptimalPreviewSize(lens: DetectedLens): Size {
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
            val ratio43 = sizes.filter { abs((it.width.toDouble() / it.height.toDouble()) - (4.0 / 3.0)) < 0.04 }
            val pool = ratio43.ifEmpty { sizes }
            pool.filter { it.width in 1080..1920 }.maxByOrNull { it.width * it.height }
                ?: pool.minByOrNull { abs(it.width - 1440) }
                ?: Size(1440, 1080)
        } catch (_: Throwable) {
            Size(1440, 1080)
        }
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
        evStep = safeCharGet(chars, CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: (1f / 3f)
        minFocusDistance = safeCharGet(chars, CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f

        val optimalPreview = pickOptimalPreviewSize(lens)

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
                jpegReader = ImageReader.newInstance(
                    lens.maxStillSize.width.coerceAtLeast(640),
                    lens.maxStillSize.height.coerceAtLeast(480),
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
                            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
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
            applyManualControls(builder, exposure, mode, lens)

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
                previewSize = pickOptimalPreviewSize(lens),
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
            previewSize = pickOptimalPreviewSize(lens),
            exposure = exposure,
            recorderSurface = null,
            onReady = {},
            onError = {}
        )
    }

    private fun pickSupportedVideoSize(lens: DetectedLens, preset: OpenGatePreset): Size {
        val map = characteristics?.let { safeCharGet(it, CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) }
        val sizes = try {
            map?.getOutputSizes(MediaRecorder::class.java) ?: emptyArray()
        } catch (_: Throwable) {
            emptyArray()
        }
        if (sizes.isEmpty()) return Size(1920, 1440)
        val targetAspect = if (preset == OpenGatePreset.CROP_4K_169) 16.0 / 9.0 else 4.0 / 3.0
        val matchingAspect = sizes.filter { s ->
            s.width > 0 && s.height > 0 &&
                abs((s.width.toDouble() / s.height.toDouble()) - targetAspect) < 0.08
        }.ifEmpty { sizes.filter { it.width > 0 && it.height > 0 } }.ifEmpty { listOf(Size(1920, 1440)) }

        return matchingAspect
            .filter { it.width <= preset.outputWidth + 64 }
            .maxByOrNull { it.width * it.height }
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
        val half = (minOf(rect.width(), rect.height()) * 0.075f).toInt().coerceAtLeast(1)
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

    fun updateExposure(exposure: ManualExposureState, mode: ReframeMode, lens: DetectedLens) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        applyManualControls(builder, exposure, mode, lens)
        try {
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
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
        lens: DetectedLens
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
            val ccMode = if (state.colorCorrectionMode == IspLevel.HIGH_QUALITY) {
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

        // TRUE WYSIWYG Tone Mapping Curve: identical on preview, still capture, AND video recording!
        val hasCustomCurve = abs(state.contrast) > 0.02f || state.shadowLift > 0.02f
        val useVideoLogCurve = mode == ReframeMode.VIDEO &&
            (state.videoProfile == VideoProfile.FLAT ||
                state.videoProfile == VideoProfile.DIRECT_LOG ||
                state.videoProfile == VideoProfile.S_LOG_STYLE)
        val shouldApplyCurve = lens.supportsToneMapCurve && state.wysiwygEnabled && (useVideoLogCurve || hasCustomCurve)

        if (shouldApplyCurve) {
            val curve = buildToneMapCurve(
                profile = if (mode == ReframeMode.VIDEO) state.videoProfile else VideoProfile.STANDARD,
                contrast = state.contrast,
                shadowLift = state.shadowLift
            )
            if (curve != null) {
                try {
                    builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE)
                    builder.set(CaptureRequest.TONEMAP_CURVE, curve)
                } catch (_: Throwable) {
                    safeSet(builder, CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY)
                }
            }
        } else {
            safeSet(
                builder,
                CaptureRequest.TONEMAP_MODE,
                if (state.wysiwygEnabled) CaptureRequest.TONEMAP_MODE_HIGH_QUALITY
                else CaptureRequest.TONEMAP_MODE_FAST
            )
        }

        // Full Camera2 ISP Pipeline Controls (strictly gated by hardware capability)
        applyIfSupported(
            builder,
            CaptureRequest.NOISE_REDUCTION_MODE,
            mapNrMode(state.noiseReductionMode),
            lens.supportedNrModes
        )
        applyIfSupported(
            builder,
            CaptureRequest.EDGE_MODE,
            mapEdgeMode(state.edgeMode),
            lens.supportedEdgeModes
        )
        applyIfSupported(
            builder,
            CaptureRequest.SHADING_MODE,
            mapShadingMode(state.shadingMode),
            lens.supportedShadingModes
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            applyIfSupported(
                builder,
                CaptureRequest.DISTORTION_CORRECTION_MODE,
                mapDistortionMode(state.distortionMode),
                lens.supportedDistortionModes
            )
        }
        applyIfSupported(
            builder,
            CaptureRequest.HOT_PIXEL_MODE,
            mapHotPixelMode(state.hotPixelMode),
            lens.supportedHotPixelModes
        )
        applyIfSupported(
            builder,
            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
            mapAberrationMode(state.aberrationMode),
            lens.supportedAberrationModes
        )

        if (lens.supportsOis) {
            safeSet(
                builder,
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (state.oisEnabled) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
                else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF
            )
        }
    }

    private fun buildToneMapCurve(
        profile: VideoProfile,
        contrast: Float,
        shadowLift: Float
    ): TonemapCurve? {
        val steps = 16
        val points = FloatArray((steps + 1) * 2)
        val lift = shadowLift.coerceIn(0f, 1f) * 0.14f
        val c = contrast.coerceIn(-1f, 1f)
        for (i in 0..steps) {
            val x = i.toFloat() / steps.toFloat()
            val base = when (profile) {
                VideoProfile.FLAT -> (0.04f + 0.90f * x.pow(0.76f))
                VideoProfile.DIRECT_LOG -> (0.06f + 0.88f * (ln(1f + x * 9f) / ln(10f)))
                VideoProfile.S_LOG_STYLE -> (0.08f + 0.84f * (ln(1f + x * 18f) / ln(19f)))
                else -> x
            }
            // Apply smooth S-curve contrast around mid-gray (0.5)
            val sCurve = if (c >= 0f) {
                val p = 1f + c * 1.1f
                if (base < 0.5f) 0.5f * (2f * base).pow(p)
                else 1f - 0.5f * (2f * (1f - base)).pow(p)
            } else {
                // Negative contrast softens toward mid-gray
                base * (1f + c * 0.45f) + 0.5f * (-c * 0.45f)
            }
            // Gentle shadow toe lift
            val lifted = sCurve + lift * (1f - base).pow(2.2f)
            points[i * 2] = x
            points[i * 2 + 1] = lifted.coerceIn(0f, 1f)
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
}
