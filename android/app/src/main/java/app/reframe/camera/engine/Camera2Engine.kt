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
    val recommendedVideoProfile: VideoProfile,
    val maxOpenGateSize: Size,
    val maxStillSize: Size,
    val activeArraySize: Size,
    val hardwareLevelLabel: String
)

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
    val flashMode: Int = 0, // 0=Off, 1=Auto, 2=On/Torch
    val zoomRatio: Float = 1f,
    val noiseReductionOff: Boolean = false,
    val edgeSharpeningOff: Boolean = true,
    val oisEnabled: Boolean = true,
    val audioEnabled: Boolean = true,
    val videoProfile: VideoProfile = VideoProfile.DIRECT_LOG,
    val videoBitrateMbps: Int = 50
)

/**
 * Full native Camera2 engine for Reframe.
 * Handles multi-lens discovery, smooth optical/digital zoom, upright sensor orientation,
 * manual controls, real JPEG/DNG still capture, and real Open Gate MP4 recording.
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
     * Enumerates ALL accessible lenses across both standalone camera IDs and physical
     * multi-camera sub-devices. Prefers standalone IDs (e.g. Xiaomi/Pixel/Samsung ID 2 for 0.6x)
     * so switching directly to ultra-wide / telephoto works reliably across OEMs.
     */
    fun detectAllLenses(): List<DetectedLens> {
        val standaloneList = mutableListOf<DetectedLens>()
        val physicalFallback = mutableListOf<DetectedLens>()

        val idList = try {
            cameraManager.cameraIdList
        } catch (_: Exception) {
            emptyArray()
        }

        for (logicalId in idList) {
            val logicalChars = try {
                cameraManager.getCameraCharacteristics(logicalId)
            } catch (_: Exception) {
                continue
            }
            val facing = logicalChars.get(CameraCharacteristics.LENS_FACING) ?: continue
            buildLensDescriptor(logicalId, null, logicalChars, facing)?.let {
                standaloneList.add(it)
            }

            // Inspect discrete physical sub-cameras when exposed
            val physicalIds = try {
                logicalChars.physicalCameraIds
            } catch (_: Exception) {
                emptySet()
            }
            for (physId in physicalIds) {
                if (idList.contains(physId)) continue // Already added as standalone ID
                val physChars = try {
                    cameraManager.getCameraCharacteristics(physId)
                } catch (_: Exception) {
                    continue
                }
                val physFacing = physChars.get(CameraCharacteristics.LENS_FACING) ?: facing
                buildLensDescriptor(logicalId, physId, physChars, physFacing)?.let {
                    physicalFallback.add(it)
                }
            }
        }

        val combined = standaloneList + physicalFallback
        val backCandidates = combined.filter { it.facing == CameraCharacteristics.LENS_FACING_BACK }

        // Keep one best descriptor per distinct focal length (prefer standalone cameraId over physicalId)
        val orderedBack = backCandidates.sortedWith(
            compareBy<DetectedLens> { it.physicalCameraId != null }
                .thenByDescending { it.maxOpenGateSize.width * it.maxOpenGateSize.height }
        )
        val uniqueBack = mutableListOf<DetectedLens>()
        for (lens in orderedBack) {
            // Tolerance of 2mm in 35mm-eq avoids duplicates while keeping 14-18mm (0.6x) vs 24-26mm (1x) distinct
            if (uniqueBack.none { abs(it.eq35mm - lens.eq35mm) <= 2 }) {
                uniqueBack.add(lens)
            }
        }

        // Determine main back lens (closest to 24–26mm equivalent, fallback to widest >= 20mm or median)
        val mainBack = uniqueBack
            .filter { it.eq35mm in 21..32 }
            .maxByOrNull { it.maxStillSize.width * it.maxStillSize.height }
            ?: uniqueBack.minByOrNull { abs(it.eq35mm - 25) }
        val mainEq = (mainBack?.eq35mm ?: 25).toFloat().coerceAtLeast(18f)

        val labeledBack = uniqueBack.sortedBy { it.eq35mm }.map { lens ->
            val rawMult = (lens.eq35mm / mainEq).coerceIn(0.4f, 12f)
            val roundedMult = when {
                rawMult < 0.56f -> 0.5f
                rawMult < 0.72f -> 0.6f
                rawMult in 0.88f..1.16f -> 1.0f
                else -> (rawMult * 10f).roundToInt() / 10f
            }
            val label = when {
                abs(roundedMult - roundedMult.roundToInt()) < 0.05f -> "${roundedMult.roundToInt()}×"
                else -> String.format("%.1f×", roundedMult)
            }
            lens.copy(opticalMult = roundedMult, zoomLabel = label)
        }

        val frontLenses = combined
            .filter { it.facing == CameraCharacteristics.LENS_FACING_FRONT }
            .sortedBy { it.physicalCameraId != null }
            .take(1)
            .map { it.copy(opticalMult = 1f, zoomLabel = "F") }

        return labeledBack + frontLenses
    }

    private fun buildLensDescriptor(
        cameraId: String,
        physicalCameraId: String?,
        chars: CameraCharacteristics,
        facing: Int
    ): DetectedLens? {
        val focalMm = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.firstOrNull() ?: return null
        val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val eq35 = if (sensorSize != null && sensorSize.width > 0f && sensorSize.height > 0f) {
            val diag = sqrt(
                sensorSize.width * sensorSize.width + sensorSize.height * sensorSize.height
            )
            (focalMm * (43.266f / diag)).roundToInt().coerceIn(10, 400)
        } else {
            24
        }

        val aperture = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
            ?.firstOrNull() ?: 1.8f
        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val supportsRaw = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val supportsManual = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)

        val minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val supportsManualFocus = minFocus > 0f

        val awbModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: IntArray(0)
        val supportsManualWb = awbModes.contains(CameraCharacteristics.CONTROL_AWB_MODE_OFF)

        val evCompRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0)
        val supportsEv = evCompRange.upper > evCompRange.lower

        val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?: IntArray(0)
        val supportsOis = oisModes.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)

        val supportsFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

        val toneMapModes = chars.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: IntArray(0)
        val supportsToneMapCurve = toneMapModes.contains(CameraCharacteristics.TONEMAP_MODE_CONTRAST_CURVE)
        val supportsHlg10 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val drProfiles = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)
                drProfiles?.supportedProfiles?.contains(DynamicRangeProfiles.HLG10) == true
            } catch (_: Exception) {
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

        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: Range(1f, 8f)
        } else {
            val maxDigital = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4f
            Range(1f, maxDigital.coerceAtLeast(1f))
        }

        val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: emptyArray()
        val fpsList = buildList {
            listOf(24, 25, 30, 60).forEach { target ->
                if (fpsRanges.any { it.upper >= target && it.lower <= target }) add(target)
            }
            if (isEmpty()) add(30)
        }

        val rect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val activeSize = if (rect != null) Size(rect.width(), rect.height()) else Size(4000, 3000)

        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val previewSizes = map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
        val openGate43 = previewSizes.filter { s ->
            val ratio = s.width.toDouble() / s.height.toDouble()
            abs(ratio - (4.0 / 3.0)) < 0.05
        }
        val maxOg = (openGate43.ifEmpty { previewSizes.toList() })
            .filter { it.width <= 4096 }
            .maxByOrNull { it.width * it.height } ?: Size(1920, 1440)

        val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
        val jpeg43 = jpegSizes.filter { s ->
            val ratio = s.width.toDouble() / s.height.toDouble()
            abs(ratio - (4.0 / 3.0)) < 0.05
        }
        val maxStill = (jpeg43.ifEmpty { jpegSizes.toList() })
            .maxByOrNull { it.width * it.height } ?: maxOg

        val hwLevel = when (chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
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
            minZoom = zoomRange.lower.coerceAtLeast(0.45f),
            maxZoom = zoomRange.upper.coerceIn(1f, 20f),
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
            recommendedVideoProfile = recommendedProfile,
            maxOpenGateSize = maxOg,
            maxStillSize = maxStill,
            activeArraySize = activeSize,
            hardwareLevelLabel = hwLevel
        )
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
        currentActiveRect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        activeArraySize = lens.activeArraySize
        isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(50, 6400)
        evRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0)
        evStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: (1f / 3f)
        minFocusDistance = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f

        try {
            cameraManager.openCamera(
                lens.cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (gen != sessionGeneration) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        createPreviewSession(camera, gen, lens, mode, previewSurface, exposure, null, onReady, onError)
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
                        // Retry briefly when waking from background (error 1=IN_USE, 3=DISABLED/RECLAIMED)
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
        exposure: ManualExposureState,
        recorderSurface: Surface?,
        onReady: (Size) -> Unit,
        onError: (String) -> Unit
    ) {
        if (gen != sessionGeneration || !previewSurface.isValid) return
        val outputs = mutableListOf<OutputConfiguration>()
        val useHlg10 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            mode == ReframeMode.VIDEO &&
            exposure.videoProfile == VideoProfile.HLG10 &&
            lens.supportsHlg10

        val previewOut = OutputConfiguration(previewSurface).apply {
            if (lens.physicalCameraId != null) setPhysicalCameraId(lens.physicalCameraId)
            if (useHlg10 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    setDynamicRangeProfile(DynamicRangeProfiles.HLG10)
                } catch (_: Exception) {
                    // Fallback to SDR profile if OEM HAL rejects preview HLG10
                }
            }
        }
        outputs.add(previewOut)

        // Always configure a JPEG still reader for Photo mode
        if (recorderSurface == null) {
            jpegReader?.close()
            jpegReader = ImageReader.newInstance(
                lens.maxStillSize.width.coerceAtMost(4096),
                lens.maxStillSize.height.coerceAtMost(3072),
                ImageFormat.JPEG,
                2
            ).apply {
                setOnImageAvailableListener({ reader ->
                    val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                    try {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        val name = MediaStorage.timestampName("REFRAME", "jpg")
                        val uri = MediaStorage.saveBytes(context, bytes, name, "image/jpeg")
                        if (uri != null) {
                            onCaptureSavedCallback?.invoke(uri, false, "Saved $name")
                        }
                    } finally {
                        image.close()
                    }
                }, backgroundHandler)
            }
            outputs.add(OutputConfiguration(jpegReader!!.surface).apply {
                if (lens.physicalCameraId != null) setPhysicalCameraId(lens.physicalCameraId)
            })
        }

        // Attach 12-bit RAW reader if lens supports RAW still capture
        if (recorderSurface == null && mode == ReframeMode.RAW && lens.supportsRaw) {
            val map = characteristics?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val rawSize = map?.getOutputSizes(ImageFormat.RAW_SENSOR)
                ?.maxByOrNull { it.width * it.height }
            if (rawSize != null) {
                rawReader?.close()
                rawReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2).apply {
                    setOnImageAvailableListener({ reader ->
                        val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                        pendingRawImage?.close()
                        pendingRawImage = image
                        tryFlushRawDng()
                    }, backgroundHandler)
                }
                outputs.add(OutputConfiguration(rawReader!!.surface).apply {
                    if (lens.physicalCameraId != null) setPhysicalCameraId(lens.physicalCameraId)
                })
            }
        }

        if (recorderSurface != null) {
            outputs.add(OutputConfiguration(recorderSurface).apply {
                if (lens.physicalCameraId != null) setPhysicalCameraId(lens.physicalCameraId)
                if (useHlg10 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    try {
                        setDynamicRangeProfile(DynamicRangeProfiles.HLG10)
                    } catch (_: Exception) {
                        // Fallback cleanly
                    }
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
                        session.close()
                        return
                    }
                    captureSession = session
                    try {
                        session.setRepeatingRequest(builder.build(), null, backgroundHandler)
                        onReady(lens.maxOpenGateSize)
                    } catch (e: Exception) {
                        onError("Preview start failed: ${e.message}")
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (gen != sessionGeneration) return
                    onError("Session failed for ${lens.zoomLabel}")
                }
            }
        )

        try {
            camera.createCaptureSession(sessionConfig)
        } catch (e: Exception) {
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
        displayRotationDeg: Int,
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

        val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            addTarget(targetSurface)
            set(CaptureRequest.JPEG_ORIENTATION, computeJpegOrientation(lens, displayRotationDeg))
            set(CaptureRequest.JPEG_QUALITY, 96.toByte())
        }
        applyManualControls(builder, exposure, mode, lens)

        try {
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
        } catch (e: Exception) {
            onError("Capture error: ${e.message}")
        }
    }

    fun startRecording(
        preset: OpenGatePreset,
        exposure: ManualExposureState,
        displayRotationDeg: Int,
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
                setOrientationHint(computeJpegOrientation(lens, displayRotationDeg))
                prepare()
            }
            mediaRecorder = recorder
            createPreviewSession(
                camera = camera,
                gen = sessionGeneration,
                lens = lens,
                mode = ReframeMode.VIDEO,
                previewSurface = previewSurface,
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
        createPreviewSession(camera, sessionGeneration, lens, mode, previewSurface, exposure, null, {}, {})
    }

    private fun pickSupportedVideoSize(lens: DetectedLens, preset: OpenGatePreset): Size {
        val map = characteristics?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(MediaRecorder::class.java) ?: emptyArray()
        if (sizes.isEmpty()) return Size(1920, 1440)
        val targetAspect = if (preset == OpenGatePreset.CROP_4K_169) 16.0 / 9.0 else 4.0 / 3.0
        val matchingAspect = sizes.filter { s ->
            abs((s.width.toDouble() / s.height.toDouble()) - targetAspect) < 0.08
        }.ifEmpty { sizes.toList() }

        return matchingAspect
            .filter { it.width <= preset.outputWidth + 64 }
            .maxByOrNull { it.width * it.height }
            ?: matchingAspect.minByOrNull { abs(it.width - preset.outputWidth) }
            ?: Size(1920, 1440)
    }

    private fun computeJpegOrientation(lens: DetectedLens, displayRotationDeg: Int): Int {
        return if (lens.facing == CameraCharacteristics.LENS_FACING_FRONT) {
            (lens.sensorOrientation + displayRotationDeg) % 360
        } else {
            (lens.sensorOrientation - displayRotationDeg + 360) % 360
        }
    }

    fun triggerTapFocus(
        normX: Float,
        normY: Float,
        exposure: ManualExposureState,
        mode: ReframeMode,
        lens: DetectedLens
    ) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        val rect = currentActiveRect ?: return

        val cx = (normX.coerceIn(0.08f, 0.92f) * rect.width()).toInt()
        val cy = (normY.coerceIn(0.08f, 0.92f) * rect.height()).toInt()
        val half = (minOf(rect.width(), rect.height()) * 0.08f).toInt()
        val meterRect = Rect(
            (cx - half).coerceAtLeast(0),
            (cy - half).coerceAtLeast(0),
            (cx + half).coerceAtMost(rect.width()),
            (cy + half).coerceAtMost(rect.height())
        )
        val regions = arrayOf(MeteringRectangle(meterRect, MeteringRectangle.METERING_WEIGHT_MAX))
        builder.set(CaptureRequest.CONTROL_AF_REGIONS, regions)
        builder.set(CaptureRequest.CONTROL_AE_REGIONS, regions)
        builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
        try {
            session.capture(builder.build(), null, backgroundHandler)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            applyManualControls(builder, exposure, mode, lens)
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (_: Exception) {
            // ignore
        }
    }

    fun updateExposure(exposure: ManualExposureState, mode: ReframeMode, lens: DetectedLens) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        applyManualControls(builder, exposure, mode, lens)
        try {
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (_: Exception) {
            // ignore
        }
    }

    private fun applyManualControls(
        builder: CaptureRequest.Builder,
        state: ManualExposureState,
        mode: ReframeMode,
        lens: DetectedLens
    ) {
        // Smooth optical/digital zoom ratio (Android 11+) or SCALER_CROP_REGION fallback
        val clampedZoom = state.zoomRatio.coerceIn(lens.minZoom, lens.maxZoom)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clampedZoom)
        } else {
            currentActiveRect?.let { rect ->
                val cropW = (rect.width() / clampedZoom.coerceAtLeast(1f)).toInt()
                val cropH = (rect.height() / clampedZoom.coerceAtLeast(1f)).toInt()
                val left = (rect.width() - cropW) / 2
                val top = (rect.height() - cropH) / 2
                builder.set(
                    CaptureRequest.SCALER_CROP_REGION,
                    Rect(left, top, left + cropW, top + cropH)
                )
            }
        }

        if (mode == ReframeMode.VIDEO) {
            val fps = if (state.fps in lens.supportedFps) state.fps else lens.supportedFps.first()
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(fps, fps))
        }

        if (lens.supportsFlash) {
            when (state.flashMode) {
                2 -> {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                }
                1 -> {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
                else -> {
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
            }
        }

        if (lens.supportsManualSensor && (!state.isoAuto || !state.shutterAuto)) {
            builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_OFF_KEEP_STATE)
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            builder.set(
                CaptureRequest.SENSOR_SENSITIVITY,
                state.iso.coerceIn(isoRange.lower, isoRange.upper)
            )
            val exposureNs = if (mode == ReframeMode.VIDEO) {
                ((state.shutterAngleDeg / 360f) / state.fps.coerceAtLeast(24) * 1_000_000_000f).roundToLong()
            } else {
                (1_000_000_000.0 / state.shutterSpeedDenom.coerceAtLeast(1)).roundToLong()
            }
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
        } else {
            if (state.flashMode != 1) {
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }
            builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            if (lens.supportsEvCompensation) {
                builder.set(
                    CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                    state.evStepIndex.coerceIn(evRange.lower, evRange.upper)
                )
            }
            builder.set(CaptureRequest.CONTROL_AE_LOCK, state.aeLocked)
        }

        if (lens.supportsManualWhiteBalance && !state.wbAuto) {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
            builder.set(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
            )
            builder.set(
                CaptureRequest.COLOR_CORRECTION_GAINS,
                kelvinToRggb(state.kelvin, state.tint)
            )
        } else {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
        }

        if (lens.supportsManualFocus && state.manualFocus) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            val diopters = (1f - state.focusDistanceNormalized.coerceIn(0f, 1f)) * minFocusDistance
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
        } else {
            builder.set(
                CaptureRequest.CONTROL_AF_MODE,
                if (mode == ReframeMode.VIDEO)
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                else
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            )
        }

        // Apply DirectLog / Flat / Cinema Log tone curve on Camera2 ISP
        val applyLogCurve = mode == ReframeMode.VIDEO &&
            lens.supportsToneMapCurve &&
            (state.videoProfile == VideoProfile.FLAT ||
                state.videoProfile == VideoProfile.DIRECT_LOG ||
                state.videoProfile == VideoProfile.S_LOG_STYLE)
        if (applyLogCurve) {
            val curve = buildToneMapCurve(state.videoProfile)
            if (curve != null) {
                try {
                    builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE)
                    builder.set(CaptureRequest.TONEMAP_CURVE, curve)
                } catch (_: Exception) {
                    builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY)
                }
            }
        } else {
            try {
                builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_FAST)
            } catch (_: Exception) {
                // ignore
            }
        }

        builder.set(
            CaptureRequest.NOISE_REDUCTION_MODE,
            if (state.noiseReductionOff) CaptureRequest.NOISE_REDUCTION_MODE_OFF
            else CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL
        )
        builder.set(
            CaptureRequest.EDGE_MODE,
            if (state.edgeSharpeningOff) CaptureRequest.EDGE_MODE_OFF
            else CaptureRequest.EDGE_MODE_FAST
        )
        if (lens.supportsOis) {
            builder.set(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (state.oisEnabled) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
                else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF
            )
        }
    }

    private fun buildToneMapCurve(profile: VideoProfile): TonemapCurve? {
        val steps = 16
        val points = FloatArray((steps + 1) * 2)
        for (i in 0..steps) {
            val x = i.toFloat() / steps.toFloat()
            val y = when (profile) {
                VideoProfile.FLAT -> (0.04f + 0.90f * x.pow(0.76f)).coerceIn(0f, 1f)
                VideoProfile.DIRECT_LOG -> (0.06f + 0.88f * (ln(1f + x * 9f) / ln(10f))).coerceIn(0f, 1f)
                VideoProfile.S_LOG_STYLE -> (0.08f + 0.84f * (ln(1f + x * 18f) / ln(19f))).coerceIn(0f, 1f)
                else -> x
            }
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
}
