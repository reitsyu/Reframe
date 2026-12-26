package app.reframe.camera.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reframe.camera.engine.Camera2Engine
import app.reframe.camera.engine.DetectedLens
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.ReframeMode
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

enum class ProParameter { EV, S, ISO, WB, MF }

private data class RulerOption(
    val label: String,
    val majorLabel: String? = null
)

/**
 * Picks sparse major tick labels guaranteeing at least [minGap] indices between any two labels
 * so tick text can NEVER overlap on any phone screen density or width.
 */
private fun buildSpacedOptions(
    rawLabels: List<String>,
    preferredMajors: Set<Int>,
    minGap: Int = 3
): List<RulerOption> {
    val chosen = BooleanArray(rawLabels.size)
    var lastIdx = -minGap - 1
    for (i in rawLabels.indices) {
        if (i in preferredMajors && (i - lastIdx) >= minGap) {
            chosen[i] = true
            lastIdx = i
        }
    }
    return rawLabels.mapIndexed { i, lbl ->
        RulerOption(label = lbl, majorLabel = if (chosen[i]) lbl else null)
    }
}

/**
 * Reframe Pro manual controls:
 * - Centered single readout floating above a density-locked scrolling tick ruler (ticks & labels
 *   share the exact same dp spacing so they NEVER drift or collide).
 * - Symmetrical circular [A] Auto button on the left and (in Video Shutter mode) circular [1/s | °]
 *   unit toggle on the right — zero collision in portrait OR landscape.
 * - Clean single-row parameter strip with comfortable height for rotated landscape labels.
 */
