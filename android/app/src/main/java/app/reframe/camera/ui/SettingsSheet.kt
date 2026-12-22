package app.reframe.camera.ui

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reframe.camera.engine.DetectedLens
import app.reframe.camera.engine.IspLevel
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.OpenGatePreset
import app.reframe.camera.engine.ProcessingPreset
import app.reframe.camera.engine.VideoProfile
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

enum class FrameGuide(val label: String, val ratio: Float?) {
    OFF("Off", null),
    SCOPE("2.39:1", 2.39f),
    WIDE("16:9", 16f / 9f),
    CLASSIC("3:2", 1.5f),
    SQUARE("1:1", 1f),
    PORTRAIT("4:5", 0.8f),
    VERTICAL("9:16", 9f / 16f)
}

enum class GridMode(val label: String) {
    OFF("Off"),
    THIRDS("3×3"),
    GOLDEN("Golden"),
    CROSS("Cross")
}

private enum class SettingsTab(val label: String) {
    PHOTO("Photo"),
    VIDEO("Video"),
    GENERAL("General")
}

private object SettingsColors {
    val Bg = Color(0xFF000000)
    val Card = Color(0xFF17171A)
    val TabActive = Color(0xFF28282D)
    val TabBorder = Color(0x20FFFFFF)
    val Divider = Color(0x14FFFFFF)
    val Accent = Color(0xFFFFD60A)
    val BlueToggle = Color(0xFF2E7DFF)
    val Muted = Color(0x88FFFFFF)
    val Subtle = Color(0x58FFFFFF)
    val GoodGreen = Color(0xFF30D158)
}

/**
 * Full-screen tabbed Camera Settings screen modeled after clean native HyperOS/iOS camera preferences
 * with Photo (incl. full Camera2 WYSIWYG Processing) | Video | General sections and Camera ID diagnostics.
 */
