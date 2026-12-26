package app.reframe.camera.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.TonemapCurve
import android.media.ExifInterface
import android.media.ImageReader
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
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
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

enum class ReframeMode { PHOTO, RAW, VIDEO }

enum class PhotoFormat(
    val shortLabel: String,
    val label: String,
    val ext: String,
    val mimeType: String
) {
    JPEG("JPG", "JPEG", "jpg", "image/jpeg"),
    HEIC("HEIC", "HEIC (10-bit / Compact)", "heic", "image/heic"),
    PNG("PNG", "PNG (Lossless)", "png", "image/png"),
    DNG("DNG", "RAW (DNG)", "dng", "image/x-adobe-dng")
}

enum class PhotoAspect(val label: String, val landscapeRatio: Float?) {
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_1_1("1:1", 1f),
    RATIO_3_2("3:2", 3f / 2f),
    RATIO_5_4("5:4", 5f / 4f),
    RATIO_2_1("2:1", 2f),
    RATIO_SCOPE("2.39:1", 2.39f),
    RATIO_FULL("Full", null);

    /** Portrait-mode container ratio (width / height) for vertical viewfinder framing. */
    /** No sensor size has these shapes, so the JPEG is center-cropped from 4:3. */
    val needsCrop: Boolean
        get() = this == RATIO_3_2 || this == RATIO_5_4 || this == RATIO_2_1 || this == RATIO_SCOPE

    val portraitViewRatio: Float?
        get() = landscapeRatio?.let { 1f / it }
}

enum class VideoAspect(val label: String, val landscapeRatio: Float) {
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_3_2("3:2", 3f / 2f),
    RATIO_5_4("5:4", 5f / 4f),
    RATIO_1_1("1:1", 1f),
    RATIO_2_1("2:1", 2f),
    RATIO_SCOPE("2.39:1", 2.39f);

    val portraitViewRatio: Float
        get() = 1f / landscapeRatio

    fun toPhotoAspect(): PhotoAspect = when (this) {
        RATIO_4_3 -> PhotoAspect.RATIO_4_3
        RATIO_16_9 -> PhotoAspect.RATIO_16_9
        RATIO_3_2 -> PhotoAspect.RATIO_3_2
        RATIO_5_4 -> PhotoAspect.RATIO_5_4
        RATIO_1_1 -> PhotoAspect.RATIO_1_1
        RATIO_2_1 -> PhotoAspect.RATIO_2_1
        RATIO_SCOPE -> PhotoAspect.RATIO_SCOPE
    }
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
    OG_2040("2040 OG", 2040, 1536, 50, true, true),
    OG_1440("1440 OG", 1920, 1440, 42, true, true),
    OG_1600("1600 OG", 1600, 1200, 32, true, true),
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
    REC709("rec709", "Rec.709", "REC709", "Standard Rec.709 curve."),
    SRGB("srgb", "sRGB", "sRGB", "Standard sRGB curve."),
    LOG_FINE("log_fine", "Log (Fine)", "LOG1", "Slightly flatter, for gentle grading."),
    LOG_LOW("log_low", "Log (Low)", "LOG2", "Lifted shadows for light grading."),
    LOG_MEDIUM("log_medium", "Log", "LOG", "Very flat with lifted blacks, for grading."),
    LOG_STRONG("log_strong", "Log (Strong)", "LOG4", "Very flat, needs grading."),
    LOG_EXTRA("log_extra", "Log (Extra strong)", "LOG5", "Flattest; may show noise and banding."),
    GAMMA("gamma", "Gamma 2.2", "GAMMA", "Plain 2.2 gamma curve."),
    STANDARD("standard", "Standard 709", "709", "Native Rec.709 ISP curve ready to share straight away."),
    FLAT("flat", "Flat Neutral", "FLAT", "Lifted neutral curve with open shadows for light grading."),
    DIRECT_LOG("direct_log", "DirectLog", "LOG", "Balanced flat logarithmic curve tuned to match S-Log3 brightness."),
    S_LOG_STYLE("s_log", "Canon Log", "C-LOG", "Canon Log–inspired curve with lifted black floor (128/1023) & open midtones."),
    SAMSUNG_LOG("samsung_log", "Samsung Log", "S-LOG", "Official Samsung Log (2025 white paper) piecewise curve with soft shadow toe."),
    SLOG3_10BIT("slog3_10bit", "Sony S-Log3", "S-LOG3", "Official Sony S-Log3 OETF (black 95, 18% grey 420 / 1023); 8-bit."),
    HLG10("hlg10", "HLG 10-bit", "HLG10", "Official Rec.2100 HLG OETF; native 10-bit HDR on Android 13+ lenses.")
}

enum class VideoCodec(
    val id: String,
    val label: String,
    val shortLabel: String,
    val mimeType: String,
    val description: String
) {
    AUTO("auto", "Auto (Best)", "AUTO", MediaFormat.MIMETYPE_VIDEO_HEVC, "Picks HEVC when supported, otherwise H.264."),
    HEVC("hevc", "H.265 / HEVC", "HEVC", MediaFormat.MIMETYPE_VIDEO_HEVC, "High efficiency, smaller files & best for 4K / Log."),
    H264("h264", "H.264 / AVC", "H.264", MediaFormat.MIMETYPE_VIDEO_AVC, "Universal playback compatibility across editors & apps."),
    AV1("av1", "AV1", "AV1", "video/av01", "Next-gen hardware codec on supported Android 14+ chipsets."),
    MPEG4("mpeg4", "MPEG-4 SP", "MP4", "video/mp4v-es", "Legacy MP4 fallback encoder.")
}

