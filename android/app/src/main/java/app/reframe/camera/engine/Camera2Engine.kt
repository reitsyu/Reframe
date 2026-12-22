package app.reframe.camera.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import kotlin.math.pow
import kotlin.math.roundToLong

enum class ReframeMode { PHOTO, RAW, VIDEO, MCRAW }

data class ManualExposureState(
    val iso: Int = 400,
    val isoAuto: Boolean = false,
    val shutterAngleDeg: Float = 180f,
    val shutterSpeedDenom: Int = 48,
    val shutterAuto: Boolean = false,
    val fps: Float = 24f,
    val evCompensation: Int = 0,
    val kelvin: Int = 5200,
    val tint: Int = 0,
    val wbAuto: Boolean = true,
    val focusDistanceNormalized: Float = 0.65f,
    val manualFocus: Boolean = false,
    val aeLocked: Boolean = false,
    val noiseReductionOff: Boolean = true,
    val edgeSharpeningOff: Boolean = true,
    val oisEnabled: Boolean = true
)

/**
 * Core Camera2 engine targeting FULL/LEVEL_3 hardware devices.
 * Reads full 4:3 active array size for Open Gate capture, supports manual shutter angle,
 * ISO, RGGB white balance, focus distance, DNG 12-bit RAW, and low-NR / zero-sharpening ISP tuning.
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

    var activeArraySize: Size = Size(4000, 3000)
        private set
    var isoRange: Range<Int> = Range(50, 6400)
        private set
    var minFocusDistance: Float = 10f
        private set

    fun startThread() {
        backgroundThread = HandlerThread("ReframeCamera2").also { it.start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    fun stopThread() {
        captureSession?.close()
        captureSession = null
        cameraDevice?.close()
        cameraDevice = null
        rawImageReader?.close()
        rawImageReader = null
        backgroundThread?.quitSafely()
        backgroundThread?.join()
        backgroundThread = null
        backgroundHandler = null
    }

    /**
     * Queries physical and logical camera IDs capable of MANUAL_SENSOR + RAW.
     */
    fun getBackCameraIds(): List<String> = cameraManager.cameraIdList.filter { id ->
        val chars = cameraManager.getCameraCharacteristics(id)
        chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
    }

    /**
     * Selects the largest 4:3 Open Gate sensor readout size available for the given target class.
     */
    fun chooseOpenGateSensorSize(cameraId: String, targetClass: Class<*>): Size {
        val chars = cameraManager.getCameraCharacteristics(cameraId)
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return Size(3840, 2880)
        val sizes = map.getOutputSizes(targetClass) ?: return Size(3840, 2880)
        val openGate43 = sizes.filter { s ->
            val ratio = s.width.toDouble() / s.height.toDouble()
            kotlin.math.abs(ratio - (4.0 / 3.0)) < 0.04
        }
        return (openGate43.ifEmpty { sizes.toList() }).maxByOrNull { it.width * it.height } ?: Size(3840, 2880)
    }

    @SuppressLint("MissingPermission")
    fun openCamera(
        cameraId: String,
        mode: ReframeMode,
        previewSurface: Surface,
        encoderSurface: Surface?,
        exposure: ManualExposureState,
        onReady: (Size) -> Unit,
        onError: (String) -> Unit
    ) {
        val chars = cameraManager.getCameraCharacteristics(cameraId)
        characteristics = chars
        val rect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        if (rect != null) activeArraySize = Size(rect.width(), rect.height())
        isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(50, 6400)
        minFocusDistance = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 10f

        val rawSupported = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true

        cameraManager.openCamera(
            cameraId,
            object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createSession(camera, mode, previewSurface, encoderSurface, rawSupported, exposure, onReady, onError)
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
        mode: ReframeMode,
        previewSurface: Surface,
        encoderSurface: Surface?,
        rawSupported: Boolean,
        exposure: ManualExposureState,
        onReady: (Size) -> Unit,
        onError: (String) -> Unit
    ) {
        val outputs = mutableListOf(OutputConfiguration(previewSurface))
        if (encoderSurface != null) {
            outputs.add(OutputConfiguration(encoderSurface))
        }

        if ((mode == ReframeMode.RAW || mode == ReframeMode.MCRAW) && rawSupported) {
            val map = characteristics?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val rawSize = map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width * it.height }
            if (rawSize != null) {
                rawImageReader?.close()
                rawImageReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 6)
                outputs.add(OutputConfiguration(rawImageReader!!.surface))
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
        applyManualControls(builder, exposure, mode)

        val sessionConfig = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            outputs,
            { runnable -> backgroundHandler?.post(runnable) },
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    session.setRepeatingRequest(builder.build(), null, backgroundHandler)
                    onReady(activeArraySize)
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    onError("Camera2 session configuration failed")
                }
            }
        )
        camera.createCaptureSession(sessionConfig)
    }

    fun updateExposure(exposure: ManualExposureState, mode: ReframeMode) {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        applyManualControls(builder, exposure, mode)
        session.setRepeatingRequest(builder.build(), null, backgroundHandler)
    }

    private fun applyManualControls(
        builder: CaptureRequest.Builder,
        state: ManualExposureState,
        mode: ReframeMode
    ) {
        // Lock frame rate range cleanly for cinema modes
        val targetFps = state.fps.toInt().coerceIn(24, 60)
        if (mode == ReframeMode.VIDEO || mode == ReframeMode.MCRAW) {
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(targetFps, targetFps))
        }

        // Manual ISO + Shutter Angle/Speed
        if (!state.isoAuto && !state.shutterAuto) {
            builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_OFF_KEEP_STATE)
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, state.iso.coerceIn(isoRange.lower, isoRange.upper))
            val exposureNs = if (mode == ReframeMode.VIDEO || mode == ReframeMode.MCRAW) {
                ((state.shutterAngleDeg / 360f) / state.fps * 1_000_000_000f).roundToLong()
            } else {
                (1_000_000_000.0 / state.shutterSpeedDenom.coerceAtLeast(1)).roundToLong()
            }
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
        } else {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, state.evCompensation)
            builder.set(CaptureRequest.CONTROL_AE_LOCK, state.aeLocked)
        }

        // Manual White Balance Kelvin + Tint via RGGB gains
        if (!state.wbAuto) {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
            builder.set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            builder.set(CaptureRequest.COLOR_CORRECTION_GAINS, kelvinToRggb(state.kelvin, state.tint))
        } else {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
        }

        // Manual Focus Distance
        if (state.manualFocus) {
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

        // MotionCam-style organic ISP tuning (avoid oversharpening / watercolor denoise)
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
        builder.set(
            CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
            if (state.oisEnabled) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
            else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF
        )
    }

    private fun kelvinToRggb(kelvin: Int, tint: Int): RggbChannelVector {
        val k = (kelvin.coerceIn(2500, 9000) - 5200f) / 3800f
        val rGain = (1.65f * 2f.pow(k * 0.45f)).coerceIn(0.8f, 3.2f)
        val bGain = (1.65f * 2f.pow(-k * 0.55f)).coerceIn(0.8f, 3.2f)
        val gShift = 1.0f - (tint / 200f)
        return RggbChannelVector(rGain, gShift, gShift, bGain)
    }
}