@Composable
fun ProControlsBar(
    activeLens: DetectedLens?,
    mode: ReframeMode,
    exposure: ManualExposureState,
    engine: Camera2Engine,
    selectedParam: ProParameter?,
    accent: ReframeAccent,
    animationsEnabled: Boolean,
    iconRotationDeg: Float,
    onSelectParam: (ProParameter?) -> Unit,
    onChangeExposure: (ManualExposureState) -> Unit,
    onResetToAuto: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val evSupported = activeLens?.supportsEvCompensation == true
    val manualSensor = activeLens?.supportsManualSensor == true
    val wbSupported = activeLens?.supportsManualWhiteBalance == true
    val mfSupported = activeLens?.supportsManualFocus == true
    val isSideways = abs(sin(Math.toRadians(iconRotationDeg.toDouble()))) > 0.65

    val hasAnyManualOverride = exposure.evStepIndex != 0 ||
        !exposure.shutterAuto ||
        !exposure.isoAuto ||
        !exposure.wbAuto ||
        exposure.manualFocus

    val useAngleInVideo = mode == ReframeMode.VIDEO && !exposure.videoShutterAsSpeed
    val shutterLabel = when {
        exposure.shutterAuto -> "AUTO"
        useAngleInVideo -> "${exposure.shutterAngleDeg.roundToInt()}°"
        exposure.shutterSpeedDenom == 1 -> "1s"
        else -> "1/${exposure.shutterSpeedDenom}"
    }

    val evValueLabel = if (exposure.evStepIndex == 0) {
        "0"
    } else {
        String.format("%+.1f", exposure.evStepIndex * engine.evStep)
    }

    Column(modifier = modifier.fillMaxWidth().background(Color.Black)) {
        AnimatedVisibility(
            visible = selectedParam != null,
            enter = fadeIn(tween(if (animationsEnabled) 130 else 0)),
            exit = fadeOut(tween(if (animationsEnabled) 90 else 0))
        ) {
            selectedParam?.let { param ->
                HyperOsScrollingRuler(
                    param = param,
                    mode = mode,
                    exposure = exposure,
                    engine = engine,
                    accent = accent,
                    iconRotationDeg = iconRotationDeg,
                    isSideways = isSideways,
                    onChange = onChangeExposure
                )
            }
        }

        // Single-row Pro readout strip: Reset | EV | S/ANG | ISO | WB | AF/MF
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF070709))
                .padding(horizontal = 8.dp, vertical = if (isSideways) 10.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            var resetSpinCount by remember { mutableIntStateOf(0) }
            val resetSpinDeg by animateFloatAsState(
                targetValue = resetSpinCount * -360f,
                animationSpec = tween(durationMillis = if (animationsEnabled) 260 else 0),
                label = "resetSpin"
            )
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .alpha(if (hasAnyManualOverride) 1f else 0.35f)
                    .clickable(enabled = hasAnyManualOverride) {
                        ReframeHaptics.heavy(context, view)
                        resetSpinCount++
                        onSelectParam(null)
                        onResetToAuto()
                    },
                contentAlignment = Alignment.Center
            ) {
                ResetIcon(
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = iconRotationDeg + resetSpinDeg },
                    color = if (hasAnyManualOverride) accent.primary else Color.White
                )
            }

            ParamSlot(
                value = evValueLabel,
                label = "EV",
                supported = evSupported,
                active = selectedParam == ProParameter.EV || exposure.evStepIndex != 0,
                selected = selectedParam == ProParameter.EV,
                accent = accent,
                iconRotationDeg = iconRotationDeg,
                isSideways = isSideways,
                modifier = Modifier.weight(1f)
            ) {
                ReframeHaptics.tick(context, view)
                onSelectParam(if (selectedParam == ProParameter.EV) null else ProParameter.EV)
            }

            ParamSlot(
                value = if (exposure.shutterAuto) "AUTO" else shutterLabel,
                label = if (useAngleInVideo) "ANG" else "S",
                supported = manualSensor,
                active = selectedParam == ProParameter.S || !exposure.shutterAuto,
                selected = selectedParam == ProParameter.S,
                accent = accent,
                iconRotationDeg = iconRotationDeg,
                isSideways = isSideways,
                modifier = Modifier.weight(1f)
            ) {
                ReframeHaptics.tick(context, view)
                onSelectParam(if (selectedParam == ProParameter.S) null else ProParameter.S)
            }

            ParamSlot(
                value = if (exposure.isoAuto) "AUTO" else "${exposure.iso}",
                label = "ISO",
                supported = manualSensor,
                active = selectedParam == ProParameter.ISO || !exposure.isoAuto,
                selected = selectedParam == ProParameter.ISO,
                accent = accent,
                iconRotationDeg = iconRotationDeg,
                isSideways = isSideways,
                modifier = Modifier.weight(1f)
            ) {
                ReframeHaptics.tick(context, view)
                onSelectParam(if (selectedParam == ProParameter.ISO) null else ProParameter.ISO)
            }

            ParamSlot(
                value = if (exposure.wbAuto) "AWB" else "${exposure.kelvin}K",
                label = "WB",
                supported = wbSupported,
                active = selectedParam == ProParameter.WB || !exposure.wbAuto,
                selected = selectedParam == ProParameter.WB,
                accent = accent,
                iconRotationDeg = iconRotationDeg,
                isSideways = isSideways,
                modifier = Modifier.weight(1f)
            ) {
                ReframeHaptics.tick(context, view)
                onSelectParam(if (selectedParam == ProParameter.WB) null else ProParameter.WB)
            }

            ParamSlot(
                value = when {
                    !mfSupported -> "FF"
                    exposure.manualFocus -> if (exposure.focusDistanceNormalized >= 0.96f) "∞" else "${(exposure.focusDistanceNormalized * 100).roundToInt()}"
                    else -> "AF"
                },
                label = when {
                    !mfSupported -> "F"
                    exposure.manualFocus -> "MF"
                    else -> "AF"
                },
                supported = mfSupported,
                active = selectedParam == ProParameter.MF || exposure.manualFocus,
                selected = selectedParam == ProParameter.MF,
                accent = accent,
                iconRotationDeg = iconRotationDeg,
                isSideways = isSideways,
                modifier = Modifier.weight(1f)
            ) {
                ReframeHaptics.tick(context, view)
                onSelectParam(if (selectedParam == ProParameter.MF) null else ProParameter.MF)
            }
        }
    }
}

