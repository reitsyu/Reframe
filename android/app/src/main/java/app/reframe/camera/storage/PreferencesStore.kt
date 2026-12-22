package app.reframe.camera.storage

import android.content.Context
import android.content.SharedPreferences
import app.reframe.camera.engine.IspLevel
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.OpenGatePreset
import app.reframe.camera.engine.PhotoAspect
import app.reframe.camera.engine.ProcessingPreset
import app.reframe.camera.engine.ReframeMode
import app.reframe.camera.engine.VideoProfile
import app.reframe.camera.ui.FrameGuide
import app.reframe.camera.ui.GridMode
import app.reframe.camera.ui.ReframeAccent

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
    val autoWideSelfie: Boolean,
    val accentTheme: ReframeAccent,
    val userPickedProfile: Boolean,
    val lastLensKey: String?,
    val preferredGalleryPackage: String?,
    val exposure: ManualExposureState
)

/**
 * Lightweight SharedPreferences persistence so all user camera, video profile,
 * bitrate, theme, processing, and UI preferences survive app restarts.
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
            val accentTheme = readEnum("accent_theme", ReframeAccent.AMBER)
            val videoProfile = readEnum("video_profile", VideoProfile.STANDARD)
            val photoAspect = readEnum("photo_aspect", PhotoAspect.RATIO_4_3)
            val procPreset = readEnum("processing_preset", ProcessingPreset.NATURAL)
            val nrMode = readEnum("nr_mode", IspLevel.FAST)
            val edgeMode = readEnum("edge_mode", IspLevel.OFF)
            val shadingMode = readEnum("shading_mode", IspLevel.FAST)
            val distortionMode = readEnum("distortion_mode", IspLevel.FAST)
            val hotPixelMode = readEnum("hot_pixel_mode", IspLevel.FAST)
            val aberrationMode = readEnum("aberration_mode", IspLevel.FAST)
            val colorMode = readEnum("color_mode", IspLevel.FAST)

            val exposure = ManualExposureState(
                fps = prefs.getInt("fps", 30).coerceIn(24, 60),
                flashMode = prefs.getInt("flash_mode", 0).coerceIn(0, 2),
                oisEnabled = prefs.getBoolean("ois_enabled", true),
                audioEnabled = prefs.getBoolean("audio_enabled", true),
                videoProfile = videoProfile,
                videoBitrateMbps = prefs.getInt("video_bitrate_mbps", 30).coerceIn(10, 200),
                photoAspect = photoAspect,
                selectedPhotoSizeKey = prefs.getString("photo_size_key", null),
                processingPreset = procPreset,
                noiseReductionMode = nrMode,
                edgeMode = edgeMode,
                shadingMode = shadingMode,
                distortionMode = distortionMode,
                hotPixelMode = hotPixelMode,
                aberrationMode = aberrationMode,
                colorCorrectionMode = colorMode,
                jpegQuality = prefs.getInt("jpeg_quality", 96).coerceIn(85, 100)
            )

            PersistedAppState(
                mode = mode,
                preset = preset,
                frameGuide = guide,
                gridMode = grid,
                showHistogram = prefs.getBoolean("show_histogram", false),
                showLevel = prefs.getBoolean("show_level", false),
                animationsEnabled = prefs.getBoolean("animations_enabled", true),
                showProBarInPhoto = prefs.getBoolean("show_pro_bar_photo", true),
                volumeShutterEnabled = prefs.getBoolean("volume_shutter", true),
                keepScreenOn = prefs.getBoolean("keep_screen_on", true),
                autoWideSelfie = prefs.getBoolean("auto_wide_selfie", true),
                accentTheme = accentTheme,
                userPickedProfile = prefs.getBoolean("user_picked_profile", false),
                lastLensKey = prefs.getString("last_lens_key", null),
                preferredGalleryPackage = prefs.getString("preferred_gallery_pkg", null),
                exposure = exposure
            )
        } catch (_: Throwable) {
            PersistedAppState(
                mode = ReframeMode.PHOTO,
                preset = OpenGatePreset.OG_28K,
                frameGuide = FrameGuide.OFF,
                gridMode = GridMode.THIRDS,
                showHistogram = false,
                showLevel = false,
                animationsEnabled = true,
                showProBarInPhoto = true,
                volumeShutterEnabled = true,
                keepScreenOn = true,
                autoWideSelfie = true,
                accentTheme = ReframeAccent.AMBER,
                userPickedProfile = false,
                lastLensKey = null,
                preferredGalleryPackage = null,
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
                .putBoolean("auto_wide_selfie", state.autoWideSelfie)
                .putString("accent_theme", state.accentTheme.name)
                .putBoolean("user_picked_profile", state.userPickedProfile)
                .putString("last_lens_key", state.lastLensKey)
                .putString("preferred_gallery_pkg", state.preferredGalleryPackage)
                .putInt("fps", e.fps)
                .putInt("flash_mode", e.flashMode)
                .putBoolean("ois_enabled", e.oisEnabled)
                .putBoolean("audio_enabled", e.audioEnabled)
                .putString("video_profile", e.videoProfile.name)
                .putInt("video_bitrate_mbps", e.videoBitrateMbps)
                .putString("photo_aspect", e.photoAspect.name)
                .putString("photo_size_key", e.selectedPhotoSizeKey)
                .putString("processing_preset", e.processingPreset.name)
                .putString("nr_mode", e.noiseReductionMode.name)
                .putString("edge_mode", e.edgeMode.name)
                .putString("shading_mode", e.shadingMode.name)
                .putString("distortion_mode", e.distortionMode.name)
                .putString("hot_pixel_mode", e.hotPixelMode.name)
                .putString("aberration_mode", e.aberrationMode.name)
                .putString("color_mode", e.colorCorrectionMode.name)
                .putInt("jpeg_quality", e.jpegQuality)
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
