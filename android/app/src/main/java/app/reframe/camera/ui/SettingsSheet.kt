package app.reframe.camera.ui

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reframe.camera.engine.Camera2Engine
import app.reframe.camera.engine.DetectedLens
import app.reframe.camera.engine.IspLevel
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.OpenGatePreset
import app.reframe.camera.engine.PhotoAspect
import app.reframe.camera.engine.PhotoFormat
import app.reframe.camera.engine.VideoAspect
import app.reframe.camera.engine.VideoCodec
import app.reframe.camera.engine.VideoProfile
import app.reframe.camera.storage.MediaStorage
import kotlin.math.abs
import kotlin.math.roundToInt

enum class GridMode(val label: String) {
    OFF("Off"),
    THIRDS("3×3"),
    GOLDEN("Golden"),
    CROSS("Cross")
}

private enum class SettingsTab(val label: String) {
    PHOTO("Photo"),
    VIDEO("Video"),
    ASSISTS("Assists"),
    GENERAL("General")
}

private enum class BadgeKind {
    CAMERA, SLIDERS, FRAME, FILM, SPEED, RATIO, SOUND, GRID, MOTION, PALETTE, FACES, GALLERY, SAVE, INFO, SPARK, HEART
}

data class GalleryAppOption(
    val packageName: String?,
    val label: String
)

private object SettingsColors {
    val Bg = Color(0xFF0C0C0F)
    val Surface = Color(0xFF18181D)
    val SurfaceElevated = Color(0xFF222229)
    val TabTrack = Color(0xFF15151A)
    val TabActive = Color(0xFF2B2B33)
    val Border = Color(0x18FFFFFF)
    val Divider = Color(0x14FFFFFF)
    val Ink = Color(0xFFF5F5F7)
    val Muted = Color(0xBCFFFFFF)
    val Subtle = Color(0x94FFFFFF)
    val GoodGreen = Color(0xFF34D399)
    val GoodContainer = Color(0x2634D399)
}

/**
 * Material 3–inspired expressive tonal Settings screen for Reframe.
 * keeps Photo (with clean Open Camera–style Camera2 ISP processing & Group Selfie auto-wide),
 * Video (exact Log & Samsung Log transfer curves, auto-detected codecs & 30 Mbps default bitrate),
 * and General (Accent Theme picker, Gallery app, universal JSON backup & diagnostics) organized
 * into high-contrast rounded containers with vector badges.
 */