@Composable
private fun ParamSlot(
    value: String,
    label: String,
    supported: Boolean,
    active: Boolean,
    selected: Boolean,
    accent: ReframeAccent,
    iconRotationDeg: Float,
    isSideways: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .heightIn(min = if (isSideways) 50.dp else 42.dp)
            .alpha(if (supported) 1f else 0.38f)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected && supported) Color(0x16FFFFFF) else Color.Transparent)
            .clickable(
                enabled = supported,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.graphicsLayer { rotationZ = iconRotationDeg },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            BasicText(
                text = value,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(
                    color = when {
                        selected && supported -> accent.primary
                        active && supported -> accent.primary.copy(alpha = 0.92f)
                        else -> Color.White
                    },
                    fontFamily = FontFamily.SansSerif,
                    fontSize = if (isSideways) 10.sp else 11.5.sp,
                    fontWeight = if (active && supported) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
            )
            Spacer(modifier = Modifier.height(if (isSideways) 1.dp else 2.dp))
            BasicText(
                text = label,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(
                    color = if (selected && supported) accent.primary else Color(0x8AFFFFFF),
                    fontSize = if (isSideways) 8.5.sp else 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.4.sp,
                    textAlign = TextAlign.Center
                )
            )
        }
    }
}

@Composable
private fun HyperOsScrollingRuler(
    param: ProParameter,
    mode: ReframeMode,
    exposure: ManualExposureState,
    engine: Camera2Engine,
    accent: ReframeAccent,
    iconRotationDeg: Float,
    isSideways: Boolean,
    onChange: (ManualExposureState) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current

    // Single source of truth for BOTH tick positions AND label positions — zero drift, zero overlap!
    val stepDp = 20f
    val spacingPx = with(density) { stepDp.dp.toPx() }

    val evMin = engine.evRange.lower
    val evMax = engine.evRange.upper.coerceAtLeast(evMin)
    val evSteps = remember(evMin, evMax) { (evMin..evMax).toList() }

    val isoStops = remember(engine.isoRange.lower, engine.isoRange.upper) {
        val base = listOf(50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 6400)
        base.filter { it in engine.isoRange.lower..engine.isoRange.upper }.ifEmpty { listOf(100, 200, 400, 800, 1600) }
    }
    val useAngle = mode == ReframeMode.VIDEO && !exposure.videoShutterAsSpeed
    val videoSpeedMode = mode == ReframeMode.VIDEO && exposure.videoShutterAsSpeed
    val shutterStops = remember(mode, videoSpeedMode, exposure.fps) {
        if (videoSpeedMode) {
            val base = listOf(4000, 2000, 1000, 500, 250, 240, 200, 125, 120, 100, 60, 50, 48, 30, 25, 24)
            base.filter { it >= exposure.fps }.ifEmpty { base }
        } else {
            listOf(4000, 2000, 1000, 500, 250, 200, 125, 100, 60, 50, 48, 30, 24, 15, 8, 4, 2, 1)
        }
    }
    val angleStops = remember {
        listOf(45f, 60f, 90f, 120f, 144f, 172.8f, 180f, 216f, 270f, 360f)
    }
    val wbStops = remember {
        (2400..8400 step 200).toList()
    }
    val focusStops = remember {
        (0..20).map { it / 20f }
    }

    val options = remember(param, mode, useAngle, evSteps, isoStops, shutterStops) {
        when (param) {
            ProParameter.EV -> {
                val labels = evSteps.map { step ->
                    val v = step * engine.evStep
                    if (step == 0) "0" else String.format("%+.1f", v)
                }
                val majors = evSteps.indices.filter { i ->
                    val v = evSteps[i] * engine.evStep
                    evSteps[i] == 0 || (abs(v - v.roundToInt()) < 0.08f && v.roundToInt() % 2 == 0)
                }.toSet()
                evSteps.mapIndexed { i, step ->
                    val v = step * engine.evStep
                    val majorText = if (i in majors) {
                        if (v.roundToInt() == 0) "0" else String.format("%+.0f", v)
                    } else null
                    RulerOption(labels[i], majorText)
                }
            }
            ProParameter.S -> if (useAngle) {
                val labels = angleStops.map { deg -> if (deg % 1f == 0f) "${deg.roundToInt()}°" else "${deg}°" }
                val majors = angleStops.indices.filter { angleStops[it] in listOf(45f, 90f, 180f, 270f, 360f) }.toSet()
                buildSpacedOptions(labels, majors, minGap = 2)
            } else {
                val labels = shutterStops.map { d -> if (d == 1) "1s" else "1/$d" }
                val preferredTargets = setOf(4000, 1000, 500, 240, 250, 120, 125, 60, 50, 30, 24, 8, 1)
                val majors = shutterStops.indices.filter { shutterStops[it] in preferredTargets }.toSet()
                buildSpacedOptions(labels, majors, minGap = 3)
            }
            ProParameter.ISO -> {
                val labels = isoStops.map { "$it" }
                val preferredTargets = setOf(50, 100, 200, 400, 800, 1600, 3200, 6400)
                val majors = isoStops.indices.filter { i ->
                    isoStops[i] in preferredTargets || i == 0 || i == isoStops.lastIndex
                }.toSet()
                buildSpacedOptions(labels, majors, minGap = 3)
            }
            ProParameter.WB -> {
                val labels = wbStops.map { "${it}K" }
                val majors = wbStops.indices.filter { i ->
                    wbStops[i] % 1200 == 0 || i == 0 || i == wbStops.lastIndex
                }.toSet()
                buildSpacedOptions(labels, majors, minGap = 4)
            }
            ProParameter.MF -> {
                val labels = focusStops.map { d ->
                    when {
                        d <= 0.02f -> "Macro"
                        d >= 0.96f -> "∞"
                        else -> "${(d * 100).roundToInt()}%"
                    }
                }
                focusStops.mapIndexed { i, _ ->
                    val major = when (i) {
                        0 -> "0"
                        10 -> "50"
                        focusStops.lastIndex -> "∞"
                        else -> null
                    }
                    RulerOption(labels[i], major)
                }
            }
        }
    }

    val defaultIndex = remember(param, mode, useAngle, evSteps, isoStops, shutterStops) {
        when (param) {
            ProParameter.EV -> evSteps.indexOf(0).coerceAtLeast(0)
            ProParameter.S -> if (useAngle) {
                angleStops.indexOfFirst { abs(it - 180f) < 1f }.coerceAtLeast(0)
            } else {
                val target = if (videoSpeedMode) (exposure.fps * 2) else 60
                shutterStops.indices.minByOrNull { abs(shutterStops[it] - target) } ?: 0
            }
            ProParameter.ISO -> isoStops.indices.minByOrNull { abs(isoStops[it] - 400) } ?: 0
            ProParameter.WB -> wbStops.indices.minByOrNull { abs(wbStops[it] - 5200) } ?: 14
            ProParameter.MF -> 12
        }
    }

    val currentIndex = when (param) {
        ProParameter.EV -> evSteps.indexOf(exposure.evStepIndex).coerceAtLeast(0)
        ProParameter.S -> if (useAngle) {
            val targetDeg = if (exposure.shutterAuto) {
                (exposure.fps * (engine.lastAutoExposureNs.coerceAtLeast(250_000L) / 1_000_000_000f) * 360f)
                    .coerceIn(45f, 360f)
            } else exposure.shutterAngleDeg
            angleStops.indices.minByOrNull { abs(angleStops[it] - targetDeg) } ?: 6
        } else {
            val targetDenom = if (exposure.shutterAuto) {
                (1_000_000_000.0 / engine.lastAutoExposureNs.coerceAtLeast(250_000L)).roundToInt().coerceIn(1, 4000)
            } else exposure.shutterSpeedDenom
            shutterStops.indices.minByOrNull { abs(shutterStops[it] - targetDenom) } ?: 0
        }
        ProParameter.ISO -> {
            val targetIso = if (exposure.isoAuto) engine.lastAutoIso else exposure.iso
            isoStops.indices.minByOrNull { abs(isoStops[it] - targetIso) } ?: 0
        }
        ProParameter.WB -> wbStops.indices.minByOrNull { abs(wbStops[it] - exposure.kelvin) } ?: 14
        ProParameter.MF -> {
            val targetFocus = if (!exposure.manualFocus) engine.lastAutoFocusNormalized else exposure.focusDistanceNormalized
            focusStops.indices.minByOrNull { abs(focusStops[it] - targetFocus) } ?: 12
        }
    }.coerceIn(0, (options.size - 1).coerceAtLeast(0))

    val isAuto = when (param) {
        ProParameter.EV -> exposure.evStepIndex == 0
        ProParameter.S -> exposure.shutterAuto
        ProParameter.ISO -> exposure.isoAuto
        ProParameter.WB -> exposure.wbAuto
        ProParameter.MF -> !exposure.manualFocus
    }

    val readoutText = when (param) {
        ProParameter.EV -> if (exposure.evStepIndex == 0) "0.0" else String.format("%+.1f", exposure.evStepIndex * engine.evStep)
        ProParameter.S -> if (exposure.shutterAuto) "AUTO" else options.getOrNull(currentIndex)?.label ?: "1/60"
        ProParameter.ISO -> if (exposure.isoAuto) "AUTO" else "${exposure.iso}"
        ProParameter.WB -> if (exposure.wbAuto) "AWB" else "${exposure.kelvin}K"
        ProParameter.MF -> if (!exposure.manualFocus) "AF" else options.getOrNull(currentIndex)?.label ?: "MF"
    }

    val maxIdx = (options.size - 1).coerceAtLeast(1)
    var dragPos by remember(param, mode, useAngle, shutterStops.size) { mutableFloatStateOf(currentIndex.toFloat()) }
    var isDragging by remember(param, mode, useAngle, shutterStops.size) { mutableStateOf(false) }

    val latestExposure by rememberUpdatedState(exposure)
    val latestOnChange by rememberUpdatedState(onChange)
    val latestIndex by rememberUpdatedState(currentIndex)
    val latestOptionsSize by rememberUpdatedState(options.size)
    val latestDefaultIdx by rememberUpdatedState(defaultIndex)

    val applyIndex: (Int) -> Unit = { idx ->
        val clamped = idx.coerceIn(0, (latestOptionsSize - 1).coerceAtLeast(0))
        val ex = latestExposure
        when (param) {
            ProParameter.EV -> {
                val step = evSteps.getOrNull(clamped) ?: 0
                latestOnChange(
                    ex.copy(
                        evStepIndex = step,
                        isoAuto = true,
                        shutterAuto = true,
                        aeLocked = if (step == 0) false else ex.aeLocked
                    )
                )
            }
            ProParameter.S -> if (useAngle) {
                val deg = angleStops.getOrNull(clamped) ?: 180f
                latestOnChange(ex.copy(shutterAngleDeg = deg, shutterAuto = false, aeLocked = false))
            } else {
                val denom = shutterStops.getOrNull(clamped) ?: (ex.fps * 2)
                latestOnChange(ex.copy(shutterSpeedDenom = denom, shutterAuto = false, aeLocked = false))
            }
            ProParameter.ISO -> {
                val iso = isoStops.getOrNull(clamped) ?: 400
                latestOnChange(ex.copy(iso = iso, isoAuto = false, aeLocked = false))
            }
            ProParameter.WB -> {
                val k = wbStops.getOrNull(clamped) ?: 5200
                latestOnChange(ex.copy(kelvin = k, wbAuto = false))
            }
            ProParameter.MF -> {
                val d = focusStops.getOrNull(clamped) ?: 0.6f
                latestOnChange(ex.copy(focusDistanceNormalized = d, manualFocus = true, afLocked = false))
            }
        }
    }

    val displayPos = if (isDragging) dragPos else currentIndex.toFloat()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xE0060608))
            .padding(top = 6.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Single clean readout floating above the ruler — generous height in landscape so it NEVER touches ticks!
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isSideways) 36.dp else 22.dp),
            contentAlignment = Alignment.Center
        ) {
            BasicText(
                text = readoutText,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.graphicsLayer { rotationZ = iconRotationDeg },
                style = TextStyle(
                    color = if (isAuto && param != ProParameter.EV) Color(0xCCFFFFFF) else accent.primary,
                    fontFamily = FontFamily.SansSerif,
                    fontSize = if (isSideways) 12.sp else 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.4.sp
                )
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left circular [A] (Auto) toggle button
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (isAuto) Color(0x36FFFFFF) else Color(0x16FFFFFF))
                    .border(
                        width = if (isAuto) 1.dp else 0.75.dp,
                        color = if (isAuto) accent.primary else Color(0x38FFFFFF),
                        shape = CircleShape
                    )
                    .clickable {
                        ReframeHaptics.click(context, view)
                        when (param) {
                            ProParameter.EV -> onChange(exposure.copy(evStepIndex = 0))
                            ProParameter.S -> onChange(exposure.copy(shutterAuto = true))
                            ProParameter.ISO -> onChange(exposure.copy(isoAuto = true))
                            ProParameter.WB -> onChange(exposure.copy(wbAuto = true))
                            ProParameter.MF -> onChange(exposure.copy(manualFocus = false))
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                BasicText(
                    text = if (param == ProParameter.EV) "0" else "A",
                    modifier = Modifier.graphicsLayer { rotationZ = iconRotationDeg },
                    style = TextStyle(
                        color = if (isAuto) accent.primary else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Smooth density-locked scrolling tick ruler (exact 1:1 spacing between ticks and labels!)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clipToBounds()
                    .pointerInput(param, mode, useAngle, maxIdx, spacingPx) {
                        detectTapGestures { offset ->
                            val cx = size.width / 2f
                            val deltaSteps = ((offset.x - cx) / spacingPx).roundToInt()
                            val next = (latestIndex + deltaSteps).coerceIn(0, maxIdx)
                            if (next != latestIndex) {
                                ReframeHaptics.tick(context, view)
                                applyIndex(next)
                            }
                        }
                    }
                    .pointerInput(param, mode, useAngle, maxIdx, spacingPx) {
                        detectHorizontalDragGestures(
                            onDragStart = {
                                isDragging = true
                                dragPos = latestIndex.toFloat()
                            },
                            onDragEnd = { isDragging = false },
                            onDragCancel = { isDragging = false },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                dragPos = (dragPos - dragAmount / spacingPx).coerceIn(0f, maxIdx.toFloat())
                                val rawNext = dragPos.roundToInt().coerceIn(0, maxIdx)
                                val magRadius = 0.45f
                                val next = if (abs(dragPos - latestDefaultIdx) <= magRadius) {
                                    latestDefaultIdx
                                } else rawNext
                                if (next != latestIndex) {
                                    if (next == latestDefaultIdx) ReframeHaptics.click(context, view)
                                    else ReframeHaptics.tick(context, view)
                                    applyIndex(next)
                                }
                            }
                        )
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val cx = w / 2f
                    val tickBottom = h - 2.dp.toPx()

                    for (i in options.indices) {
                        val dx = (i - displayPos) * spacingPx
                        val x = cx + dx
                        if (x < -12f || x > w + 12f) continue
                        val edgeFade = (1f - abs(dx) / (cx.coerceAtLeast(1f))).coerceIn(0f, 1f)
                        val isMajor = options[i].majorLabel != null
                        val isDefault = i == defaultIndex
                        val tickH = when {
                            isDefault -> 18.dp.toPx()
                            isMajor -> 15.dp.toPx()
                            else -> 9.dp.toPx()
                        }
                        drawLine(
                            color = when {
                                isDefault -> accent.primary.copy(alpha = 0.80f * edgeFade)
                                isMajor -> Color.White.copy(alpha = 0.88f * edgeFade)
                                else -> Color.White.copy(alpha = 0.36f * edgeFade)
                            },
                            start = Offset(x, tickBottom - tickH),
                            end = Offset(x, tickBottom),
                            strokeWidth = (if (isDefault) 1.5.dp else if (isMajor) 1.2.dp else 0.8.dp).toPx(),
                            cap = StrokeCap.Round
                        )
                    }

                    // Fixed crisp center indicator needle in active accent color
                    drawLine(
                        color = accent.primary,
                        start = Offset(cx, tickBottom - 22.dp.toPx()),
                        end = Offset(cx, tickBottom + 1.dp.toPx()),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }

                // Sparsely spaced major stop labels locked 1:1 to their tick marks in dp
                options.forEachIndexed { idx, opt ->
                    val label = opt.majorLabel ?: return@forEachIndexed
                    val dxDp = (idx - displayPos) * stepDp
                    if (abs(dxDp) <= 135f) {
                        val alpha = (1f - abs(dxDp) / 140f).coerceIn(0f, 1f) * 0.80f
                        BasicText(
                            text = label,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .offset(x = dxDp.dp, y = 2.dp)
                                .alpha(alpha),
                            style = TextStyle(
                                color = Color.White,
                                fontFamily = FontFamily.SansSerif,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }
                }
            }

            // Right circular [1/s | °] unit toggle in Video Shutter mode (symmetrical to [A]!)
            if (mode == ReframeMode.VIDEO && param == ProParameter.S) {
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(accent.container)
                        .border(1.dp, accent.primary.copy(alpha = 0.85f), CircleShape)
                        .clickable {
                            ReframeHaptics.click(context, view)
                            val fps = exposure.fps.coerceAtLeast(24).toFloat()
                            val toSpeed = !exposure.videoShutterAsSpeed
                            if (toSpeed) {
                                val rawDenom = ((fps * 360f) / exposure.shutterAngleDeg.coerceIn(1f, 360f)).roundToInt()
                                val videoStops = listOf(4000, 2000, 1000, 500, 250, 240, 200, 125, 120, 100, 60, 50, 48, 30, 25, 24)
                                    .filter { it >= exposure.fps }
                                    .ifEmpty { listOf(exposure.fps, exposure.fps * 2) }
                                val snappedDenom = videoStops.minByOrNull { abs(it - rawDenom) } ?: (exposure.fps * 2)
                                onChange(exposure.copy(videoShutterAsSpeed = true, shutterSpeedDenom = snappedDenom))
                            } else {
                                val rawAngle = (fps / exposure.shutterSpeedDenom.coerceAtLeast(1) * 360f).coerceIn(45f, 360f)
                                val snappedAngle = angleStops.minByOrNull { abs(it - rawAngle) } ?: 180f
                                onChange(exposure.copy(videoShutterAsSpeed = false, shutterAngleDeg = snappedAngle))
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    BasicText(
                        text = if (exposure.videoShutterAsSpeed) "1/s" else "°",
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.graphicsLayer { rotationZ = iconRotationDeg },
                        style = TextStyle(
                            color = accent.primary,
                            fontFamily = FontFamily.SansSerif,
                            fontSize = if (exposure.videoShutterAsSpeed) 9.5.sp else 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }
    }
}