@Composable
fun SettingsSheet(
    initialVideoTab: Boolean,
    activeLens: DetectedLens?,
    allLenses: List<DetectedLens>,
    rawDiagnostics: List<DetectedLens>,
    reportedCameraIds: List<String>,
    preset: OpenGatePreset,
    frameGuide: FrameGuide,
    gridMode: GridMode,
    showHistogram: Boolean,
    showLevel: Boolean,
    animationsEnabled: Boolean,
    showProBarInPhoto: Boolean,
    volumeShutterEnabled: Boolean,
    keepScreenOn: Boolean,
    exposure: ManualExposureState,
    onSelectPreset: (OpenGatePreset) -> Unit,
    onSelectFps: (Int) -> Unit,
    onSelectVideoProfile: (VideoProfile) -> Unit,
    onSelectBitrateMbps: (Int) -> Unit,
    onSelectGuide: (FrameGuide) -> Unit,
    onSelectGrid: (GridMode) -> Unit,
    onToggleHistogram: () -> Unit,
    onToggleLevel: () -> Unit,
    onToggleAnimations: () -> Unit,
    onToggleProBarInPhoto: () -> Unit,
    onToggleVolumeShutter: () -> Unit,
    onToggleKeepScreenOn: () -> Unit,
    onUpdateExposure: (ManualExposureState) -> Unit,
    onToggleOis: () -> Unit,
    onToggleAudio: () -> Unit,
    onForceSelectLens: (DetectedLens) -> Unit,
    onClose: () -> Unit
) {
    var activeTab by remember(initialVideoTab) {
        mutableStateOf(if (initialVideoTab) SettingsTab.VIDEO else SettingsTab.PHOTO)
    }
    var showLensInfo by remember { mutableStateOf(false) }

    val maxW = activeLens?.maxOpenGateSize?.width ?: 4000
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SettingsColors.Bg)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .clickable(enabled = false) {}
    ) {
        // Header bar: Back arrow · Camera settings · Info (i)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                BackArrowIcon(modifier = Modifier.size(22.dp), color = Color.White)
            }
            BasicText(
                text = if (showLensInfo) "Camera diagnostics" else "Camera settings",
                style = TextStyle(
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable { showLensInfo = !showLensInfo },
                contentAlignment = Alignment.Center
            ) {
                InfoCircleIcon(
                    modifier = Modifier.size(22.dp),
                    color = if (showLensInfo) SettingsColors.Accent else Color.White
                )
            }
        }

        // Segmented 3-Tab Switcher: Photo | Video | General
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsTab.entries.forEach { tab ->
                val selected = tab == activeTab && !showLensInfo
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) SettingsColors.TabActive else Color.Transparent)
                        .border(
                            width = 1.dp,
                            color = if (selected) Color.Transparent else SettingsColors.TabBorder,
                            shape = RoundedCornerShape(12.dp)
                        )
                        .clickable {
                            showLensInfo = false
                            activeTab = tab
                        },
                    contentAlignment = Alignment.Center
                ) {
                    BasicText(
                        text = tab.label,
                        style = TextStyle(
                            color = if (selected) Color.White else SettingsColors.Muted,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (showLensInfo) {
                LensHardwareCard(
                    activeLens = activeLens,
                    rawDiagnostics = rawDiagnostics,
                    reportedCameraIds = reportedCameraIds,
                    onForceSelectLens = { lens ->
                        onForceSelectLens(lens)
                        showLensInfo = false
                        onClose()
                    }
                )
            } else {
                when (activeTab) {
                    SettingsTab.PHOTO -> {
                        // Full Camera2 Processing & WYSIWYG Section
                        SettingsCard {
                            CardHeaderRow("Processing (Camera2 ISP)", exposure.processingPreset.shortLabel)
                            BasicText(
                                text = "Applies identically to live viewfinder, stills, and video.",
                                style = TextStyle(color = SettingsColors.Muted, fontSize = 11.sp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            // Style Preset Pills
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ProcessingPreset.entries.forEach { pp ->
                                    ChipOption(
                                        label = pp.shortLabel,
                                        active = exposure.processingPreset == pp,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        onUpdateExposure(
                                            exposure.copy(
                                                processingPreset = pp,
                                                noiseReductionMode = pp.nr,
                                                edgeMode = pp.edge,
                                                shadingMode = pp.shading,
                                                distortionMode = pp.distortion,
                                                hotPixelMode = pp.hotPixel,
                                                aberrationMode = pp.aberration,
                                                colorCorrectionMode = pp.color,
                                                contrast = pp.contrast,
                                                shadowLift = pp.shadowLift
                                            )
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            BasicText(
                                text = exposure.processingPreset.description,
                                style = TextStyle(color = SettingsColors.Subtle, fontSize = 10.sp)
                            )

                            Spacer(modifier = Modifier.height(12.dp))
                            // Mini live WYSIWYG Tone Curve visualization
                            ToneCurvePreview(
                                contrast = exposure.contrast,
                                shadowLift = exposure.shadowLift
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                            FloatTrackSlider(
                                title = "Contrast curve",
                                valueLabel = String.format("%+.2f", exposure.contrast),
                                norm = (exposure.contrast + 1f) / 2f,
                                onNormChange = { n ->
                                    val c = ((n * 2f - 1f) * 20f).roundToInt() / 20f
                                    onUpdateExposure(exposure.copy(contrast = c.coerceIn(-1f, 1f)))
                                }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FloatTrackSlider(
                                title = "Shadow lift",
                                valueLabel = "${(exposure.shadowLift * 100f).roundToInt()}%",
                                norm = exposure.shadowLift,
                                onNormChange = { n ->
                                    val s = (n * 20f).roundToInt() / 20f
                                    onUpdateExposure(exposure.copy(shadowLift = s.coerceIn(0f, 1f)))
                                }
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                            CardDivider()

                            SwitchRow(
                                title = "WYSIWYG tone preview",
                                subtitle = "Show exact Camera2 tone curve live in the viewfinder",
                                checked = exposure.wysiwygEnabled,
                                onToggle = {
                                    onUpdateExposure(exposure.copy(wysiwygEnabled = !exposure.wysiwygEnabled))
                                }
                            )
                            CardDivider()

                            IspModeRow(
                                title = "Noise reduction",
                                selected = exposure.noiseReductionMode,
                                options = listOf(IspLevel.OFF, IspLevel.MINIMAL, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedNrModes ?: intArrayOf(),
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
                                selected = exposure.edgeMode,
                                options = listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedEdgeModes ?: intArrayOf(),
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
                                selected = exposure.distortionMode,
                                options = listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedDistortionModes ?: intArrayOf(),
                                mapToInt = {
                                    when (it) {
                                        IspLevel.OFF -> CameraMetadata.DISTORTION_CORRECTION_MODE_OFF
                                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.DISTORTION_CORRECTION_MODE_FAST
                                        IspLevel.HIGH_QUALITY -> CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY
                                    }
                                }
                            ) { onUpdateExposure(exposure.copy(distortionMode = it)) }

                            IspModeRow(
                                title = "Lens shading fix",
                                selected = exposure.shadingMode,
                                options = listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedShadingModes ?: intArrayOf(),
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
                                selected = exposure.hotPixelMode,
                                options = listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedHotPixelModes ?: intArrayOf(),
                                mapToInt = {
                                    when (it) {
                                        IspLevel.OFF -> CameraMetadata.HOT_PIXEL_MODE_OFF
                                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.HOT_PIXEL_MODE_FAST
                                        IspLevel.HIGH_QUALITY -> CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY
                                    }
                                }
                            ) { onUpdateExposure(exposure.copy(hotPixelMode = it)) }

                            IspModeRow(
                                title = "Color aberration",
                                selected = exposure.aberrationMode,
                                options = listOf(IspLevel.OFF, IspLevel.FAST, IspLevel.HIGH_QUALITY),
                                supported = activeLens?.supportedAberrationModes ?: intArrayOf(),
                                mapToInt = {
                                    when (it) {
                                        IspLevel.OFF -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF
                                        IspLevel.MINIMAL, IspLevel.FAST -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST
                                        IspLevel.HIGH_QUALITY -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY
                                    }
                                }
                            ) { onUpdateExposure(exposure.copy(aberrationMode = it)) }

                            Spacer(modifier = Modifier.height(6.dp))
                            CardDivider()
                            Spacer(modifier = Modifier.height(6.dp))
                            CardHeaderRow("JPEG capture quality", "${exposure.jpegQuality}%")
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(92, 95, 98, 100).forEach { q ->
                                    ChipOption("$q%", exposure.jpegQuality == q, Modifier.weight(1f)) {
                                        onUpdateExposure(exposure.copy(jpegQuality = q))
                                    }
                                }
                            }
                        }

                        // Open Gate Resolution Group
                        SettingsCard {
                            CardHeaderRow("Open Gate resolution", preset.shortLabel)
                            Spacer(modifier = Modifier.height(8.dp))
                            OpenGatePreset.entries.forEach { p ->
                                val supported = p.outputWidth <= maxW + 160
                                OptionSelectRow(
                                    title = p.shortLabel,
                                    subtitle = if (p.isDownscaledFrom4K) {
                                        "${p.outputWidth}×${p.outputHeight} · Full 4:3 downscaled"
                                    } else {
                                        "${p.outputWidth}×${p.outputHeight}"
                                    },
                                    trailing = if (supported) "${p.outputHeight}p" else "N/A",
                                    selected = p == preset,
                                    enabled = supported
                                ) { onSelectPreset(p) }
                            }
                        }

                        // Framing Guides Group
                        SettingsCard {
                            CardHeaderRow("Framing guides", frameGuide.label)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FrameGuide.entries.take(4).forEach { g ->
                                    ChipOption(g.label, g == frameGuide, Modifier.weight(1f)) {
                                        onSelectGuide(g)
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FrameGuide.entries.drop(4).forEach { g ->
                                    ChipOption(g.label, g == frameGuide, Modifier.weight(1f)) {
                                        onSelectGuide(g)
                                    }
                                }
                            }
                        }

                        SettingsCard {
                            SwitchRow(
                                title = "Show manual bar in Photo",
                                subtitle = "Keep EV, S, ISO, WB and AF/MF visible right above the mode strip",
                                checked = showProBarInPhoto,
                                onToggle = onToggleProBarInPhoto
                            )
                        }
                    }

                    SettingsTab.VIDEO -> {
                        // Dedicated Video Profile Card
                        SettingsCard {
                            val rec = activeLens?.recommendedVideoProfile ?: VideoProfile.DIRECT_LOG
                            CardHeaderRow("Video profile", exposure.videoProfile.label)
                            BasicText(
                                text = "Best profile for this lens is marked BEST. All profiles stay unlocked.",
                                style = TextStyle(color = SettingsColors.Muted, fontSize = 11.sp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            VideoProfile.entries.forEach { profile ->
                                val selected = profile == exposure.videoProfile
                                val isBest = profile == rec
                                val supportNote = when (profile) {
                                    VideoProfile.HLG10 -> if (activeLens?.supportsHlg10 == true) "Native 10-bit HLG" else "SDR curve fallback"
                                    VideoProfile.STANDARD -> "Rec.709 output"
                                    else -> if (activeLens?.supportsToneMapCurve == true) "Direct Camera2 curve" else "Best-effort curve"
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (selected) Color(0x22FFD60A) else Color(0x0EFFFFFF))
                                        .border(
                                            width = if (selected) 1.dp else 0.dp,
                                            color = if (selected) SettingsColors.Accent else Color.Transparent,
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                        .clickable { onSelectVideoProfile(profile) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                                    color = if (selected) SettingsColors.Accent else Color.White,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            )
                                            if (isBest) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(5.dp))
                                                        .background(Color(0x2830D158))
                                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                                ) {
                                                    BasicText(
                                                        text = "BEST",
                                                        style = TextStyle(
                                                            color = SettingsColors.GoodGreen,
                                                            fontFamily = FontFamily.Monospace,
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                        BasicText(
                                            text = "${profile.description} · $supportNote",
                                            style = TextStyle(color = SettingsColors.Muted, fontSize = 10.sp)
                                        )
                                    }
                                    BasicText(
                                        text = profile.shortLabel,
                                        style = TextStyle(
                                            color = if (selected) SettingsColors.Accent else SettingsColors.Muted,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    )
                                }
                            }
                        }

                        // Video Bitrate Card (10–200 Mbps)
                        SettingsCard {
                            val mbps = exposure.videoBitrateMbps.coerceIn(10, 200)
                            val mbPerMin = ((mbps * 60f) / 8f).roundToInt()
                            val totalMin = ((128f * 1024f) / (mbps / 8f) / 60f).roundToInt()
                            val estTime = if (totalMin >= 60) {
                                "${totalMin / 60}h ${String.format("%02d", totalMin % 60)}m"
                            } else "${totalMin}m"

                            CardHeaderRow("Video bitrate (HEVC)", "$mbps Mbps")
                            BasicText(
                                text = "$mbPerMin MB/min · ~$estTime continuous on 128GB",
                                style = TextStyle(
                                    color = SettingsColors.Muted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            BitrateTrackSlider(mbps, 10, 200, onSelectBitrateMbps)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(10, 25, 50, 75, 100, 150, 200).forEach { stop ->
                                    ChipOption("$stop", mbps == stop, Modifier.width(50.dp)) {
                                        onSelectBitrateMbps(stop)
                                    }
                                }
                            }
                        }

                        // Frame Rate & Resolution Card
                        SettingsCard {
                            val supportedFps = activeLens?.supportedFps ?: listOf(24, 30, 60)
                            CardHeaderRow("Frame rate", "${exposure.fps} fps")
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(24, 25, 30, 60).forEach { fps ->
                                    val supported = fps in supportedFps
                                    ChipOption(
                                        label = "$fps",
                                        active = exposure.fps == fps,
                                        modifier = Modifier.weight(1f),
                                        enabled = supported
                                    ) { onSelectFps(fps) }
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            CardDivider()
                            Spacer(modifier = Modifier.height(10.dp))
                            CardHeaderRow("Open Gate video size", preset.shortLabel)
                            Spacer(modifier = Modifier.height(6.dp))
                            OpenGatePreset.entries.forEach { p ->
                                val supported = p.outputWidth <= maxW + 160
                                OptionSelectRow(
                                    title = p.shortLabel,
                                    subtitle = "${p.outputWidth}×${p.outputHeight}",
                                    trailing = if (p.isDownscaledFrom4K) "4:3 OG" else p.shortLabel,
                                    selected = p == preset,
                                    enabled = supported
                                ) { onSelectPreset(p) }
                            }
                        }

                        // Audio & Stabilization Card
                        SettingsCard {
                            SwitchRow(
                                title = "Record audio",
                                subtitle = "AAC 48 kHz stereo microphone track in MP4",
                                checked = exposure.audioEnabled,
                                onToggle = onToggleAudio
                            )
                            CardDivider()
                            SwitchRow(
                                title = "Optical stabilization (OIS)",
                                subtitle = if (activeLens?.supportsOis == true) {
                                    "Reduce handheld shake on supported lenses"
                                } else {
                                    "Not supported on active lens"
                                },
                                checked = exposure.oisEnabled,
                                enabled = activeLens?.supportsOis == true,
                                onToggle = onToggleOis
                            )
                        }
                    }

                    SettingsTab.GENERAL -> {
                        SettingsCard {
                            CardHeaderRow("Gridlines", gridMode.label)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                GridMode.entries.forEach { g ->
                                    ChipOption(g.label, g == gridMode, Modifier.weight(1f)) {
                                        onSelectGrid(g)
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            CardDivider()
                            SwitchRow(
                                title = "Horizon level",
                                subtitle = "Show balanced electronic tilt reference line",
                                checked = showLevel,
                                onToggle = onToggleLevel
                            )
                            CardDivider()
                            SwitchRow(
                                title = "Live histogram",
                                subtitle = "Display compact corner exposure indicator",
                                checked = showHistogram,
                                onToggle = onToggleHistogram
                            )
                        }

                        SettingsCard {
                            SwitchRow(
                                title = "Smooth animations",
                                subtitle = "Lightweight GPU transitions (turn off for instant cuts)",
                                checked = animationsEnabled,
                                onToggle = onToggleAnimations
                            )
                            CardDivider()
                            SwitchRow(
                                title = "Volume buttons shutter",
                                subtitle = "Use hardware volume keys to take photos or record",
                                checked = volumeShutterEnabled,
                                onToggle = onToggleVolumeShutter
                            )
                            CardDivider()
                            SwitchRow(
                                title = "Keep screen awake",
                                subtitle = "Prevent screen sleep while framing shots",
                                checked = keepScreenOn,
                                onToggle = onToggleKeepScreenOn
                            )
                        }

                        SettingsCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showLensInfo = true }
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    BasicText(
                                        text = "Camera IDs & lens diagnostics",
                                        style = TextStyle(color = Color.White, fontSize = 15.sp)
                                    )
                                    BasicText(
                                        text = "${allLenses.size} lenses active · ${rawDiagnostics.size} total IDs probed",
                                        style = TextStyle(color = SettingsColors.Muted, fontSize = 11.sp)
                                    )
                                }
                                ChevronRightIcon(modifier = Modifier.size(16.dp), color = SettingsColors.Muted)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun LensHardwareCard(
    activeLens: DetectedLens?,
    rawDiagnostics: List<DetectedLens>,
    reportedCameraIds: List<String>,
    onForceSelectLens: (DetectedLens) -> Unit
) {
    SettingsCard {
        CardHeaderRow("Camera2 diagnostics", "${rawDiagnostics.size} found")
        Spacer(modifier = Modifier.height(6.dp))
        BasicText(
            text = "Reported cameraIdList: ${if (reportedCameraIds.isEmpty()) "none" else reportedCameraIds.joinToString(", ")}",
            style = TextStyle(color = SettingsColors.Muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        BasicText(
            text = "On some Xiaomi/HyperOS phones, the system HAL hides the 0.6× ultra-wide ID from third-party apps. Tap any ID below to test it directly.",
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
                if (lens.supportsRaw) add("RAW")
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
                            color = if (isActive) SettingsColors.Accent else Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    BasicText(
                        text = tag,
                        style = TextStyle(
                            color = SettingsColors.Muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp
                        )
                    )
                    BasicText(
                        text = "Zoom ${String.format("%.2f", lens.minZoom)}×–${String.format("%.1f", lens.maxZoom)}× · OG ${lens.maxOpenGateSize.width}×${lens.maxOpenGateSize.height} · Orient ${lens.sensorOrientation}°",
                        style = TextStyle(
                            color = SettingsColors.Subtle,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp
                        )
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isActive) SettingsColors.Accent else Color(0x22FFFFFF))
                        .clickable { onForceSelectLens(lens) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    BasicText(
                        text = if (isActive) "Active" else "Use",
                        style = TextStyle(
                            color = if (isActive) Color.Black else Color.White,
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
    selected: IspLevel,
    options: List<IspLevel>,
    supported: IntArray,
    mapToInt: (IspLevel) -> Int,
    onSelect: (IspLevel) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        BasicText(
            text = title,
            style = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            options.forEach { lvl ->
                val isSupported = supported.isEmpty() || mapToInt(lvl) in supported
                ChipOption(
                    label = lvl.shortLabel,
                    active = selected == lvl,
                    modifier = Modifier.weight(1f),
                    enabled = isSupported
                ) { onSelect(lvl) }
            }
        }
    }
}

@Composable
private fun ToneCurvePreview(contrast: Float, shadowLift: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0E0E10))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawLine(Color(0x22FFFFFF), Offset(0f, h), Offset(w, 0f), 1f)
            val path = Path()
            val lift = shadowLift.coerceIn(0f, 1f) * 0.14f
            val c = contrast.coerceIn(-1f, 1f)
            val steps = 24
            for (i in 0..steps) {
                val x = i.toFloat() / steps.toFloat()
                val sCurve = if (c >= 0f) {
                    val p = 1f + c * 1.1f
                    if (x < 0.5f) 0.5f * (2f * x).pow(p)
                    else 1f - 0.5f * (2f * (1f - x)).pow(p)
                } else {
                    x * (1f + c * 0.45f) + 0.5f * (-c * 0.45f)
                }
                val y = (sCurve + lift * (1f - x).pow(2.2f)).coerceIn(0f, 1f)
                val px = x * w
                val py = h - y * h
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path, SettingsColors.Accent, style = Stroke(width = 2.6f, cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun FloatTrackSlider(
    title: String,
    valueLabel: String,
    norm: Float,
    onNormChange: (Float) -> Unit
) {
    val latestOnChange by rememberUpdatedState(onNormChange)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            BasicText(text = title, style = TextStyle(color = Color.White, fontSize = 13.sp))
            BasicText(
                text = valueLabel,
                style = TextStyle(color = SettingsColors.Accent, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        latestOnChange((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        latestOnChange((change.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cy = size.height / 2f
                val pad = 10f
                val trackW = (size.width - pad * 2f).coerceAtLeast(1f)
                val tx = pad + norm.coerceIn(0f, 1f) * trackW
                drawLine(Color(0x32FFFFFF), Offset(pad, cy), Offset(size.width - pad, cy), 5f, StrokeCap.Round)
                drawLine(SettingsColors.Accent, Offset(pad, cy), Offset(tx, cy), 5f, StrokeCap.Round)
                drawCircle(Color.White, 13f, Offset(tx, cy))
                drawCircle(SettingsColors.Accent, 5f, Offset(tx, cy))
            }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(SettingsColors.Card)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        content = content
    )
}

@Composable
private fun CardHeaderRow(title: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        BasicText(
            text = title,
            style = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        )
        BasicText(
            text = value,
            style = TextStyle(color = SettingsColors.Muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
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
private fun OptionSelectRow(
    title: String,
    subtitle: String,
    trailing: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0x20FFD60A) else Color(0x0AFFFFFF))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            BasicText(
                text = title,
                style = TextStyle(
                    color = when {
                        !enabled -> Color(0x40FFFFFF)
                        selected -> SettingsColors.Accent
                        else -> Color.White
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            BasicText(
                text = subtitle,
                style = TextStyle(
                    color = if (enabled) SettingsColors.Muted else Color(0x32FFFFFF),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
            )
        }
        BasicText(
            text = trailing,
            style = TextStyle(
                color = if (selected) SettingsColors.Accent else SettingsColors.Muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
        )
    }
}

@Composable
private fun ChipOption(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(
                when {
                    !enabled -> Color(0x0CFFFFFF)
                    active -> SettingsColors.Accent
                    else -> Color(0x18FFFFFF)
                }
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        BasicText(
            text = label,
            style = TextStyle(
                color = when {
                    !enabled -> Color(0x40FFFFFF)
                    active -> Color.Black
                    else -> Color.White
                },
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
            )
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 14.dp)) {
            BasicText(
                text = title,
                style = TextStyle(
                    color = if (enabled) Color.White else Color(0x45FFFFFF),
                    fontSize = 15.sp
                )
            )
            Spacer(modifier = Modifier.height(2.dp))
            BasicText(
                text = subtitle,
                style = TextStyle(
                    color = if (enabled) SettingsColors.Muted else Color(0x32FFFFFF),
                    fontSize = 11.sp
                )
            )
        }
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(27.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    when {
                        !enabled -> Color(0x18FFFFFF)
                        checked -> SettingsColors.BlueToggle
                        else -> Color(0x36FFFFFF)
                    }
                )
                .padding(3.dp),
            contentAlignment = if (checked && enabled) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .size(21.dp)
                    .clip(CircleShape)
                    .background(if (enabled) Color.White else Color(0x55FFFFFF))
            )
        }
    }
}

@Composable
private fun BitrateTrackSlider(
    bitrateMbps: Int,
    minMbps: Int,
    maxMbps: Int,
    onChange: (Int) -> Unit
) {
    val span = (maxMbps - minMbps).toFloat().coerceAtLeast(1f)
    val latestOnChange by rememberUpdatedState(onChange)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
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
            val pad = 12f
            val trackW = (size.width - pad * 2f).coerceAtLeast(1f)
            val norm = ((bitrateMbps - minMbps) / span).coerceIn(0f, 1f)
            val thumbX = pad + norm * trackW

            drawLine(
                color = Color(0x32FFFFFF),
                start = Offset(pad, cy),
                end = Offset(size.width - pad, cy),
                strokeWidth = 6f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = SettingsColors.Accent,
                start = Offset(pad, cy),
                end = Offset(thumbX, cy),
                strokeWidth = 6f,
                cap = StrokeCap.Round
            )
            drawCircle(color = Color.White, radius = 15f, center = Offset(thumbX, cy))
            drawCircle(color = SettingsColors.Accent, radius = 6f, center = Offset(thumbX, cy))
        }
    }
}