@Composable
fun SettingsSheet(
    initialVideoTab: Boolean,
    activeLens: DetectedLens?,
    allLenses: List<DetectedLens>,
    rawDiagnostics: List<DetectedLens>,
    reportedCameraIds: List<String>,
    preset: OpenGatePreset,
    gridMode: GridMode,
    showHistogram: Boolean,
    showLevel: Boolean,
    showFocusPeaking: Boolean,
    showClippingZebras: Boolean,
    autoPeakingInMf: Boolean,
    animationsEnabled: Boolean,
    showProBarInPhoto: Boolean,
    volumeShutterEnabled: Boolean,
    keepScreenOn: Boolean,
    autoWideSelfie: Boolean,
    frontWideAvailable: Boolean,
    galleryApps: List<GalleryAppOption>,
    preferredGalleryPackage: String?,
    accent: ReframeAccent,
    exposure: ManualExposureState,
    onSelectPreset: (OpenGatePreset) -> Unit,
    onSelectFps: (Int) -> Unit,
    onSelectVideoProfile: (VideoProfile) -> Unit,
    onSelectBitrateMbps: (Int) -> Unit,
    onSelectGrid: (GridMode) -> Unit,
    onToggleHistogram: () -> Unit,
    onToggleLevel: () -> Unit,
    onToggleFocusPeaking: () -> Unit,
    onToggleClippingZebras: () -> Unit,
    onToggleAutoPeakingInMf: () -> Unit,
    onToggleAnimations: () -> Unit,
    onToggleProBarInPhoto: () -> Unit,
    onToggleVolumeShutter: () -> Unit,
    onToggleKeepScreenOn: () -> Unit,
    wysiwyg: Boolean = true,
    onToggleWysiwyg: () -> Unit = {},
    onToggleAutoWideSelfie: () -> Unit,
    onSelectGalleryApp: (String?) -> Unit,
    onSelectAccent: (ReframeAccent) -> Unit,
    onUpdateExposure: (ManualExposureState) -> Unit,
    onToggleOis: () -> Unit,
    onToggleAudio: () -> Unit,
    onToggleVocalAudio: () -> Unit,
    onToggleLockWbExposureOnRecord: () -> Unit,
    onChangeLogLift: (Float) -> Unit,
    onForceSelectLens: (DetectedLens) -> Unit,
    onExportPreset: () -> Unit,
    onImportPreset: () -> Unit,
    onResetDefaults: () -> Unit,
    onClose: () -> Unit
) {
    var activeTab by remember(initialVideoTab) {
        mutableStateOf(if (initialVideoTab) SettingsTab.VIDEO else SettingsTab.PHOTO)
    }
    var showLensInfo by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val view = LocalView.current

    val detectedCodecs = remember { Camera2Engine.detectSupportedVideoCodecs() }
    val effectiveCodec = remember(exposure.videoCodec, detectedCodecs) {
        Camera2Engine.resolveEffectiveVideoCodec(exposure.videoCodec, detectedCodecs)
    }

    // Collapsible accordion state — ALL cards start collapsed so Settings stays compact & scannable
    val expandedCards = remember {
        mutableStateMapOf(
            "photo_aspect" to false,
            "photo_format" to false,
            "photo_front" to false,
            "photo_isp" to false,
            "video_profile" to false,
            "video_codec" to false,
            "video_bitrate" to false,
            "video_size" to false,
            "video_audio" to false,
            "assist_guides" to false,
            "gen_theme" to false,
            "gen_gallery" to false,
            "gen_backup" to false,
            "gen_changelog" to false,
            "gen_thanks" to false
        )
    }
    val toggleCard: (String) -> Unit = { key ->
        ReframeHaptics.tick(context, view)
        expandedCards[key] = !(expandedCards[key] ?: false)
    }

    // System Back button / gesture returns from Diagnostics -> Settings -> Camera
    BackHandler(enabled = true) {
        if (showLensInfo) {
            showLensInfo = false
        } else {
            onClose()
        }
    }

    val maxW = activeLens?.maxOpenGateSize?.width ?: 4000
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SettingsColors.Bg)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .clickable(
                enabled = true,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {}
    ) {
        // Expressive top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(SettingsColors.Surface)
                    .border(0.75.dp, SettingsColors.Border, CircleShape)
                    .semantics {
                        role = Role.Button
                        contentDescription = if (showLensInfo) "Back to settings" else "Close settings"
                    }
                    .clickable {
                        ReframeHaptics.tick(context, view)
                        if (showLensInfo) showLensInfo = false else onClose()
                    },
                contentAlignment = Alignment.Center
            ) {
                BackArrowIcon(modifier = Modifier.size(20.dp), color = SettingsColors.Ink)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(
                    text = if (showLensInfo) "Camera diagnostics" else "Settings",
                    style = TextStyle(
                        color = SettingsColors.Ink,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.2).sp
                    )
                )
                BasicText(
                    text = if (showLensInfo) "${rawDiagnostics.size} Camera2 IDs probed" else "Reframe v0.4.81",
                    style = TextStyle(
                        color = SettingsColors.Subtle,
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 10.5.sp
                    )
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (showLensInfo) accent.container else SettingsColors.Surface)
                    .border(
                        width = 0.75.dp,
                        color = if (showLensInfo) accent.primary else SettingsColors.Border,
                        shape = CircleShape
                    )
                    .semantics {
                        role = Role.Button
                        contentDescription = if (showLensInfo) "Close camera diagnostics" else "Open camera diagnostics"
                    }
                    .clickable {
                        ReframeHaptics.tick(context, view)
                        showLensInfo = !showLensInfo
                    },
                contentAlignment = Alignment.Center
            ) {
                InfoCircleIcon(
                    modifier = Modifier.size(20.dp),
                    color = if (showLensInfo) accent.primary else SettingsColors.Ink
                )
            }
        }

        // Capsule Segmented Tab Switcher (Material 3 tonal track + raised indicator)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(SettingsColors.TabTrack)
                .border(0.75.dp, SettingsColors.Border, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SettingsTab.entries.forEach { tab ->
                val tabSelected = tab == activeTab && !showLensInfo
                val bg by animateColorAsState(
                    targetValue = if (tabSelected) SettingsColors.TabActive else Color.Transparent,
                    animationSpec = tween(if (animationsEnabled) 160 else 0),
                    label = "tabBg"
                )
                val fg by animateColorAsState(
                    targetValue = if (tabSelected) accent.primary else SettingsColors.Muted,
                    animationSpec = tween(if (animationsEnabled) 160 else 0),
                    label = "tabFg"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(bg)
                        .semantics {
                            role = Role.Tab
                            selected = tabSelected
                            contentDescription = "${tab.label} settings tab"
                        }
                        .clickable {
                            ReframeHaptics.tick(context, view)
                            showLensInfo = false
                            activeTab = tab
                        },
                    contentAlignment = Alignment.Center
                ) {
                    BasicText(
                        text = tab.label,
                        maxLines = 1,
                        style = TextStyle(
                            color = fg,
                            fontSize = 12.5.sp,
                            fontWeight = if (tabSelected) FontWeight.SemiBold else FontWeight.Medium
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (showLensInfo) {
                LensHardwareCard(
                    activeLens = activeLens,
                    rawDiagnostics = rawDiagnostics,
                    reportedCameraIds = reportedCameraIds,
                    accent = accent,
                    onForceSelectLens = { lens ->
                        onForceSelectLens(lens)
                        showLensInfo = false
                        onClose()
                    }
                )
            } else {
                when (activeTab) {
                    SettingsTab.PHOTO -> {
                        val isDng = exposure.photoFormat == PhotoFormat.DNG
                        val isPng = exposure.photoFormat == PhotoFormat.PNG
                        val isHeic = exposure.photoFormat == PhotoFormat.HEIC

                        SectionLabel("CAPTURE")

                        // Photo Aspect Ratio & Resolution (collapsible; disabled for RAW DNG)
                        val activeAspect = exposure.photoAspect
                        val useHeicSizes = isHeic && activeLens?.availableHeicSizes?.isNotEmpty() == true
                        val aspectSizes = remember(activeLens?.key, activeAspect, useHeicSizes) {
                            activeLens?.let {
                                if (useHeicSizes) {
                                    Camera2Engine.filterSizesForAspect(it.availableHeicSizes, activeAspect)
                                } else {
                                    Camera2Engine.companionPhotoSizesForAspect(it, activeAspect)
                                }
                            }?.take(8) ?: emptyList()
                        }
                        val currentSizeLabel = remember(activeLens?.key, activeAspect, exposure.selectedPhotoSizeKey, useHeicSizes, isDng) {
                            if (isDng) {
                                "Full uncropped sensor RAW (ignores aspect crop)"
                            } else {
                                val chosen = exposure.selectedPhotoSizeKey?.let { key ->
                                    aspectSizes.firstOrNull { "${it.width}x${it.height}" == key }
                                } ?: aspectSizes.firstOrNull()
                                if (chosen != null) {
                                    val mp = (chosen.width.toLong() * chosen.height.toLong()) / 1_000_000f
                                    "${chosen.width}×${chosen.height} · ${String.format("%.1f", mp)} MP"
                                } else {
                                    "Shape and resolution of saved photos"
                                }
                            }
                        }

                        CollapsibleSettingsCard(
                            kind = BadgeKind.CAMERA,
                            title = "Aspect & resolution",
                            subtitle = currentSizeLabel,
                            value = if (isDng) "RAW" else activeAspect.label,
                            expanded = expandedCards["photo_aspect"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            enabled = !isDng,
                            onToggle = { toggleCard("photo_aspect") }
                        ) {
                            BasicText(
                                text = "Choose the shape of your saved photos. 4:3 uses the full sensor with the most detail.",
                                style = TextStyle(color = SettingsColors.Muted, fontSize = 11.5.sp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            PhotoAspect.entries.chunked(4).forEach { ratioRow ->
                            Row(
                                modifier = Modifier.fillMaxWidth().alpha(if (isDng) 0.42f else 1f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ratioRow.forEach { aspect ->
                                    TonalChip(
                                        label = aspect.label,
                                        active = activeAspect == aspect && !isDng,
                                        accent = accent,
                                        modifier = Modifier.weight(1f),
                                        enabled = !isDng
                                    ) {
                                        onUpdateExposure(
                                            exposure.copy(
                                                photoAspect = aspect,
                                                selectedPhotoSizeKey = null
                                            )
                                        )
                                    }
                                }
                            }
                                Spacer(modifier = Modifier.height(6.dp))
                            }

                            if (isDng) {
                                Spacer(modifier = Modifier.height(8.dp))
                                BasicText(
                                    text = "RAW DNG always captures the full sensor frame before any crop is applied.",
                                    style = TextStyle(color = SettingsColors.Subtle, fontSize = 11.5.sp)
                                )
                            } else if (aspectSizes.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                CardDivider()
                                Spacer(modifier = Modifier.height(8.dp))
                                BasicText(
                                    text = if (activeAspect == PhotoAspect.RATIO_4_3) {
                                        "Pick a native 4:3 output size from this lens"
                                    } else {
                                        "Pick a supported ${activeAspect.label} ${if (useHeicSizes) "HEIC" else "JPEG"} size"
                                    },
                                    style = TextStyle(color = SettingsColors.Subtle, fontSize = 11.5.sp)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                aspectSizes.forEachIndexed { idx, sz ->
                                    val key = "${sz.width}x${sz.height}"
                                    val mp = (sz.width.toLong() * sz.height.toLong()) / 1_000_000f
                                    val isSelected = if (exposure.selectedPhotoSizeKey == null) idx == 0 else exposure.selectedPhotoSizeKey == key
                                    TonalSelectRow(
                                        title = "${sz.width}×${sz.height}",
                                        subtitle = if (idx == 0) "Highest detail available for ${activeAspect.label}" else "Smaller file size, faster saving",
                                        trailing = String.format("%.1f MP", mp),
                                        selected = isSelected,
                                        enabled = true,
                                        accent = accent
                                    ) {
                                        onUpdateExposure(exposure.copy(selectedPhotoSizeKey = key))
                                    }
                                }
                            }
                        }

                        // File Format & Naming Card (JPG, HEIC, PNG, DNG + prefix)
                        val activeFormat = exposure.photoFormat
                        val heicSupported = activeLens?.supportsHeic == true
                        val dngSupported = activeLens?.supportsRaw == true
                        val sampleName = remember(exposure.filePrefix, activeLens?.zoomLabel, activeFormat) {
                            MediaStorage.photoFileName(
                                prefix = exposure.filePrefix,
                                lensLabel = activeLens?.zoomLabel ?: "1×",
                                ext = activeFormat.ext
                            )
                        }

                        CollapsibleSettingsCard(
                            kind = BadgeKind.SAVE,
                            title = "File format & naming",
                            subtitle = "Save type, compression quality, and filename prefix",
                            value = activeFormat.shortLabel,
                            expanded = expandedCards["photo_format"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("photo_format") }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PhotoFormat.entries.forEach { fmt ->
                                    val supported = when (fmt) {
                                        PhotoFormat.HEIC -> heicSupported
                                        PhotoFormat.DNG -> dngSupported
                                        else -> true
                                    }
                                    TonalChip(
                                        label = fmt.shortLabel,
                                        active = activeFormat == fmt && supported,
                                        accent = accent,
                                        modifier = Modifier.weight(1f),
                                        enabled = supported
                                    ) {
                                        onUpdateExposure(
                                            exposure.copy(
                                                photoFormat = fmt,
                                                selectedPhotoSizeKey = null
                                            )
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            BasicText(
                                text = when (activeFormat) {
                                    PhotoFormat.JPEG -> "Works everywhere with natural color and fast saving."
                                    PhotoFormat.HEIC -> if (heicSupported) "Smaller files with cleaner gradients — ideal if your gallery supports HEIC." else "Not supported by this camera lens."
                                    PhotoFormat.PNG -> "Uncompressed lossless image saved without JPEG artifacts (larger files)."
                                    PhotoFormat.DNG -> if (dngSupported) "Unedited raw sensor file for heavy color and highlight recovery in Lightroom or similar apps." else "RAW DNG is not supported by this camera lens."
                                },
                                style = TextStyle(color = SettingsColors.Muted, fontSize = 11.5.sp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            CardDivider()
                            Spacer(modifier = Modifier.height(8.dp))
                            BasicText(
                                text = "Filename prefix",
                                style = TextStyle(color = SettingsColors.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            BasicText(
                                text = "Changes the opening tag on saved photos and videos.",
                                style = TextStyle(color = SettingsColors.Subtle, fontSize = 11.5.sp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("RF", "REFRAME", "IMG", "CAM").forEach { pfx ->
                                    TonalChip(
                                        label = pfx,
                                        active = exposure.filePrefix.equals(pfx, ignoreCase = true),
                                        accent = accent,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        onUpdateExposure(exposure.copy(filePrefix = pfx))
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SettingsColors.SurfaceElevated)
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                BasicText(
                                    text = "Example: $sampleName",
                                    style = TextStyle(
                                        color = accent.primary,
                                        fontFamily = FontFamily.SansSerif,
                                        fontSize = 10.5.sp
                                    )
                                )
                            }

                            val qualityEnabled = !isPng && !isDng
                            val qualityLabel = if (isHeic) "HEIC quality" else "JPEG quality"
                            Spacer(modifier = Modifier.height(12.dp))
                            CardDivider()
                            Spacer(modifier = Modifier.height(8.dp))
                            Column(modifier = Modifier.alpha(if (qualityEnabled) 1f else 0.42f)) {
                                CardValueRow(
                                    qualityLabel,
                                    when {
                                        isPng -> "Lossless"
                                        isDng -> "N/A"
                                        else -> "${exposure.jpegQuality}%"
                                    },
                                    accent
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                BasicText(
                                    text = when {
                                        isPng -> "Lossless PNG always preserves every pixel with no compression."
                                        isDng -> "RAW DNG stores unprocessed sensor data directly."
                                        else -> "Higher numbers preserve finer texture at slightly larger file sizes."
                                    },
                                    style = TextStyle(color = SettingsColors.Subtle, fontSize = 11.5.sp)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(92, 95, 98, 100).forEach { q ->
                                        TonalChip(
                                            label = "$q%",
                                            active = exposure.jpegQuality == q && qualityEnabled,
                                            accent = accent,
                                            modifier = Modifier.weight(1f),
                                            enabled = qualityEnabled
                                        ) {
                                            onUpdateExposure(exposure.copy(jpegQuality = q))
                                        }
                                    }
                                }
                            }
                        }

                        // Group Selfie Face-Detection Auto-Wide (Photo tab)
                        CollapsibleSettingsCard(
                            kind = BadgeKind.FACES,
                            title = "Group selfie auto-wide",
                            subtitle = "Automatically widens the selfie lens when friends join the frame",
                            value = if (!frontWideAvailable) "1× ONLY" else if (autoWideSelfie) "ON" else "OFF",
                            expanded = expandedCards["photo_front"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("photo_front") }
                        ) {
                            M3SwitchRow(
                                title = "Auto-switch for 2+ faces",
                                subtitle = if (frontWideAvailable) {
                                    "Zooms out to the wide selfie view when two or more people appear. Turning this off also saves battery."
                                } else {
                                    "This phone's front camera does not expose face detection or a wider lens."
                                },
                                checked = autoWideSelfie && frontWideAvailable,
                                enabled = frontWideAvailable,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleAutoWideSelfie
                            )
                        }

                        SectionLabel("IMAGE QUALITY")

                        // Moved from General so sharpening & noise live right where photographers look
                        CollapsibleSettingsCard(
                            kind = BadgeKind.SLIDERS,
                            title = "Sharpening & noise (ISP)",
                            subtitle = "Controls how clean or natural photos and videos look",
                            value = "ISP",
                            expanded = expandedCards["photo_isp"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("photo_isp") }
                        ) {
                            BasicText(
                                text = "Applies directly via Camera2 to JPG/HEIC/PNG photos, recorded video, and live preview (when WYSIWYG is on). RAW DNG stores unprocessed sensor data, so gallery apps apply their own darker raw tone curve. Tip: set Noise reduction to High for cleaner dim indoor JPGs, or leave Edge sharpening Off for softer film-like video.",
                                style = TextStyle(color = SettingsColors.Muted, fontSize = 11.5.sp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            CardDivider()

                            IspModeRow(
                                title = "Noise reduction",
                                description = "Softens speckled grain in dim lighting. Off keeps fine natural texture; High gives cleaner shadows.",
                                selected = exposure.noiseReductionMode,
                                options = listOf(IspLevel.OFF, IspLevel.MINIMAL, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedNrModes ?: intArrayOf(),
                                accent = accent,
                                mapToInt = {
                                    when (it) {
                                        IspLevel.OFF -> CameraMetadata.NOISE_REDUCTION_MODE_OFF
                                        IspLevel.MINIMAL -> CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
                                        IspLevel.FAST -> CameraMetadata.NOISE_REDUCTION_MODE_FAST
                                        IspLevel.HIGH_QUALITY -> CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
                                    }
                                }
                            ) { onUpdateExposure(exposure.copy(noiseReductionMode = it)) }

                            IspModeRow(
                                title = "Edge sharpening",
                                description = "Boosts edge crispness. Turning this Off avoids harsh digital outlines and oversharpened skin.",
                                selected = exposure.edgeMode,
                                options = listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedEdgeModes ?: intArrayOf(),
                                accent = accent,
                                mapToInt = {
                                    when (it) {
                                        IspLevel.OFF -> CameraMetadata.EDGE_MODE_OFF
                                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.EDGE_MODE_FAST
                                        IspLevel.HIGH_QUALITY -> CameraMetadata.EDGE_MODE_HIGH_QUALITY
                                    }
                                }
                            ) { onUpdateExposure(exposure.copy(edgeMode = it)) }

                            IspModeRow(
                                title = "Lens distortion fix",
                                description = "Straightens bowed walls and horizons on wide and ultra-wide lenses.",
                                selected = exposure.distortionMode,
                                options = listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedDistortionModes ?: intArrayOf(),
                                accent = accent,
                                mapToInt = {
                                    when (it) {
                                        IspLevel.OFF -> CameraMetadata.DISTORTION_CORRECTION_MODE_OFF
                                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.DISTORTION_CORRECTION_MODE_FAST
                                        IspLevel.HIGH_QUALITY -> CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY
                                    }
                                }
                            ) { onUpdateExposure(exposure.copy(distortionMode = it)) }

                            IspModeRow(
                                title = "Corner brightness (shading)",
                                description = "Lifts dark vignetting along the edges and corners of the frame.",
                                selected = exposure.shadingMode,
                                options = listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedShadingModes ?: intArrayOf(),
                                accent = accent,
                                mapToInt = {
                                    when (it) {
                                        IspLevel.OFF -> CameraMetadata.SHADING_MODE_OFF
                                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.SHADING_MODE_FAST
                                        IspLevel.HIGH_QUALITY -> CameraMetadata.SHADING_MODE_HIGH_QUALITY
                                    }
                                }
                            ) { onUpdateExposure(exposure.copy(shadingMode = it)) }

                            IspModeRow(
                                title = "Hot pixel removal",
                                description = "Cleans up tiny stuck bright dots during dark or long-exposure shots.",
                                selected = exposure.hotPixelMode,
                                options = listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedHotPixelModes ?: intArrayOf(),
                                accent = accent,
                                mapToInt = {
                                    when (it) {
                                        IspLevel.OFF -> CameraMetadata.HOT_PIXEL_MODE_OFF
                                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.HOT_PIXEL_MODE_FAST
                                        IspLevel.HIGH_QUALITY -> CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY
                                    }
                                }
                            ) { onUpdateExposure(exposure.copy(hotPixelMode = it)) }

                            IspModeRow(
                                title = "Color fringing fix",
                                description = "Reduces purple or green halos along bright high-contrast edges like tree branches.",
                                selected = exposure.aberrationMode,
                                options = listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedAberrationModes ?: intArrayOf(),
                                accent = accent,
                                mapToInt = {
                                    when (it) {
                                        IspLevel.OFF -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF
                                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST
                                        IspLevel.HIGH_QUALITY -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY
                                    }
                                }
                            ) { onUpdateExposure(exposure.copy(aberrationMode = it)) }

                            IspModeRow(
                                title = "Color accuracy",
                                description = "Choose Fast for responsiveness or High for smoother skin tones in mixed lighting.",
                                selected = exposure.colorCorrectionMode,
                                options = listOf(IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = intArrayOf(
                                    CameraMetadata.COLOR_CORRECTION_MODE_FAST,
                                    CameraMetadata.COLOR_CORRECTION_MODE_HIGH_QUALITY
                                ),
                                accent = accent,
                                mapToInt = {
                                    when (it) {
                                        IspLevel.HIGH_QUALITY -> CameraMetadata.COLOR_CORRECTION_MODE_HIGH_QUALITY
                                        else -> CameraMetadata.COLOR_CORRECTION_MODE_FAST
                                    }
                                }
                            ) { onUpdateExposure(exposure.copy(colorCorrectionMode = it)) }
                        }

                        SectionLabel("CONTROLS")

                        TonalSettingsCard {
                            M3SwitchRow(
                                title = "Manual bar in Photo",
                                subtitle = "Show quick dials for EV, shutter speed, ISO, white balance, and manual focus above the shutter bar.",
                                checked = showProBarInPhoto,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleProBarInPhoto
                            )
                        }
                    }

                    SettingsTab.VIDEO -> {
                        SectionLabel("COLOR & ENCODING")
                        // Video Profile (Exact transfer curves)
                        val rec = activeLens?.recommendedVideoProfile ?: VideoProfile.DIRECT_LOG
                        CollapsibleSettingsCard(
                            kind = BadgeKind.FILM,
                            title = "Log & color profiles",
                            subtitle = "Pick a natural look or soft flat Log curve ready for color grading",
                            value = exposure.videoProfile.shortLabel,
                            expanded = expandedCards["video_profile"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("video_profile") }
                        ) {
                            listOf(VideoProfile.STANDARD, VideoProfile.FLAT, VideoProfile.LOG_MEDIUM, VideoProfile.HLG10).forEach { profile ->
                                val selected = profile == exposure.videoProfile
                                val isBest = profile == rec
                                val supportNote = when (profile) {
                                    VideoProfile.HLG10 -> if (activeLens?.supportsHlg10 == true) "Native 10-bit HLG" else "Official Rec.2100 HLG"
                                    VideoProfile.SLOG3_10BIT -> if (activeLens?.supportsHlg10 == true) "Official S-Log3 · 8-bit" else "Official Sony S-Log3"
                                    VideoProfile.STANDARD -> "Native ISP Rec.709"
                                    VideoProfile.DIRECT_LOG -> if (activeLens?.supportsToneMapCurve == true) "Logarithmic curve" else "Best-effort curve"
                                    VideoProfile.S_LOG_STYLE -> if (activeLens?.supportsToneMapCurve == true) "Official Canon Log" else "Best-effort curve"
                                    VideoProfile.SAMSUNG_LOG -> if (activeLens?.supportsToneMapCurve == true) "Official Samsung Log (2025)" else "Best-effort curve"
                                    VideoProfile.FLAT -> if (activeLens?.supportsToneMapCurve == true) "Lifted neutral curve" else "Best-effort curve"
                                    else -> if (activeLens?.supportsToneMapCurve == true) "Tone curve supported" else "Not supported on this lens"
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) accent.container else SettingsColors.SurfaceElevated)
                                        .border(
                                            width = if (selected) 1.dp else 0.dp,
                                            color = if (selected) accent.primary else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable { onSelectVideoProfile(profile) }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            BasicText(
                                                text = profile.label,
                                                style = TextStyle(
                                                    color = if (selected) accent.primary else SettingsColors.Ink,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            )
                                            if (isBest) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(SettingsColors.GoodContainer)
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                ) {
                                                    BasicText(
                                                        text = "BEST",
                                                        style = TextStyle(
                                                            color = SettingsColors.GoodGreen,
                                                            fontFamily = FontFamily.SansSerif,
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        BasicText(
                                            text = "${profile.description} · $supportNote",
                                            style = TextStyle(color = SettingsColors.Muted, fontSize = 11.sp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (selected) accent.primary else Color(0x14FFFFFF))
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        BasicText(
                                            text = profile.shortLabel,
                                            style = TextStyle(
                                                color = if (selected) accent.onPrimary else SettingsColors.Muted,
                                                fontFamily = FontFamily.SansSerif,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        // Auto-Detected Video Encoder / Codec Card
                        CollapsibleSettingsCard(
                            kind = BadgeKind.FILM,
                            title = "Video encoder",
                            subtitle = "Video compression format detected on your phone",
                            value = if (exposure.videoCodec == VideoCodec.AUTO) "AUTO" else exposure.videoCodec.shortLabel,
                            expanded = expandedCards["video_codec"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("video_codec") }
                        ) {
                            detectedCodecs.forEach { info ->
                                val codec = info.codec
                                val selected = exposure.videoCodec == codec
                                val statusTag = when {
                                    !info.supported -> "N/A"
                                    codec == VideoCodec.AUTO -> effectiveCodec.shortLabel
                                    else -> "OK"
                                }
                                val detail = when {
                                    !info.supported && codec == VideoCodec.AV1 -> "Requires Android 14+ hardware AV1 encoder"
                                    !info.supported -> "Encoder not exposed by this device"
                                    codec == VideoCodec.AUTO -> "${codec.description} (${info.encoderName ?: effectiveCodec.shortLabel})"
                                    else -> "${codec.description} · ${info.encoderName ?: codec.mimeType}"
                                }
                                TonalSelectRow(
                                    title = codec.label,
                                    subtitle = detail,
                                    trailing = statusTag,
                                    selected = selected && info.supported,
                                    enabled = info.supported,
                                    accent = accent
                                ) {
                                    onUpdateExposure(exposure.copy(videoCodec = codec))
                                }
                            }
                        }

                        // Video Bitrate Card (default 30 Mbps)
                        val mbps = exposure.videoBitrateMbps.coerceIn(10, 200)
                        val mbPerMin = ((mbps * 60f) / 8f).roundToInt()
                        val totalMin = ((128f * 1024f) / (mbps / 8f) / 60f).roundToInt()
                        val estTime = if (totalMin >= 60) {
                            "${totalMin / 60}h ${String.format("%02d", totalMin % 60)}m"
                        } else "${totalMin}m"

                        CollapsibleSettingsCard(
                            kind = BadgeKind.SPEED,
                            title = "Bitrate (${effectiveCodec.shortLabel})",
                            subtitle = "$mbPerMin MB/min · ~$estTime on 128 GB",
                            value = "$mbps Mbps",
                            expanded = expandedCards["video_bitrate"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("video_bitrate") }
                        ) {
                            ExpressiveBitrateSlider(mbps, 10, 200, accent, onSelectBitrateMbps)
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(10, 20, 30, 50, 75, 100, 150, 200).forEach { stop ->
                                    TonalChip("$stop", mbps == stop, accent, Modifier.width(50.dp)) {
                                        onSelectBitrateMbps(stop)
                                    }
                                }
                            }
                        }

                        SectionLabel("FORMAT & CAPTURE")
                        // Frame Rate, Video Aspect Ratio & Native Resolution (fixes 2040x1536 Open Gate + expands video aspect choices)
                        val supportedFps = activeLens?.supportedFps ?: listOf(24, 30, 60)
                        val activeVideoAspect = exposure.videoAspect
                        val nativeAspectSizes = remember(activeLens?.key, activeVideoAspect) {
                            activeLens?.let { Camera2Engine.videoSizesForAspect(it, activeVideoAspect) }?.take(10) ?: emptyList()
                        }
                        val effectiveVideoSize = remember(activeLens?.key, preset, activeVideoAspect, exposure.selectedVideoSizeKey) {
                            activeLens?.let {
                                Camera2Engine.pickEffectiveVideoSize(it, preset, activeVideoAspect, exposure.selectedVideoSizeKey)
                            }
                        }
                        val videoSizeSubtitle = "${effectiveVideoSize?.width ?: preset.outputWidth}×${effectiveVideoSize?.height ?: preset.outputHeight} · ${activeVideoAspect.label} · ${exposure.fps} fps"
                        val videoSizeBadge = if (exposure.selectedVideoSizeKey != null) activeVideoAspect.label else preset.shortLabel
                        CollapsibleSettingsCard(
                            kind = BadgeKind.RATIO,
                            title = "Frame rate & size",
                            subtitle = videoSizeSubtitle,
                            value = videoSizeBadge,
                            expanded = expandedCards["video_size"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("video_size") }
                        ) {
                            BasicText(
                                text = "FRAME RATE (FPS)",
                                style = TextStyle(color = SettingsColors.Subtle, fontFamily = FontFamily.SansSerif, fontSize = 10.sp)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(24, 25, 30, 60).forEach { fps ->
                                    val supported = fps in supportedFps
                                    TonalChip(
                                        label = "$fps",
                                        active = exposure.fps == fps,
                                        accent = accent,
                                        modifier = Modifier.weight(1f),
                                        enabled = supported
                                    ) { onSelectFps(fps) }
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            CardDivider()
                            Spacer(modifier = Modifier.height(8.dp))
                            BasicText(
                                text = "VIDEO ASPECT RATIO",
                                style = TextStyle(color = SettingsColors.Subtle, fontFamily = FontFamily.SansSerif, fontSize = 10.sp)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            VideoAspect.entries.chunked(4).forEach { aspectRow ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    aspectRow.forEach { aspect ->
                                        val supported = activeLens?.let {
                                            Camera2Engine.videoSizesForAspect(it, aspect).isNotEmpty()
                                        } ?: (aspect == VideoAspect.RATIO_4_3 || aspect == VideoAspect.RATIO_16_9)
                                        TonalChip(
                                            label = aspect.label,
                                            active = activeVideoAspect == aspect && supported,
                                            accent = accent,
                                            modifier = Modifier.weight(1f),
                                            enabled = supported
                                        ) {
                                            if (aspect == VideoAspect.RATIO_4_3 && !preset.isOpenGate) {
                                                val targetPreset = activeLens?.let { lens ->
                                                    OpenGatePreset.entries.filter { it.isOpenGate }
                                                        .firstOrNull { Camera2Engine.isVideoPresetSupported(lens, it) }
                                                } ?: OpenGatePreset.OG_2040
                                                onSelectPreset(targetPreset)
                                            } else if (aspect == VideoAspect.RATIO_16_9 && preset.isOpenGate) {
                                                val targetPreset = activeLens?.let { lens ->
                                                    OpenGatePreset.entries.filter { !it.isOpenGate }
                                                        .firstOrNull { Camera2Engine.isVideoPresetSupported(lens, it) }
                                                } ?: OpenGatePreset.VID_1080_169
                                                onSelectPreset(targetPreset)
                                            }
                                            onUpdateExposure(
                                                exposure.copy(
                                                    videoAspect = aspect,
                                                    selectedVideoSizeKey = null
                                                )
                                            )
                                        }
                                    }
                                    repeat(4 - aspectRow.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                            }

                            if (nativeAspectSizes.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                CardDivider()
                                Spacer(modifier = Modifier.height(8.dp))
                                BasicText(
                                    text = "NATIVE ${activeVideoAspect.label} RESOLUTIONS",
                                    style = TextStyle(color = SettingsColors.Subtle, fontFamily = FontFamily.SansSerif, fontSize = 10.sp)
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                BasicText(
                                    text = "Pick an exact sensor/encoder size (e.g. 2040×1536 for 2×2-binned 4:3 Open Gate). If a phone encoder rejects a custom size, Reframe tries H.264 and same-ratio fallbacks automatically.",
                                    style = TextStyle(color = SettingsColors.Muted, fontSize = 11.sp)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                nativeAspectSizes.forEachIndexed { idx, sz ->
                                    val key = "${sz.width}x${sz.height}"
                                    val isSelected = if (exposure.selectedVideoSizeKey == null) {
                                        effectiveVideoSize?.width == sz.width && effectiveVideoSize.height == sz.height
                                    } else {
                                        exposure.selectedVideoSizeKey == key
                                    }
                                    val mp = (sz.width.toLong() * sz.height.toLong()) / 1_000_000f
                                    val note = when {
                                        sz.width == 2040 && sz.height == 1536 -> "2×2-binned Open Gate (MotionCam match)"
                                        sz.width == 2048 && sz.height == 1536 -> "2K Open Gate 4:3"
                                        idx == 0 -> "Highest native ${activeVideoAspect.label} size on this lens"
                                        else -> "${activeVideoAspect.label} native output"
                                    }
                                    TonalSelectRow(
                                        title = "${sz.width}×${sz.height}",
                                        subtitle = note,
                                        trailing = String.format("%.1f MP", mp),
                                        selected = isSelected,
                                        enabled = true,
                                        accent = accent
                                    ) {
                                        val matchedPreset = OpenGatePreset.entries.firstOrNull {
                                            it.outputWidth == sz.width && it.outputHeight == sz.height
                                        }
                                        if (matchedPreset != null) {
                                            onSelectPreset(matchedPreset)
                                        }
                                        onUpdateExposure(
                                            exposure.copy(
                                                videoAspect = activeVideoAspect,
                                                selectedVideoSizeKey = key
                                            )
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            CardDivider()
                            Spacer(modifier = Modifier.height(8.dp))
                            BasicText(
                                text = "OPEN GATE (4:3)",
                                style = TextStyle(color = SettingsColors.Subtle, fontFamily = FontFamily.SansSerif, fontSize = 10.sp)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            OpenGatePreset.entries.filter { it.isOpenGate }.forEach { p ->
                                val supported = activeLens?.let {
                                    Camera2Engine.isVideoPresetSupported(it, p)
                                } ?: (p.outputWidth <= maxW + 160)
                                TonalSelectRow(
                                    title = p.shortLabel,
                                    subtitle = if (p.outputWidth == 2040 && p.outputHeight == 1536) {
                                        "2040×1536 · 2×2-binned 4:3"
                                    } else if (p.isDownscaledFrom4K) {
                                        "${p.outputWidth}×${p.outputHeight} · 4:3 downscaled"
                                    } else {
                                        "${p.outputWidth}×${p.outputHeight}"
                                    },
                                    trailing = if (supported) "4:3 OG" else "N/A",
                                    selected = p == preset && activeVideoAspect == VideoAspect.RATIO_4_3 && exposure.selectedVideoSizeKey == null,
                                    enabled = supported,
                                    accent = accent
                                ) {
                                    onSelectPreset(p)
                                    onUpdateExposure(
                                        exposure.copy(
                                            videoAspect = VideoAspect.RATIO_4_3,
                                            selectedVideoSizeKey = null
                                        )
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            BasicText(
                                text = "STANDARD (16:9)",
                                style = TextStyle(color = SettingsColors.Subtle, fontFamily = FontFamily.SansSerif, fontSize = 10.sp)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            OpenGatePreset.entries.filter { !it.isOpenGate }.forEach { p ->
                                val supported = activeLens?.let {
                                    Camera2Engine.isVideoPresetSupported(it, p)
                                } ?: (p.outputWidth <= maxW + 160)
                                TonalSelectRow(
                                    title = p.shortLabel,
                                    subtitle = "${p.outputWidth}×${p.outputHeight}",
                                    trailing = if (supported) "16:9" else "N/A",
                                    selected = p == preset && activeVideoAspect == VideoAspect.RATIO_16_9 && exposure.selectedVideoSizeKey == null,
                                    enabled = supported,
                                    accent = accent
                                ) {
                                    onSelectPreset(p)
                                    onUpdateExposure(
                                        exposure.copy(
                                            videoAspect = VideoAspect.RATIO_16_9,
                                            selectedVideoSizeKey = null
                                        )
                                    )
                                }
                            }
                        }

                        // Video Shutter Unit Toggle (Speed 1/s <-> Angle °)
                        TonalSettingsCard {
                            CardTitleHeader(
                                kind = BadgeKind.SPEED,
                                title = "Shutter readout unit",
                                subtitle = "Show normal shutter speeds (1/30, 1/60, 1/120) or cinema shutter angle (180°). You can also switch right inside the Pro shutter dial.",
                                value = if (exposure.videoShutterAsSpeed) "1/s" else "°",
                                accent = accent
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                TonalChip(
                                    label = "Speed (1/s)",
                                    active = exposure.videoShutterAsSpeed,
                                    accent = accent,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    val fps = exposure.fps.coerceAtLeast(24).toFloat()
                                    val rawDenom = ((fps * 360f) / exposure.shutterAngleDeg.coerceIn(1f, 360f)).roundToInt()
                                    val videoStops = listOf(4000, 2000, 1000, 500, 250, 240, 200, 125, 120, 100, 60, 50, 48, 30, 25, 24)
                                        .filter { it >= exposure.fps }
                                        .ifEmpty { listOf(exposure.fps, exposure.fps * 2) }
                                    val snapped = videoStops.minByOrNull { abs(it - rawDenom) } ?: (exposure.fps * 2)
                                    onUpdateExposure(exposure.copy(videoShutterAsSpeed = true, shutterSpeedDenom = snapped))
                                }
                                TonalChip(
                                    label = "Angle (°)",
                                    active = !exposure.videoShutterAsSpeed,
                                    accent = accent,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    val fps = exposure.fps.coerceAtLeast(24).toFloat()
                                    val rawAngle = (fps / exposure.shutterSpeedDenom.coerceAtLeast(1) * 360f).coerceIn(45f, 360f)
                                    val angleStops = listOf(45f, 60f, 90f, 120f, 144f, 172.8f, 180f, 216f, 270f, 360f)
                                    val snapped = angleStops.minByOrNull { abs(it - rawAngle) } ?: 180f
                                    onUpdateExposure(exposure.copy(videoShutterAsSpeed = false, shutterAngleDeg = snapped))
                                }
                            }
                        }

                        // Audio & Stabilization
                        CollapsibleSettingsCard(
                            kind = BadgeKind.SOUND,
                            title = "Audio & stabilization",
                            subtitle = "Microphone recording, speech clarity, exposure lock, and lens stabilization",
                            value = if (exposure.audioEnabled) "AAC" else "MUTE",
                            expanded = expandedCards["video_audio"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("video_audio") }
                        ) {
                            M3SwitchRow(
                                title = "Record audio",
                                subtitle = "Captures stereo microphone sound (AAC 48 kHz) inside your video file.",
                                checked = exposure.audioEnabled,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleAudio
                            )
                            CardDivider()
                            M3SwitchRow(
                                title = "Vocal clarity mic",
                                subtitle = "Switches to voice-focused mic tuning for clearer talking-head and vlog audio.",
                                checked = exposure.vocalClarityAudio && exposure.audioEnabled,
                                enabled = exposure.audioEnabled,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleVocalAudio
                            )
                            CardDivider()
                            M3SwitchRow(
                                title = "Lock WB & exposure on record",
                                subtitle = "Prevents sudden brightness or color shifts while filming a continuous shot.",
                                checked = exposure.lockWbExposureOnRecord,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleLockWbExposureOnRecord
                            )
                            CardDivider()
                            M3SwitchRow(
                                title = "Optical stabilization (OIS)",
                                subtitle = if (activeLens?.supportsOis == true) {
                                    "Uses your lens's built-in stabilizer to smooth out handheld shake."
                                } else {
                                    "Optical stabilization is not available on this camera lens."
                                },
                                checked = exposure.oisEnabled,
                                enabled = activeLens?.supportsOis == true,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleOis
                            )
                        }
                    }

                    SettingsTab.ASSISTS -> {
                        SectionLabel("FRAMING")

                        TonalSettingsCard {
                            CardTitleHeader(
                                kind = BadgeKind.GRID,
                                title = "Composition grid",
                                subtitle = "Subtle lines to balance subjects and horizons",
                                value = gridMode.label,
                                accent = accent
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                GridMode.entries.forEach { g ->
                                    TonalChip(g.label, g == gridMode, accent, Modifier.weight(1f)) {
                                        onSelectGrid(g)
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            CardDivider()
                            M3SwitchRow(
                                title = "Horizon level",
                                subtitle = "Shows a live tilt line that lights up when your phone is straight. Turning this off reduces motion sensor use.",
                                checked = showLevel,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleLevel
                            )
                        }

                        SectionLabel("FOCUS & EXPOSURE")

                        TonalSettingsCard {
                            M3SwitchRow(
                                title = "Exposure indicator",
                                subtitle = "Compact corner badge showing current EV offset and ISO at a glance.",
                                checked = showHistogram,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleHistogram
                            )
                            CardDivider()
                            M3SwitchRow(
                                title = "Focus peaking",
                                subtitle = "Outlines sharp in-focus edges in green (distinct from red/blue zebras). Works in both AF and MF.",
                                checked = showFocusPeaking,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleFocusPeaking
                            )
                            CardDivider()
                            M3SwitchRow(
                                title = "Highlight & shadow zebras",
                                subtitle = "Fine diagonal stripes mark blown-out highlights (red) and crushed blacks (blue) before you press record.",
                                checked = showClippingZebras,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleClippingZebras
                            )
                        }
                    }

                    SettingsTab.GENERAL -> {
                        SectionLabel("APPEARANCE & APPS")

                        // Material 3 Accent Theme Picker
                        CollapsibleSettingsCard(
                            kind = BadgeKind.PALETTE,
                            title = "Accent theme",
                            subtitle = "Highlight color for active buttons and controls (AE/AF lock stays yellow)",
                            value = accent.label,
                            expanded = expandedCards["gen_theme"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("gen_theme") }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ReframeAccent.entries.forEach { option ->
                                    val isSelected = option == accent
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isSelected) option.container else SettingsColors.SurfaceElevated)
                                            .border(
                                                width = if (isSelected) 1.5.dp else 0.75.dp,
                                                color = if (isSelected) option.primary else Color.Transparent,
                                                shape = RoundedCornerShape(10.dp)
                                            )
                                            .semantics {
                                                role = Role.RadioButton
                                                selected = isSelected
                                                contentDescription = "${option.label} accent theme"
                                            }
                                            .clickable {
                                                ReframeHaptics.tick(context, view)
                                                onSelectAccent(option)
                                            }
                                            .padding(vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(option.primary)
                                                .border(
                                                    width = if (isSelected) 2.dp else 0.dp,
                                                    color = if (isSelected) Color.White else Color.Transparent,
                                                    shape = CircleShape
                                                )
                                        )
                                        BasicText(
                                            text = option.label,
                                            style = TextStyle(
                                                color = if (isSelected) option.primary else SettingsColors.Muted,
                                                fontSize = 10.5.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        // Default External Gallery App Picker
                        val activeGalleryLabel = remember(galleryApps, preferredGalleryPackage) {
                            galleryApps.firstOrNull { it.packageName == preferredGalleryPackage }?.label
                                ?: "System"
                        }
                        CollapsibleSettingsCard(
                            kind = BadgeKind.GALLERY,
                            title = "Default gallery app",
                            subtitle = "Pick which app opens when you tap your last photo thumbnail",
                            value = activeGalleryLabel.take(12),
                            expanded = expandedCards["gen_gallery"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("gen_gallery") }
                        ) {
                            galleryApps.forEach { app ->
                                val isSelected = app.packageName == preferredGalleryPackage
                                TonalSelectRow(
                                    title = app.label,
                                    subtitle = app.packageName ?: "Use Android's built-in photo viewer",
                                    trailing = if (isSelected) "ACTIVE" else "USE",
                                    selected = isSelected,
                                    enabled = true,
                                    accent = accent
                                ) { onSelectGalleryApp(app.packageName) }
                            }
                        }

                        SectionLabel("CONTROLS & BATTERY")

                        TonalSettingsCard {
                            M3SwitchRow(
                                title = "Smooth animations",
                                subtitle = "Gentle fades and zoom transitions. Turn off for instant cuts and slightly lower battery use.",
                                checked = animationsEnabled,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleAnimations
                            )
                            CardDivider()
                            M3SwitchRow(
                                title = "Volume buttons shutter",
                                subtitle = "Use either physical volume key to snap photos or start and stop recording.",
                                checked = volumeShutterEnabled,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleVolumeShutter
                            )
                            CardDivider()
                            M3SwitchRow(
                                title = "Keep screen awake",
                                subtitle = "Stops your display from dimming while framing shots. Pauses automatically while Settings is open to save battery.",
                                checked = keepScreenOn,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleKeepScreenOn
                            )
                            CardDivider()
                            M3SwitchRow(
                                title = "WYSIWYG viewfinder",
                                subtitle = "Applies your chosen tone map and ISP processing (noise reduction, sharpening, lens fixes) to the live preview for Photo and Video. Saved captures always use your full settings.",
                                checked = wysiwyg,
                                accent = accent,
                                animationsEnabled = animationsEnabled,
                                onToggle = onToggleWysiwyg
                            )
                        }

                        SectionLabel("DATA & DIAGNOSTICS")

                        // Hardware Diagnostics Link
                        TonalSettingsCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .semantics(mergeDescendants = true) {
                                        role = Role.Button
                                        contentDescription = "Open camera IDs and lens diagnostics"
                                    }
                                    .clickable {
                                        ReframeHaptics.tick(context, view)
                                        showLensInfo = true
                                    }
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                ) {
                                    TonalIconBadge(BadgeKind.INFO, accent)
                                    Column {
                                        BasicText(
                                            text = "Camera IDs & lens diagnostics",
                                            style = TextStyle(color = SettingsColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                        )
                                        BasicText(
                                            text = "Inspect or manually test hidden lenses (${allLenses.size} active · ${rawDiagnostics.size} probed)",
                                            style = TextStyle(color = SettingsColors.Muted, fontSize = 11.5.sp)
                                        )
                                    }
                                }
                                ChevronRightIcon(modifier = Modifier.size(16.dp), color = SettingsColors.Muted)
                            }
                        }

                        // Presets & JSON Backup (Export / Import / Reset)
                        CollapsibleSettingsCard(
                            kind = BadgeKind.SAVE,
                            title = "Presets & backup",
                            subtitle = "Save, share, or restore all your settings as one small file",
                            value = "JSON",
                            expanded = expandedCards["gen_backup"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("gen_backup") }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(accent.primary)
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = "Export settings preset as JSON file"
                                        }
                                        .clickable {
                                            ReframeHaptics.tick(context, view)
                                            onExportPreset()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    BasicText(
                                        text = "Export JSON",
                                        style = TextStyle(
                                            color = accent.onPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(SettingsColors.SurfaceElevated)
                                        .border(0.75.dp, SettingsColors.Border, RoundedCornerShape(8.dp))
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = "Import settings preset from JSON file"
                                        }
                                        .clickable {
                                            ReframeHaptics.tick(context, view)
                                            onImportPreset()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    BasicText(
                                        text = "Import JSON",
                                        style = TextStyle(
                                            color = SettingsColors.Ink,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0x18FF453A))
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "Reset all settings to defaults"
                                    }
                                    .clickable {
                                        ReframeHaptics.heavy(context, view)
                                        onResetDefaults()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                BasicText(
                                    text = "Reset defaults",
                                    style = TextStyle(
                                        color = Color(0xFFFF6961),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                )
                            }
                        }

                        SectionLabel("ABOUT")

                        // What's New Changelog (strictly user-facing app updates)
                        CollapsibleSettingsCard(
                            kind = BadgeKind.SPARK,
                            title = "What's new",
                            subtitle = "Highlights in Reframe v0.4.81",
                            value = "v0.4.81",
                            expanded = expandedCards["gen_changelog"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("gen_changelog") }
                        ) {
                            listOf(
                                "Fixed Camera2 WYSIWYG parity across Preview, Photo, and Video: WYSIWYG now applies your exact ISP modes and HQ tone mapping consistently on live preview and captures, live COLOR_CORRECTION_TRANSFORM is captured for accurate manual WB, and RAW/DNG viewfinder framing now locks to uncropped 4:3 with a live lens shading map",
                                "Fixed Open Gate 2040×1536 recording (plus 1600×1200) by probing both MediaRecorder and SurfaceTexture even-dimension sizes and retrying exact-size H.264/bitrate/same-ratio fallbacks before dropping to 16:9",
                                "Added Video shutter speed numbers (1/24, 1/30, 1/48, 1/50, 1/60, 1/100, 1/120…) with a one-tap 1/s ↔ ° toggle inside the Video shutter dial and Settings",
                                "Added Video aspect ratio picker (4:3, 16:9, 3:2, 5:4, 1:1, 2:1, 2.39:1) and native video resolution selector tailored to each lens",
                                "Improved Camera2 lens detection compatibility across sensors by widening main lens detection, skipping tiny auxiliary stubs, and prioritizing RAW/video-capable lenses",
                                "Fixed landscape AE/AF lock, auto-wide, and notice banners clipping off the edge by anchoring them cleanly along the physical top edge alongside the REC badge",
                                "Rebuilt Auto Flash metering to wait for the real pre-flash cycle instead of firing early on stale frames, and added front fill-light settle timing so flash photos stay properly lit",
                                "Cut background battery draw: hardware face detection now runs only on the front camera with Auto-Wide enabled, orientation polling relaxes when Horizon Level is off, live assists run lazily at ~11 fps, and Settings allows the screen to dim",
                                "Reorganized Settings into Photo, Video, Assists, and General — moving Framing guides to Assists and Sharpening & noise (ISP) to Photo — with clearer plain-English descriptions, stronger contrast, and larger accessible touch targets"
                            ).forEach { note ->
                                Row(
                                    modifier = Modifier.padding(vertical = 3.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 6.dp)
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(accent.primary)
                                    )
                                    BasicText(
                                        text = note,
                                        style = TextStyle(color = SettingsColors.Muted, fontSize = 12.sp)
                                    )
                                }
                            }
                        }

                        // Special Thanks
                        CollapsibleSettingsCard(
                            kind = BadgeKind.HEART,
                            title = "Special thanks",
                            subtitle = "The people who built and tested Reframe",
                            value = "CREDITS",
                            expanded = expandedCards["gen_thanks"] ?: false,
                            animationsEnabled = animationsEnabled,
                            accent = accent,
                            onToggle = { toggleCard("gen_thanks") }
                        ) {
                            listOf(
                                Triple(
                                    "@rdnmgh",
                                    "Creator & lead developer",
                                    "Designed, built, and maintains Reframe — from the camera engine, Open Gate video pipeline, and Log color profiles to daily UI polish tested on POCO F7 and POCO M4 Pro 4G."
                                ),
                                Triple(
                                    "@lezexlied",
                                    "Early tester & quality feedback",
                                    "Put early builds through real-world shooting on Samsung Galaxy A07 — catching recording blockers, dark preview exposure, and aspect-stretching bugs while providing side-by-side photo comparisons."
                                ),
                                Triple(
                                    "@aarrcz",
                                    "Color & storage feedback",
                                    "Evaluated Log profile flatness (including S-Log3 accuracy), file-size expectations, and real-world storage usage so recordings stay faithful to grade and practical on-device."
                                ),
                                Triple(
                                    "@brohauzan",
                                    "Hardware tester & pro-tool contributor",
                                    "Tracked down Redmi Note 12 4G camera-ID and autofocus bugs (including ultra-wide fallback and multi-zoom AF recovery), and inspired the upgraded Focus Peaking and clipping zebra overlays."
                                )
                            ).forEach { (handle, roleTitle, detail) ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(SettingsColors.SurfaceElevated)
                                        .padding(horizontal = 13.dp, vertical = 11.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        BasicText(
                                            text = handle,
                                            style = TextStyle(
                                                color = accent.primary,
                                                fontFamily = FontFamily.SansSerif,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        )
                                        BasicText(
                                            text = roleTitle,
                                            style = TextStyle(
                                                color = SettingsColors.Ink,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    BasicText(
                                        text = detail,
                                        style = TextStyle(color = SettingsColors.Muted, fontSize = 11.5.sp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))
        }
    }
}

@Composable
private fun LensHardwareCard(
    activeLens: DetectedLens?,
    rawDiagnostics: List<DetectedLens>,
    reportedCameraIds: List<String>,
    accent: ReframeAccent,
    onForceSelectLens: (DetectedLens) -> Unit
) {
    TonalSettingsCard {
        CardTitleHeader(
            kind = BadgeKind.INFO,
            title = "Camera2 diagnostics",
            subtitle = "cameraIdList: ${if (reportedCameraIds.isEmpty()) "none" else reportedCameraIds.joinToString(", ")}",
            value = "${rawDiagnostics.size} IDs",
            accent = accent
        )
        Spacer(modifier = Modifier.height(8.dp))
        BasicText(
            text = "On some HyperOS devices, the vendor HAL hides auxiliary lenses (like front 0.8× or back 0.6×) from third-party apps. Tap any ID below to test it directly.",
            style = TextStyle(color = SettingsColors.Subtle, fontSize = 11.sp)
        )
        Spacer(modifier = Modifier.height(10.dp))

        rawDiagnostics.forEachIndexed { idx, lens ->
            if (idx > 0) CardDivider()
            val isActive = lens.key == activeLens?.key
            val facingLabel = if (lens.facing == CameraCharacteristics.LENS_FACING_FRONT) "FRONT" else "BACK"
            val tag = buildList {
                add(facingLabel)
                add("${lens.eq35mm}mm")
                add(String.format("f/%.1f", lens.aperture))
                add(lens.hardwareLevelLabel)
                if (lens.isProbed) add("PROBED")
                if (lens.isLogicalMultiCam) add("MULTI(${lens.physicalIds.joinToString(",")})")
                if (lens.supportsFaceDetect) add("FACE")
                if (lens.supportsRaw) add("RAW")
                if (lens.supportsHeic) add("HEIC")
                if (lens.supportsHlg10) add("HLG10")
            }.joinToString(" · ")

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    BasicText(
                        text = "${lens.zoomLabel}  ID ${lens.cameraId}${lens.physicalCameraId?.let { ":$it" } ?: ""}",
                        style = TextStyle(
                            color = if (isActive) accent.primary else SettingsColors.Ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                    BasicText(
                        text = tag,
                        style = TextStyle(
                            color = SettingsColors.Muted,
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 10.sp
                        )
                    )
                    BasicText(
                        text = "Zoom ${String.format("%.2f", lens.minZoom)}×–${String.format("%.1f", lens.maxZoom)}× · OG ${lens.maxOpenGateSize.width}×${lens.maxOpenGateSize.height} · ${lens.sensorOrientation}°",
                        style = TextStyle(
                            color = SettingsColors.Subtle,
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 10.sp
                        )
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isActive) accent.primary else SettingsColors.SurfaceElevated)
                        .clickable { onForceSelectLens(lens) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    BasicText(
                        text = if (isActive) "Active" else "Use",
                        style = TextStyle(
                            color = if (isActive) accent.onPrimary else SettingsColors.Ink,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun IspModeRow(
    title: String,
    description: String? = null,
    selected: IspLevel,
    options: List<IspLevel>,
    supported: IntArray,
    accent: ReframeAccent,
    mapToInt: (IspLevel) -> Int,
    onSelect: (IspLevel) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicText(
                text = title,
                style = TextStyle(
                    color = if (supported.isEmpty()) SettingsColors.Subtle else SettingsColors.Ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            if (supported.isEmpty()) {
                BasicText(
                    text = "Unavailable",
                    style = TextStyle(color = SettingsColors.Subtle, fontFamily = FontFamily.SansSerif, fontSize = 10.sp)
                )
            }
        }
        if (!description.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            BasicText(
                text = description,
                style = TextStyle(color = SettingsColors.Subtle, fontSize = 10.5.sp)
            )
        }
        if (supported.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                options.forEach { lvl ->
                    val isSupported = mapToInt(lvl) in supported
                    TonalChip(
                        label = lvl.shortLabel,
                        active = selected == lvl && isSupported,
                        accent = accent,
                        modifier = Modifier.weight(1f),
                        enabled = isSupported
                    ) { onSelect(lvl) }
                }
            }
        }
    }
}

@Composable
private fun TonalSettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SettingsColors.Surface)
            .border(0.75.dp, SettingsColors.Border, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        content = content
    )
}

@Composable
private fun SectionLabel(text: String) {
    BasicText(
        text = text,
        modifier = Modifier
            .padding(start = 6.dp, top = 4.dp)
            .semantics { heading() },
        style = TextStyle(
            color = SettingsColors.Subtle,
            fontFamily = FontFamily.SansSerif,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp
        )
    )
}

@Composable
private fun CollapsibleSettingsCard(
    kind: BadgeKind,
    title: String,
    subtitle: String,
    value: String,
    expanded: Boolean,
    animationsEnabled: Boolean,
    accent: ReframeAccent,
    enabled: Boolean = true,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(if (animationsEnabled) 170 else 0),
        label = "accordionChev"
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SettingsColors.Surface)
            .border(0.75.dp, SettingsColors.Border, RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }
                .clickable(onClick = onToggle)
                .alpha(if (enabled) 1f else 0.52f)
                .padding(horizontal = 16.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TonalIconBadge(kind, accent)
                Column {
                    BasicText(
                        text = title,
                        style = TextStyle(
                            color = SettingsColors.Ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                    BasicText(
                        text = subtitle,
                        style = TextStyle(color = SettingsColors.Subtle, fontSize = 11.5.sp),
                        maxLines = 2
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(accent.container)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    BasicText(
                        text = value,
                        style = TextStyle(
                            color = accent.primary,
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
                ChevronRightIcon(
                    modifier = Modifier
                        .size(15.dp)
                        .graphicsLayer { rotationZ = chevronRot },
                    color = SettingsColors.Muted
                )
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(if (animationsEnabled) 180 else 0)) + fadeIn(tween(if (animationsEnabled) 140 else 0)),
            exit = shrinkVertically(tween(if (animationsEnabled) 150 else 0)) + fadeOut(tween(if (animationsEnabled) 100 else 0))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                content = content
            )
        }
    }
}

@Composable
private fun CardTitleHeader(
    kind: BadgeKind,
    title: String,
    subtitle: String,
    value: String,
    accent: ReframeAccent
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TonalIconBadge(kind, accent)
            Column {
                BasicText(
                    text = title,
                    style = TextStyle(
                        color = SettingsColors.Ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                BasicText(
                    text = subtitle,
                    style = TextStyle(color = SettingsColors.Subtle, fontSize = 11.sp)
                )
            }
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(accent.container)
                .padding(horizontal = 9.dp, vertical = 4.dp)
        ) {
            BasicText(
                text = value,
                style = TextStyle(
                    color = accent.primary,
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
        }
    }
}

@Composable
private fun CardValueRow(title: String, value: String, accent: ReframeAccent) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        BasicText(
            text = title,
            style = TextStyle(color = SettingsColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        )
        BasicText(
            text = value,
            style = TextStyle(
                color = accent.primary,
                fontFamily = FontFamily.SansSerif,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        )
    }
}

@Composable
private fun CardDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .height(0.75.dp)
            .background(SettingsColors.Divider)
    )
}

@Composable
private fun TonalSelectRow(
    title: String,
    subtitle: String,
    trailing: String,
    selected: Boolean,
    enabled: Boolean,
    accent: ReframeAccent,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.container else SettingsColors.SurfaceElevated)
            .border(
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) accent.primary else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .semantics(mergeDescendants = true) {
                role = Role.RadioButton
                this.selected = selected
            }
            .clickable(enabled = enabled) {
                ReframeHaptics.tick(context, view)
                onClick()
            }
            .padding(horizontal = 13.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            BasicText(
                text = title,
                style = TextStyle(
                    color = when {
                        !enabled -> Color(0x52FFFFFF)
                        selected -> accent.primary
                        else -> SettingsColors.Ink
                    },
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
            BasicText(
                text = subtitle,
                style = TextStyle(
                    color = if (enabled) SettingsColors.Muted else Color(0x42FFFFFF),
                    fontSize = 11.sp
                )
            )
        }
        BasicText(
            text = trailing,
            style = TextStyle(
                color = if (selected) accent.primary else SettingsColors.Muted,
                fontFamily = FontFamily.SansSerif,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        )
    }
}

@Composable
private fun TonalChip(
    label: String,
    active: Boolean,
    accent: ReframeAccent,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    Box(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    !enabled -> Color(0x0BFFFFFF)
                    active -> accent.primary
                    else -> SettingsColors.SurfaceElevated
                }
            )
            .semantics {
                role = Role.RadioButton
                selected = active
            }
            .clickable(enabled = enabled) {
                ReframeHaptics.tick(context, view)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        BasicText(
            text = label,
            maxLines = 1,
            style = TextStyle(
                color = when {
                    !enabled -> Color(0x4AFFFFFF)
                    active -> accent.onPrimary
                    else -> SettingsColors.Ink
                },
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
            )
        )
    }
}

@Composable
private fun M3SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: ReframeAccent,
    animationsEnabled: Boolean,
    enabled: Boolean = true,
    onToggle: () -> Unit
) {
    val activeState = checked && enabled
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> Color(0x16FFFFFF)
            activeState -> accent.primary
            else -> Color(0xFF2E2E37)
        },
        animationSpec = tween(if (animationsEnabled) 150 else 0),
        label = "switchTrack"
    )
    val thumbSize by animateDpAsState(
        targetValue = if (activeState) 22.dp else 16.dp,
        animationSpec = tween(if (animationsEnabled) 150 else 0),
        label = "switchThumb"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (activeState) 26.dp else 7.dp,
        animationSpec = tween(if (animationsEnabled) 150 else 0),
        label = "switchOffset"
    )

    val context = LocalContext.current
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                stateDescription = if (activeState) "On" else "Off"
            }
            .clickable(enabled = enabled) {
                ReframeHaptics.click(context, view)
                onToggle()
            }
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 14.dp)) {
            BasicText(
                text = title,
                style = TextStyle(
                    color = if (enabled) SettingsColors.Ink else Color(0x52FFFFFF),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            Spacer(modifier = Modifier.height(2.dp))
            BasicText(
                text = subtitle,
                style = TextStyle(
                    color = if (enabled) SettingsColors.Muted else Color(0x42FFFFFF),
                    fontSize = 11.5.sp
                )
            )
        }
        Box(
            modifier = Modifier
                .width(52.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(trackColor)
                .border(
                    width = if (activeState) 0.dp else 1.2.dp,
                    color = if (enabled) Color(0x36FFFFFF) else Color(0x16FFFFFF),
                    shape = RoundedCornerShape(15.dp)
                ),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(
                        when {
                            !enabled -> Color(0x55FFFFFF)
                            activeState -> accent.onPrimary
                            else -> Color(0xCCFFFFFF)
                        }
                    )
            )
        }
    }
}

@Composable
private fun ExpressiveBitrateSlider(
    bitrateMbps: Int,
    minMbps: Int,
    maxMbps: Int,
    accent: ReframeAccent,
    onChange: (Int) -> Unit
) {
    val span = (maxMbps - minMbps).toFloat().coerceAtLeast(1f)
    val latestOnChange by rememberUpdatedState(onChange)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .semantics {
                contentDescription = "Video bitrate slider"
                stateDescription = "$bitrateMbps megabits per second"
            }
            .pointerInput(minMbps, maxMbps) {
                detectTapGestures { offset ->
                    val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val snapped = ((minMbps + ratio * span) / 5f).roundToInt() * 5
                    latestOnChange(snapped.coerceIn(minMbps, maxMbps))
                }
            }
            .pointerInput(minMbps, maxMbps) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val ratio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val snapped = ((minMbps + ratio * span) / 5f).roundToInt() * 5
                    latestOnChange(snapped.coerceIn(minMbps, maxMbps))
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cy = size.height / 2f
            val pad = 14f
            val trackW = (size.width - pad * 2f).coerceAtLeast(1f)
            val norm = ((bitrateMbps - minMbps) / span).coerceIn(0f, 1f)
            val thumbX = pad + norm * trackW

            drawLine(
                color = Color(0xFF2E2E37),
                start = Offset(pad, cy),
                end = Offset(size.width - pad, cy),
                strokeWidth = 10f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = accent.primary,
                start = Offset(pad, cy),
                end = Offset(thumbX, cy),
                strokeWidth = 10f,
                cap = StrokeCap.Round
            )
            drawCircle(color = accent.primary, radius = 16f, center = Offset(thumbX, cy))
            drawCircle(color = accent.onPrimary, radius = 6.5f, center = Offset(thumbX, cy))
        }
    }
}

@Composable
private fun ExpressiveLogLiftSlider(
    lift: Float,
    accent: ReframeAccent,
    onChange: (Float) -> Unit
) {
    val minLift = -0.25f
    val maxLift = 0.70f
    val span = maxLift - minLift
    val latestOnChange by rememberUpdatedState(onChange)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .semantics {
                contentDescription = "Log lift brightness slider"
                stateDescription = String.format("%+.2f", lift)
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val snapped = ((minLift + ratio * span) / 0.05f).roundToInt() * 0.05f
                    latestOnChange(snapped.coerceIn(minLift, maxLift))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val ratio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val raw = minLift + ratio * span
                    val snapped = if (abs(raw) < 0.025f) 0f else (raw / 0.05f).roundToInt() * 0.05f
                    latestOnChange(snapped.coerceIn(minLift, maxLift))
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cy = size.height / 2f
            val pad = 14f
            val trackW = (size.width - pad * 2f).coerceAtLeast(1f)
            val norm = ((lift - minLift) / span).coerceIn(0f, 1f)
            val zeroNorm = ((0f - minLift) / span).coerceIn(0f, 1f)
            val thumbX = pad + norm * trackW
            val zeroX = pad + zeroNorm * trackW

            drawLine(
                color = Color(0xFF2E2E37),
                start = Offset(pad, cy),
                end = Offset(size.width - pad, cy),
                strokeWidth = 9f,
                cap = StrokeCap.Round
            )
            // Zero center detent tick
            drawLine(
                color = Color(0x66FFFFFF),
                start = Offset(zeroX, cy - 11f),
                end = Offset(zeroX, cy + 11f),
                strokeWidth = 2f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = accent.primary,
                start = Offset(zeroX, cy),
                end = Offset(thumbX, cy),
                strokeWidth = 9f,
                cap = StrokeCap.Round
            )
            drawCircle(color = accent.primary, radius = 14f, center = Offset(thumbX, cy))
            drawCircle(color = accent.onPrimary, radius = 5.5f, center = Offset(thumbX, cy))
        }
    }
}

@Composable
private fun TonalIconBadge(kind: BadgeKind, accent: ReframeAccent) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(accent.container),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(18.dp)) {
            val w = size.width
            val h = size.height
            val c = accent.primary
            val s = w * 0.095f
            when (kind) {
                BadgeKind.CAMERA -> {
                    drawRoundRect(c, Offset(w * 0.10f, h * 0.24f), Size(w * 0.80f, h * 0.56f), CornerRadius(w * 0.12f), Stroke(s))
                    drawCircle(c, w * 0.16f, Offset(w * 0.50f, h * 0.52f), style = Stroke(s))
                }
                BadgeKind.SLIDERS -> {
                    drawLine(c, Offset(w * 0.14f, h * 0.28f), Offset(w * 0.86f, h * 0.28f), s, StrokeCap.Round)
                    drawCircle(c, w * 0.10f, Offset(w * 0.36f, h * 0.28f))
                    drawLine(c, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.86f, h * 0.50f), s, StrokeCap.Round)
                    drawCircle(c, w * 0.10f, Offset(w * 0.66f, h * 0.50f))
                    drawLine(c, Offset(w * 0.14f, h * 0.72f), Offset(w * 0.86f, h * 0.72f), s, StrokeCap.Round)
                    drawCircle(c, w * 0.10f, Offset(w * 0.44f, h * 0.72f))
                }
                BadgeKind.FRAME -> {
                    drawRoundRect(c, Offset(w * 0.14f, h * 0.22f), Size(w * 0.72f, h * 0.56f), CornerRadius(w * 0.08f), Stroke(s))
                    drawLine(c, Offset(w * 0.14f, h * 0.36f), Offset(w * 0.86f, h * 0.36f), s * 0.75f)
                    drawLine(c, Offset(w * 0.14f, h * 0.64f), Offset(w * 0.86f, h * 0.64f), s * 0.75f)
                }
                BadgeKind.FILM -> {
                    drawRoundRect(c, Offset(w * 0.12f, h * 0.18f), Size(w * 0.76f, h * 0.64f), CornerRadius(w * 0.10f), Stroke(s))
                    drawLine(c, Offset(w * 0.32f, h * 0.18f), Offset(w * 0.32f, h * 0.82f), s * 0.7f)
                    drawLine(c, Offset(w * 0.68f, h * 0.18f), Offset(w * 0.68f, h * 0.82f), s * 0.7f)
                }
                BadgeKind.SPEED -> {
                    drawArc(c, 150f, 240f, false, Offset(w * 0.14f, h * 0.18f), Size(w * 0.72f, h * 0.72f), style = Stroke(s, cap = StrokeCap.Round))
                    drawLine(c, Offset(w * 0.50f, h * 0.56f), Offset(w * 0.70f, h * 0.34f), s, StrokeCap.Round)
                    drawCircle(c, w * 0.07f, Offset(w * 0.50f, h * 0.56f))
                }
                BadgeKind.RATIO -> {
                    drawRoundRect(c, Offset(w * 0.10f, h * 0.24f), Size(w * 0.80f, h * 0.52f), CornerRadius(w * 0.10f), Stroke(s))
                    drawLine(c, Offset(w * 0.30f, h * 0.42f), Offset(w * 0.30f, h * 0.58f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.70f, h * 0.42f), Offset(w * 0.70f, h * 0.58f), s, StrokeCap.Round)
                }
                BadgeKind.SOUND -> {
                    drawLine(c, Offset(w * 0.22f, h * 0.40f), Offset(w * 0.22f, h * 0.60f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.40f, h * 0.24f), Offset(w * 0.40f, h * 0.76f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.58f, h * 0.34f), Offset(w * 0.58f, h * 0.66f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.76f, h * 0.20f), Offset(w * 0.76f, h * 0.80f), s, StrokeCap.Round)
                }
                BadgeKind.GRID -> {
                    drawRoundRect(c, Offset(w * 0.14f, h * 0.14f), Size(w * 0.72f, h * 0.72f), CornerRadius(w * 0.10f), Stroke(s))
                    drawLine(c, Offset(w * 0.38f, h * 0.14f), Offset(w * 0.38f, h * 0.86f), s * 0.75f)
                    drawLine(c, Offset(w * 0.62f, h * 0.14f), Offset(w * 0.62f, h * 0.86f), s * 0.75f)
                    drawLine(c, Offset(w * 0.14f, h * 0.38f), Offset(w * 0.86f, h * 0.38f), s * 0.75f)
                    drawLine(c, Offset(w * 0.14f, h * 0.62f), Offset(w * 0.86f, h * 0.62f), s * 0.75f)
                }
                BadgeKind.MOTION -> {
                    drawCircle(c, w * 0.18f, Offset(w * 0.32f, h * 0.50f), style = Stroke(s))
                    drawCircle(c, w * 0.18f, Offset(w * 0.52f, h * 0.50f), style = Stroke(s * 0.8f))
                    drawCircle(c, w * 0.18f, Offset(w * 0.70f, h * 0.50f), style = Stroke(s * 0.55f))
                }
                BadgeKind.PALETTE -> {
                    drawCircle(c, w * 0.38f, Offset(w * 0.50f, h * 0.50f), style = Stroke(s))
                    drawCircle(c, w * 0.08f, Offset(w * 0.38f, h * 0.38f))
                    drawCircle(c, w * 0.08f, Offset(w * 0.62f, h * 0.40f))
                    drawCircle(c, w * 0.08f, Offset(w * 0.46f, h * 0.64f))
                }
                BadgeKind.FACES -> {
                    drawCircle(c, w * 0.16f, Offset(w * 0.36f, h * 0.36f), style = Stroke(s))
                    drawCircle(c, w * 0.14f, Offset(w * 0.66f, h * 0.40f), style = Stroke(s))
                    drawArc(c, 200f, 140f, false, Offset(w * 0.14f, h * 0.56f), Size(w * 0.44f, h * 0.38f), style = Stroke(s, cap = StrokeCap.Round))
                    drawArc(c, 200f, 140f, false, Offset(w * 0.46f, h * 0.60f), Size(w * 0.40f, h * 0.32f), style = Stroke(s, cap = StrokeCap.Round))
                }
                BadgeKind.GALLERY -> {
                    drawRoundRect(c, Offset(w * 0.14f, h * 0.18f), Size(w * 0.72f, h * 0.64f), CornerRadius(w * 0.10f), Stroke(s))
                    drawCircle(c, w * 0.08f, Offset(w * 0.34f, h * 0.38f))
                    drawLine(c, Offset(w * 0.22f, h * 0.72f), Offset(w * 0.44f, h * 0.50f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.44f, h * 0.50f), Offset(w * 0.60f, h * 0.64f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.60f, h * 0.64f), Offset(w * 0.76f, h * 0.48f), s, StrokeCap.Round)
                }
                BadgeKind.SAVE -> {
                    drawRoundRect(c, Offset(w * 0.16f, h * 0.14f), Size(w * 0.68f, h * 0.72f), CornerRadius(w * 0.10f), Stroke(s))
                    drawLine(c, Offset(w * 0.50f, h * 0.28f), Offset(w * 0.50f, h * 0.62f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.36f, h * 0.50f), Offset(w * 0.50f, h * 0.64f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.64f, h * 0.50f), Offset(w * 0.50f, h * 0.64f), s, StrokeCap.Round)
                }
                BadgeKind.INFO -> {
                    drawCircle(c, w * 0.38f, Offset(w * 0.50f, h * 0.50f), style = Stroke(s))
                    drawCircle(c, w * 0.06f, Offset(w * 0.50f, h * 0.32f))
                    drawLine(c, Offset(w * 0.50f, h * 0.46f), Offset(w * 0.50f, h * 0.70f), s, StrokeCap.Round)
                }
                BadgeKind.SPARK -> {
                    drawLine(c, Offset(w * 0.50f, h * 0.14f), Offset(w * 0.50f, h * 0.86f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.86f, h * 0.50f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.28f, h * 0.28f), Offset(w * 0.72f, h * 0.72f), s * 0.75f, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.72f, h * 0.28f), Offset(w * 0.28f, h * 0.72f), s * 0.75f, StrokeCap.Round)
                }
                BadgeKind.HEART -> {
                    drawCircle(c, w * 0.19f, Offset(w * 0.34f, h * 0.38f), style = Stroke(s))
                    drawCircle(c, w * 0.19f, Offset(w * 0.66f, h * 0.38f), style = Stroke(s))
                    drawLine(c, Offset(w * 0.19f, h * 0.50f), Offset(w * 0.50f, h * 0.82f), s, StrokeCap.Round)
                    drawLine(c, Offset(w * 0.81f, h * 0.50f), Offset(w * 0.50f, h * 0.82f), s, StrokeCap.Round)
                }
            }
        }
    }
}
