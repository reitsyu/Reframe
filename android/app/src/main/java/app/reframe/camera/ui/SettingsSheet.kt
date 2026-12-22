package app.reframe.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reframe.camera.engine.DetectedLens
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.OpenGatePreset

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

@Composable
fun SettingsSheet(
    activeLens: DetectedLens?,
    allLenses: List<DetectedLens>,
    preset: OpenGatePreset,
    frameGuide: FrameGuide,
    gridMode: GridMode,
    showHistogram: Boolean,
    showLevel: Boolean,
    animationsEnabled: Boolean,
    exposure: ManualExposureState,
    onSelectPreset: (OpenGatePreset) -> Unit,
    onSelectGuide: (FrameGuide) -> Unit,
    onSelectGrid: (GridMode) -> Unit,
    onToggleHistogram: () -> Unit,
    onToggleLevel: () -> Unit,
    onToggleAnimations: () -> Unit,
    onToggleNoiseReduction: () -> Unit,
    onToggleSharpening: () -> Unit,
    onToggleOis: () -> Unit,
    onClose: () -> Unit
) {
    val maxW = activeLens?.maxOpenGateSize?.width ?: 4000
    val scroll = rememberScrollState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xD8000000))
            .clickable(onClick = onClose)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Color(0xFF141416))
                .clickable(enabled = false) {}
                .navigationBarsPadding()
        ) {
            // Grab handle + Header
            Box(
                modifier = Modifier
                    .padding(top = 10.dp)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0x40FFFFFF))
                    .align(Alignment.CenterHorizontally)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicText(
                    text = "Camera Settings",
                    style = TextStyle(
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0x28FFFFFF))
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    CloseIcon(modifier = Modifier.size(16.dp), color = Color.White)
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scroll)
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // Open Gate Downscale Ladder
                SheetSection("Open Gate & Resolution") {
                    OpenGatePreset.entries.forEach { p ->
                        val supported = p.outputWidth <= maxW + 160
                        val selected = p == preset
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) Color(0x24FFD60A) else Color(0x10FFFFFF)
                                )
                                .border(
                                    width = if (selected) 1.dp else 0.dp,
                                    color = if (selected) Color(0xFFFFD60A) else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable(enabled = supported) { onSelectPreset(p) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                BasicText(
                                    text = p.shortLabel,
                                    style = TextStyle(
                                        color = when {
                                            !supported -> Color(0x45FFFFFF)
                                            selected -> Color(0xFFFFD60A)
                                            else -> Color.White
                                        },
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                )
                                BasicText(
                                    text = if (p.isDownscaledFrom4K) {
                                        "${p.outputWidth}×${p.outputHeight} · Full 4:3 Open Gate (downscaled)"
                                    } else {
                                        "${p.outputWidth}×${p.outputHeight}"
                                    },
                                    style = TextStyle(
                                        color = if (supported) Color(0x88FFFFFF) else Color(0x38FFFFFF),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp
                                    )
                                )
                            }
                            BasicText(
                                text = if (supported) "${p.baseBitrateMbps} Mbps" else "N/A",
                                style = TextStyle(
                                    color = if (supported) Color(0xAAFFFFFF) else Color(0x38FFFFFF),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }

                // Frame Guides
                SheetSection("Framing Guides") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FrameGuide.entries.take(4).forEach { g ->
                            CompactOptionChip(
                                label = g.label,
                                active = g == frameGuide,
                                modifier = Modifier.weight(1f)
                            ) { onSelectGuide(g) }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FrameGuide.entries.drop(4).forEach { g ->
                            CompactOptionChip(
                                label = g.label,
                                active = g == frameGuide,
                                modifier = Modifier.weight(1f)
                            ) { onSelectGuide(g) }
                        }
                    }
                }

                // Grid & Overlays
                SheetSection("Composition & Assists") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        GridMode.entries.forEach { g ->
                            CompactOptionChip(
                                label = g.label,
                                active = g == gridMode,
                                modifier = Modifier.weight(1f)
                            ) { onSelectGrid(g) }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    ToggleRow("Live Histogram", showHistogram, true, onToggleHistogram)
                    ToggleRow("Horizon Level", showLevel, true, onToggleLevel)
                    ToggleRow("Smooth Animations", animationsEnabled, true, onToggleAnimations)
                }

                // Camera2 ISP Tuning
                SheetSection("Camera2 Processing") {
                    ToggleRow("Disable Noise Reduction", exposure.noiseReductionOff, true, onToggleNoiseReduction)
                    ToggleRow("Disable Edge Sharpening", exposure.edgeSharpeningOff, true, onToggleSharpening)
                    ToggleRow(
                        "Optical Stabilization (OIS)",
                        exposure.oisEnabled,
                        activeLens?.supportsOis == true,
                        onToggleOis
                    )
                }

                // Detected Phone Hardware Lenses Report
                SheetSection("Detected Camera Lenses (${allLenses.size})") {
                    allLenses.forEach { lens ->
                        val capsList = buildList {
                            add("${lens.eq35mm}mm f/${String.format("%.1f", lens.aperture)}")
                            add(lens.hardwareLevelLabel)
                            if (lens.supportsRaw) add("RAW")
                            if (lens.supportsManualSensor) add("MANUAL")
                            if (lens.supportsManualFocus) add("MF")
                            if (lens.supportsOis) add("OIS")
                        }.joinToString(" · ")

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x10FFFFFF))
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            BasicText(
                                text = "${lens.zoomLabel}  (ID ${lens.physicalCameraId ?: lens.cameraId})",
                                style = TextStyle(
                                    color = if (lens.key == activeLens?.key) Color(0xFFFFD60A) else Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            BasicText(
                                text = capsList,
                                style = TextStyle(
                                    color = Color(0x99FFFFFF),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp
                                )
                            )
                            BasicText(
                                text = "Max 4:3 ${lens.maxOpenGateSize.width}×${lens.maxOpenGateSize.height} · Zoom ${String.format("%.1f", lens.minZoom)}×–${String.format("%.1f", lens.maxZoom)}×",
                                style = TextStyle(
                                    color = Color(0x66FFFFFF),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp
                                )
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun SheetSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        BasicText(
            text = title,
            style = TextStyle(
                color = Color(0x99FFFFFF),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp
            )
        )
        Spacer(modifier = Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun CompactOptionChip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) Color(0xFFFFD60A) else Color(0x18FFFFFF))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        BasicText(
            text = label,
            style = TextStyle(
                color = if (active) Color.Black else Color.White,
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
            )
        )
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    supported: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = supported, onClick = onToggle)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        BasicText(
            text = if (supported) label else "$label (N/A)",
            style = TextStyle(
                color = if (supported) Color.White else Color(0x45FFFFFF),
                fontSize = 14.sp
            )
        )
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(
                    when {
                        !supported -> Color(0x18FFFFFF)
                        checked -> Color(0xFF30D158)
                        else -> Color(0x38FFFFFF)
                    }
                )
                .padding(3.dp),
            contentAlignment = if (checked && supported) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (supported) Color.White else Color(0x55FFFFFF))
            )
        }
    }
}
