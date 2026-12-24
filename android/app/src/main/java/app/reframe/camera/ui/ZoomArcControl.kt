package app.reframe.camera.ui

import android.hardware.camera2.CameraCharacteristics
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reframe.camera.engine.DetectedLens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

data class ZoomStop(
    val label: String,
    val effectiveZoom: Float,
    val targetLens: DetectedLens,
    val localZoomRatio: Float
)

/**
 * Builds zoom stops combining EVERY detected lens while STRONGLY preferring logical multi-camera
 * CONTROL_ZOOM_RATIO when mainLens reports minZoom < 0.85f — eliminating camera reopen lag on
 * 1.0× ↔ 0.6× transitions (just like HyperOS & iOS built-in cameras!).
 * Also surfaces front-camera wide stops (0.8× / 0.6×) when supported.
 */
fun buildZoomStops(
    backLenses: List<DetectedLens>,
    frontLenses: List<DetectedLens>,
    activeLens: DetectedLens
): List<ZoomStop> {
    if (activeLens.facing == CameraCharacteristics.LENS_FACING_FRONT || backLenses.isEmpty()) {
        val stops = mutableListOf<ZoomStop>()
        val wideFrontLens = frontLenses.firstOrNull { it.opticalMult < 0.92f }
        val mainFrontLens = frontLenses.firstOrNull { it.opticalMult >= 0.92f } ?: activeLens
        if (wideFrontLens != null) {
            stops.add(
                ZoomStop(
                    label = formatStopLabel(wideFrontLens.opticalMult),
                    effectiveZoom = wideFrontLens.opticalMult,
                    targetLens = wideFrontLens,
                    localZoomRatio = 1f
                )
            )
            stops.add(ZoomStop("1", 1f, mainFrontLens, 1f))
        } else if (mainFrontLens.minZoom < 0.96f) {
            stops.add(
                ZoomStop(
                    label = formatStopLabel(mainFrontLens.minZoom),
                    effectiveZoom = mainFrontLens.minZoom,
                    targetLens = mainFrontLens,
                    localZoomRatio = mainFrontLens.minZoom
                )
            )
            stops.add(ZoomStop("1", 1f, mainFrontLens, 1f))
        } else {
            // Single-ID wide selfie sensor (common on HyperOS/POCO F7): full FOV = 0.8×, slight crop = 1×
            val wideNativeCrop = 1.25f.coerceAtMost(mainFrontLens.maxZoom.coerceAtLeast(1f))
            if (mainFrontLens.eq35mm <= 24 && wideNativeCrop > 1.1f) {
                stops.add(ZoomStop("0.8", 0.8f, mainFrontLens, 1f))
                stops.add(ZoomStop("1", 1f, mainFrontLens, wideNativeCrop))
            } else {
                stops.add(ZoomStop("1", 1f, mainFrontLens, 1f))
                if (mainFrontLens.maxZoom >= 1.5f) {
                    stops.add(ZoomStop("1.5", 1.5f, mainFrontLens, 1.5f.coerceAtMost(mainFrontLens.maxZoom)))
                }
            }
        }
        return stops.distinctBy { it.label }.sortedBy { it.effectiveZoom }
    }

    val stops = mutableListOf<ZoomStop>()
    val mainLens = backLenses
        .filter { it.opticalMult in 0.88f..1.16f }
        .sortedWith(
            compareBy<DetectedLens> { it.isProbed }
                .thenByDescending { it.supportsManualFocus }
                .thenBy { abs(it.opticalMult - 1f) }
        )
        .firstOrNull()
        ?: backLenses.maxByOrNull { if (it.supportsManualFocus) 1 else 0 }
        ?: backLenses.first()
    val logicalCoversUw = mainLens.minZoom < 0.85f
    val ultraWide = backLenses.firstOrNull { it.opticalMult < 0.78f }

    // Prefer seamless logical zoom ratio on main camera when supported (zero-blackout transition!)
    if (logicalCoversUw) {
        val uwLabel = if (mainLens.minZoom < 0.56f) "0.5" else "0.6"
        val uwZoom = mainLens.minZoom.coerceIn(0.5f, 0.75f)
        stops.add(
            ZoomStop(
                label = uwLabel,
                effectiveZoom = uwZoom,
                targetLens = mainLens,
                localZoomRatio = mainLens.minZoom
            )
        )
    } else if (ultraWide != null) {
        val local = if (ultraWide.key == mainLens.key && mainLens.minZoom < 0.8f) mainLens.minZoom else 1f
        stops.add(
            ZoomStop(
                label = formatStopLabel(ultraWide.opticalMult),
                effectiveZoom = ultraWide.opticalMult,
                targetLens = ultraWide,
                localZoomRatio = local
            )
        )
    }

    // Main 1x lens
    stops.add(
        ZoomStop(
            label = "1",
            effectiveZoom = 1.0f,
            targetLens = mainLens,
            localZoomRatio = 1.0f
        )
    )

    // Telephoto lenses + useful 2x / 5x crop stops
    val teleLenses = backLenses.filter { it.opticalMult >= 1.7f }
    val maxEffective = maxOf(
        mainLens.maxZoom,
        teleLenses.maxOfOrNull { it.opticalMult * it.maxZoom } ?: 1f
    ).coerceAtMost(10f)

    if (teleLenses.none { abs(it.opticalMult - 2f) < 0.35f } && maxEffective >= 2f) {
        stops.add(ZoomStop("2", 2f, mainLens, 2f.coerceAtMost(mainLens.maxZoom)))
    }
    teleLenses.forEach { tele ->
        val useLogical = mainLens.isLogicalMultiCam && tele.opticalMult <= mainLens.maxZoom
        stops.add(
            ZoomStop(
                label = formatStopLabel(tele.opticalMult),
                effectiveZoom = tele.opticalMult,
                targetLens = if (useLogical) mainLens else tele,
                localZoomRatio = if (useLogical) tele.opticalMult else 1f
            )
        )
    }
    if (teleLenses.none { abs(it.opticalMult - 5f) < 0.6f } && maxEffective >= 5f) {
        val host = if (mainLens.isLogicalMultiCam && mainLens.maxZoom >= 5f) mainLens else (teleLenses.lastOrNull() ?: mainLens)
        val local = (5f / host.opticalMult).coerceIn(host.minZoom, host.maxZoom)
        stops.add(ZoomStop("5", 5f, host, local))
    }

    return stops.distinctBy { it.label }.sortedBy { it.effectiveZoom }
}

