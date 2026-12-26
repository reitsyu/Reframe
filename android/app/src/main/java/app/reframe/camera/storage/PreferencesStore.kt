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
import app.reframe.camera.engine.VideoAspect
import app.reframe.camera.engine.VideoCodec
import app.reframe.camera.engine.VideoProfile
import app.reframe.camera.ui.GridMode
import app.reframe.camera.ui.ReframeAccent
import org.json.JSONObject

data class PersistedAppState(
    val mode: ReframeMode,
    val preset: OpenGatePreset,
    val gridMode: GridMode,
    val showHistogram: Boolean,
    val showLevel: Boolean,
    val showFocusPeaking: Boolean = false,
    val showClippingZebras: Boolean = false,
    val autoPeakingInMf: Boolean = true,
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
            val grid = readEnum("grid_mode", GridMode.THIRDS)
            val accentTheme = readEnum("accent_theme", ReframeAccent.SNOW)
            val videoProfile = parseVideoProfile(prefs.getString("video_profile", null), VideoProfile.STANDARD)
            val videoCodec = parseVideoCodec(prefs.getString("video_codec", null), VideoCodec.AUTO)
            val photoFormat = parsePhotoFormat(prefs.getString("photo_format", null), PhotoFormat.JPEG)
            val filePrefix = MediaStorage.sanitizePrefix(prefs.getString("file_prefix", "RF") ?: "RF")
            val photoAspect = readEnum("photo_aspect", PhotoAspect.RATIO_4_3)
            val videoAspect = readEnum("video_aspect", VideoAspect.RATIO_4_3)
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
                videoCodec = videoCodec,
                videoBitrateMbps = prefs.getInt("video_bitrate_mbps", 30).coerceIn(10, 200),
                videoAspect = videoAspect,
                selectedVideoSizeKey = prefs.getString("video_size_key", null),
                videoShutterAsSpeed = prefs.getBoolean("video_shutter_as_speed", true),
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
                jpegQuality = prefs.getInt("jpeg_quality", 96).coerceIn(85, 100),
                vocalClarityAudio = prefs.getBoolean("vocal_clarity_audio", false),
                lockWbExposureOnRecord = prefs.getBoolean("lock_wb_exp_rec", false),
                logLift = prefs.getFloat("log_lift", 0.0f).coerceIn(-0.25f, 0.70f)
            )

            PersistedAppState(
                mode = mode,
                preset = preset,
                gridMode = grid,
                showHistogram = prefs.getBoolean("show_histogram", false),
                showLevel = prefs.getBoolean("show_level", false),
                showFocusPeaking = prefs.getBoolean("show_focus_peaking", false),
                showClippingZebras = prefs.getBoolean("show_clipping_zebras", false),
                autoPeakingInMf = prefs.getBoolean("auto_peaking_mf", true),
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
                .putString("grid_mode", state.gridMode.name)
                .putBoolean("show_histogram", state.showHistogram)
                .putBoolean("show_level", state.showLevel)
                .putBoolean("show_focus_peaking", state.showFocusPeaking)
                .putBoolean("show_clipping_zebras", state.showClippingZebras)
                .putBoolean("auto_peaking_mf", state.autoPeakingInMf)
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
                .putString("video_codec", e.videoCodec.name)
                .putInt("video_bitrate_mbps", e.videoBitrateMbps)
                .putString("video_aspect", e.videoAspect.name)
                .putString("video_size_key", e.selectedVideoSizeKey)
                .putBoolean("video_shutter_as_speed", e.videoShutterAsSpeed)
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
                .putBoolean("vocal_clarity_audio", e.vocalClarityAudio)
                .putBoolean("lock_wb_exp_rec", e.lockWbExposureOnRecord)
                .putFloat("log_lift", e.logLift.coerceIn(-0.25f, 0.70f))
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
            put("schemaVersion", 4)
            put("appVersion", "0.4.81")
            put("mode", state.mode.name)
            put("preset", state.preset.name)
            put("grid_mode", state.gridMode.name)
            put("show_histogram", state.showHistogram)
            put("show_level", state.showLevel)
            put("show_focus_peaking", state.showFocusPeaking)
            put("show_clipping_zebras", state.showClippingZebras)
            put("auto_peaking_mf", state.autoPeakingInMf)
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
                    put("video_codec", e.videoCodec.name)
                    put("video_bitrate_mbps", e.videoBitrateMbps)
                    put("video_aspect", e.videoAspect.name)
                    if (e.selectedVideoSizeKey != null) {
                        put("video_size_key", e.selectedVideoSizeKey)
                    }
                    put("video_shutter_as_speed", e.videoShutterAsSpeed)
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
                    put("vocal_clarity_audio", e.vocalClarityAudio)
                    put("lock_wb_exp_rec", e.lockWbExposureOnRecord)
                    put("log_lift", e.logLift.toDouble())
                }
            )
        }.toString(2)
    }

    fun importFromJson(raw: String, fallback: PersistedAppState): PersistedAppState? {
        return try {
            val root = JSONObject(raw)
            // Accept Android ("exposure"), web preview ("settings"), or flat root JSON from any version
            val expObj = root.optJSONObject("exposure")
                ?: root.optJSONObject("settings")
                ?: root
            val eFallback = fallback.exposure

            val rawPhotoSize = optNullableString(expObj, "photo_size_key", "photoSizeKey", "selectedPhotoSizeKey")
            val rawGalleryPkg = optNullableString(root, "preferred_gallery_pkg", "preferredGalleryPackage")

            val importedExposure = eFallback.copy(
                fps = optIntAny(expObj, root, eFallback.fps, "fps").coerceIn(24, 60),
                flashMode = optIntAny(expObj, root, eFallback.flashMode, "flash_mode", "flashMode").coerceIn(0, 3),
                oisEnabled = optBoolAny(expObj, root, eFallback.oisEnabled, "ois_enabled", "oisEnabled"),
                audioEnabled = optBoolAny(expObj, root, eFallback.audioEnabled, "audio_enabled", "audioEnabled"),
                videoProfile = parseVideoProfile(
                    optStringAny(expObj, root, "video_profile", "videoProfile"),
                    eFallback.videoProfile
                ),
                videoCodec = parseVideoCodec(
                    optStringAny(expObj, root, "video_codec", "videoCodec", "codec"),
                    eFallback.videoCodec
                ),
                videoBitrateMbps = optIntAny(
                    expObj,
                    root,
                    eFallback.videoBitrateMbps,
                    "video_bitrate_mbps",
                    "videoBitrateMbps"
                ).coerceIn(10, 200),
                videoAspect = parseVideoAspect(
                    optStringAny(expObj, root, "video_aspect", "videoAspect"),
                    eFallback.videoAspect
                ),
                selectedVideoSizeKey = if (expObj.has("video_size_key") || expObj.has("videoSizeKey") || expObj.has("selectedVideoSizeKey")) {
                    optNullableString(expObj, "video_size_key", "videoSizeKey", "selectedVideoSizeKey")
                } else {
                    eFallback.selectedVideoSizeKey
                },
                videoShutterAsSpeed = optBoolAny(
                    expObj,
                    root,
                    eFallback.videoShutterAsSpeed,
                    "video_shutter_as_speed",
                    "videoShutterAsSpeed"
                ),
                photoFormat = parsePhotoFormat(
                    optStringAny(expObj, root, "photo_format", "photoFormat"),
                    eFallback.photoFormat
                ),
                filePrefix = MediaStorage.sanitizePrefix(
                    optStringAny(expObj, root, "file_prefix", "filePrefix") ?: eFallback.filePrefix
                ),
                photoAspect = parsePhotoAspect(
                    optStringAny(expObj, root, "photo_aspect", "photoAspect"),
                    eFallback.photoAspect
                ),
                selectedPhotoSizeKey = if (expObj.has("photo_size_key") || expObj.has("photoSizeKey") || expObj.has("selectedPhotoSizeKey")) {
                    rawPhotoSize
                } else {
                    eFallback.selectedPhotoSizeKey
                },
                processingPreset = parseProcessingPreset(
                    optStringAny(expObj, root, "processing_preset", "processingPreset"),
                    eFallback.processingPreset
                ),
                noiseReductionMode = parseIspLevel(
                    optStringAny(expObj, root, "nr_mode", "noiseReductionMode", "noiseReduction"),
                    eFallback.noiseReductionMode
                ),
                edgeMode = parseIspLevel(
                    optStringAny(expObj, root, "edge_mode", "edgeMode", "sharpening"),
                    eFallback.edgeMode
                ),
                shadingMode = parseIspLevel(
                    optStringAny(expObj, root, "shading_mode", "shadingMode"),
                    eFallback.shadingMode
                ),
                distortionMode = parseIspLevel(
                    optStringAny(expObj, root, "distortion_mode", "distortionMode"),
                    eFallback.distortionMode
                ),
                hotPixelMode = parseIspLevel(
                    optStringAny(expObj, root, "hot_pixel_mode", "hotPixelMode"),
                    eFallback.hotPixelMode
                ),
                aberrationMode = parseIspLevel(
                    optStringAny(expObj, root, "aberration_mode", "aberrationMode"),
                    eFallback.aberrationMode
                ),
                colorCorrectionMode = parseIspLevel(
                    optStringAny(expObj, root, "color_mode", "colorCorrectionMode"),
                    eFallback.colorCorrectionMode
                ),
                jpegQuality = optIntAny(
                    expObj,
                    root,
                    eFallback.jpegQuality,
                    "jpeg_quality",
                    "jpegQuality"
                ).coerceIn(85, 100),
                vocalClarityAudio = optBoolAny(
                    expObj,
                    root,
                    eFallback.vocalClarityAudio,
                    "vocal_clarity_audio",
                    "vocalClarityAudio"
                ),
                lockWbExposureOnRecord = optBoolAny(
                    expObj,
                    root,
                    eFallback.lockWbExposureOnRecord,
                    "lock_wb_exp_rec",
                    "lockWbExposureOnRecord"
                ),
                logLift = optFloatAny(
                    expObj,
                    root,
                    eFallback.logLift,
                    "log_lift",
                    "logLift"
                ).coerceIn(-0.25f, 0.70f)
            )

            val imported = fallback.copy(
                mode = parseEnumCaseInsensitive(optStringAny(root, expObj, "mode"), fallback.mode),
                preset = parsePreset(optStringAny(root, expObj, "preset", "openGateId"), fallback.preset),
                gridMode = parseGridMode(optStringAny(root, expObj, "grid_mode", "gridMode", "gridOverlay"), fallback.gridMode),
                showHistogram = optBoolAny(root, expObj, fallback.showHistogram, "show_histogram", "showHistogram"),
                showLevel = optBoolAny(root, expObj, fallback.showLevel, "show_level", "showLevel", "horizonLevel"),
                showFocusPeaking = optBoolAny(root, expObj, fallback.showFocusPeaking, "show_focus_peaking", "showFocusPeaking", "peaking"),
                showClippingZebras = optBoolAny(root, expObj, fallback.showClippingZebras, "show_clipping_zebras", "showClippingZebras", "zebras"),
                autoPeakingInMf = optBoolAny(root, expObj, fallback.autoPeakingInMf, "auto_peaking_mf", "autoPeakingInMf"),
                animationsEnabled = optBoolAny(root, expObj, fallback.animationsEnabled, "animations_enabled", "animationsEnabled"),
                showProBarInPhoto = optBoolAny(root, expObj, fallback.showProBarInPhoto, "show_pro_bar_photo", "showProBarInPhoto"),
                volumeShutterEnabled = optBoolAny(root, expObj, fallback.volumeShutterEnabled, "volume_shutter", "volumeShutterEnabled"),
                keepScreenOn = optBoolAny(root, expObj, fallback.keepScreenOn, "keep_screen_on", "keepScreenOn"),
                autoWideSelfie = optBoolAny(root, expObj, fallback.autoWideSelfie, "auto_wide_selfie", "autoWideSelfie"),
                accentTheme = parseAccent(optStringAny(root, expObj, "accent_theme", "accentTheme"), fallback.accentTheme),
                userPickedProfile = optBoolAny(root, expObj, fallback.userPickedProfile, "user_picked_profile", "userPickedProfile"),
                preferredGalleryPackage = if (root.has("preferred_gallery_pkg") || root.has("preferredGalleryPackage")) {
                    rawGalleryPkg
                } else {
                    fallback.preferredGalleryPackage
                },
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
        gridMode = GridMode.THIRDS,
        showHistogram = false,
        showLevel = false,
        showFocusPeaking = false,
        showClippingZebras = false,
        autoPeakingInMf = true,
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

    private fun normalize(raw: String?): String =
        raw?.trim()?.uppercase()?.replace('-', '_')?.replace(' ', '_') ?: ""

    private fun optStringAny(primary: JSONObject, secondary: JSONObject, vararg keys: String): String? {
        for (obj in arrayOf(primary, secondary)) {
            for (k in keys) {
                if (obj.has(k) && !obj.isNull(k)) {
                    val v = obj.optString(k, "").trim()
                    if (v.isNotEmpty()) return v
                }
            }
        }
        return null
    }

    private fun optNullableString(obj: JSONObject, vararg keys: String): String? {
        for (k in keys) {
            if (obj.has(k)) {
                return if (obj.isNull(k)) null else obj.optString(k, "").trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    private fun optIntAny(primary: JSONObject, secondary: JSONObject, fallback: Int, vararg keys: String): Int {
        for (obj in arrayOf(primary, secondary)) {
            for (k in keys) {
                if (obj.has(k) && !obj.isNull(k)) {
                    val v = obj.opt(k)
                    when (v) {
                        is Number -> return v.toInt()
                        is String -> v.trim().toIntOrNull()?.let { return it }
                    }
                }
            }
        }
        return fallback
    }

    private fun optBoolAny(primary: JSONObject, secondary: JSONObject, fallback: Boolean, vararg keys: String): Boolean {
        for (obj in arrayOf(primary, secondary)) {
            for (k in keys) {
                if (obj.has(k) && !obj.isNull(k)) {
                    val v = obj.opt(k)
                    when (v) {
                        is Boolean -> return v
                        is String -> when (v.trim().lowercase()) {
                            "true", "1", "yes", "on" -> return true
                            "false", "0", "no", "off" -> return false
                        }
                        is Number -> return v.toInt() != 0
                    }
                }
            }
        }
        return fallback
    }

    private fun optFloatAny(primary: JSONObject, secondary: JSONObject, fallback: Float, vararg keys: String): Float {
        for (obj in arrayOf(primary, secondary)) {
            for (k in keys) {
                if (obj.has(k) && !obj.isNull(k)) {
                    val v = obj.opt(k)
                    when (v) {
                        is Number -> return v.toFloat()
                        is String -> v.trim().toFloatOrNull()?.let { return it }
                    }
                }
            }
        }
        return fallback
    }

    private fun parseVideoProfile(raw: String?, fallback: VideoProfile): VideoProfile {
        return when (normalize(raw)) {
            "STANDARD", "REC709", "709" -> VideoProfile.STANDARD
            "FLAT", "FLAT_NEUTRAL" -> VideoProfile.FLAT
            "DIRECT_LOG", "LOG" -> VideoProfile.DIRECT_LOG
            "S_LOG_STYLE", "S_LOG", "CLOG", "C_LOG", "CINEMA_LOG" -> VideoProfile.S_LOG_STYLE
            "SAMSUNG_LOG", "SAMSUNG", "SLOG" -> VideoProfile.SAMSUNG_LOG
            "SLOG3_10BIT", "SLOG3", "SONY_SLOG3", "SONY_SLOG3_10BIT", "S_LOG3" -> VideoProfile.SLOG3_10BIT
            "HLG10", "HLG", "HLG_10" -> VideoProfile.HLG10
            else -> parseEnumCaseInsensitive(raw, fallback)
        }
    }

    private fun parseVideoCodec(raw: String?, fallback: VideoCodec): VideoCodec {
        return when (normalize(raw)) {
            "AUTO", "BEST" -> VideoCodec.AUTO
            "HEVC", "H265", "H.265", "HEVC_10_422", "HEVC_10_420" -> VideoCodec.HEVC
            "H264", "AVC", "H.264", "H264_8_420" -> VideoCodec.H264
            "AV1", "AV01" -> VideoCodec.AV1
            "MPEG4", "MPEG_4", "MPEG4_SP", "MP4" -> VideoCodec.MPEG4
            else -> parseEnumCaseInsensitive(raw, fallback)
        }
    }

    private fun parsePhotoFormat(raw: String?, fallback: PhotoFormat): PhotoFormat {
        return when (normalize(raw)) {
            "JPEG", "JPG", "JPEG_SDR" -> PhotoFormat.JPEG
            "HEIC", "HEIF", "HEIF_10BIT" -> PhotoFormat.HEIC
            "PNG", "PNG_LOSSLESS" -> PhotoFormat.PNG
            "DNG", "RAW", "DNG_12BIT" -> PhotoFormat.DNG
            else -> parseEnumCaseInsensitive(raw, fallback)
        }
    }

    private fun parsePhotoAspect(raw: String?, fallback: PhotoAspect): PhotoAspect {
        return when (normalize(raw)) {
            "RATIO_4_3", "4:3", "4_3" -> PhotoAspect.RATIO_4_3
            "RATIO_16_9", "16:9", "16_9" -> PhotoAspect.RATIO_16_9
            "RATIO_1_1", "1:1", "1_1" -> PhotoAspect.RATIO_1_1
            "RATIO_3_2", "3:2", "3_2" -> PhotoAspect.RATIO_3_2
            "RATIO_5_4", "5:4", "5_4" -> PhotoAspect.RATIO_5_4
            "RATIO_2_1", "2:1", "2_1" -> PhotoAspect.RATIO_2_1
            "RATIO_SCOPE", "2.39:1", "239_1", "SCOPE" -> PhotoAspect.RATIO_SCOPE
            "RATIO_FULL", "FULL" -> PhotoAspect.RATIO_FULL
            else -> parseEnumCaseInsensitive(raw, fallback)
        }
    }

    private fun parseVideoAspect(raw: String?, fallback: VideoAspect): VideoAspect {
        return when (normalize(raw)) {
            "RATIO_4_3", "4:3", "4_3", "OG", "OPEN_GATE" -> VideoAspect.RATIO_4_3
            "RATIO_16_9", "16:9", "16_9" -> VideoAspect.RATIO_16_9
            "RATIO_3_2", "3:2", "3_2" -> VideoAspect.RATIO_3_2
            "RATIO_5_4", "5:4", "5_4" -> VideoAspect.RATIO_5_4
            "RATIO_1_1", "1:1", "1_1" -> VideoAspect.RATIO_1_1
            "RATIO_2_1", "2:1", "2_1" -> VideoAspect.RATIO_2_1
            "RATIO_SCOPE", "2.39:1", "239_1", "SCOPE" -> VideoAspect.RATIO_SCOPE
            else -> parseEnumCaseInsensitive(raw, fallback)
        }
    }

    private fun parseProcessingPreset(raw: String?, fallback: ProcessingPreset): ProcessingPreset {
        return when (normalize(raw)) {
            "NATURAL", "OPENCAM" -> ProcessingPreset.NATURAL
            "BALANCED", "DAILY" -> ProcessingPreset.BALANCED
            "RAW_LOOK", "RAW", "LOW" -> ProcessingPreset.RAW_LOOK
            "CRISP", "HQ" -> ProcessingPreset.CRISP
            else -> parseEnumCaseInsensitive(raw, fallback)
        }
    }

    private fun parseIspLevel(raw: String?, fallback: IspLevel): IspLevel {
        return when (normalize(raw)) {
            "OFF", "NONE" -> IspLevel.OFF
            "MINIMAL", "MIN", "LOW" -> IspLevel.MINIMAL
            "FAST", "DAILY", "NATURAL", "MEDIUM" -> IspLevel.FAST
            "HIGH_QUALITY", "HQ", "HIGH" -> IspLevel.HIGH_QUALITY
            else -> parseEnumCaseInsensitive(raw, fallback)
        }
    }

    private fun parseAccent(raw: String?, fallback: ReframeAccent): ReframeAccent {
        return when (normalize(raw)) {
            "SNOW", "MONO", "WHITE" -> ReframeAccent.SNOW
            "AMBER", "YELLOW", "GOLD" -> ReframeAccent.AMBER
            "GLACIER", "BLUE" -> ReframeAccent.GLACIER
            "EMERALD", "GREEN" -> ReframeAccent.EMERALD
            "CORAL", "RED", "ORANGE" -> ReframeAccent.CORAL
            "IRIS", "PURPLE", "VIOLET" -> ReframeAccent.IRIS
            else -> parseEnumCaseInsensitive(raw, fallback)
        }
    }

    private fun parseGridMode(raw: String?, fallback: GridMode): GridMode {
        return when (normalize(raw)) {
            "OFF", "NONE" -> GridMode.OFF
            "THIRDS", "3X3" -> GridMode.THIRDS
            "GOLDEN" -> GridMode.GOLDEN
            "CROSS", "CROSSHAIR", "DIAGONAL" -> GridMode.CROSS
            else -> parseEnumCaseInsensitive(raw, fallback)
        }
    }

    private fun parsePreset(raw: String?, fallback: OpenGatePreset): OpenGatePreset {
        return when (normalize(raw)) {
            "OG_4K", "4K_OG", "4K" -> OpenGatePreset.OG_4K
            "OG_32K", "3.2K_OG" -> OpenGatePreset.OG_32K
            "OG_28K", "2.8K_OG", "28K" -> OpenGatePreset.OG_28K
            "OG_2K", "2K_OG" -> OpenGatePreset.OG_2K
            "OG_2040", "2040_OG", "2040X1536" -> OpenGatePreset.OG_2040
            "OG_1440", "1440_OG" -> OpenGatePreset.OG_1440
            "OG_1600", "1600_OG", "1600X1200" -> OpenGatePreset.OG_1600
            "OG_1080", "1080_OG" -> OpenGatePreset.OG_1080
            "CROP_4K_169", "4K_169" -> OpenGatePreset.CROP_4K_169
            "VID_1440_169", "1440P_169" -> OpenGatePreset.VID_1440_169
            "VID_1080_169", "1080P_169" -> OpenGatePreset.VID_1080_169
            "VID_720_169", "720P_169" -> OpenGatePreset.VID_720_169
            else -> parseEnumCaseInsensitive(raw, fallback)
        }
    }

    private inline fun <reified T : Enum<T>> readEnum(key: String, fallback: T): T {
        val raw = prefs.getString(key, null) ?: return fallback
        return parseEnumCaseInsensitive(raw, fallback)
    }

    private inline fun <reified T : Enum<T>> parseEnumCaseInsensitive(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        val norm = normalize(raw)
        return enumValues<T>().firstOrNull { it.name.equals(norm, ignoreCase = true) } ?: fallback
    }

    private companion object {
        const val PREFS_NAME = "reframe_prefs"
    }
}