data class DetectedVideoCodec(
    val codec: VideoCodec,
    val supported: Boolean,
    val encoderName: String?
)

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
    val supportsHeic: Boolean,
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
    val supportedTonemapModes: IntArray,
    val supportedEffectModes: IntArray,
    val supportedSceneModes: IntArray,
    val supportedAntibandingModes: IntArray,
    val recommendedVideoProfile: VideoProfile,
    val maxOpenGateSize: Size,
    val maxStillSize: Size,
    val availablePhotoSizes: List<Size>,
    val availableHeicSizes: List<Size>,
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
    val shutterSpeedDenom: Int = 60,
    val shutterAuto: Boolean = true,
    val videoShutterAsSpeed: Boolean = true, // true = 1/60s numbers, false = 180° shutter angle
    val fps: Int = 30,
    val evStepIndex: Int = 0,
    val kelvin: Int = 5200,
    val tint: Int = 0,
    val wbAuto: Boolean = true,
    val focusDistanceNormalized: Float = 0.65f,
    val manualFocus: Boolean = false,
    val aeLocked: Boolean = false,
    val afLocked: Boolean = false,
    val flashMode: Int = 0, // 0=Off, 1=Auto, 2=On, 3=Torch
    val zoomRatio: Float = 1f,
    val oisEnabled: Boolean = true,
    val audioEnabled: Boolean = true,
    val vocalClarityAudio: Boolean = false,
    val lockWbExposureOnRecord: Boolean = false,
    val videoProfile: VideoProfile = VideoProfile.STANDARD,
    val logLift: Float = 0.0f, // -0.25..+0.45 fine-tune brightness/flatness of Log curves per device
    val videoCodec: VideoCodec = VideoCodec.AUTO,
    val videoBitrateMbps: Int = 30,
    val videoAspect: VideoAspect = VideoAspect.RATIO_4_3,
    val selectedVideoSizeKey: String? = null, // explicit "WxH" native video size, null = auto from preset/aspect
    // Photo format, filename prefix, aspect ratio & chosen resolution ("WxH", null = largest supported for aspect)
    val photoFormat: PhotoFormat = PhotoFormat.JPEG,
    val filePrefix: String = "RF",
    val photoAspect: PhotoAspect = PhotoAspect.RATIO_4_3,
    val selectedPhotoSizeKey: String? = null,
    // Natural Open Camera–style Camera2 ISP processing (applies to BOTH Photo & Video; strictly capability-gated)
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
    private var heicReader: ImageReader? = null
    private var rawReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var tempVideoFile: File? = null
    private var currentActiveRect: Rect? = null
    private var currentPreviewSurface: Surface? = null
    private var currentLens: DetectedLens? = null
    @Volatile
    private var lastAutoColorTransform: ColorSpaceTransform? = null
    @Volatile
    private var pendingRawOrientation: Int = ExifInterface.ORIENTATION_NORMAL
    private var isRecordingVideo: Boolean = false
    @Volatile
    private var onSaveError: ((String) -> Unit)? = null
    @Volatile
    private var recordLock = false
    @Volatile
    private var activeMeteringRegions: Array<MeteringRectangle>? = null
    private val clearMeteringRegions: Array<MeteringRectangle> =
        arrayOf(MeteringRectangle(0, 0, 0, 0, 0))
    @Volatile
    private var availableAfModes: IntArray = IntArray(0)
    @Volatile
    private var maxAfRegions: Int = 0
    @Volatile
    private var maxAeRegions: Int = 0

    fun setRecordLock(locked: Boolean) {
        recordLock = locked
        val b = previewRequestBuilder ?: return
        safeSet(b, CaptureRequest.CONTROL_AE_LOCK, locked)
        safeSet(b, CaptureRequest.CONTROL_AWB_LOCK, locked)
        try { captureSession?.setRepeatingRequest(b.build(), repeatingCaptureCallback, backgroundHandler) } catch (_: Throwable) {}
    }

    @Volatile
    private var sessionGeneration: Int = 0
    @Volatile
    private var onCaptureSavedCallback: ((Uri, Boolean, String) -> Unit)? = null
    @Volatile
    var onFaceCountChanged: ((Int) -> Unit)? = null
    @Volatile
    var faceDetectActive: Boolean = true
    /** Faces as [left, top, right, bottom] in 0..1 of the sensor crop matching the preview shape. */
    var onFaces: ((List<FloatArray>, Int, Boolean) -> Unit)? = null
    var previewAspect: Float = 4f / 3f
    private var lastFaceBoxMs = 0L
    @Volatile
    private var lastFaceCount: Int = -1
    private var lastFaceSeenMs = 0L
    // WYSIWYG: process the saved photo the same way as the live preview
    @Volatile
    var matchPreview: Boolean = true
    @Volatile
    private var pendingCropRatio: Float? = null
    @Volatile
    private var pendingJpegQuality: Int = 96
    @Volatile
    private var pendingPhotoInfo: String = ""

    /** Adds app, phone and capture settings to a JPEG. The camera's own EXIF tags are kept. */
    private fun stampExif(source: ByteArray): ByteArray {
        if (source.size < 2 || source[0] != 0xFF.toByte() || source[1] != 0xD8.toByte()) return source
        return try {
            val temp = File.createTempFile("exif", ".jpg", context.cacheDir)
            try {
                temp.writeBytes(source)
                val exif = ExifInterface(temp.absolutePath)
                exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Reframe")
                exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
                exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
                exif.setAttribute(ExifInterface.TAG_USER_COMMENT, pendingPhotoInfo)
                exif.saveAttributes()
                temp.readBytes()
            } finally {
                temp.delete()
            }
        } catch (_: Throwable) {
            source
        }
    }

    /** Center-crops a JPEG to long:short = [ratio]. Returns the original if it cannot (HEIC, low memory). */
    private fun cropJpeg(source: ByteArray, ratio: Float?): ByteArray {
        if (ratio == null || source.size < 2 || source[0] != 0xFF.toByte() || source[1] != 0xD8.toByte()) return source
        return try {
            val full = android.graphics.BitmapFactory.decodeByteArray(source, 0, source.size) ?: return source
            val wide = full.width >= full.height
            var longSide = maxOf(full.width, full.height)
            var shortSide = minOf(full.width, full.height)
            if (longSide.toFloat() / shortSide > ratio) longSide = (shortSide * ratio).toInt()
            else shortSide = (longSide / ratio).toInt()
            val w = if (wide) longSide else shortSide
            val h = if (wide) shortSide else longSide
            val cropped = android.graphics.Bitmap.createBitmap(full, (full.width - w) / 2, (full.height - h) / 2, w, h)
            val temp = File.createTempFile("crop", ".jpg", context.cacheDir)
            try {
                temp.outputStream().use {
                    cropped.compress(
                        android.graphics.Bitmap.CompressFormat.JPEG,
                        pendingJpegQuality.coerceIn(85, 100),
                        it
                    )
                }
                // Keep rotation and shooting data, which re-encoding would otherwise drop
                val old = ExifInterface(ByteArrayInputStream(source))
                val new = ExifInterface(temp.absolutePath)
                listOf(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_MAKE,
                    ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
                    ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH
                ).forEach { tag -> old.getAttribute(tag)?.let { new.setAttribute(tag, it) } }
                new.saveAttributes()
                temp.readBytes()
            } finally {
                temp.delete()
            }
        } catch (_: Throwable) {
            source
        }
    }
    @Volatile
    private var lastFaceReportMs: Long = 0L

    fun getCurrentVideoFileSizeBytes(): Long {
        return try {
            tempVideoFile?.takeIf { it.exists() }?.length() ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }
    @Volatile
    private var lastAutoTelemetryMs: Long = 0L
    @Volatile
    var lastAutoIso: Int = 400
        private set
    @Volatile
    var lastAutoExposureNs: Long = 16_666_667L
        private set
    @Volatile
    var lastAutoFocusNormalized: Float = 0.65f
        private set
    @Volatile
    private var lastAutoAeState: Int? = null
    @Volatile
    private var maxToneMapCurvePoints: Int = 32
    @Volatile
    private var pendingRawCaptureResult: TotalCaptureResult? = null
    @Volatile
    private var pendingRawImage: android.media.Image? = null
    @Volatile
    private var pendingPhotoFormat: PhotoFormat = PhotoFormat.JPEG
    @Volatile
    private var pendingFilePrefix: String = "RF"
    @Volatile
    private var pendingLensLabel: String = "1x"
    @Volatile
    private var awaitingPrecapture: Boolean = false
    @Volatile
    private var precaptureTimeoutRunnable: Runnable? = null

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
    var exposureTimeRange: Range<Long> = Range(100_000L, 1_000_000_000L)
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
        // Color matrices are sensor-specific, so never carry one over to another lens
        lastAutoColorTransform = null
        activeMeteringRegions = null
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
        precaptureTimeoutRunnable?.let { backgroundHandler?.removeCallbacks(it) }
        precaptureTimeoutRunnable = null
        awaitingPrecapture = false
        jpegReader?.close()
        jpegReader = null
        heicReader?.close()
        heicReader = null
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

        val probeCandidates = listOf(
            "0", "1", "2", "3", "4", "5", "6", "7", "8",
            "20", "21", "22", "23", "24", "25", "26",
            "100", "101", "102", "103", "104"
        )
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
                        isProbed = isProbed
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

        // Determine main back lens (19..34mm eq, strongly preferring official standalone AF sensors with highest resolution)
        val mainBack = backCandidates
            .filter { it.eq35mm in 19..34 }
            .sortedWith(
                compareBy<DetectedLens> { it.physicalCameraId != null }
                    .thenBy { it.isProbed }
                    .thenByDescending { it.supportsManualFocus }
                    .thenByDescending { it.supportsRaw }
                    .thenByDescending { it.availableVideoSizes.size }
                    .thenByDescending { it.maxOpenGateSize.width * it.maxOpenGateSize.height }
            )
            .firstOrNull()
            ?: backCandidates
                .sortedWith(
                    compareByDescending<DetectedLens> { it.supportsManualFocus }
                        .thenByDescending { it.supportsRaw }
                        .thenBy { abs(it.eq35mm - 25) }
                )
                .firstOrNull()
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

        // Prefer standalone AF camera IDs over physical sub-cameras and fixed-focus macro IDs
        // (fixes Redmi Note 12 4G ID 4:2 session failures AND ID 3 24mm FF macro hijacking 1x/2x/5x from ID 0 AF main!)
        val orderedBack = backCandidates.sortedWith(
            compareBy<DetectedLens> { it.physicalCameraId != null }
                .thenBy { it.isProbed }
                .thenByDescending { it.supportsManualFocus }
                .thenByDescending { it.minZoom < 0.8f }
                .thenByDescending { it.supportsRaw }
                .thenByDescending { it.availableVideoSizes.size }
                .thenByDescending { it.maxOpenGateSize.width * it.maxOpenGateSize.height }
        )

        val uniqueBack = mutableListOf<DetectedLens>()
        val hasAfMainRange = orderedBack.any { it.eq35mm in 19..34 && it.supportsManualFocus }
        for (lens in orderedBack) {
            // Skip tiny unusable depth/IR sensors or fixed-focus macro lenses competing with AF main
            if (lens.activeArraySize.width < 640 || lens.activeArraySize.height < 480) continue
            if (hasAfMainRange && !lens.supportsManualFocus && lens.eq35mm in 19..34 && lens.minZoom >= 0.85f) {
                continue
            }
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
                compareBy<DetectedLens> { it.physicalCameraId != null }
                    .thenBy { it.isProbed }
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
        val mainFrontEq = ((uniqueFront.firstOrNull { !it.isProbed } ?: uniqueFront.maxByOrNull { it.eq35mm })?.eq35mm ?: 24).toFloat().coerceAtLeast(16f)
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
            supportsToneMapCurve -> VideoProfile.LOG_MEDIUM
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
        val heicSizes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                map?.getOutputSizes(ImageFormat.HEIC)
                    ?.filter { it.width >= 640 && it.height >= 480 }
                    ?.distinctBy { "${it.width}x${it.height}" }
                    ?.sortedByDescending { it.width.toLong() * it.height.toLong() }
                    ?.toList()
                    ?: emptyList()
            } catch (_: Throwable) {
                emptyList()
            }
        } else {
            emptyList()
        }
        val supportsHeic = heicSizes.isNotEmpty()
        // Merge MediaRecorder outputs with compatible even-dimension SurfaceTexture sizes (up to 4K)
        // so HAL-omitted Open Gate resolutions like 2040x1536 / 2048x1536 / 3:2 / 1:1 / 2:1 are selectable.
        val videoSizes = try {
            val recorderList = map?.getOutputSizes(MediaRecorder::class.java)
                ?.filter { it.width >= 640 && it.height >= 480 && (it.width % 2 == 0) && (it.height % 2 == 0) }
                ?: emptyList()
            val surfaceList = previewSizes
                .filter {
                    it.width in 640..4096 && it.height in 480..3072 &&
                        (it.width % 2 == 0) && (it.height % 2 == 0)
                }
            (recorderList + surfaceList)
                .distinctBy { "${it.width}x${it.height}" }
                .sortedByDescending { it.width.toLong() * it.height.toLong() }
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
            supportsHeic = supportsHeic,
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
            supportedTonemapModes = toneMapModes,
            supportedEffectModes = effectModes,
            supportedSceneModes = sceneModes,
            supportedAntibandingModes = antibandingModes,
            recommendedVideoProfile = recommendedProfile,
            maxOpenGateSize = maxOg,
            maxStillSize = maxStill,
            availablePhotoSizes = jpegSizes.toList(),
            availableHeicSizes = heicSizes,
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
        val targetAspect = if (aspect.needsCrop) 4.0 / 3.0 else aspect.landscapeRatio?.toDouble() ?: (16.0 / 9.0)
        return pickOptimalPreviewSizeForRatio(lens, targetAspect)
    }

    /** Picks an optimal preview buffer size matching an arbitrary landscape width/height ratio. */
    fun pickOptimalPreviewSizeForRatio(lens: DetectedLens, targetAspect: Double): Size {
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
            val matched = sizes.filter { abs((it.width.toDouble() / it.height.toDouble()) - targetAspect) < 0.06 }
            val pool = matched.ifEmpty {
                // Closest aspect match fallback (never falls back to wildly wrong aspect if close option exists)
                val bestRatio = sizes.minByOrNull { abs((it.width.toDouble() / it.height.toDouble()) - targetAspect) }
                if (bestRatio != null) {
                    val br = bestRatio.width.toDouble() / bestRatio.height.toDouble()
                    sizes.filter { abs((it.width.toDouble() / it.height.toDouble()) - br) < 0.05 }
                } else sizes
            }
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

    /** Picks the active JPEG/HEIC capture size from user preference or highest supported size for aspect. */
    fun pickPhotoCaptureSize(
        lens: DetectedLens,
        aspect: PhotoAspect,
        preferredKey: String?,
        forHeic: Boolean = false
    ): Size {
        val pool = if (forHeic && lens.availableHeicSizes.isNotEmpty()) {
            filterSizesForAspect(lens.availableHeicSizes, aspect)
        } else {
            companionPhotoSizesForAspect(lens, aspect)
        }
        if (preferredKey != null) {
            pool.firstOrNull { "${it.width}x${it.height}" == preferredKey }?.let { return it }
        }
        return pool.firstOrNull() ?: lens.maxStillSize
    }

    @SuppressLint("MissingPermission")
    private val brokenRoutes = mutableSetOf<String>()
    private fun route(lens: DetectedLens): DetectedLens {
        val physical = lens.physicalCameraId
        return if (physical != null && lens.key in brokenRoutes) {
            lens.copy(cameraId = physical, physicalCameraId = null)
        } else lens
    }

    fun openLens(
        lens: DetectedLens,
        mode: ReframeMode,
        previewSurface: Surface,
        exposure: ManualExposureState,
        activeAspect: PhotoAspect = if (mode == ReframeMode.RAW || exposure.photoFormat == PhotoFormat.DNG) {
            PhotoAspect.RATIO_4_3
        } else {
            exposure.photoAspect
        },
        retryAttempt: Int = 0,
        onReady: (Size) -> Unit,
        onError: (String) -> Unit
    ) {
        @Suppress("NAME_SHADOWING")
        val lens = route(lens)
        val reportError = onError
        @Suppress("NAME_SHADOWING")
        val onError: (String) -> Unit = { message ->
            if (lens.physicalCameraId != null && message.startsWith("Session failed") && brokenRoutes.add(lens.key)) {
                openLens(lens, mode, previewSurface, exposure, activeAspect, 0, onReady, reportError)
            } else {
                reportError(message)
            }
        }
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
        exposureTimeRange = safeCharGet(chars, CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?: Range(100_000L, 1_000_000_000L)
        evRange = safeCharGet(chars, CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0)
        val rawStep = safeCharGet(chars, CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: (1f / 3f)
        evStep = if (rawStep > 0.001f) rawStep else (1f / 3f)
        minFocusDistance = safeCharGet(chars, CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        availableAfModes = safeCharGet(chars, CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
        maxAfRegions = safeCharGet(chars, CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
        activeMeteringRegions = null
        maxAeRegions = safeCharGet(chars, CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
        maxToneMapCurvePoints = (safeCharGet(chars, CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS) ?: 32).coerceIn(16, 64)

        val optimalPreview = pickOptimalPreviewSize(lens, activeAspect)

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
                                    openLens(lens, mode, previewSurface, exposure, activeAspect, retryAttempt + 1, onReady, onError)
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
                        openLens(lens, mode, previewSurface, exposure, activeAspect, retryAttempt + 1, onReady, onError)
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

            val wantRawOutput = recorderSurface == null && lens.supportsRaw &&
                (mode == ReframeMode.RAW || exposure.photoFormat == PhotoFormat.DNG)
            val wantHeicOutput = recorderSurface == null && !wantRawOutput &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                exposure.photoFormat == PhotoFormat.HEIC &&
                lens.supportsHeic

            pendingPhotoFormat = exposure.photoFormat
            pendingFilePrefix = exposure.filePrefix
            pendingLensLabel = lens.zoomLabel

            if (recorderSurface == null) {
                jpegReader?.close()
                jpegReader = null
                heicReader?.close()
                heicReader = null

                if (wantHeicOutput && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val heicSize = pickPhotoCaptureSize(
                        lens = lens,
                        aspect = exposure.photoAspect,
                        preferredKey = exposure.selectedPhotoSizeKey,
                        forHeic = true
                    )
                    heicReader = ImageReader.newInstance(
                        heicSize.width.coerceAtLeast(640),
                        heicSize.height.coerceAtLeast(480),
                        ImageFormat.HEIC,
                        2
                    ).apply {
                        setOnImageAvailableListener({ reader ->
                            val image = try { reader.acquireLatestImage() } catch (_: Throwable) { null }
                                ?: return@setOnImageAvailableListener
                            try {
                                val buffer = image.planes[0].buffer
                                val full = ByteArray(buffer.remaining())
                                buffer.get(full)
                                val bytes = stampExif(cropJpeg(full, pendingCropRatio))
                                val name = MediaStorage.photoFileName(pendingFilePrefix, pendingLensLabel, "heic")
                                val uri = MediaStorage.saveBytes(context, bytes, name, "image/heic")
                                        .also { if (it == null) onSaveError?.invoke("Photo not saved. Check free storage.") }
                                if (uri != null) {
                                    val sizeTag = MediaStorage.formatBytesMb(bytes.size.toLong())
                                    onCaptureSavedCallback?.invoke(uri, false, "Saved HEIC · $sizeTag")
                                }
                            } catch (_: Throwable) {
                                onSaveError?.invoke("Photo not saved. Check free storage.")
                            } finally {
                                image.close()
                            }
                        }, backgroundHandler)
                    }
                    outputs.add(OutputConfiguration(heicReader!!.surface).apply {
                        if (lens.physicalCameraId != null) {
                            try { setPhysicalCameraId(lens.physicalCameraId) } catch (_: Throwable) {}
                        }
                    })
                } else {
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
                                val full = ByteArray(buffer.remaining())
                                buffer.get(full)
                                val bytes = stampExif(cropJpeg(full, pendingCropRatio))
                                if (pendingPhotoFormat == PhotoFormat.PNG) {
                                    val exifRot = try {
                                        val exif = ExifInterface(ByteArrayInputStream(bytes))
                                        when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                                            ExifInterface.ORIENTATION_ROTATE_90 -> 90
                                            ExifInterface.ORIENTATION_ROTATE_180 -> 180
                                            ExifInterface.ORIENTATION_ROTATE_270 -> 270
                                            else -> 0
                                        }
                                    } catch (_: Throwable) {
                                        0
                                    }
                                    val pngBytes = MediaStorage.transcodeJpegToPng(bytes, exifRot)
                                    if (pngBytes != null) {
                                        val name = MediaStorage.photoFileName(pendingFilePrefix, pendingLensLabel, "png")
                                        val uri = MediaStorage.saveBytes(context, pngBytes, name, "image/png")
                                        .also { if (it == null) onSaveError?.invoke("Photo not saved. Check free storage.") }
                                        if (uri != null) {
                                            val sizeTag = MediaStorage.formatBytesMb(pngBytes.size.toLong())
                                            onCaptureSavedCallback?.invoke(uri, false, "Saved PNG · $sizeTag")
                                        }
                                    } else {
                                        val name = MediaStorage.photoFileName(pendingFilePrefix, pendingLensLabel, "jpg")
                                        val uri = MediaStorage.saveBytes(context, bytes, name, "image/jpeg")
                                        .also { if (it == null) onSaveError?.invoke("Photo not saved. Check free storage.") }
                                        if (uri != null) {
                                            val sizeTag = MediaStorage.formatBytesMb(bytes.size.toLong())
                                            onCaptureSavedCallback?.invoke(uri, false, "Saved JPG · $sizeTag")
                                        }
                                    }
                                } else {
                                    val name = MediaStorage.photoFileName(pendingFilePrefix, pendingLensLabel, "jpg")
                                    val uri = MediaStorage.saveBytes(context, bytes, name, "image/jpeg")
                                        .also { if (it == null) onSaveError?.invoke("Photo not saved. Check free storage.") }
                                    if (uri != null) {
                                        val sizeTag = MediaStorage.formatBytesMb(bytes.size.toLong())
                                        onCaptureSavedCallback?.invoke(uri, false, "Saved JPG · $sizeTag")
                                    }
                                }
                            } catch (_: Throwable) {
                                onSaveError?.invoke("Photo not saved. Check free storage.")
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
            }

            if (wantRawOutput) {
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
            applyManualControls(
                builder = builder,
                state = exposure,
                mode = mode,
                lens = lens,
                isVideoRecording = recorderSurface != null
            )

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
                            session.setRepeatingRequest(builder.build(), repeatingCaptureCallback, backgroundHandler)
                            resetContinuousAf(exposure, mode, lens)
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
            val name = MediaStorage.photoFileName(pendingFilePrefix, pendingLensLabel, "dng")
            val uri = MediaStorage.createOutputStreamUri(context, name, "image/x-adobe-dng", isVideo = false)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    DngCreator(chars, res).use { creator ->
                        creator.setOrientation(pendingRawOrientation)
                        creator.setDescription(pendingPhotoInfo)
                        creator.writeImage(out, img)
                    }
                }
                MediaStorage.finalizePendingUri(context, uri)
                val sizeBytes = try {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
                } catch (_: Throwable) {
                    0L
                }
                val msg = if (sizeBytes > 0L) "Saved RAW DNG · ${MediaStorage.formatBytesMb(sizeBytes)}" else "Saved $name"
                onCaptureSavedCallback?.invoke(uri, false, msg)
            }
        } catch (_: Exception) {
            onSaveError?.invoke("RAW not saved. Check free storage.")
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

        val wantRaw = (mode == ReframeMode.RAW || exposure.photoFormat == PhotoFormat.DNG) &&
            lens.supportsRaw && rawReader != null
        val wantHeic = !wantRaw && exposure.photoFormat == PhotoFormat.HEIC &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            lens.supportsHeic && heicReader != null
        val targetSurface = when {
            wantRaw -> rawReader?.surface
            wantHeic -> heicReader?.surface
            else -> jpegReader?.surface
        } ?: return onError("Capture output unavailable")

        pendingPhotoFormat = exposure.photoFormat
        pendingFilePrefix = exposure.filePrefix
        pendingLensLabel = lens.zoomLabel
        pendingRawOrientation = when (computeJpegOrientation(lens, physicalOrientationDeg)) {
            90 -> ExifInterface.ORIENTATION_ROTATE_90
            180 -> ExifInterface.ORIENTATION_ROTATE_180
            270 -> ExifInterface.ORIENTATION_ROTATE_270
            else -> ExifInterface.ORIENTATION_NORMAL
        }
        onCaptureSavedCallback = onSaved
        val appVersion = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        } catch (_: Throwable) {
            "?"
        }
        val effectiveAspect = if (wantRaw) PhotoAspect.RATIO_4_3 else exposure.photoAspect
        pendingJpegQuality = exposure.jpegQuality.coerceIn(85, 100)
        pendingPhotoInfo = "Reframe $appVersion; ${Build.MANUFACTURER} ${Build.MODEL}; Android ${Build.VERSION.RELEASE}; " +
            "camera=${lens.cameraId}/${lens.physicalCameraId ?: "-"}; lens=${lens.zoomLabel} ${lens.eq35mm}mm; " +
            "zoom=${exposure.zoomRatio}; aspect=${effectiveAspect.label}; evStep=${exposure.evStepIndex}; " +
            "isoAuto=${exposure.isoAuto}; shutterAuto=${exposure.shutterAuto}; " +
            "nr=${exposure.noiseReductionMode}; edge=${exposure.edgeMode}; shading=${exposure.shadingMode}; " +
            "dist=${exposure.distortionMode}; hp=${exposure.hotPixelMode}; ab=${exposure.aberrationMode}; " +
            "cc=${exposure.colorCorrectionMode}; wysiwyg=$matchPreview; q=$pendingJpegQuality; manualFocus=${exposure.manualFocus}"
        pendingCropRatio = if (wantRaw) null else exposure.photoAspect.takeIf { it.needsCrop }?.landscapeRatio
        onSaveError = onError

        val executeStillCapture: (Boolean) -> Unit = { forceMainFlash ->
            try {
                val genAtCapture = sessionGeneration
                val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(targetSurface)
                    if (!wantRaw) {
                        safeSet(this, CaptureRequest.JPEG_ORIENTATION, computeJpegOrientation(lens, physicalOrientationDeg))
                        safeSet(this, CaptureRequest.JPEG_QUALITY, pendingJpegQuality.toByte())
                    }
                }
                // Apply exact same ISP, tone curve, WB, zoom, NR, edge, shading, distortion -> TRUE WYSIWYG!
                applyManualControls(builder, exposure, mode, lens, isStillCapture = true, forceFlashOn = forceMainFlash)
                if (wantRaw) {
                    // Lets DngCreator embed a fresh vignetting / corner color-cast correction map
                    safeSet(builder, CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE,
                        CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON)
                }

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
                            if (lens.facing == CameraCharacteristics.LENS_FACING_BACK &&
                                lens.supportsFlash &&
                                (exposure.flashMode == 1 || exposure.flashMode == 2)
                            ) {
                                // Brief delay lets the flash LED tail finish before canceling precapture
                                val resumeRun = Runnable {
                                    if (genAtCapture == sessionGeneration) {
                                        resetPrecaptureAndResumePreview(exposure, mode, lens)
                                    }
                                }
                                if (backgroundHandler != null) {
                                    backgroundHandler?.postDelayed(resumeRun, 120L)
                                } else {
                                    resumeRun.run()
                                }
                            }
                        }

                        override fun onCaptureFailed(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            failure: CaptureFailure
                        ) {
                            if (lens.facing == CameraCharacteristics.LENS_FACING_BACK &&
                                lens.supportsFlash &&
                                (exposure.flashMode == 1 || exposure.flashMode == 2)
                            ) {
                                resetPrecaptureAndResumePreview(exposure, mode, lens)
                            }
                            if (wantRaw) {
                                pendingRawImage?.close()
                                pendingRawImage = null
                                pendingRawCaptureResult = null
                            }
                            onError("Capture failed (${failure.reason})")
                        }
                    },
                    backgroundHandler
                )
            } catch (e: Throwable) {
                onError("Capture error: ${e.message}")
            }
        }

        // Real Camera2 AE precapture flash metering sequence for back camera AUTO (1) and ON (2).
        // Never fire on stale pre-trigger CONVERGED/FLASH_REQUIRED frames — wait for the precapture
        // request frame to actually run and settle so the flash properly illuminates the capture.
        val needsPrecaptureFlash = !wantRaw &&
            lens.facing == CameraCharacteristics.LENS_FACING_BACK &&
            lens.supportsFlash &&
            (exposure.flashMode == 1 || exposure.flashMode == 2) &&
            (exposure.isoAuto && exposure.shutterAuto)

        if (!needsPrecaptureFlash) {
            executeStillCapture(exposure.flashMode == 2 && lens.supportsFlash)
            return
        }

        val pBuilder = previewRequestBuilder
        if (pBuilder == null) {
            executeStillCapture(exposure.flashMode == 2)
            return
        }

        try {
            awaitingPrecapture = true
            val genAtStart = sessionGeneration
            val precaptureStartMs = android.os.SystemClock.elapsedRealtime()
            var sawPrecaptureState = false
            var triggerFrameNumber = -1L
            var flashRequiredSeen = exposure.flashMode == 2 ||
                lastAutoAeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED

            fun finishPrecapture(fireWithFlash: Boolean, settleMs: Long = 0L) {
                if (!awaitingPrecapture || genAtStart != sessionGeneration) return
                awaitingPrecapture = false
                precaptureTimeoutRunnable?.let { backgroundHandler?.removeCallbacks(it) }
                precaptureTimeoutRunnable = null
                if (settleMs > 0L && backgroundHandler != null) {
                    backgroundHandler?.postDelayed({
                        if (genAtStart == sessionGeneration) {
                            executeStillCapture(fireWithFlash)
                        }
                    }, settleMs)
                } else {
                    executeStillCapture(fireWithFlash)
                }
            }

            val timeoutRun = Runnable {
                finishPrecapture(flashRequiredSeen || exposure.flashMode == 2)
            }
            precaptureTimeoutRunnable = timeoutRun
            backgroundHandler?.postDelayed(timeoutRun, 1350L)

            applyManualControls(pBuilder, exposure, mode, lens)
            // Temporarily unlock AE while precapture runs so metering can adapt to the pre-flash
            safeSet(pBuilder, CaptureRequest.CONTROL_AE_LOCK, false)
            safeSet(pBuilder, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START)

            session.capture(
                pBuilder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureStarted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        timestamp: Long,
                        frameNumber: Long
                    ) {
                        if (triggerFrameNumber < 0L) {
                            triggerFrameNumber = frameNumber
                        }
                    }

                    private fun inspect(result: CaptureResult) {
                        if (!awaitingPrecapture || genAtStart != sessionGeneration) return
                        // Ignore stale in-flight frames from before the precapture request started
                        if (triggerFrameNumber >= 0L && result.frameNumber < triggerFrameNumber) return
                        val aeState = try { result.get(CaptureResult.CONTROL_AE_STATE) } catch (_: Throwable) { null }
                        val elapsedMs = android.os.SystemClock.elapsedRealtime() - precaptureStartMs
                        if (aeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED) {
                            flashRequiredSeen = true
                        }
                        when (aeState) {
                            CaptureResult.CONTROL_AE_STATE_PRECAPTURE -> {
                                sawPrecaptureState = true
                            }
                            CaptureResult.CONTROL_AE_STATE_CONVERGED,
                            CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED,
                            CaptureResult.CONTROL_AE_STATE_LOCKED -> {
                                if (sawPrecaptureState) {
                                    // Pre-flash metering completed cleanly; give LED a tiny ramp pause if firing flash
                                    finishPrecapture(flashRequiredSeen, settleMs = if (flashRequiredSeen) 45L else 0L)
                                } else if (triggerFrameNumber >= 0L && flashRequiredSeen && elapsedMs >= 320L) {
                                    // Some OEM HALs hold the pre-flash without emitting AE_STATE_PRECAPTURE
                                    finishPrecapture(true)
                                } else if (triggerFrameNumber >= 0L && !flashRequiredSeen &&
                                    aeState == CaptureResult.CONTROL_AE_STATE_CONVERGED && elapsedMs >= 200L
                                ) {
                                    // Bright scene confirmed after trigger started — no flash needed
                                    finishPrecapture(false)
                                }
                            }
                            else -> {
                                if (sawPrecaptureState && aeState != null && aeState != CaptureResult.CONTROL_AE_STATE_PRECAPTURE) {
                                    finishPrecapture(flashRequiredSeen, settleMs = if (flashRequiredSeen) 45L else 0L)
                                }
                            }
                        }
                    }

                    override fun onCaptureProgressed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        partialResult: CaptureResult
                    ) = inspect(partialResult)

                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) = inspect(result)

                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: CaptureFailure
                    ) {
                        finishPrecapture(flashRequiredSeen || exposure.flashMode == 2)
                    }
                },
                backgroundHandler
            )
            safeSet(pBuilder, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE)
        } catch (_: Throwable) {
            awaitingPrecapture = false
            precaptureTimeoutRunnable?.let { backgroundHandler?.removeCallbacks(it) }
            precaptureTimeoutRunnable = null
            executeStillCapture(exposure.flashMode == 2)
        }
    }

    private fun resetPrecaptureAndResumePreview(
        exposure: ManualExposureState,
        mode: ReframeMode,
        lens: DetectedLens
    ) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        try {
            safeSet(builder, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_CANCEL)
            session.capture(builder.build(), null, backgroundHandler)
            safeSet(builder, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE)
            applyManualControls(builder, exposure, mode, lens)
            session.setRepeatingRequest(builder.build(), repeatingCaptureCallback, backgroundHandler)
        } catch (_: Throwable) {
            // ignore
        }
    }

    fun startRecording(
        preset: OpenGatePreset,
        exposure: ManualExposureState,
        physicalOrientationDeg: Int,
        onSaved: (Uri, Boolean, String) -> Unit,
        onStarted: () -> Unit,
        onError: (String) -> Unit,
        onNotice: (String) -> Unit = {}
    ) {
        val camera = cameraDevice ?: return onError("Camera not ready")
        val lens = currentLens ?: return onError("Lens not ready")
        val previewSurface = currentPreviewSurface ?: return onError("Preview unavailable")
        onCaptureSavedCallback = onSaved

        val videoSize = pickEffectiveVideoSize(
            lens = lens,
            preset = preset,
            aspect = exposure.videoAspect,
            selectedKey = exposure.selectedVideoSizeKey
        )
        val activeRatio = (videoSize.width.toDouble() / videoSize.height.toDouble()).coerceIn(0.8, 2.8)
        val sizeLabel = if (exposure.selectedVideoSizeKey != null) {
            "${videoSize.width}x${videoSize.height}"
        } else {
            preset.shortLabel
        }
        val outFile = MediaStorage.createTempVideoFile(
            context = context,
            prefix = exposure.filePrefix,
            presetLabel = sizeLabel,
            fps = exposure.fps,
            profileLabel = exposure.videoProfile.shortLabel
        )
        tempVideoFile = outFile

        val recordAudio = exposure.audioEnabled && ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val targetBitrateBps = exposure.videoBitrateMbps.coerceIn(10, 200) * 1_000_000
        val fps = exposure.fps.coerceIn(24, 60)
        val detectedCodecs = detectSupportedVideoCodecs()
        val chosenCodec = resolveEffectiveVideoCodec(exposure.videoCodec, detectedCodecs)
        val safeSizes = lens.availableVideoSizes.filter {
            it.width >= 640 && it.height >= 480 && (it.width % 2 == 0) && (it.height % 2 == 0)
        }

        // Preserve exact requested aspect ratio (e.g. 4:3 Open Gate 2040x1536 -> 1920x1440 -> 1600x1200 -> 1440x1080)
        // before ever dropping down to 16:9!
        val sameAspectFallbacks = safeSizes
            .filter {
                abs((it.width.toDouble() / it.height.toDouble()) - activeRatio) < 0.08 &&
                    it.width <= videoSize.width &&
                    (it.width != videoSize.width || it.height != videoSize.height)
            }
            .sortedByDescending { it.width.toLong() * it.height.toLong() }
            .take(3)

        val fallback1080 = safeSizes.firstOrNull { it.width == 1920 && it.height == 1080 }
            ?: safeSizes.filter { it.width <= 1920 && it.height <= 1088 }
                .maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: safeSizes.firstOrNull { it.width == 1280 && it.height == 720 }
            ?: videoSize
        val fallback720 = safeSizes.firstOrNull { it.width == 1280 && it.height == 720 } ?: fallback1080

        val safeBitrateFor: (Size) -> Int = { sz ->
            val px = sz.width.toLong() * sz.height.toLong()
            when {
                px >= 3840L * 2000L -> minOf(targetBitrateBps, 45_000_000)
                px >= 2000L * 1500L -> minOf(targetBitrateBps, 24_000_000)
                px >= 1920L * 1000L -> minOf(targetBitrateBps, 16_000_000)
                else -> minOf(targetBitrateBps, 8_000_000)
            }
        }
        val orientHint = computeJpegOrientation(lens, physicalOrientationDeg)

        data class RecorderAttempt(
            val codec: VideoCodec,
            val size: Size,
            val bitrateBps: Int,
            val includeFps: Boolean,
            val audioSource: Int?
        )

        val preferredAudioSrc = if (exposure.vocalClarityAudio) {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        } else {
            MediaRecorder.AudioSource.CAMCORDER
        }
        val audioBitrate = if (exposure.vocalClarityAudio) 256_000 else 192_000
        val altCodec = if (chosenCodec == VideoCodec.H264) VideoCodec.HEVC else VideoCodec.H264

        val attempts = linkedSetOf<RecorderAttempt>()
        val audioPrimary: Int? = if (recordAudio) preferredAudioSrc else null
        val audioSafe: Int? = if (recordAudio) MediaRecorder.AudioSource.MIC else null

        // 1. Exact requested Open Gate / video size across audio, bitrate, fps & codec combos FIRST
        attempts.add(RecorderAttempt(chosenCodec, videoSize, targetBitrateBps, true, audioPrimary))
        if (audioPrimary != audioSafe) {
            attempts.add(RecorderAttempt(chosenCodec, videoSize, targetBitrateBps, true, audioSafe))
        }
        attempts.add(RecorderAttempt(chosenCodec, videoSize, safeBitrateFor(videoSize), false, audioSafe))
        attempts.add(RecorderAttempt(altCodec, videoSize, targetBitrateBps, true, audioSafe))
        attempts.add(RecorderAttempt(altCodec, videoSize, safeBitrateFor(videoSize), false, audioSafe))
        if (recordAudio) {
            attempts.add(RecorderAttempt(VideoCodec.H264, videoSize, safeBitrateFor(videoSize), false, null))
        }

        // 2. Same-aspect-ratio fallbacks (keeps 4:3 Open Gate intact instead of silently cropping to 16:9!)
        for (altSize in sameAspectFallbacks) {
            attempts.add(RecorderAttempt(chosenCodec, altSize, safeBitrateFor(altSize), true, audioSafe))
            attempts.add(RecorderAttempt(VideoCodec.H264, altSize, safeBitrateFor(altSize), false, audioSafe))
            if (recordAudio) {
                attempts.add(RecorderAttempt(VideoCodec.H264, altSize, safeBitrateFor(altSize), false, null))
            }
        }

        // 3. Universal 16:9 fallback (only if every same-aspect hardware encoder configuration failed)
        attempts.add(RecorderAttempt(VideoCodec.H264, fallback1080, safeBitrateFor(fallback1080), true, audioSafe))
        attempts.add(RecorderAttempt(VideoCodec.H264, fallback1080, safeBitrateFor(fallback1080), false, audioSafe))
        attempts.add(RecorderAttempt(VideoCodec.H264, fallback720, safeBitrateFor(fallback720), false, audioSafe))
        if (recordAudio) {
            attempts.add(RecorderAttempt(VideoCodec.H264, fallback1080, safeBitrateFor(fallback1080), false, null))
            attempts.add(RecorderAttempt(VideoCodec.H264, fallback720, safeBitrateFor(fallback720), false, null))
        }

        var preparedRecorder: MediaRecorder? = null
        var chosenAttempt: RecorderAttempt? = null
        var usedFallbackAudioOff = false
        var lastSetupError: Exception? = null

        for (attempt in attempts) {
            val candidate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            try {
                candidate.apply {
                    if (attempt.audioSource != null) {
                        setAudioSource(attempt.audioSource)
                    }
                    setVideoSource(MediaRecorder.VideoSource.SURFACE)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setOutputFile(outFile.absolutePath)
                    setVideoEncodingBitRate(attempt.bitrateBps)
                    if (attempt.includeFps) {
                        setVideoFrameRate(fps)
                    }
                    setVideoSize(attempt.size.width, attempt.size.height)
                    setVideoEncoder(resolveEncoderConstant(attempt.codec))
                    if (attempt.audioSource != null) {
                        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        setAudioEncodingBitRate(if (attempt.audioSource == MediaRecorder.AudioSource.VOICE_RECOGNITION) audioBitrate else 192_000)
                        setAudioSamplingRate(48_000)
                        if (attempt.audioSource == MediaRecorder.AudioSource.CAMCORDER) {
                            setAudioChannels(2)
                        }
                    }
                    val wants10Bit = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        lens.supportsHlg10 &&
                        exposure.videoProfile == VideoProfile.HLG10
                    if (wants10Bit && resolveEncoderConstant(attempt.codec) == MediaRecorder.VideoEncoder.HEVC) {
                        val level = if (attempt.size.width * attempt.size.height > 2_228_224) {
                            MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel5
                        } else {
                            MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel41
                        }
                        setVideoEncodingProfileLevel(MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10, level)
                    }
                    setOrientationHint(orientHint)
                    prepare()
                }
                preparedRecorder = candidate
                chosenAttempt = attempt
                usedFallbackAudioOff = recordAudio && attempt.audioSource == null
                break
            } catch (e: Exception) {
                lastSetupError = e
                try {
                    candidate.reset()
                } catch (_: Exception) {
                    // ignore
                }
                try {
                    candidate.release()
                } catch (_: Exception) {
                    // ignore
                }
            }
        }

        val recorder = preparedRecorder
        if (recorder == null) {
            try {
                if (outFile.exists()) outFile.delete()
            } catch (_: Exception) {
                // ignore
            }
            tempVideoFile = null
            onError("Recorder setup failed: ${lastSetupError?.message ?: "Unsupported video settings"}")
            return
        }

        val recSize = chosenAttempt?.size ?: videoSize
        val recAspect = (recSize.width.toDouble() / recSize.height.toDouble()).coerceIn(0.8, 2.8)
        mediaRecorder = recorder
        createPreviewSession(
            camera = camera,
            gen = sessionGeneration,
            lens = lens,
            mode = ReframeMode.VIDEO,
            previewSurface = previewSurface,
            previewSize = pickOptimalPreviewSizeForRatio(lens, recAspect),
            exposure = exposure,
            recorderSurface = recorder.surface,
            onReady = {
                try {
                    recorder.start()
                    isRecordingVideo = true
                    if (exposure.lockWbExposureOnRecord) {
                        // Give auto exposure / white balance time to settle before freezing them
                        val lockGen = sessionGeneration
                        backgroundHandler?.postDelayed({
                            if (lockGen == sessionGeneration && isRecordingVideo && mediaRecorder === recorder) {
                                setRecordLock(true)
                            }
                        }, 800L)
                    }
                    onStarted()
                    if (usedFallbackAudioOff) {
                        onNotice("Recording muted (mic unavailable)")
                    } else if (recSize.width != videoSize.width || recSize.height != videoSize.height) {
                        onNotice("Recording ${recSize.width}×${recSize.height} (fallback)")
                    }
                } catch (e: Exception) {
                    isRecordingVideo = false
                    mediaRecorder = null
                    tempVideoFile = null
                    try {
                        recorder.release()
                    } catch (_: Exception) {
                        // ignore
                    }
                    try {
                        if (outFile.exists()) outFile.delete()
                    } catch (_: Exception) {
                        // ignore
                    }
                    createPreviewSession(
                        camera = camera,
                        gen = sessionGeneration,
                        lens = lens,
                        mode = ReframeMode.VIDEO,
                        previewSurface = previewSurface,
                        previewSize = pickOptimalPreviewSizeForRatio(lens, activeRatio),
                        exposure = exposure,
                        recorderSurface = null,
                        onReady = {},
                        onError = {}
                    )
                    onError("Record start failed: ${e.message}")
                }
            },
            onError = { msg ->
                isRecordingVideo = false
                mediaRecorder = null
                tempVideoFile = null
                try {
                    recorder.release()
                } catch (_: Exception) {
                    // ignore
                }
                try {
                    if (outFile.exists()) outFile.delete()
                } catch (_: Exception) {
                    // ignore
                }
                onError(msg)
            }
        )
    }

    fun stopRecording(
        exposure: ManualExposureState,
        mode: ReframeMode,
        preset: OpenGatePreset? = null,
        onSaved: (Uri, Boolean, String) -> Unit
    ) {
        val recorder = mediaRecorder
        mediaRecorder = null
        val file = tempVideoFile
        tempVideoFile = null
        var stoppedCleanly = false
        recordLock = false
        if (isRecordingVideo && recorder != null) {
            isRecordingVideo = false
            try {
                recorder.stop()
                stoppedCleanly = true
            } catch (_: Exception) {
                // ignore short clip stop
            }
            try {
                recorder.release()
            } catch (_: Exception) {
                // ignore
            }
            if (file != null) {
                val clipBytes = file.length()
                if (stoppedCleanly && clipBytes > 0L) {
                    val uri = MediaStorage.moveTempVideoToGallery(context, file)
                    if (uri != null) {
                        onSaved(uri, true, "Saved clip · ${MediaStorage.formatBytesMb(clipBytes)}")
                    }
                } else {
                    try {
                        if (file.exists()) file.delete()
                    } catch (_: Exception) {
                        // ignore
                    }
                }
            }
        }
        val camera = cameraDevice ?: return
        val lens = currentLens ?: return
        val previewSurface = currentPreviewSurface ?: return
        val previewSize = if (mode == ReframeMode.VIDEO) {
            pickOptimalPreviewSizeForRatio(lens, exposure.videoAspect.landscapeRatio.toDouble())
        } else {
            val targetAspect = if (mode == ReframeMode.RAW || exposure.photoFormat == PhotoFormat.DNG) {
                PhotoAspect.RATIO_4_3
            } else {
                exposure.photoAspect
            }
            pickOptimalPreviewSize(lens, targetAspect)
        }
        val unlockedExposure = exposure.copy(aeLocked = false)
        createPreviewSession(
            camera = camera,
            gen = sessionGeneration,
            lens = lens,
            mode = mode,
            previewSurface = previewSurface,
            previewSize = previewSize,
            exposure = unlockedExposure,
            recorderSurface = null,
            onReady = {
                previewRequestBuilder?.let { b ->
                    safeSet(b, CaptureRequest.CONTROL_AWB_LOCK, false)
                    safeSet(b, CaptureRequest.CONTROL_AE_LOCK, false)
                }
            },
            onError = {}
        )
    }

    private fun pickSupportedVideoSize(lens: DetectedLens, preset: OpenGatePreset): Size =
        pickEffectiveVideoSize(
            lens = lens,
            preset = preset,
            aspect = if (preset.isOpenGate) VideoAspect.RATIO_4_3 else VideoAspect.RATIO_16_9,
            selectedKey = null
        )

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
        activeMeteringRegions = regions

        val effectiveState = exposure.copy(aeLocked = false, afLocked = lock)
        applyManualControls(builder, effectiveState, mode, lens)
        if (maxAfRegions > 0 && lens.supportsManualFocus) {
            safeSet(builder, CaptureRequest.CONTROL_AF_REGIONS, regions)
        }
        if (maxAeRegions > 0) {
            safeSet(builder, CaptureRequest.CONTROL_AE_REGIONS, regions)
        }
        val desiredAf = resolveBestAfMode(
            preferred = if (lock) CaptureRequest.CONTROL_AF_MODE_AUTO
            else if (mode == ReframeMode.VIDEO) CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        )
        if (desiredAf != null) {
            safeSet(builder, CaptureRequest.CONTROL_AF_MODE, desiredAf)
        }
        if (lens.supportsManualFocus) {
            safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
        }

        try {
            session.capture(builder.build(), null, backgroundHandler)
            safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            // Keep AUTO AF + AE_LOCK active when long-pressed!
            session.setRepeatingRequest(builder.build(), repeatingCaptureCallback, backgroundHandler)
            if (lock) {
                val regions = activeMeteringRegions
                backgroundHandler?.postDelayed({
                    // Skip if the person unlocked, tapped elsewhere or switched camera meanwhile
                    if (captureSession === session && regions === activeMeteringRegions) {
                        try {
                            safeSet(builder, CaptureRequest.CONTROL_AE_LOCK, true)
                            session.setRepeatingRequest(builder.build(), repeatingCaptureCallback, backgroundHandler)
                        } catch (_: Throwable) {}
                    }
                }, 900L)
            }
        } catch (_: Throwable) {
            // ignore
        }
    }

    private fun resolveBestAfMode(preferred: Int): Int? {
        val modes = availableAfModes
        if (modes.isEmpty()) return preferred
        if (preferred in modes) return preferred
        val fallbacks = listOf(
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
            CaptureRequest.CONTROL_AF_MODE_AUTO,
            CaptureRequest.CONTROL_AF_MODE_OFF
        )
        return fallbacks.firstOrNull { it in modes }
    }

    /**
     * Cancels any stuck AF state / stale metering regions after big zoom jumps (e.g. 5x -> 1x)
     * or lens switches and restores continuous auto focus across the full frame.
     */
    fun resetContinuousAf(exposure: ManualExposureState, mode: ReframeMode, lens: DetectedLens) {
        if (exposure.manualFocus || exposure.afLocked) return
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        activeMeteringRegions = null
        val unlocked = exposure.copy(afLocked = false, aeLocked = false)
        try {
            if (lens.supportsManualFocus) {
                safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
            }
            if (maxAfRegions > 0) safeSet(builder, CaptureRequest.CONTROL_AF_REGIONS, clearMeteringRegions)
            if (maxAeRegions > 0) safeSet(builder, CaptureRequest.CONTROL_AE_REGIONS, clearMeteringRegions)
            session.capture(builder.build(), null, backgroundHandler)
            safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            applyManualControls(builder, unlocked, mode, lens)
            session.setRepeatingRequest(builder.build(), repeatingCaptureCallback, backgroundHandler)
        } catch (_: Throwable) {
            // ignore
        }
    }

    fun unlockFocusAndExposure(exposure: ManualExposureState, mode: ReframeMode, lens: DetectedLens) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        activeMeteringRegions = null
        val unlocked = exposure.copy(aeLocked = false, afLocked = false)
        if (lens.supportsManualFocus) {
            safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
        }
        try {
            session.capture(builder.build(), null, backgroundHandler)
            safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            if (maxAfRegions > 0) safeSet(builder, CaptureRequest.CONTROL_AF_REGIONS, clearMeteringRegions)
            if (maxAeRegions > 0) safeSet(builder, CaptureRequest.CONTROL_AE_REGIONS, clearMeteringRegions)
            applyManualControls(builder, unlocked, mode, lens)
            session.setRepeatingRequest(builder.build(), repeatingCaptureCallback, backgroundHandler)
        } catch (_: Throwable) {
            // ignore
        }
    }

    /** Cleanly resets EV, Shutter, ISO, WB, AF, and metering locks back to continuous Auto. */
    fun resetAllManualToAuto(exposure: ManualExposureState, mode: ReframeMode, lens: DetectedLens) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        activeMeteringRegions = null
        val autoState = exposure.copy(
            evStepIndex = 0,
            isoAuto = true,
            shutterAuto = true,
            wbAuto = true,
            manualFocus = false,
            aeLocked = false,
            afLocked = false
        )
        try {
            if (lens.supportsManualFocus) {
                safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
            }
            safeSet(builder, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_CANCEL)
            session.capture(builder.build(), null, backgroundHandler)
            safeSet(builder, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            safeSet(builder, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE)
            if (maxAfRegions > 0) safeSet(builder, CaptureRequest.CONTROL_AF_REGIONS, clearMeteringRegions)
            if (maxAeRegions > 0) safeSet(builder, CaptureRequest.CONTROL_AE_REGIONS, clearMeteringRegions)
            safeSet(builder, CaptureRequest.CONTROL_AWB_LOCK, false)
            applyManualControls(builder, autoState, mode, lens)
            session.setRepeatingRequest(builder.build(), repeatingCaptureCallback, backgroundHandler)
        } catch (_: Throwable) {
            // ignore
        }
    }

    private val repeatingCaptureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            val now = android.os.SystemClock.elapsedRealtime()
            // Sample live metered ISO / Shutter / Focus / AE state at a battery-friendly cadence
            if (now - lastAutoTelemetryMs >= 350L) {
                lastAutoTelemetryMs = now
                try {
                    lastAutoAeState = result.get(CaptureResult.CONTROL_AE_STATE)
                    result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { if (it > 0 && request.get(CaptureRequest.CONTROL_AE_MODE) != CaptureRequest.CONTROL_AE_MODE_OFF) lastAutoIso = it }
                    result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { if (it > 0L && request.get(CaptureRequest.CONTROL_AE_MODE) != CaptureRequest.CONTROL_AE_MODE_OFF) lastAutoExposureNs = it }
                    if (request.get(CaptureRequest.CONTROL_AWB_MODE) != CaptureRequest.CONTROL_AWB_MODE_OFF) {
                        result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.let { lastAutoColorTransform = it }
                    }
                    if (minFocusDistance > 0.01f) {
                        result.get(CaptureResult.LENS_FOCUS_DISTANCE)?.let { d ->
                            lastAutoFocusNormalized = (1f - (d / minFocusDistance)).coerceIn(0f, 1f)
                        }
                    }
                } catch (_: Throwable) {
                    // ignore OEM result gaps
                }
            }

            val boxes = onFaces
            val lensNow = currentLens
            if (boxes != null && lensNow != null && now - lastFaceBoxMs >= 100L) {
                lastFaceBoxMs = now
                val region = request.get(CaptureRequest.SCALER_CROP_REGION)
                    ?: characteristics?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                if (region != null) {
                    var w = region.width().toFloat()
                    var h = region.height().toFloat()
                    if (w / h > previewAspect) w = h * previewAspect else h = w / previewAspect
                    val left = region.exactCenterX() - w / 2f
                    val top = region.exactCenterY() - h / 2f
                    val found = result.get(CaptureResult.STATISTICS_FACES)?.map { face ->
                        val r = face.bounds
                        floatArrayOf((r.left - left) / w, (r.top - top) / h, (r.right - left) / w, (r.bottom - top) / h)
                    } ?: emptyList()
                    boxes(found, lensNow.sensorOrientation, lensNow.facing == CameraCharacteristics.LENS_FACING_FRONT)
                }
            }
            val cb = onFaceCountChanged ?: return
            if (!faceDetectActive) return
            if (now - lastFaceReportMs < 450L) return
            val faces = try { result.get(CaptureResult.STATISTICS_FACES) } catch (_: Throwable) { null }
            val count = faces?.size ?: 0
            if (count >= lastFaceCount) lastFaceSeenMs = now
            if (count != lastFaceCount && (count > lastFaceCount || now - lastFaceSeenMs > 1500L)) {
                lastFaceCount = count
                lastFaceReportMs = now
                cb(count)
            }
        }
    }

    fun updateExposure(exposure: ManualExposureState, mode: ReframeMode, lens: DetectedLens) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        applyManualControls(builder, exposure, mode, lens, isVideoRecording = isRecordingVideo)
        try {
            session.setRepeatingRequest(builder.build(), repeatingCaptureCallback, backgroundHandler)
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
        isStillCapture: Boolean = false,
        isVideoRecording: Boolean = false,
        forceFlashOn: Boolean = false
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
            val chosenRange = if (!state.shutterAuto) {
                // Manual shutter angle: lock rigid [fps, fps] so cadence stays exact
                availRanges.firstOrNull { it.lower == fps && it.upper == fps }
                    ?: availRanges.firstOrNull { it.upper == fps }
                    ?: availRanges.firstOrNull { fps in it.lower..it.upper }
            } else {
                // Auto exposure: prefer a variable FPS range so indoor/low-light preview stays bright
                // instead of capping shutter to 1/30s or 1/60s on budget HALs (e.g. Samsung A07)
                availRanges.filter { it.upper == fps && it.lower <= 15 }.minByOrNull { it.lower }
                    ?: availRanges.filter { it.upper == fps }.minByOrNull { it.lower }
                    ?: availRanges.filter { fps in it.lower..it.upper }.minByOrNull { it.lower }
            }
            if (chosenRange != null) {
                safeSet(builder, CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, chosenRange)
            }
        }

        if (lens.supportsFlash) {
            when (state.flashMode) {
                3 -> {
                    safeSet(builder, CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    safeSet(builder, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                }
                2 -> {
                    safeSet(builder, CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
                    safeSet(builder, CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
                1 -> {
                    // When precapture already confirmed FLASH_REQUIRED, force main flash so the pre-flash doesn't cancel it
                    safeSet(
                        builder,
                        CaptureRequest.CONTROL_AE_MODE,
                        if (isStillCapture && forceFlashOn) {
                            CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                        } else {
                            CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
                        }
                    )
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

            val rawMinExp = exposureTimeRange.lower.coerceAtLeast(10_000L)
            val rawMaxExp = exposureTimeRange.upper.coerceAtLeast(rawMinExp)
            val maxVideoExp = if (mode == ReframeMode.VIDEO) {
                (1_000_000_000L / state.fps.coerceAtLeast(24)).coerceIn(rawMinExp, rawMaxExp)
            } else {
                rawMaxExp
            }
            val desiredExposureNs = if (mode == ReframeMode.VIDEO && !state.videoShutterAsSpeed) {
                ((state.shutterAngleDeg / 360f) / state.fps.coerceAtLeast(24) * 1_000_000_000f).roundToLong()
            } else {
                (1_000_000_000.0 / state.shutterSpeedDenom.coerceAtLeast(1)).roundToLong()
            }.coerceIn(rawMinExp, maxVideoExp)

            val minIso = isoRange.lower
            val maxIso = isoRange.upper.coerceAtLeast(minIso)
            val baseAutoIso = lastAutoIso.coerceIn(minIso, maxIso).toDouble()
            val baseAutoExp = lastAutoExposureNs.coerceAtLeast(rawMinExp).toDouble()
            val evMult = 2.0.pow((state.evStepIndex * evStep).toDouble())

            val resolvedIso: Int
            val resolvedExposureNs: Long
            when {
                !state.isoAuto && !state.shutterAuto -> {
                    resolvedIso = state.iso.coerceIn(minIso, maxIso)
                    resolvedExposureNs = desiredExposureNs
                }
                !state.isoAuto && state.shutterAuto -> {
                    // ISO priority: automatically balance shutter speed around live metered exposure
                    resolvedIso = state.iso.coerceIn(minIso, maxIso)
                    val targetNs = (baseAutoExp * (baseAutoIso / resolvedIso.toDouble()) * evMult)
                    val maxShutterNs = if (mode == ReframeMode.VIDEO) {
                        maxVideoExp
                    } else {
                        250_000_000L.coerceIn(rawMinExp, rawMaxExp) // cap handheld auto-compensated shutter at 1/4s
                    }
                    resolvedExposureNs = targetNs.roundToLong().coerceIn(rawMinExp, maxShutterNs)
                }
                else -> {
                    // Shutter priority: automatically balance ISO around live metered exposure
                    resolvedExposureNs = desiredExposureNs
                    val targetIso = (baseAutoIso * (baseAutoExp / desiredExposureNs.toDouble()) * evMult)
                    resolvedIso = targetIso.roundToInt().coerceIn(minIso, maxIso)
                }
            }
            safeSet(builder, CaptureRequest.CONTROL_AE_LOCK, false)
            safeSet(builder, CaptureRequest.SENSOR_SENSITIVITY, resolvedIso)
            safeSet(builder, CaptureRequest.SENSOR_EXPOSURE_TIME, resolvedExposureNs)
        } else {
            if (!lens.supportsFlash || (state.flashMode != 1 && state.flashMode != 2)) {
                safeSet(builder, CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }
            safeSet(builder, CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            // Match Open Camera: disable vendor Auto-Night/Scene brighten overrides so indoor Auto shots
            // preserve realistic room lighting instead of blowing out highlights and adding noise.
            if (lens.supportedSceneModes.isNotEmpty()) {
                safeSet(builder, CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_DISABLED)
            }
            if (lens.supportsEvCompensation) {
                safeSet(
                    builder,
                    CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                    state.evStepIndex.coerceIn(evRange.lower, evRange.upper.coerceAtLeast(evRange.lower))
                )
            }
            safeSet(builder, CaptureRequest.CONTROL_AE_LOCK, state.aeLocked || recordLock)
        }

        // Always declare the exact Camera2 intent and antibanding in BOTH Auto and Manual ISO/Shutter modes
        safeSet(
            builder,
            CaptureRequest.CONTROL_CAPTURE_INTENT,
            when {
                isStillCapture -> CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE
                mode == ReframeMode.VIDEO -> CameraMetadata.CONTROL_CAPTURE_INTENT_VIDEO_RECORD
                else -> CameraMetadata.CONTROL_CAPTURE_INTENT_PREVIEW
            }
        )
        applyIfSupported(
            builder,
            CaptureRequest.CONTROL_AE_ANTIBANDING_MODE,
            CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO,
            lens.supportedAntibandingModes
        )

        // Keep color effect pinned OFF so zooming to 2x on multi-cam HALs never inherits a stray B&W mode.
        applyIfSupported(builder, CaptureRequest.CONTROL_EFFECT_MODE, CameraMetadata.CONTROL_EFFECT_MODE_OFF, lens.supportedEffectModes)

        // WYSIWYG parity: every capture (still photo or active video recording) and live preview when
        // WYSIWYG is ON applies the exact user-selected ISP modes & HQ tone mapping. When WYSIWYG is OFF
        // during idle preview only, relax HIGH_QUALITY -> FAST for smoother preview without altering captures.
        val applyFullIsp = isStillCapture || isVideoRecording || matchPreview
        val previewRelax: (IspLevel) -> IspLevel = { lvl ->
            if (!applyFullIsp && lvl == IspLevel.HIGH_QUALITY) IspLevel.FAST else lvl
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
            // TRANSFORM_MATRIX mode needs the live sensor color matrix so preview & capture stay color-matched
            lastAutoColorTransform?.let {
                safeSet(builder, CaptureRequest.COLOR_CORRECTION_TRANSFORM, it)
            }
        } else {
            safeSet(builder, CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            val desiredCc = if (previewRelax(state.colorCorrectionMode) == IspLevel.HIGH_QUALITY) {
                CaptureRequest.COLOR_CORRECTION_MODE_HIGH_QUALITY
            } else {
                CaptureRequest.COLOR_CORRECTION_MODE_FAST
            }
            applyIfSupported(builder, CaptureRequest.COLOR_CORRECTION_MODE, desiredCc, lens.supportedColorModes)
        }

        when {
            lens.supportsManualFocus && state.manualFocus -> {
                safeSet(builder, CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                val diopters = (1f - state.focusDistanceNormalized.coerceIn(0f, 1f)) * minFocusDistance
                safeSet(builder, CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
            }
            state.afLocked && lens.supportsManualFocus -> {
                resolveBestAfMode(CaptureRequest.CONTROL_AF_MODE_AUTO)?.let {
                    safeSet(builder, CaptureRequest.CONTROL_AF_MODE, it)
                }
                if (maxAfRegions > 0) {
                    activeMeteringRegions?.let { safeSet(builder, CaptureRequest.CONTROL_AF_REGIONS, it) }
                }
            }
            else -> {
                val preferredAf = if (mode == ReframeMode.VIDEO) {
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                } else {
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                }
                resolveBestAfMode(preferredAf)?.let {
                    safeSet(builder, CaptureRequest.CONTROL_AF_MODE, it)
                }
                val activeRegions = activeMeteringRegions
                if (activeRegions == null) {
                    if (maxAfRegions > 0) safeSet(builder, CaptureRequest.CONTROL_AF_REGIONS, clearMeteringRegions)
                    if (maxAeRegions > 0) safeSet(builder, CaptureRequest.CONTROL_AE_REGIONS, clearMeteringRegions)
                } else {
                    if (maxAfRegions > 0 && lens.supportsManualFocus) {
                        safeSet(builder, CaptureRequest.CONTROL_AF_REGIONS, activeRegions)
                    }
                    if (maxAeRegions > 0) {
                        safeSet(builder, CaptureRequest.CONTROL_AE_REGIONS, activeRegions)
                    }
                }
            }
        }

        // Enable hardware Face Detection on front camera only when active (saves battery in Settings/back cam)
        if (faceDetectActive && lens.supportsFaceDetect) {
            safeSet(builder, CaptureRequest.STATISTICS_FACE_DETECT_MODE, lens.maxFaceDetectMode)
        } else {
            safeSet(builder, CaptureRequest.STATISTICS_FACE_DETECT_MODE, CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF)
        }

        // Keep lens shading map active during RAW/DNG sessions so DngCreator always gets a fresh map
        if (lens.supportsRaw && (mode == ReframeMode.RAW || state.photoFormat == PhotoFormat.DNG)) {
            safeSet(
                builder,
                CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE,
                CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON
            )
        }

        // Clean Open Camera–style tone handling:
        // NEVER override the phone ISP's adaptive tone curve in Photo/RAW, Rec.709 Video, or native HLG10.
        val useVideoLogCurve = mode == ReframeMode.VIDEO &&
            lens.supportsToneMapCurve &&
            state.videoProfile != VideoProfile.STANDARD &&
            !(state.videoProfile == VideoProfile.HLG10 && lens.supportsHlg10)

        if (useVideoLogCurve) {
            val curve = buildToneMapCurve(
                profile = state.videoProfile,
                maxPoints = maxToneMapCurvePoints,
                logLift = state.logLift
            )
            if (curve != null) {
                try {
                    builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE)
                    builder.set(CaptureRequest.TONEMAP_CURVE, curve)
                } catch (_: Throwable) {
                    // Fall back silently to native ISP tone mapping
                }
            }
        } else {
            val targetToneMap = if (applyFullIsp) {
                CameraMetadata.TONEMAP_MODE_HIGH_QUALITY
            } else {
                CameraMetadata.TONEMAP_MODE_FAST
            }
            val resetMode = when {
                targetToneMap in lens.supportedTonemapModes -> targetToneMap
                CameraMetadata.TONEMAP_MODE_FAST in lens.supportedTonemapModes -> CameraMetadata.TONEMAP_MODE_FAST
                CameraMetadata.TONEMAP_MODE_HIGH_QUALITY in lens.supportedTonemapModes -> CameraMetadata.TONEMAP_MODE_HIGH_QUALITY
                else -> null
            }
            if (resetMode != null) {
                applyIfSupported(builder, CaptureRequest.TONEMAP_MODE, resetMode, lens.supportedTonemapModes)
            }
        }

        // Unified Camera2 ISP processing (applies identically to Photo, Video & WYSIWYG preview — hardware-gated)
        val nrInt = mapNrMode(resolveSupportedIspLevel(previewRelax(state.noiseReductionMode), lens.supportedNrModes, ::mapNrMode))
        val edgeInt = mapEdgeMode(resolveSupportedIspLevel(previewRelax(state.edgeMode), lens.supportedEdgeModes, ::mapEdgeMode))
        val shadingInt = mapShadingMode(resolveSupportedIspLevel(previewRelax(state.shadingMode), lens.supportedShadingModes, ::mapShadingMode))
        val hotPixelInt = mapHotPixelMode(resolveSupportedIspLevel(previewRelax(state.hotPixelMode), lens.supportedHotPixelModes, ::mapHotPixelMode))
        val aberrationInt = mapAberrationMode(resolveSupportedIspLevel(previewRelax(state.aberrationMode), lens.supportedAberrationModes, ::mapAberrationMode))

        applyIfSupported(builder, CaptureRequest.NOISE_REDUCTION_MODE, nrInt, lens.supportedNrModes)
        applyIfSupported(builder, CaptureRequest.EDGE_MODE, edgeInt, lens.supportedEdgeModes)
        applyIfSupported(builder, CaptureRequest.SHADING_MODE, shadingInt, lens.supportedShadingModes)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val distInt = mapDistortionMode(resolveSupportedIspLevel(previewRelax(state.distortionMode), lens.supportedDistortionModes, ::mapDistortionMode))
            applyIfSupported(builder, CaptureRequest.DISTORTION_CORRECTION_MODE, distInt, lens.supportedDistortionModes)
        }
        applyIfSupported(builder, CaptureRequest.HOT_PIXEL_MODE, hotPixelInt, lens.supportedHotPixelModes)
        applyIfSupported(builder, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, aberrationInt, lens.supportedAberrationModes)

        if (mode == ReframeMode.VIDEO) {
            val modes = characteristics?.let {
                safeCharGet(it, CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            }
            if (modes?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true) {
                safeSet(builder, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    if (state.oisEnabled) CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
                    else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            }
        }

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
     * Generates strictly monotonic Camera2 tone map curves matching published official OETF specs:
     *  - Sony S-Log3: Technical Summary for S-Gamut3.Cine/S-Log3 & S-Gamut3/S-Log3
     *  - Samsung Log: Samsung Log White Paper (Galaxy S25, 2025) Table 1 10-bit anchor points
     *  - Canon Log (C-Log): Canon Log Gamma Curves specification
     *  - HLG10: ITU-R BT.2100 HLG OETF
     * When [logLift] == 0f, curves evaluate the pure unmodified official transfer functions.
     */
    private fun buildToneMapCurve(profile: VideoProfile, maxPoints: Int, logLift: Float = 0f): TonemapCurve? {
        val count = maxPoints.coerceIn(2, 64)
        val points = FloatArray(count * 2)
        var prevY = 0f
        val safeLift = 0f
        // Optional exposure shift in stops when user adjusts Log lift slider (0f = pure official spec)
        val exposureScale = 1.0
        val liftGamma = 2f.pow(-safeLift * 1.1f)

        val srgb: (Double) -> Double = { x ->
            if (x <= 0.0031308) 12.92 * x
            else (1.055 * x.pow(1.0 / 2.4) - 0.055).coerceIn(0.0, 1.0)
        }

        // Official Sony S-Log3 OETF (normalized 10-bit full range 0..1023 -> 0..1)
        // Black (0.0) -> 95 (0.09286), 18% grey (0.18) -> 420 (0.41056), 90% white (0.90) -> 598 (0.58446)
        val sonySLog3: (Double) -> Double = { x ->
            val lin = x.coerceAtLeast(0.0)
            if (lin >= 0.01125000) {
                (420.0 + log10((lin + 0.01) / (0.18 + 0.01)) * 261.5) / 1023.0
            } else {
                (lin * ((171.2102946929 - 95.0) / 0.01125000) + 95.0) / 1023.0
            }
        }

        // Canon Log–inspired lifted curve matching Sony S-Log3 / Samsung Log midtone brightness on POCO F7:
        // Black (0.0) -> 0.125124 (128/1023), 1% -> ~0.163, 18% grey -> ~0.448, 90% white -> ~0.754
        val canonLog: (Double) -> Double = { x ->
            val lin = x.coerceAtLeast(0.0)
            0.125124 + 0.50 * log10(19.0 * lin + 1.0)
        }

        // Official Samsung Log (2025 White Paper Table 1 exact 10-bit anchor points):
        // Black (0.0) -> 0.125124 (128), 1% (0.01) -> 0.206562 (211),
        // 18% grey (0.18) -> 0.527859 (540), 90% white (0.90) -> 0.708700 (725),
        // White limit (12.0) -> 1.0 (1023).
        val samsungLog: (Double) -> Double = { x ->
            val lin = x.coerceAtLeast(0.0)
            when {
                lin <= 0.01 -> {
                    // Smooth shadow toe connecting (0.0, 0.125124) -> (0.01, 0.206562)
                    val u = (lin / 0.01).coerceIn(0.0, 1.0)
                    val smoothToe = u * u * (3.0 - 2.0 * u) * 0.35 + u * 0.65
                    0.125124 + smoothToe * (0.206562 - 0.125124)
                }
                lin <= 0.18 -> {
                    val t = (log10(lin) - log10(0.01)) / (log10(0.18) - log10(0.01))
                    0.206562 + t * (0.527859 - 0.206562)
                }
                lin <= 0.90 -> {
                    val t = (log10(lin) - log10(0.18)) / (log10(0.90) - log10(0.18))
                    0.527859 + t * (0.708700 - 0.527859)
                }
                else -> {
                    val t = (log10(lin) - log10(0.90)) / (log10(12.0) - log10(0.90))
                    0.708700 + t * (1.0 - 0.708700)
                }
            }
        }

        // Official Rec.2100 HLG OETF
        val rec2100Hlg: (Double) -> Double = { x ->
            val a = 0.17883277
            val b = 0.28466892
            val c = 0.55991073
            val lin = x.coerceAtLeast(0.0)
            if (lin <= 1.0 / 12.0) sqrt(3.0 * lin)
            else a * ln((12.0 * lin - b).coerceAtLeast(1e-6)) + c
        }

        val evalCurve: (Float) -> Float = { xRaw ->
            val x = (xRaw.toDouble() * exposureScale).coerceAtLeast(0.0)
            val y = when (profile) {
                VideoProfile.DIRECT_LOG -> {
                    // Lifted flat log curve matched to Samsung Log / Sony S-Log3 midtone brightness
                    // 0.0 -> 0.105, 0.01 -> ~0.172, 0.18 -> ~0.529, 0.90 -> ~0.853
                    val pureLog = ln(1.0 + 36.0 * x) / ln(37.0)
                    0.105 + pureLog * 0.77
                }
                VideoProfile.S_LOG_STYLE -> canonLog(x)
                VideoProfile.REC709 -> if (x < 0.018) 4.5 * x else 1.099 * x.pow(0.45) - 0.099
                VideoProfile.GAMMA -> x.pow(1.0 / 2.2)
                VideoProfile.LOG_FINE -> ln(1.0 + 10.0 * x) / ln(11.0)
                VideoProfile.LOG_LOW -> ln(1.0 + 32.0 * x) / ln(33.0)
                VideoProfile.LOG_MEDIUM -> 0.09 + 0.86 * ln(1.0 + 60.0 * x) / ln(61.0)
                VideoProfile.FLAT -> 0.07 + 0.90 * ln(1.0 + 8.0 * x) / ln(9.0)
                VideoProfile.LOG_STRONG -> ln(1.0 + 224.0 * x) / ln(225.0)
                VideoProfile.LOG_EXTRA -> ln(1.0 + 500.0 * x) / ln(501.0)
                VideoProfile.SAMSUNG_LOG -> samsungLog(x)
                VideoProfile.SLOG3_10BIT -> sonySLog3(x)
                VideoProfile.HLG10 -> rec2100Hlg(xRaw.toDouble())
                else -> srgb(xRaw.toDouble())
            }
            y.toFloat().coerceIn(0f, 1f)
        }

        for (i in 0 until count) {
            val t = i.toFloat() / (count - 1).toFloat()
            val x = when (i) {
                0 -> 0f
                count - 1 -> 1f
                else -> t.pow(1.95f) // extra control-point density in shadow toe (0..0.05)
            }
            val rawY = evalCurve(x).coerceIn(0f, 1f).pow(liftGamma)
            val y = if (i == 0) rawY else rawY.coerceAtLeast(prevY).coerceIn(0f, 1f)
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
        fun detectSupportedVideoCodecs(): List<DetectedVideoCodec> {
            val encoders = try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
            } catch (_: Throwable) {
                emptyList()
            }

            fun findBestEncoder(mime: String, hardwareOnly: Boolean = false): String? {
                val matching = encoders.filter { info ->
                    info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
                }
                if (matching.isEmpty()) return null
                val hw = matching.firstOrNull { info ->
                    val name = info.name.lowercase()
                    val isSw = name.startsWith("c2.android.") || name.startsWith("omx.google.") || name.contains(".sw.")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        info.isHardwareAccelerated && !isSw
                    } else {
                        !isSw
                    }
                }
                if (hw != null) return hw.name
                return if (hardwareOnly) null else matching.first().name
            }

            val hevcName = findBestEncoder(VideoCodec.HEVC.mimeType, hardwareOnly = true)
                ?: findBestEncoder(VideoCodec.HEVC.mimeType, hardwareOnly = false)
            val h264Name = findBestEncoder(VideoCodec.H264.mimeType, hardwareOnly = true)
                ?: findBestEncoder(VideoCodec.H264.mimeType, hardwareOnly = false)
            val av1Name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                findBestEncoder(VideoCodec.AV1.mimeType, hardwareOnly = true)
            } else {
                null
            }
            val mpeg4Name = findBestEncoder(VideoCodec.MPEG4.mimeType, hardwareOnly = false)

            val autoTarget = when {
                hevcName != null -> "Auto: HEVC"
                h264Name != null -> "Auto: H.264"
                else -> "Auto: Default"
            }

            return listOf(
                DetectedVideoCodec(VideoCodec.AUTO, supported = true, encoderName = autoTarget),
                DetectedVideoCodec(VideoCodec.HEVC, supported = hevcName != null, encoderName = hevcName),
                DetectedVideoCodec(VideoCodec.H264, supported = h264Name != null, encoderName = h264Name),
                DetectedVideoCodec(VideoCodec.AV1, supported = av1Name != null, encoderName = av1Name),
                DetectedVideoCodec(VideoCodec.MPEG4, supported = mpeg4Name != null, encoderName = mpeg4Name)
            )
        }

        fun resolveEffectiveVideoCodec(
            requested: VideoCodec,
            detected: List<DetectedVideoCodec> = detectSupportedVideoCodecs()
        ): VideoCodec {
            val map = detected.associateBy { it.codec }
            if (requested != VideoCodec.AUTO && map[requested]?.supported == true) {
                return requested
            }
            return when {
                map[VideoCodec.HEVC]?.supported == true -> VideoCodec.HEVC
                map[VideoCodec.H264]?.supported == true -> VideoCodec.H264
                map[VideoCodec.MPEG4]?.supported == true -> VideoCodec.MPEG4
                else -> VideoCodec.H264
            }
        }

        fun resolveEncoderConstant(codec: VideoCodec): Int = when (codec) {
            VideoCodec.HEVC -> MediaRecorder.VideoEncoder.HEVC
            VideoCodec.H264 -> MediaRecorder.VideoEncoder.H264
            VideoCodec.AV1 -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    MediaRecorder.VideoEncoder.AV1
                } else {
                    MediaRecorder.VideoEncoder.HEVC
                }
            }
            VideoCodec.MPEG4 -> MediaRecorder.VideoEncoder.MPEG_4_SP
            VideoCodec.AUTO -> MediaRecorder.VideoEncoder.HEVC
        }

        fun filterSizesForAspect(all: List<Size>, aspect: PhotoAspect): List<Size> {
            val filtered = when (aspect) {
                PhotoAspect.RATIO_3_2, PhotoAspect.RATIO_5_4, PhotoAspect.RATIO_2_1, PhotoAspect.RATIO_SCOPE ->
                    all.filter { abs((it.width.toDouble() / it.height.toDouble()) - (4.0 / 3.0)) < 0.06 }
                PhotoAspect.RATIO_FULL -> all
                PhotoAspect.RATIO_4_3 -> all.filter { abs((it.width.toDouble() / it.height.toDouble()) - (4.0 / 3.0)) < 0.06 }
                PhotoAspect.RATIO_16_9 -> all.filter { abs((it.width.toDouble() / it.height.toDouble()) - (16.0 / 9.0)) < 0.06 }
                PhotoAspect.RATIO_1_1 -> all.filter { abs((it.width.toDouble() / it.height.toDouble()) - 1.0) < 0.06 }
            }
            return filtered.ifEmpty { all }
        }

        fun companionPhotoSizesForAspect(lens: DetectedLens, aspect: PhotoAspect): List<Size> {
            val all = lens.availablePhotoSizes.ifEmpty { listOf(lens.maxStillSize) }
            return filterSizesForAspect(all, aspect)
        }

        /** Lists hardware-supported video sizes matching the requested video aspect ratio (even dimensions only). */
        fun videoSizesForAspect(lens: DetectedLens, aspect: VideoAspect): List<Size> {
            val target = aspect.landscapeRatio.toDouble()
            return lens.availableVideoSizes
                .filter {
                    it.width >= 640 && it.height >= 480 &&
                        (it.width % 2 == 0) && (it.height % 2 == 0) &&
                        abs((it.width.toDouble() / it.height.toDouble()) - target) < 0.08
                }
                .distinctBy { "${it.width}x${it.height}" }
                .sortedByDescending { it.width.toLong() * it.height.toLong() }
        }

        /** Returns only video aspect ratios that this lens natively supports at >= 640x480. */
        fun supportedVideoAspects(lens: DetectedLens): List<VideoAspect> =
            VideoAspect.entries.filter { videoSizesForAspect(lens, it).isNotEmpty() }
                .ifEmpty { listOf(VideoAspect.RATIO_4_3, VideoAspect.RATIO_16_9) }

        /** Picks the exact native video size to record (respects explicit user key like "2040x1536" first). */
        fun pickEffectiveVideoSize(
            lens: DetectedLens,
            preset: OpenGatePreset,
            aspect: VideoAspect,
            selectedKey: String?
        ): Size {
            val aspectPool = videoSizesForAspect(lens, aspect)
            if (selectedKey != null) {
                aspectPool.firstOrNull { "${it.width}x${it.height}" == selectedKey }?.let { return it }
                lens.availableVideoSizes.firstOrNull { "${it.width}x${it.height}" == selectedKey }?.let { return it }
            }
            val pool = aspectPool.ifEmpty { lens.availableVideoSizes }
            if (pool.isEmpty()) return Size(preset.outputWidth, preset.outputHeight)
            return pool
                .filter { it.width <= preset.outputWidth + 64 }
                .maxByOrNull { it.width.toLong() * it.height.toLong() }
                ?: pool.minByOrNull { abs(it.width - preset.outputWidth) }
                ?: Size(1920, 1440)
        }

        /** Checks if a Video preset size is genuinely supported by this lens's video outputs. */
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