private fun formatStopLabel(z: Float): String {
    return when {
        abs(z - z.roundToInt()) < 0.08f -> "${z.roundToInt()}"
        else -> String.format("%.1f", z)
    }
}

fun formatZoomReadout(z: Float): String {
    return when {
        abs(z - z.roundToInt()) < 0.05f -> "${z.roundToInt()}×"
        z >= 9.95f -> "${z.roundToInt()}×"
        else -> String.format("%.1f×", z)
    }
}

@Composable
fun ZoomControlDeck(
    backLenses: List<DetectedLens>,
    frontLenses: List<DetectedLens>,
    activeLens: DetectedLens,
    localZoomRatio: Float,
    showArc: Boolean,
    accent: ReframeAccent,
    animationsEnabled: Boolean,
    iconRotationDeg: Float,
    onSelectStop: (ZoomStop) -> Unit,
    onScrubEffectiveZoom: (Float, DetectedLens, Float) -> Unit,
    onToggleArc: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val isFront = activeLens.facing == CameraCharacteristics.LENS_FACING_FRONT
    val dragGroupKey = if (isFront) "front" else "back"
    val stops = remember(backLenses, frontLenses, activeLens.key) {
        buildZoomStops(backLenses, frontLenses, activeLens)
    }
    val frontVirtualWideScale = if (
        isFront &&
        frontLenses.none { it.opticalMult < 0.92f } &&
        activeLens.minZoom >= 0.96f &&
        activeLens.eq35mm <= 24 &&
        activeLens.maxZoom > 1.1f
    ) 0.8f else activeLens.opticalMult

    val minEff = (stops.firstOrNull()?.effectiveZoom ?: (frontVirtualWideScale * activeLens.minZoom)).coerceIn(0.45f, 9.5f)
    val rawMax = maxOf(
        stops.lastOrNull()?.effectiveZoom ?: 1f,
        frontVirtualWideScale * activeLens.maxZoom
    )
    val maxEff = if (isFront) rawMax.coerceIn(minEff + 0.1f, 3.0f) else rawMax.coerceIn(minEff + 0.1f, 20f)

    val effectiveZoom = (frontVirtualWideScale * localZoomRatio).coerceIn(minEff, maxEff)

    val latestEff by rememberUpdatedState(effectiveZoom)
    val latestOnScrub by rememberUpdatedState(onScrubEffectiveZoom)
    val latestBack by rememberUpdatedState(backLenses)
    val latestFront by rememberUpdatedState(frontLenses)
    val latestActiveLens by rememberUpdatedState(activeLens)
    val latestMinEff by rememberUpdatedState(minEff)
    val latestMaxEff by rememberUpdatedState(maxEff)
    val latestStops by rememberUpdatedState(stops)
    val latestFrontScale by rememberUpdatedState(frontVirtualWideScale)
    val latestIsFront by rememberUpdatedState(isFront)
    // Key drag states on facing ("front"/"back") rather than activeLens.key so switching
    // separate physical cameras (1× ↔ 0.6×) mid-drag never kills the gesture!
    val lastHapticStopIdx = remember(dragGroupKey) { mutableIntStateOf(-1) }
    var isDraggingPill by remember(dragGroupKey) { mutableStateOf(false) }
    var isDraggingArc by remember(dragGroupKey) { mutableStateOf(false) }
    var dragZoomAccum by remember(dragGroupKey) { mutableFloatStateOf(effectiveZoom) }
    var lastArcInteractMs by remember { mutableLongStateOf(0L) }

    // Auto-hide the rotary zoom arc 1.8s after the user finishes zooming or stops interacting
    LaunchedEffect(showArc, isDraggingPill, isDraggingArc, lastArcInteractMs) {
        if (showArc && !isDraggingPill && !isDraggingArc) {
            delay(1800L)
            onToggleArc(false)
        }
    }

    val dispatchEffective: (Float) -> Unit = { desiredEff ->
        val lo = latestMinEff
        val hi = latestMaxEff
        val clamped = desiredEff.coerceIn(lo, hi)
        val isFrontNow = latestIsFront
        val currLens = latestActiveLens
        val chosenLens: DetectedLens
        val local: Float
        if (isFrontNow) {
            val fWide = latestFront.firstOrNull { it.opticalMult < 0.92f }
            val fMain = latestFront.firstOrNull { it.opticalMult >= 0.92f } ?: currLens
            if (fWide != null && clamped < 0.92f) {
                chosenLens = fWide
                local = (clamped / chosenLens.opticalMult).coerceIn(chosenLens.minZoom, chosenLens.maxZoom)
            } else {
                chosenLens = fMain
                local = (clamped / latestFrontScale.coerceAtLeast(0.4f)).coerceIn(chosenLens.minZoom, chosenLens.maxZoom)
            }
        } else {
            val back = latestBack
            val main = back
                .filter { it.opticalMult in 0.88f..1.16f }
                .sortedWith(
                    compareBy<DetectedLens> { it.isProbed }
                        .thenByDescending { it.supportsManualFocus }
                        .thenBy { abs(it.opticalMult - 1f) }
                )
                .firstOrNull()
                ?: back.firstOrNull { it.supportsManualFocus }
                ?: currLens
            val uw = back.firstOrNull { it.opticalMult < 0.78f }
            val tele = back.filter { it.opticalMult >= 1.7f }.maxByOrNull {
                if (clamped >= it.opticalMult * 0.98f) it.opticalMult else 0f
            }?.takeIf { clamped >= it.opticalMult * 0.98f }

            // Hysteresis when UW and Main are separate physical camera IDs prevents oscillating/freezing
            val currentlyOnUw = uw != null && currLens.key == uw.key && main.minZoom >= 0.85f
            val switchToUwThreshold = if (currentlyOnUw) 0.94f else 0.84f

            // Keep 2x on the main color sensor unless a genuine optical tele lens matches
            chosenLens = when {
                main.minZoom < 0.85f && clamped < 0.92f -> main
                uw != null && clamped < switchToUwThreshold -> uw
                tele != null && !(main.isLogicalMultiCam && tele.opticalMult <= main.maxZoom) -> tele
                else -> main
            }
            local = (clamped / chosenLens.opticalMult).coerceIn(chosenLens.minZoom, chosenLens.maxZoom)
        }
        val hitIdx = latestStops.indexOfFirst { abs(clamped - it.effectiveZoom) < 0.08f }
        if (hitIdx >= 0 && hitIdx != lastHapticStopIdx.intValue) {
            lastHapticStopIdx.intValue = hitIdx
            ReframeHaptics.tick(context, view)
        } else if (hitIdx < 0) {
            lastHapticStopIdx.intValue = -1
        }
        latestOnScrub(clamped, chosenLens, local)
    }

    val displayZoom = if (isDraggingPill) dragZoomAccum.coerceIn(minEff, maxEff) else effectiveZoom

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomCenter
    ) {
        // Half-circle translucent rotary arc zoom dial on BOTH back and front lenses
        AnimatedVisibility(
            visible = showArc,
            enter = fadeIn(tween(if (animationsEnabled) 130 else 0)),
            exit = fadeOut(tween(if (animationsEnabled) 100 else 0))
        ) {
            RotaryArcDial(
                effectiveZoom = displayZoom,
                baseEq35mm = activeLens.eq35mm,
                baseOpticalMult = frontVirtualWideScale,
                minZoom = minEff,
                maxZoom = maxEff,
                stops = stops,
                accent = accent,
                iconRotationDeg = iconRotationDeg,
                dragGroupKey = dragGroupKey,
                onDragStateChange = { active ->
                    isDraggingArc = active
                    lastArcInteractMs = System.nanoTime()
                },
                onScrubZoom = { z ->
                    lastArcInteractMs = System.nanoTime()
                    dragZoomAccum = z
                    dispatchEffective(z)
                },
                onClose = { onToggleArc(false) }
            )
        }

        // Compact floating lens pill (tap to jump OR drag smoothly to scrub zoom on back AND front)
        Row(
            modifier = Modifier
                .padding(bottom = 12.dp)
                .clip(CircleShape)
                .background(Color(0x8A000000))
                .border(0.5.dp, Color(0x30FFFFFF), CircleShape)
                .pointerInput(dragGroupKey) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            isDraggingPill = true
                            dragZoomAccum = latestEff
                            lastArcInteractMs = System.nanoTime()
                            onToggleArc(true)
                        },
                        onDragEnd = {
                            isDraggingPill = false
                            lastArcInteractMs = System.nanoTime()
                        },
                        onDragCancel = {
                            isDraggingPill = false
                            lastArcInteractMs = System.nanoTime()
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            lastArcInteractMs = System.nanoTime()
                            val lo = latestMinEff.coerceAtLeast(0.45f)
                            val hi = latestMaxEff.coerceAtLeast(lo + 0.1f)
                            val logCurr = ln(dragZoomAccum.coerceIn(lo, hi))
                            val logMin = ln(lo)
                            val logMax = ln(hi)
                            val nextLog = (logCurr + (dragAmount / 170f) * (logMax - logMin)).coerceIn(logMin, logMax)
                            val nextZ = kotlin.math.exp(nextLog.toDouble()).toFloat()
                            dragZoomAccum = nextZ
                            dispatchEffective(nextZ)
                        }
                    )
                }
                .padding(horizontal = 5.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Pick strictly ONE closest stop index so two pills can NEVER turn active or duplicate labels (e.g. "0.8×" "0.8×")
            val activeIdx = remember(stops, displayZoom) {
                stops.indices.minByOrNull { idx ->
                    abs(ln(displayZoom.coerceAtLeast(0.1f)) - ln(stops[idx].effectiveZoom.coerceAtLeast(0.1f)))
                } ?: 0
            }
            val liveReadout = formatZoomReadout(displayZoom)
            val otherLabels = remember(stops, activeIdx) {
                stops.filterIndexed { i, _ -> i != activeIdx }.map { formatZoomReadout(it.effectiveZoom) }.toSet()
            }
            stops.forEachIndexed { idx, stop ->
                val active = idx == activeIdx
                val pillText = if (active) {
                    if (liveReadout in otherLabels) formatZoomReadout(stop.effectiveZoom) else liveReadout
                } else {
                    stop.label
                }
                val scale by animateFloatAsState(
                    targetValue = if (active) 1.06f else 0.94f,
                    animationSpec = tween(if (animationsEnabled) 140 else 0),
                    label = "zoomScale"
                )
                Box(
                    modifier = Modifier
                        .size(if (active) 36.dp else 30.dp)
                        .scale(scale)
                        .clip(CircleShape)
                        .background(if (active) Color(0x3EFFFFFF) else Color.Transparent)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            ReframeHaptics.tick(context, view)
                            lastArcInteractMs = System.nanoTime()
                            if (active) {
                                onToggleArc(!showArc)
                            } else {
                                dragZoomAccum = stop.effectiveZoom
                                onSelectStop(stop)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    BasicText(
                        text = pillText,
                        modifier = Modifier.graphicsLayer { rotationZ = iconRotationDeg },
                        style = TextStyle(
                            color = if (active) accent.primary else Color.White,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun RotaryArcDial(
    effectiveZoom: Float,
    baseEq35mm: Int,
    baseOpticalMult: Float,
    minZoom: Float,
    maxZoom: Float,
    stops: List<ZoomStop>,
    accent: ReframeAccent,
    iconRotationDeg: Float,
    dragGroupKey: String,
    onDragStateChange: (Boolean) -> Unit,
    onScrubZoom: (Float) -> Unit,
    onClose: () -> Unit
) {
    val logMin = ln(minZoom.coerceAtLeast(0.4f))
    val logMax = ln(maxZoom.coerceAtLeast(minZoom + 0.2f))
    val logSpan = (logMax - logMin).coerceAtLeast(0.1f)
    val currNorm = ((ln(effectiveZoom.coerceIn(minZoom, maxZoom)) - logMin) / logSpan).coerceIn(0f, 1f)

    val latestNorm by rememberUpdatedState(currNorm)
    val latestMin by rememberUpdatedState(minZoom)
    val latestMax by rememberUpdatedState(maxZoom)
    val latestOnScrub by rememberUpdatedState(onScrubZoom)
    val latestOnDragState by rememberUpdatedState(onDragStateChange)
    var localNorm by remember(dragGroupKey) { mutableFloatStateOf(currNorm) }
    var dragging by remember(dragGroupKey) { mutableStateOf(false) }

    val drawNorm = if (dragging) localNorm else currNorm

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .padding(bottom = 52.dp)
            .pointerInput(dragGroupKey) {
                detectTapGestures { offset ->
                    val lo = latestMin.coerceAtLeast(0.4f)
                    val hi = latestMax.coerceAtLeast(lo + 0.1f)
                    val dxNorm = (offset.x - size.width / 2f) / (size.width * 0.62f)
                    val targetNorm = (latestNorm + dxNorm).coerceIn(0f, 1f)
                    val z = (lo * (hi / lo).pow(targetNorm)).coerceIn(lo, hi)
                    latestOnScrub(z)
                }
            }
            .pointerInput(dragGroupKey) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragging = true
                        localNorm = latestNorm
                        latestOnDragState(true)
                    },
                    onDragEnd = {
                        dragging = false
                        latestOnDragState(false)
                    },
                    onDragCancel = {
                        dragging = false
                        latestOnDragState(false)
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val lo = latestMin.coerceAtLeast(0.4f)
                        val hi = latestMax.coerceAtLeast(lo + 0.1f)
                        val deltaNorm = -(dragAmount / (size.width.toFloat() * 0.56f))
                        localNorm = (localNorm + deltaNorm).coerceIn(0f, 1f)
                        val nextZoom = (lo * (hi / lo).pow(localNorm)).coerceIn(lo, hi)
                        latestOnScrub(nextZoom)
                    }
                )
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val radius = w * 0.42f
            val cy = h + radius * 0.44f

            // Translucent smoked glass semicircle dome
            drawCircle(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0x9E101012), Color(0xCC060608)),
                    startY = cy - radius,
                    endY = h
                ),
                radius = radius,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = Color(0x38FFFFFF),
                radius = radius,
                center = Offset(cx, cy),
                style = Stroke(width = 1.2f)
            )

            // Rotary logarithmic ticks rotating around the center top needle (-90 deg)
            val totalTicks = 44
            val spreadDeg = 128f
            for (i in 0..totalTicks) {
                val tNorm = i.toFloat() / totalTicks.toFloat()
                val angleDeg = -90f + (tNorm - drawNorm) * spreadDeg
                if (angleDeg < -165f || angleDeg > -15f) continue
                val rad = angleDeg * (PI / 180.0)
                val major = i % 4 == 0
                val innerR = radius - if (major) 24f else 13f
                val outerR = radius - 3f
                val alpha = (1f - abs(angleDeg + 90f) / 76f).coerceIn(0.15f, 1f)
                drawLine(
                    color = if (major) Color.White.copy(alpha = 0.86f * alpha)
                    else Color.White.copy(alpha = 0.36f * alpha),
                    start = Offset(cx + (cos(rad) * innerR).toFloat(), cy + (sin(rad) * innerR).toFloat()),
                    end = Offset(cx + (cos(rad) * outerR).toFloat(), cy + (sin(rad) * outerR).toFloat()),
                    strokeWidth = if (major) 2.2f else 1.2f,
                    cap = StrokeCap.Round
                )
            }

            // Highlighted yellow/white stop ticks along the arc
            stops.forEach { stop ->
                val sNorm = ((ln(stop.effectiveZoom.coerceIn(minZoom, maxZoom)) - logMin) / logSpan).coerceIn(0f, 1f)
                val angleDeg = -90f + (sNorm - drawNorm) * spreadDeg
                if (angleDeg in -160f..-20f) {
                    val rad = angleDeg * (PI / 180.0)
                    val dotR = radius - 34f
                    drawCircle(
                        color = Color(0xCCFFFFFF),
                        radius = 3.2f,
                        center = Offset(cx + (cos(rad) * dotR).toFloat(), cy + (sin(rad) * dotR).toFloat())
                    )
                }
            }

            // Fixed center top indicator needle
            drawLine(
                color = accent.primary,
                start = Offset(cx, cy - radius - 2f),
                end = Offset(cx, cy - radius + 30f),
                strokeWidth = 3.2f,
                cap = StrokeCap.Round
            )
        }

        // Crisp center zoom + equivalent focal length readout inside arc dome
        val eqMm = ((baseEq35mm / baseOpticalMult.coerceAtLeast(0.4f)) * effectiveZoom).roundToInt()
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp)
                .graphicsLayer { rotationZ = iconRotationDeg }
                .clickable(onClick = onClose),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BasicText(
                text = formatZoomReadout(effectiveZoom),
                style = TextStyle(
                    color = Color.White,
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
            BasicText(
                text = "${eqMm}mm",
                style = TextStyle(
                    color = Color(0x99FFFFFF),
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 10.sp
                )
            )
        }
    }
}
