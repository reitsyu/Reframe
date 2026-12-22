package app.reframe.camera.storage

import android.content.Context
import android.content.SharedPreferences
import app.reframe.camera.engine.IspLevel
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.OpenGatePreset
import app.reframe.camera.engine.PhotoAspect
import app.reframe.camera.engine.PhotoFormat
import app.reframe.camera.engine.ProcessingPreset
import app.reframe.camera.engine.ReframeMode
import app.reframe.camera.engine.VideoProfile
import app.reframe.camera.ui.FrameGuide
import app.reframe.camera.ui.GridMode
import app.reframe.camera.ui.ReframeAccent
import org.json.JSONObject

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
 * Lightweight SharedPreferences persistence + JSON preset backup (export/import)
 * so all user camera, format, file prefix, video profile, bitrate, theme, and
 * processing preferences survive app restarts and future APK updates.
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
            val accentTheme = readEnum("accent_theme", ReframeAccent.SNOW)
            val videoProfile = readEnum("video_profile", VideoProfile.STANDARD)
            val photoFormat = readEnum("photo_format", PhotoFormat.JPEG)
            val filePrefix = MediaStorage.sanitizePrefix(prefs.getString("file_prefix", "RF") ?: "RF")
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
                flashMode = prefs.getInt("flash_mode", 0).coerceIn(0, 3),
                oisEnabled = prefs.getBoolean("ois_enabled", true),
                audioEnabled = prefs.getBoolean("audio_enabled", true),
                videoProfile = videoProfile,
                videoBitrateMbps = prefs.getInt("video_bitrate_mbps", 30).coerceIn(10, 200),
                photoFormat = photoFormat,
                filePrefix = filePrefix,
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
            defaultState()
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
                .putInt("flash_mode", e.flashMode.coerceIn(0, 3))
                .putBoolean("ois_enabled", e.oisEnabled)
                .putBoolean("audio_enabled", e.audioEnabled)
                .putString("video_profile", e.videoProfile.name)
                .putInt("video_bitrate_mbps", e.videoBitrateMbps)
                .putString("photo_format", e.photoFormat.name)
                .putString("file_prefix", MediaStorage.sanitizePrefix(e.filePrefix))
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

    fun resetDefaults(): PersistedAppState {
        val fresh = defaultState()
        try {
            prefs.edit().clear().apply()
        } catch (_: Throwable) {
            // ignore
        }
        save(fresh)
        return fresh
    }

    fun exportToJson(state: PersistedAppState): String {
        val e = state.exposure
        return JSONObject().apply {
            put("app", "Reframe")
            put("schemaVersion", 1)
            put("appVersion", "0.4.3")
            put("mode", state.mode.name)
            put("preset", state.preset.name)
            put("frame_guide", state.frameGuide.name)
            put("grid_mode", state.gridMode.name)
            put("show_histogram", state.showHistogram)
            put("show_level", state.showLevel)
            put("animations_enabled", state.animationsEnabled)
            put("show_pro_bar_photo", state.showProBarInPhoto)
            put("volume_shutter", state.volumeShutterEnabled)
            put("keep_screen_on", state.keepScreenOn)
            put("auto_wide_selfie", state.autoWideSelfie)
            put("accent_theme", state.accentTheme.name)
            put("user_picked_profile", state.userPickedProfile)
            if (state.preferredGalleryPackage != null) {
                put("preferred_gallery_pkg", state.preferredGalleryPackage)
            }
            put(
                "exposure",
                JSONObject().apply {
                    put("fps", e.fps)
                    put("flash_mode", e.flashMode.coerceIn(0, 3))
                    put("ois_enabled", e.oisEnabled)
                    put("audio_enabled", e.audioEnabled)
                    put("video_profile", e.videoProfile.name)
                    put("video_bitrate_mbps", e.videoBitrateMbps)
                    put("photo_format", e.photoFormat.name)
                    put("file_prefix", MediaStorage.sanitizePrefix(e.filePrefix))
                    put("photo_aspect", e.photoAspect.name)
                    if (e.selectedPhotoSizeKey != null) {
                        put("photo_size_key", e.selectedPhotoSizeKey)
                    }
                    put("processing_preset", e.processingPreset.name)
                    put("nr_mode", e.noiseReductionMode.name)
                    put("edge_mode", e.edgeMode.name)
                    put("shading_mode", e.shadingMode.name)
                    put("distortion_mode", e.distortionMode.name)
                    put("hot_pixel_mode", e.hotPixelMode.name)
                    put("aberration_mode", e.aberrationMode.name)
                    put("color_mode", e.colorCorrectionMode.name)
                    put("jpeg_quality", e.jpegQuality)
                }
            )
        }.toString(2)
    }

    fun importFromJson(raw: String, fallback: PersistedAppState): PersistedAppState? {
        return try {
            val root = JSONObject(raw)
            val expObj = root.optJSONObject("exposure") ?: root
            val eFallback = fallback.exposure

            val importedExposure = eFallback.copy(
                fps = expObj.optInt("fps", eFallback.fps).coerceIn(24, 60),
                flashMode = expObj.optInt("flash_mode", eFallback.flashMode).coerceIn(0, 3),
                oisEnabled = expObj.optBoolean("ois_enabled", eFallback.oisEnabled),
                audioEnabled = expObj.optBoolean("audio_enabled", eFallback.audioEnabled),
                videoProfile = parseEnum(expObj.optString("video_profile"), eFallback.videoProfile),
                videoBitrateMbps = expObj.optInt("video_bitrate_mbps", eFallback.videoBitrateMbps).coerceIn(10, 200),
                photoFormat = parseEnum(expObj.optString("photo_format"), eFallback.photoFormat),
                filePrefix = MediaStorage.sanitizePrefix(expObj.optString("file_prefix", eFallback.filePrefix)),
                photoAspect = parseEnum(expObj.optString("photo_aspect"), eFallback.photoAspect),
                selectedPhotoSizeKey = if (expObj.has("photo_size_key") && !expObj.isNull("photo_size_key")) {
                    expObj.optString("photo_size_key").takeIf { it.isNotBlank() }
                } else null,
                processingPreset = parseEnum(expObj.optString("processing_preset"), eFallback.processingPreset),
                noiseReductionMode = parseEnum(expObj.optString("nr_mode"), eFallback.noiseReductionMode),
                edgeMode = parseEnum(expObj.optString("edge_mode"), eFallback.edgeMode),
                shadingMode = parseEnum(expObj.optString("shading_mode"), eFallback.shadingMode),
                distortionMode = parseEnum(expObj.optString("distortion_mode"), eFallback.distortionMode),
                hotPixelMode = parseEnum(expObj.optString("hot_pixel_mode"), eFallback.hotPixelMode),
                aberrationMode = parseEnum(expObj.optString("aberration_mode"), eFallback.aberrationMode),
                colorCorrectionMode = parseEnum(expObj.optString("color_mode"), eFallback.colorCorrectionMode),
                jpegQuality = expObj.optInt("jpeg_quality", eFallback.jpegQuality).coerceIn(85, 100)
            )

            val imported = fallback.copy(
                mode = parseEnum(root.optString("mode"), fallback.mode),
                preset = parseEnum(root.optString("preset"), fallback.preset),
                frameGuide = parseEnum(root.optString("frame_guide"), fallback.frameGuide),
                gridMode = parseEnum(root.optString("grid_mode"), fallback.gridMode),
                showHistogram = root.optBoolean("show_histogram", fallback.showHistogram),
                showLevel = root.optBoolean("show_level", fallback.showLevel),
                animationsEnabled = root.optBoolean("animations_enabled", fallback.animationsEnabled),
                showProBarInPhoto = root.optBoolean("show_pro_bar_photo", fallback.showProBarInPhoto),
                volumeShutterEnabled = root.optBoolean("volume_shutter", fallback.volumeShutterEnabled),
                keepScreenOn = root.optBoolean("keep_screen_on", fallback.keepScreenOn),
                autoWideSelfie = root.optBoolean("auto_wide_selfie", fallback.autoWideSelfie),
                accentTheme = parseEnum(root.optString("accent_theme"), fallback.accentTheme),
                userPickedProfile = root.optBoolean("user_picked_profile", fallback.userPickedProfile),
                preferredGalleryPackage = if (root.has("preferred_gallery_pkg") && !root.isNull("preferred_gallery_pkg")) {
                    root.optString("preferred_gallery_pkg").takeIf { it.isNotBlank() }
                } else fallback.preferredGalleryPackage,
                exposure = importedExposure
            )
            save(imported)
            imported
        } catch (_: Throwable) {
            null
        }
    }

    private fun defaultState(): PersistedAppState = PersistedAppState(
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
        accentTheme = ReframeAccent.SNOW,
        userPickedProfile = false,
        lastLensKey = null,
        preferredGalleryPackage = null,
        exposure = ManualExposureState()
    )

    private inline fun <reified T : Enum<T>> readEnum(key: String, fallback: T): T {
        val raw = prefs.getString(key, null) ?: return fallback
        return parseEnum(raw, fallback)
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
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
