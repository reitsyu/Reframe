package app.reframe.camera.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

enum class ReframeMode { PHOTO, RAW, VIDEO, MCRAW }

data class DetectedLens(
    val key: String,
    val cameraId: String,
    val physicalCameraId: String?,
    val facing: Int,
    val focalLengthMm: Float,
    val eq35mm: Int,
    val aperture: Float,
    val zoomLabel: String,
    val supportsRaw: Boolean,
    val supportsManualSensor: Boolean,
    val supportsManualFocus: Boolean,
    val supportsManualWhiteBalance: Boolean,
    val supportsEvCompensation: Boolean,
    val supportsOis: Boolean,
    val supportsFlash: Boolean,
    val maxOpenGateSize: Size,
    val activeArraySize: Size,
    val hardwareLevelLabel: String
)

data class ManualExposureState(
    val iso: Int = 400,
    val isoAuto: Boolean = true,
    val shutterAngleDeg: Float = 180f,
    val shutterSpeedDenom: Int = 48,
    val shutterAuto: Boolean = true,
    val fps: Float = 24f,
    val evCompensation: Int = 0,
    val kelvin: Int = 5200,
    val tint: Int = 0,
    val wbAuto: Boolean = true,
    val focusDistanceNormalized: Float = 0.65f,
    val manualFocus: Boolean = false,
    val aeLocked: Boolean = false,
    val flashOn: Boolean = false,
    val noiseReductionOff: Boolean = false,
    val edgeSharpeningOff: Boolean = true,
    val oisEnabled: Boolean = true
)

/**
 * Core Camera2 engine targeting FULL/LEVEL_3 hardware devices.
 * Enumerates every logical and physical camera lens on the device and exposes exact
 * per-lens capability flags so unsupported settings can be hidden or grayed out cleanly.
 */
