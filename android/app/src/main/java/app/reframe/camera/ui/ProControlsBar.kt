package app.reframe.camera.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reframe.camera.engine.Camera2Engine
import app.reframe.camera.engine.DetectedLens
import app.reframe.camera.engine.ManualExposureState
import app.reframe.camera.engine.ReframeMode
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ProParameter { EV, S, ISO, WB, MF }

/**
 * Clean 5-column Pro camera parameter bar inspired by hardware cameras & native Pro mode.
 * Sits cleanly right between the viewfinder and mode strip, with its tick-ruler opening above it.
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
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val evSupported = activeLens?.supportsEvCompensation == true
    val manualSensor = activeLens?.supportsManualSensor == true
    val wbSupported = activeLens?.supportsManualWhiteBalance == true
    val mfSupported = activeLens?.supportsManualFocus == true

    val shutterLabel = when {
        exposure.shutterAuto -> "AUTO"
        mode == ReframeMode.VIDEO -> "${exposure.shutterAngleDeg.roundToInt()}°"
        else -> "1/${exposure.shutterSpeedDenom}"
    }

    Column(modifier = modifier.fillMaxWidth().background(Color.Black)) {
        // Active parameter adjustment ruler directly above the 5-item bar
        AnimatedVisibility(
            visible = selectedParam != null,
            enter = fadeIn(tween(if (animationsEnabled) 130 else 0)),
            exit = fadeOut(tween(if (animationsEnabled) 90 else 0))
        ) {
            selectedParam?.let { param ->
                ParameterAdjustmentRuler(
                    param = param,
                    mode = mode,
                    exposure = exposure,
                    engine = engine,
                    accent = accent,
                    onChange = onChangeExposure,
                    onClose = { onSelectParam(null) }
                )
            }
        }

        // Balanced 5-column stacked readout bar (Mereframe single-dial priority feel: Auto until tapped)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0A0A0C))
                .padding(horizontal = 8.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ParamSlot(
                value = String.format("%+.1f", exposure.evStepIndex * engine.evStep),
                label = "EV",
                supported = evSupported,
                active = selectedParam == ProParameter.EV || exposure.evStepIndex != 0,
                selected = selectedParam == ProParameter.EV,
                accent = accent,
                iconRotationDeg = iconRotationDeg,
                modifier = Modifier.weight(1f)
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectParam(if (selectedParam == ProParameter.EV) null else ProParameter.EV)
            }

            ParamSlot(
                value = shutterLabel,
                label = if (mode == ReframeMode.VIDEO) "ANG" else "S",
                supported = manualSensor,
                active = selectedParam == ProParameter.S || !exposure.shutterAuto,
                selected = selectedParam == ProParameter.S,
                accent = accent,
                iconRotationDeg = iconRotationDeg,
                modifier = Modifier.weight(1f)
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
                modifier = Modifier.weight(1f)
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
                modifier = Modifier.weight(1f)
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectParam(if (selectedParam == ProParameter.WB) null else ProParameter.WB)
            }

            ParamSlot(
                value = if (exposure.manualFocus) {
                    if (exposure.focusDistanceNormalized >= 0.96f) "∞"
                    else "${(exposure.focusDistanceNormalized * 100).roundToInt()}%"
                } else "AF",
                label = if (exposure.manualFocus) "MF" else "AF",
                supported = mfSupported,
                active = selectedParam == ProParameter.MF || exposure.manualFocus,
                selected = selectedParam == ProParameter.MF,
                accent = accent,
                iconRotationDeg = iconRotationDeg,
                modifier = Modifier.weight(1f)
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .alpha(if (supported) 1f else 0.28f)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected && supported) accent.container else Color.Transparent)
            .clickable(
                enabled = supported,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 5.dp)
            .graphicsLayer { rotationZ = iconRotationDeg },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        BasicText(
            text = if (supported) value else "—",
            style = TextStyle(
                color = if (active && supported) accent.primary else Color.White,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = if (active && supported) FontWeight.SemiBold else FontWeight.Medium
            )
        )
        Spacer(modifier = Modifier.height(2.dp))
        BasicText(
            text = label,
            style = TextStyle(
                color = if (selected && supported) accent.primary else Color(0x88FFFFFF),
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.5.sp
            )
        )
    }
}

@Composable
private fun ParameterAdjustmentRuler(
    param: ProParameter,
    mode: ReframeMode,
    exposure: ManualExposureState,
    engine: Camera2Engine,
    accent: ReframeAccent,
    onChange: (ManualExposureState) -> Unit,
    onClose: () -> Unit
) {
    val isoStops = listOf(50, 64, 100, 160, 200, 320, 400, 640, 800, 1250, 1600, 3200, 6400)
    val shutterStops = listOf(24, 30, 48, 50, 60, 100, 125, 250, 500, 1000, 2000, 4000)
    val angleStops = listOf(45f, 90f, 120f, 144f, 172.8f, 180f, 216f, 270f, 360f)

    val title = when (param) {
        ProParameter.EV -> "EXPOSURE  ${String.format("%+.1f EV", exposure.evStepIndex * engine.evStep)}"
        ProParameter.S -> when {
            exposure.shutterAuto -> "SHUTTER  AUTO"
            mode == ReframeMode.VIDEO -> "SHUTTER ANGLE  ${exposure.shutterAngleDeg.roundToInt()}°"
            else -> "SHUTTER  1/${exposure.shutterSpeedDenom}"
        }
        ProParameter.ISO -> if (exposure.isoAuto) "ISO  AUTO" else "ISO  ${exposure.iso}"
        ProParameter.WB -> if (exposure.wbAuto) "WHITE BALANCE  AWB" else "WHITE BALANCE  ${exposure.kelvin}K"
        ProParameter.MF -> if (exposure.manualFocus) "MANUAL FOCUS  ${(exposure.focusDistanceNormalized * 100).roundToInt()}%" else "FOCUS  AF"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xE60D0D10))
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicText(
                text = title,
                style = TextStyle(
                    color = accent.primary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp
                )
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicText(
                    text = "AUTO",
                    modifier = Modifier.clickable {
                        when (param) {
                            ProParameter.EV -> onChange(exposure.copy(evStepIndex = 0))
                            ProParameter.S -> onChange(exposure.copy(shutterAuto = true))
                            ProParameter.ISO -> onChange(exposure.copy(isoAuto = true))
                            ProParameter.WB -> onChange(exposure.copy(wbAuto = true))
                            ProParameter.MF -> onChange(exposure.copy(manualFocus = false))
                        }
                    },
                    style = TextStyle(color = Color(0xCCFFFFFF), fontSize = 10.sp, fontWeight = FontWeight.Medium)
                )
                CloseIcon(modifier = Modifier.size(15.dp).clickable(onClick = onClose), color = Color.White)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        if (param == ProParameter.EV) {
            val evMin = engine.evRange.lower
            val evMax = engine.evRange.upper.coerceAtLeast(evMin)
            val latestExposure by rememberUpdatedState(exposure)
            val latestOnChange by rememberUpdatedState(onChange)
            val hapticEv = LocalHapticFeedback.current
            val span = (evMax - evMin).coerceAtLeast(1)

            val mapXToStep: (Float, Float) -> Int = { xPx, widthPx ->
                val pad = 12f
                val usable = (widthPx - pad * 2f).coerceAtLeast(1f)
                val norm = ((xPx - pad) / usable).coerceIn(0f, 1f)
                (evMin + (norm * span).roundToInt()).coerceIn(evMin, evMax)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .pointerInput(evMin, evMax) {
                        detectTapGestures { offset ->
                            val next = mapXToStep(offset.x, size.width.toFloat())
                            if (next != latestExposure.evStepIndex) {
                                hapticEv.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                latestOnChange(latestExposure.copy(evStepIndex = next, isoAuto = true, shutterAuto = true))
                            }
                        }
                    }
                    .pointerInput(evMin, evMax) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val next = mapXToStep(change.position.x, size.width.toFloat())
                            if (next != latestExposure.evStepIndex) {
                                hapticEv.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                latestOnChange(latestExposure.copy(evStepIndex = next, isoAuto = true, shutterAuto = true))
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val norm = (exposure.evStepIndex - evMin).toFloat() / span.toFloat()
                    val ticks = span.coerceAtLeast(8)
                    for (i in 0..ticks) {
                        val x = (i.toFloat() / ticks.toFloat()) * size.width
                        val centerTick = i == ticks / 2
                        drawLine(
                            color = if (centerTick) Color.White else Color(0x55FFFFFF),
                            start = Offset(x, if (centerTick) 4f else 10f),
                            end = Offset(x, size.height - 4f),
                            strokeWidth = if (centerTick) 2.2f else 1.2f,
                            cap = StrokeCap.Round
                        )
                    }
                    val markerX = norm * size.width
                    drawLine(
                        color = accent.primary,
                        start = Offset(markerX, 0f),
                        end = Offset(markerX, size.height),
                        strokeWidth = 3.2f,
                        cap = StrokeCap.Round
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when (param) {
                    ProParameter.S -> {
                        if (mode == ReframeMode.VIDEO) {
                            angleStops.forEach { deg ->
                                val active = !exposure.shutterAuto && abs(exposure.shutterAngleDeg - deg) < 0.5f
                                val lbl = if (deg % 1f == 0f) "${deg.roundToInt()}°" else "${deg}°"
                                StopPill(lbl, active, accent) {
                                    onChange(exposure.copy(shutterAngleDeg = deg, shutterAuto = false, isoAuto = false))
                                }
                            }
                        } else {
                            shutterStops.forEach { s ->
                                val active = !exposure.shutterAuto && exposure.shutterSpeedDenom == s
                                StopPill("1/$s", active, accent) {
                                    onChange(exposure.copy(shutterSpeedDenom = s, shutterAuto = false, isoAuto = false))
                                }
                            }
                        }
                    }
                    ProParameter.ISO -> {
                        isoStops.filter { it in engine.isoRange.lower..engine.isoRange.upper }.forEach { iso ->
                            StopPill("$iso", !exposure.isoAuto && exposure.iso == iso, accent) {
                                onChange(exposure.copy(iso = iso, isoAuto = false, shutterAuto = false))
                            }
                        }
                    }
                    ProParameter.WB -> {
                        listOf(2800, 3200, 4000, 4600, 5200, 5600, 6200, 7000, 8000).forEach { k ->
                            StopPill("${k}K", !exposure.wbAuto && exposure.kelvin == k, accent) {
                                onChange(exposure.copy(kelvin = k, wbAuto = false))
                            }
                        }
                    }
                    ProParameter.MF -> {
                        listOf(0f, 0.15f, 0.3f, 0.45f, 0.6f, 0.75f, 0.9f, 1f).forEach { d ->
                            val lbl = if (d >= 0.96f) "∞" else "${(d * 100).roundToInt()}%"
                            StopPill(lbl, exposure.manualFocus && abs(exposure.focusDistanceNormalized - d) < 0.05f, accent) {
                                onChange(exposure.copy(focusDistanceNormalized = d, manualFocus = true))
                            }
                        }
                    }
                    ProParameter.EV -> Unit
                }
            }
        }
    }
}

@Composable
private fun StopPill(text: String, active: Boolean, accent: ReframeAccent, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) accent.primary else Color(0x1CFFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        BasicText(
            text = text,
            style = TextStyle(
                color = if (active) accent.onPrimary else Color.White,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
            )
        )
    }
}
