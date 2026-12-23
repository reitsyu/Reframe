package app.reframe.camera.ui

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * High-clarity, zero-allocation viewfinder overlay providing:
 *  - Focus Peaking: higher-resolution (240px) adaptive Sobel + Laplacian edge detector with
 *    dynamic frame noise floor so only genuinely sharp in-focus edges glow crisply in #FF2D55
 *  - Sensor Clipping Zebras: razor-sharp native-resolution 45-degree diagonal broadcast stripes
 *    rendered via GPU Canvas and masked by smooth clipped-highlight (luma >= 244) and
 *    crushed-shadow (luma <= 6) masks using BlendMode.DstIn (zero blocky pixels!)
 *
 * Uses ping-pong double-buffered bitmaps to eliminate per-frame GC allocations.
 * When both assists are disabled, zero bitmap readbacks run.
 */
@Composable
fun ViewfinderAssistsOverlay(
    textureView: TextureView?,
    active: Boolean,
    peakingEnabled: Boolean,
    clippingEnabled: Boolean,
    peakingColorArgb: Int = 0xFFFF2D55.toInt(),
    modifier: Modifier = Modifier
) {
    var peakingImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var highlightMaskImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var shadowMaskImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var hasHighlights by remember { mutableStateOf(false) }
    var hasShadows by remember { mutableStateOf(false) }
    var stripeOffsetPx by remember { mutableIntStateOf(0) }
    // Forces lightweight Canvas redraw when ping-pong buffers update in place
    var frameTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(textureView, active, peakingEnabled, clippingEnabled, peakingColorArgb) {
        if (!active || textureView == null || (!peakingEnabled && !clippingEnabled)) {
            peakingImage = null
            highlightMaskImage = null
            shadowMaskImage = null
            hasHighlights = false
            hasShadows = false
            return@LaunchedEffect
        }

        var inPixels = IntArray(0)
        var lumaBuf = IntArray(0)
        var gradBuf = IntArray(0)
        var peakPixels = IntArray(0)
        var hiMaskPixels = IntArray(0)
        var loMaskPixels = IntArray(0)

        var peakBmpA: Bitmap? = null
        var peakBmpB: Bitmap? = null
        var peakImgA: ImageBitmap? = null
        var peakImgB: ImageBitmap? = null

        var hiBmpA: Bitmap? = null
        var hiBmpB: Bitmap? = null
        var hiImgA: ImageBitmap? = null
        var hiImgB: ImageBitmap? = null

        var loBmpA: Bitmap? = null
        var loBmpB: Bitmap? = null
        var loImgA: ImageBitmap? = null
        var loImgB: ImageBitmap? = null

        var flip = false
        var localPhase = 0
        var lastSampleW = 0
        var lastSampleH = 0

        while (isActive) {
            val tvW = textureView.width
            val tvH = textureView.height
            if (textureView.isAvailable && tvW > 32 && tvH > 32) {
                val sampleW = 240
                val sampleH = ((sampleW.toFloat() * tvH.toFloat()) / tvW.toFloat())
                    .roundToInt()
                    .coerceIn(135, 340)

                val sampled = try {
                    textureView.getBitmap(sampleW, sampleH)
                } catch (_: Throwable) {
                    null
                }

                if (sampled != null) {
                    val count = sampleW * sampleH
                    if (sampleW != lastSampleW || sampleH != lastSampleH || inPixels.size != count) {
                        lastSampleW = sampleW
                        lastSampleH = sampleH
                        inPixels = IntArray(count)
                        lumaBuf = IntArray(count)
                        gradBuf = IntArray(count)
                        peakPixels = IntArray(count)
                        hiMaskPixels = IntArray(count)
                        loMaskPixels = IntArray(count)

                        peakBmpA = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                        peakBmpB = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                        peakImgA = peakBmpA!!.asImageBitmap()
                        peakImgB = peakBmpB!!.asImageBitmap()

                        hiBmpA = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                        hiBmpB = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                        hiImgA = hiBmpA!!.asImageBitmap()
                        hiImgB = hiBmpB!!.asImageBitmap()

                        loBmpA = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                        loBmpB = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                        loImgA = loBmpA!!.asImageBitmap()
                        loImgB = loBmpB!!.asImageBitmap()
                    }

                    val useA = !flip
                    flip = !flip
                    val targetPeakBmp = if (useA) peakBmpA!! else peakBmpB!!
                    val targetPeakImg = if (useA) peakImgA!! else peakImgB!!
                    val targetHiBmp = if (useA) hiBmpA!! else hiBmpB!!
                    val targetHiImg = if (useA) hiImgA!! else hiImgB!!
                    val targetLoBmp = if (useA) loBmpA!! else loBmpB!!
                    val targetLoImg = if (useA) loImgA!! else loImgB!!

                    val stats = withContext(Dispatchers.Default) {
                        try {
                            sampled.getPixels(inPixels, 0, sampleW, 0, 0, sampleW, sampleH)
                        } finally {
                            sampled.recycle()
                        }

                        var hiCount = 0
                        var loCount = 0

                        // Fast integer Rec.709 luma + highlight/shadow clipping masks
                        for (i in 0 until count) {
                            val px = inPixels[i]
                            val r = (px shr 16) and 0xFF
                            val g = (px shr 8) and 0xFF
                            val b = px and 0xFF
                            val yVal = (r * 54 + g * 183 + b * 19) shr 8
                            lumaBuf[i] = yVal

                            if (clippingEnabled) {
                                if (yVal >= 244) {
                                    // Smooth alpha ramp from 244..255 so zebra edges feel clean
                                    val a = (150 + (yVal - 244) * 9).coerceIn(150, 255)
                                    hiMaskPixels[i] = a shl 24
                                    hiCount++
                                } else {
                                    hiMaskPixels[i] = 0
                                }

                                if (yVal <= 6) {
                                    val a = (180 + (6 - yVal) * 12).coerceIn(180, 255)
                                    loMaskPixels[i] = a shl 24
                                    loCount++
                                } else {
                                    loMaskPixels[i] = 0
                                }
                            }
                        }

                        if (clippingEnabled) {
                            if (hiCount > 0) {
                                targetHiBmp.setPixels(hiMaskPixels, 0, sampleW, 0, 0, sampleW, sampleH)
                            }
                            if (loCount > 0) {
                                targetLoBmp.setPixels(loMaskPixels, 0, sampleW, 0, 0, sampleW, sampleH)
                            }
                        }

                        // Adaptive hybrid Sobel + Laplacian focus peaking with noise suppression
                        if (peakingEnabled) {
                            val peakRgb = peakingColorArgb and 0x00FFFFFF
                            var gradSum = 0L
                            var gradSamples = 0

                            for (y in 1 until sampleH - 1) {
                                val rowUp = (y - 1) * sampleW
                                val row = y * sampleW
                                val rowDn = (y + 1) * sampleW
                                for (x in 1 until sampleW - 1) {
                                    val tl = lumaBuf[rowUp + x - 1]
                                    val tc = lumaBuf[rowUp + x]
                                    val tr = lumaBuf[rowUp + x + 1]
                                    val ml = lumaBuf[row + x - 1]
                                    val mc = lumaBuf[row + x]
                                    val mr = lumaBuf[row + x + 1]
                                    val bl = lumaBuf[rowDn + x - 1]
                                    val bc = lumaBuf[rowDn + x]
                                    val br = lumaBuf[rowDn + x + 1]

                                    val gx = (tr + (mr shl 1) + br) - (tl + (ml shl 1) + bl)
                                    val gy = (bl + (bc shl 1) + br) - (tl + (tc shl 1) + tr)
                                    val sobel = abs(gx) + abs(gy)
                                    // 4-neighbor Laplacian emphasizes crisp high-frequency lens sharpness
                                    val lap = abs((tc + bc + ml + mr) - (mc shl 2))
                                    val score = sobel + (lap shl 1)

                                    val idx = row + x
                                    gradBuf[idx] = score
                                    if ((x and 3) == 0 && (y and 3) == 0) {
                                        gradSum += score
                                        gradSamples++
                                    }
                                    peakPixels[idx] = 0
                                }
                            }

                            val meanGrad = if (gradSamples > 0) (gradSum / gradSamples).toInt() else 30
                            // Dynamic threshold adapts to soft low-contrast scenes AND suppresses high-ISO grain
                            val threshold = (meanGrad * 2.55f).toInt().coerceIn(88, 280)

                            for (y in 1 until sampleH - 1) {
                                val row = y * sampleW
                                for (x in 1 until sampleW - 1) {
                                    val idx = row + x
                                    val score = gradBuf[idx]
                                    if (score > threshold) {
                                        // Suppress isolated single-pixel sensor noise speckles
                                        val isRealEdge = gradBuf[idx - 1] > threshold ||
                                            gradBuf[idx + 1] > threshold ||
                                            gradBuf[idx - sampleW] > threshold ||
                                            gradBuf[idx + sampleW] > threshold
                                        if (isRealEdge) {
                                            val strength = ((score - threshold).toFloat() / threshold.toFloat())
                                                .coerceIn(0f, 1.5f)
                                            val alpha = (135 + (strength * 80f).toInt()).coerceIn(135, 255)
                                            peakPixels[idx] = (alpha shl 24) or peakRgb
                                        }
                                    }
                                }
                            }

                            targetPeakBmp.setPixels(peakPixels, 0, sampleW, 0, 0, sampleW, sampleH)
                        }

                        (hiCount > 0) to (loCount > 0)
                    }

                    peakingImage = if (peakingEnabled) targetPeakImg else null
                    hasHighlights = clippingEnabled && stats.first
                    hasShadows = clippingEnabled && stats.second
                    highlightMaskImage = if (hasHighlights) targetHiImg else null
                    shadowMaskImage = if (hasShadows) targetLoImg else null
                    localPhase = (localPhase + 2) % 28
                    stripeOffsetPx = localPhase
                    frameTick++
                }
            }
            delay(105L)
        }

        peakingImage = null
        highlightMaskImage = null
        shadowMaskImage = null
        hasHighlights = false
        hasShadows = false
    }

    if (active && (peakingEnabled || clippingEnabled)) {
        val layerPaint = remember { Paint() }
        val hiStripeColor = Color(0xD8FF3B30)
        val loStripeColor = Color(0xC83B82F6)
        val dstInPaint = remember {
            Paint().apply { blendMode = BlendMode.DstIn }
        }

        Canvas(modifier = modifier.fillMaxSize()) {
            // Read frameTick so Compose invalidates cleanly when ping-pong bitmaps update
            @Suppress("UNUSED_EXPRESSION")
            frameTick

            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val dstSize = IntSize(w.roundToInt(), h.roundToInt())

            // 1. Crisp native-resolution 45-degree Highlight Clipping Zebras masked smoothly via DstIn
            val hiMask = highlightMaskImage
            if (clippingEnabled && hasHighlights && hiMask != null) {
                val spacing = 22f
                val strokeW = 7f
                val phase = (stripeOffsetPx.toFloat() / 28f) * spacing
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(
                        androidx.compose.ui.geometry.Rect(0f, 0f, w, h),
                        layerPaint
                    )
                    var d = -h + phase
                    while (d < w + h) {
                        drawLine(
                            color = hiStripeColor,
                            start = Offset(d, h),
                            end = Offset(d + h, 0f),
                            strokeWidth = strokeW,
                            cap = StrokeCap.Butt
                        )
                        d += spacing
                    }
                    canvas.drawImageRect(
                        image = hiMask,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(hiMask.width, hiMask.height),
                        dstOffset = IntOffset.Zero,
                        dstSize = dstSize,
                        paint = dstInPaint
                    )
                    canvas.restore()
                }
            }

            // 2. Crisp native-resolution opposite-angle Shadow Crush Zebras
            val loMask = shadowMaskImage
            if (clippingEnabled && hasShadows && loMask != null) {
                val spacing = 24f
                val strokeW = 6f
                val phase = (stripeOffsetPx.toFloat() / 28f) * spacing
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(
                        androidx.compose.ui.geometry.Rect(0f, 0f, w, h),
                        layerPaint
                    )
                    var d = -h - phase
                    while (d < w + h) {
                        drawLine(
                            color = loStripeColor,
                            start = Offset(d, 0f),
                            end = Offset(d + h, h),
                            strokeWidth = strokeW,
                            cap = StrokeCap.Butt
                        )
                        d += spacing
                    }
                    canvas.drawImageRect(
                        image = loMask,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(loMask.width, loMask.height),
                        dstOffset = IntOffset.Zero,
                        dstSize = dstSize,
                        paint = dstInPaint
                    )
                    canvas.restore()
                }
            }

            // 3. Sharp adaptive Focus Peaking edge map
            val peakImg = peakingImage
            if (peakingEnabled && peakImg != null) {
                drawImage(
                    image = peakImg,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(peakImg.width, peakImg.height),
                    dstOffset = IntOffset.Zero,
                    dstSize = dstSize,
                    filterQuality = FilterQuality.Medium
                )
            }
        }
    }
}