class Camera2Engine(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var characteristics: CameraCharacteristics? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var rawImageReader: ImageReader? = null
    private var currentActiveRect: Rect? = null

    var activeArraySize: Size = Size(4000, 3000)
        private set
    var isoRange: Range<Int> = Range(50, 6400)
        private set
    var evRange: Range<Int> = Range(-6, 6)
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
        try {
            captureSession?.stopRepeating()
        } catch (_: Exception) {
            // ignore
        }
        captureSession?.close()
        captureSession = null
        cameraDevice?.close()
        cameraDevice = null
        rawImageReader?.close()
        rawImageReader = null
        previewRequestBuilder = null
    }

    fun detectAllLenses(): List<DetectedLens> {
        val rawDiscovered = mutableListOf<DetectedLens>()
        val seenSignatures = mutableSetOf<String>()

        for (logicalId in cameraManager.cameraIdList) {
            val logicalChars = try {
                cameraManager.getCameraCharacteristics(logicalId)
            } catch (_: Exception) {
                continue
            }

            val facing = logicalChars.get(CameraCharacteristics.LENS_FACING) ?: continue
            val physicalIds = logicalChars.physicalCameraIds

            if (physicalIds.isNotEmpty()) {
                for (physId in physicalIds) {
                    val physChars = try {
                        cameraManager.getCameraCharacteristics(physId)
                    } catch (_: Exception) {
                        continue
                    }
                    val lens = buildLensDescriptor(
                        cameraId = logicalId,
                        physicalCameraId = physId,
                        chars = physChars,
                        facing = physChars.get(CameraCharacteristics.LENS_FACING) ?: facing
                    ) ?: continue
                    val sig = "${lens.facing}:${lens.eq35mm}:${lens.maxOpenGateSize.width}x${lens.maxOpenGateSize.height}"
                    if (seenSignatures.add(sig)) {
                        rawDiscovered.add(lens)
                    }
                }
            } else {
                val lens = buildLensDescriptor(
                    cameraId = logicalId,
                    physicalCameraId = null,
                    chars = logicalChars,
                    facing = facing
                ) ?: continue
                val sig = "${lens.facing}:${lens.eq35mm}:${lens.maxOpenGateSize.width}x${lens.maxOpenGateSize.height}"
                if (seenSignatures.add(sig)) {
                    rawDiscovered.add(lens)
                }
            }
        }

        val backLenses = rawDiscovered.filter { it.facing == CameraCharacteristics.LENS_FACING_BACK }
        val mainBackEq = backLenses.minByOrNull { abs(it.eq35mm - 24) }?.eq35mm?.toFloat() ?: 24f

        return rawDiscovered.map { lens ->
            if (lens.facing == CameraCharacteristics.LENS_FACING_FRONT) {
                lens.copy(zoomLabel = "F")
            } else {
                val mult = lens.eq35mm / mainBackEq
                val label = when {
                    mult < 0.72f -> "0.5×"
                    mult < 0.9f -> String.format("%.1f×", mult)
                    mult <= 1.18f -> "1×"
                    mult < 1.8f -> String.format("%.1f×", mult)
                    else -> "${mult.roundToInt()}×"
                }
                lens.copy(zoomLabel = label)
            }
        }.sortedWith(
            compareBy<DetectedLens> { if (it.facing == CameraCharacteristics.LENS_FACING_BACK) 0 else 1 }
                .thenBy { it.eq35mm }
        )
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

        val evRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0)
        val supportsEv = evRange.upper > evRange.lower

        val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?: IntArray(0)
        val supportsOis = oisModes.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)

        val supportsFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

        val rect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val activeSize = if (rect != null) Size(rect.width(), rect.height()) else Size(4000, 3000)

        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
        val openGate43 = sizes.filter { s ->
            val ratio = s.width.toDouble() / s.height.toDouble()
            abs(ratio - (4.0 / 3.0)) < 0.05
        }
        val maxOg = (openGate43.ifEmpty { sizes.toList() })
            .maxByOrNull { it.width * it.height } ?: Size(1920, 1440)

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
            aperture = aperture,
            zoomLabel = "${eq35}mm",
            supportsRaw = supportsRaw,
            supportsManualSensor = supportsManual,
            supportsManualFocus = supportsManualFocus,
            supportsManualWhiteBalance = supportsManualWb,
            supportsEvCompensation = supportsEv,
            supportsOis = supportsOis,
            supportsFlash = supportsFlash,
            maxOpenGateSize = maxOg,
            activeArraySize = activeSize,
            hardwareLevelLabel = hwLevel
        )
    }

    @SuppressLint("MissingPermission")
    fun openLens(
        lens: DetectedLens,
        mode: ReframeMode,
        previewSurface: Surface,
        encoderSurface: Surface?,
        exposure: ManualExposureState,
        onReady: (Size) -> Unit,
        onError: (String) -> Unit
    ) {
        closeCamera()
        startThread()

        val activeId = lens.physicalCameraId ?: lens.cameraId
        val chars = try {
            cameraManager.getCameraCharacteristics(activeId)
        } catch (_: Exception) {
            cameraManager.getCameraCharacteristics(lens.cameraId)
        }

        characteristics = chars
        currentActiveRect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        activeArraySize = lens.activeArraySize
        isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(50, 6400)
        evRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0)
        minFocusDistance = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f

        cameraManager.openCamera(
            lens.cameraId,
            object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createSession(
                        camera = camera,
                        lens = lens,
                        mode = mode,
                        previewSurface = previewSurface,
                        encoderSurface = encoderSurface,
                        exposure = exposure,
                        onReady = onReady,
                        onError = onError
                    )
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    onError("Camera2 open error ($error)")
                }
            },
            backgroundHandler
        )
    }

    private fun createSession(
        camera: CameraDevice,
        lens: DetectedLens,
        mode: ReframeMode,
        previewSurface: Surface,
        encoderSurface: Surface?,
        exposure: ManualExposureState,
        onReady: (Size) -> Unit,
        onError: (String) -> Unit
    ) {
        val previewConfig = OutputConfiguration(previewSurface).apply {
            if (lens.physicalCameraId != null) {
                setPhysicalCameraId(lens.physicalCameraId)
            }
        }
        val outputs = mutableListOf(previewConfig)

        if (encoderSurface != null) {
            val encoderConfig = OutputConfiguration(encoderSurface).apply {
                if (lens.physicalCameraId != null) {
                    setPhysicalCameraId(lens.physicalCameraId)
                }
            }
            outputs.add(encoderConfig)
        }

        if ((mode == ReframeMode.RAW || mode == ReframeMode.MCRAW) && lens.supportsRaw) {
            val map = characteristics?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val rawSize = map?.getOutputSizes(ImageFormat.RAW_SENSOR)
                ?.maxByOrNull { it.width * it.height }
            if (rawSize != null) {
                rawImageReader?.close()
                rawImageReader = ImageReader.newInstance(
                    rawSize.width,
                    rawSize.height,
                    ImageFormat.RAW_SENSOR,
                    6
                )
                val rawConfig = OutputConfiguration(rawImageReader!!.surface).apply {
                    if (lens.physicalCameraId != null) {
                        setPhysicalCameraId(lens.physicalCameraId)
                    }
                }
                outputs.add(rawConfig)
            }
        }

        val template = when (mode) {
            ReframeMode.VIDEO, ReframeMode.MCRAW -> CameraDevice.TEMPLATE_RECORD
            ReframeMode.PHOTO, ReframeMode.RAW -> CameraDevice.TEMPLATE_PREVIEW
        }

        val builder = camera.createCaptureRequest(template).apply {
            addTarget(previewSurface)
            if (encoderSurface != null) addTarget(encoderSurface)
        }
        previewRequestBuilder = builder
        applyManualControls(builder, exposure, mode, lens)

        val sessionConfig = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            outputs,
            { runnable -> backgroundHandler?.post(runnable) },
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        session.setRepeatingRequest(builder.build(), null, backgroundHandler)
                        onReady(lens.maxOpenGateSize)
                    } catch (e: Exception) {
                        onError("Preview start failed: ${e.message}")
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    onError("Camera2 session configuration failed for ${lens.zoomLabel}")
                }
            }
        )

        try {
            camera.createCaptureSession(sessionConfig)
        } catch (e: Exception) {
            onError("Could not create session: ${e.message}")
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
        val targetFps = state.fps.toInt().coerceIn(24, 60)
        if (mode == ReframeMode.VIDEO || mode == ReframeMode.MCRAW) {
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(targetFps, targetFps))
        }

        if (lens.supportsFlash) {
            builder.set(
                CaptureRequest.FLASH_MODE,
                if (state.flashOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
            )
        }

        if (lens.supportsManualSensor && !state.isoAuto && !state.shutterAuto) {
            builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_OFF_KEEP_STATE)
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            builder.set(
                CaptureRequest.SENSOR_SENSITIVITY,
                state.iso.coerceIn(isoRange.lower, isoRange.upper)
            )
            val exposureNs = if (mode == ReframeMode.VIDEO || mode == ReframeMode.MCRAW) {
                ((state.shutterAngleDeg / 360f) / state.fps * 1_000_000_000f).roundToLong()
            } else {
                (1_000_000_000.0 / state.shutterSpeedDenom.coerceAtLeast(1)).roundToLong()
            }
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
        } else {
            builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            if (lens.supportsEvCompensation) {
                builder.set(
                    CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                    state.evCompensation.coerceIn(evRange.lower, evRange.upper)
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
                if (mode == ReframeMode.VIDEO || mode == ReframeMode.MCRAW)
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                else
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            )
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

    private fun kelvinToRggb(kelvin: Int, tint: Int): RggbChannelVector {
        val k = (kelvin.coerceIn(2500, 9000) - 5200f) / 3800f
        val rGain = (1.65f * 2f.pow(k * 0.45f)).coerceIn(0.8f, 3.2f)
        val bGain = (1.65f * 2f.pow(-k * 0.55f)).coerceIn(0.8f, 3.2f)
        val gShift = 1.0f - (tint / 200f)
        return RggbChannelVector(rGain, gShift, gShift, bGain)
    }
}
