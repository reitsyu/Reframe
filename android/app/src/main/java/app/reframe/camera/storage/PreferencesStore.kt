package app.reframe.camera.storage

import android.content.Context
import android.content.SharedPreferences
import app.reframe.camera.engine.IspLevel
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.OpenGatePreset
import app.reframe.camera.engine.ProcessingPreset
import app.reframe.camera.engine.ReframeMode
import app.reframe.camera.engine.VideoProfile
import app.reframe.camera.ui.FrameGuide
import app.reframe.camera.ui.GridMode

data class PersistedAppState(
    val mode: ReframeMode,
    val preset: OpenGatePreset,
    val frameGuide: FrameGuide,
    val gridMode: GridMode,
    val showHistogram: Boolean,
    val showLevel: Boolean,
    val animationsEnabled: Boolean,
    val showProBarInPhoto: Boolean,
    val volumeShutterEnabled: Boolean,
    val keepScreenOn: Boolean,
    val userPickedProfile: Boolean,
    val lastLensKey: String?,
    val exposure: ManualExposureState
)

/**
 * Lightweight SharedPreferences persistence so all user camera, video profile,
 * bitrate, processing, and UI preferences survive app restarts.
 */
class PreferencesStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): PersistedAppState {
        return try {
            val mode = readEnum("mode", ReframeMode.PHOTO)
            val preset = readEnum("preset", OpenGatePreset.OG_28K)
            val guide = readEnum("frame_guide", FrameGuide.OFF)
            val grid = readEnum("grid_mode", GridMode.THIRDS)
            val videoProfile = readEnum("video_profile", VideoProfile.DIRECT_LOG)
            val procPreset = readEnum("processing_preset", ProcessingPreset.BALANCED)
            val nrMode = readEnum("nr_mode", IspLevel.MINIMAL)
            val edgeMode = readEnum("edge_mode", IspLevel.OFF)
            val shadingMode = readEnum("shading_mode", IspLevel.FAST)
            val distortionMode = readEnum("distortion_mode", IspLevel.FAST)
            val hotPixelMode = readEnum("hot_pixel_mode", IspLevel.FAST)
            val aberrationMode = readEnum("aberration_mode", IspLevel.FAST)
            val colorMode = readEnum("color_mode", IspLevel.HIGH_QUALITY)

            val exposure = ManualExposureState(
                fps = prefs.getInt("fps", 30).coerceIn(24, 60),
                flashMode = prefs.getInt("flash_mode", 0).coerceIn(0, 2),
                oisEnabled = prefs.getBoolean("ois_enabled", true),
                audioEnabled = prefs.getBoolean("audio_enabled", true),
                videoProfile = videoProfile,
                videoBitrateMbps = prefs.getInt("video_bitrate_mbps", 50).coerceIn(10, 200),
                processingPreset = procPreset,
                noiseReductionMode = nrMode,
                edgeMode = edgeMode,
                shadingMode = shadingMode,
                distortionMode = distortionMode,
                hotPixelMode = hotPixelMode,
                aberrationMode = aberrationMode,
                colorCorrectionMode = colorMode,
                contrast = prefs.getFloat("contrast", 0f).coerceIn(-1f, 1f),
                shadowLift = prefs.getFloat("shadow_lift", 0f).coerceIn(0f, 1f),
                jpegQuality = prefs.getInt("jpeg_quality", 96).coerceIn(85, 100),
                wysiwygEnabled = prefs.getBoolean("wysiwyg_enabled", true)
            )

            PersistedAppState(
                mode = mode,
                preset = preset,
                frameGuide = guide,
                gridMode = grid,
                showHistogram = prefs.getBoolean("show_histogram", false),
                showLevel = prefs.getBoolean("show_level", true),
                animationsEnabled = prefs.getBoolean("animations_enabled", true),
                showProBarInPhoto = prefs.getBoolean("show_pro_bar_photo", true),
                volumeShutterEnabled = prefs.getBoolean("volume_shutter", true),
                keepScreenOn = prefs.getBoolean("keep_screen_on", true),
                userPickedProfile = prefs.getBoolean("user_picked_profile", false),
                lastLensKey = prefs.getString("last_lens_key", null),
                exposure = exposure
            )
        } catch (_: Throwable) {
            PersistedAppState(
                mode = ReframeMode.PHOTO,
                preset = OpenGatePreset.OG_28K,
                frameGuide = FrameGuide.OFF,
                gridMode = GridMode.THIRDS,
                showHistogram = false,
                showLevel = true,
                animationsEnabled = true,
                showProBarInPhoto = true,
                volumeShutterEnabled = true,
                keepScreenOn = true,
                userPickedProfile = false,
                lastLensKey = null,
                exposure = ManualExposureState()
            )
        }
    }

    fun save(state: PersistedAppState) {
        try {
            val e = state.exposure
            prefs.edit()
                .putString("mode", state.mode.name)
                .putString("preset", state.preset.name)
                .putString("frame_guide", state.frameGuide.name)
                .putString("grid_mode", state.gridMode.name)
                .putBoolean("show_histogram", state.showHistogram)
                .putBoolean("show_level", state.showLevel)
                .putBoolean("animations_enabled", state.animationsEnabled)
                .putBoolean("show_pro_bar_photo", state.showProBarInPhoto)
                .putBoolean("volume_shutter", state.volumeShutterEnabled)
                .putBoolean("keep_screen_on", state.keepScreenOn)
                .putBoolean("user_picked_profile", state.userPickedProfile)
                .putString("last_lens_key", state.lastLensKey)
                .putInt("fps", e.fps)
                .putInt("flash_mode", e.flashMode)
                .putBoolean("ois_enabled", e.oisEnabled)
                .putBoolean("audio_enabled", e.audioEnabled)
                .putString("video_profile", e.videoProfile.name)
                .putInt("video_bitrate_mbps", e.videoBitrateMbps)
                .putString("processing_preset", e.processingPreset.name)
                .putString("nr_mode", e.noiseReductionMode.name)
                .putString("edge_mode", e.edgeMode.name)
                .putString("shading_mode", e.shadingMode.name)
                .putString("distortion_mode", e.distortionMode.name)
                .putString("hot_pixel_mode", e.hotPixelMode.name)
                .putString("aberration_mode", e.aberrationMode.name)
                .putString("color_mode", e.colorCorrectionMode.name)
                .putFloat("contrast", e.contrast)
                .putFloat("shadow_lift", e.shadowLift)
                .putInt("jpeg_quality", e.jpegQuality)
                .putBoolean("wysiwyg_enabled", e.wysiwygEnabled)
                .apply()
        } catch (_: Throwable) {
            // ignore storage errors
        }
    }

    private inline fun <reified T : Enum<T>> readEnum(key: String, fallback: T): T {
        val raw = prefs.getString(key, null) ?: return fallback
        return try {
            enumValueOf<T>(raw)
        } catch (_: IllegalArgumentException) {
            fallback
        }
    }

    private companion object {
        const val PREFS_NAME = "reframe_prefs"
    }
}
