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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
 * High-clarity, aspect-exact viewfinder assists overlay:
 *  - Focus Peaking: aspect-preserved (maxDim = 512px) 3x3 Gaussian-smoothed isotropic Sobel edge
 *    detector with directional non-maximum suppression and Log-aware percentile thresholding.
 *    Renders crisp, anti-aliased Neon Green (#18FF6D) focus lines — completely distinct from zebras
 *    and never squashed/offset across portrait Full, 4:3, 16:9, or landscape framing.
 *  - Highlight Clipping Zebras (luma >= 244): fine 45° diagonal Vivid Red-Orange (#FF453A) stripes.
 *  - Shadow Crush Zebras (luma <= 7): fine -45° diagonal Electric Blue (#3B82F6) stripes.
 *
 * Allocates buffers lazily per enabled assist, recycles immediately when turned off,
 * and samples at ~15 fps (66 ms) for responsive focus racking with minimal battery draw.
 */
@Composable
fun ViewfinderAssistsOverlay(
    textureView: TextureView?,
    active: Boolean,
    peakingEnabled: Boolean,
    clippingEnabled: Boolean,
    peakingColorArgb: Int = 0xFF18FF6D.toInt(),
    modifier: Modifier = Modifier
) {
    var peakingImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var highlightMaskImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var shadowMaskImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var hasHighlights by remember { mutableStateOf(false) }
    var hasShadows by remember { mutableStateOf(false) }
    var stripeOffsetPx by remember { mutableIntStateOf(0) }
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
        var rawLuma = IntArray(0)
        var smoothLuma = IntArray(0)
        var gradMag = IntArray(0)
        var gradDir = ByteArray(0) // 0=H, 1=V, 2=D1, 3=D2
        var peakPixels = IntArray(0)
        var hiMaskPixels = IntArray(0)
        var loMaskPixels = IntArray(0)
        val hist = IntArray(256)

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

        var frameBmp: Bitmap? = null

        fun recycleAll() {
            listOf(peakBmpA, peakBmpB, hiBmpA, hiBmpB, loBmpA, loBmpB).forEach { bmp ->
                if (bmp != null && !bmp.isRecycled) bmp.recycle()
            }
            peakBmpA = null; peakBmpB = null; peakImgA = null; peakImgB = null
            hiBmpA = null; hiBmpB = null; hiImgA = null; hiImgB = null
            loBmpA = null; loBmpB = null; loImgA = null; loImgB = null
        }

        var flip = false
        var localPhase = 0
        var lastSampleW = 0
        var lastSampleH = 0

        try {
            while (isActive) {
                val tvW = textureView.width
                val tvH = textureView.height
                if (textureView.isAvailable && tvW > 32 && tvH > 32) {
                    // Preserve EXACT viewfinder aspect ratio so peaking never stretches or drifts!
                    // Clamp only the longest side to keep resolution sharp yet fast on mobile CPUs.
                    val maxDim = if (peakingEnabled) 512 else 320
                    val sampleW: Int
                    val sampleH: Int
                    if (tvW >= tvH) {
                        sampleW = tvW.coerceAtMost(maxDim)
                        sampleH = ((sampleW.toFloat() * tvH.toFloat()) / tvW.toFloat())
                            .roundToInt()
                            .coerceAtLeast(64)
                    } else {
                        sampleH = tvH.coerceAtMost(maxDim)
                        sampleW = ((sampleH.toFloat() * tvW.toFloat()) / tvH.toFloat())
                            .roundToInt()
                            .coerceAtLeast(64)
                    }

                    val sampled = try {
                        val reuse = frameBmp?.takeIf { it.width == sampleW && it.height == sampleH }
                            ?: Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888).also {
                                frameBmp?.takeIf { old -> !old.isRecycled }?.recycle()
                                frameBmp = it
                            }
                        textureView.getBitmap(reuse)
                    } catch (_: Throwable) {
                        null
                    }

                    if (sampled != null) {
                        val count = sampleW * sampleH
                        if (sampleW != lastSampleW || sampleH != lastSampleH || inPixels.size != count) {
                            recycleAll()
                            lastSampleW = sampleW
                            lastSampleH = sampleH
                            inPixels = IntArray(count)
                            rawLuma = IntArray(count)

                            if (peakingEnabled) {
                                smoothLuma = IntArray(count)
                                gradMag = IntArray(count)
                                gradDir = ByteArray(count)
                                peakPixels = IntArray(count)
                                peakBmpA = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                                peakBmpB = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                                peakImgA = peakBmpA!!.asImageBitmap()
                                peakImgB = peakBmpB!!.asImageBitmap()
                            } else {
                                smoothLuma = IntArray(0)
                                gradMag = IntArray(0)
                                gradDir = ByteArray(0)
                                peakPixels = IntArray(0)
                            }

                            if (clippingEnabled) {
                                hiMaskPixels = IntArray(count)
                                loMaskPixels = IntArray(count)
                                hiBmpA = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                                hiBmpB = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                                hiImgA = hiBmpA!!.asImageBitmap()
                                hiImgB = hiBmpB!!.asImageBitmap()

                                loBmpA = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                                loBmpB = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                                loImgA = loBmpA!!.asImageBitmap()
                                loImgB = loBmpB!!.asImageBitmap()
                            } else {
                                hiMaskPixels = IntArray(0)
                                loMaskPixels = IntArray(0)
                            }
                        }

                        val useA = !flip
                        flip = !flip
                        val targetPeakBmp = if (peakingEnabled) (if (useA) peakBmpA else peakBmpB) else null
                        val targetPeakImg = if (peakingEnabled) (if (useA) peakImgA else peakImgB) else null
                        val targetHiBmp = if (clippingEnabled) (if (useA) hiBmpA else hiBmpB) else null
                        val targetHiImg = if (clippingEnabled) (if (useA) hiImgA else hiImgB) else null
                        val targetLoBmp = if (clippingEnabled) (if (useA) loBmpA else loBmpB) else null
                        val targetLoImg = if (clippingEnabled) (if (useA) loImgA else loImgB) else null

                        val stats = withContext(Dispatchers.Default) {
                            sampled.getPixels(inPixels, 0, sampleW, 0, 0, sampleW, sampleH)

                            var hiCount = 0
                            var loCount = 0

                            for (i in 0 until count) {
                                val px = inPixels[i]
                                val r = (px shr 16) and 0xFF
                                val g = (px shr 8) and 0xFF
                                val b = px and 0xFF
                                // Rec.709 luminance scaled 0..255
                                val yVal = (r * 54 + g * 183 + b * 19) shr 8
                                rawLuma[i] = yVal

                                if (clippingEnabled) {
                                    if (yVal >= 244) {
                                        val a = (115 + (yVal - 244) * 9).coerceIn(115, 195)
                                        hiMaskPixels[i] = a shl 24
                                        hiCount++
                                    } else {
                                        hiMaskPixels[i] = 0
                                    }

                                    if (yVal <= 7) {
                                        val a = (110 + (7 - yVal) * 12).coerceIn(110, 185)
                                        loMaskPixels[i] = a shl 24
                                        loCount++
                                    } else {
                                        loMaskPixels[i] = 0
                                    }
                                }
                            }

                            if (clippingEnabled) {
                                if (hiCount > 0 && targetHiBmp != null) {
                                    targetHiBmp.setPixels(hiMaskPixels, 0, sampleW, 0, 0, sampleW, sampleH)
                                }
                                if (loCount > 0 && targetLoBmp != null) {
                                    targetLoBmp.setPixels(loMaskPixels, 0, sampleW, 0, 0, sampleW, sampleH)
                                }
                            }

                            if (peakingEnabled && targetPeakBmp != null) {
                                val peakRgb = peakingColorArgb and 0x00FFFFFF

                                // Step 1: 3x3 Gaussian blur eliminates YUV/sensor noise and staircase aliasing
                                for (y in 1 until sampleH - 1) {
                                    val rowUp = (y - 1) * sampleW
                                    val row = y * sampleW
                                    val rowDn = (y + 1) * sampleW
                                    for (x in 1 until sampleW - 1) {
                                        val s = rawLuma[rowUp + x - 1] + (rawLuma[rowUp + x] shl 1) + rawLuma[rowUp + x + 1] +
                                            (rawLuma[row + x - 1] shl 1) + (rawLuma[row + x] shl 2) + (rawLuma[row + x + 1] shl 1) +
                                            rawLuma[rowDn + x - 1] + (rawLuma[rowDn + x] shl 1) + rawLuma[rowDn + x + 1]
                                        smoothLuma[row + x] = s shr 4
                                    }
                                }

                                // Step 2: Isotropic Sobel gradient magnitude + 4-direction quantization + histogram
                                hist.fill(0)
                                var histSamples = 0
                                for (y in 2 until sampleH - 2) {
                                    val rowUp = (y - 1) * sampleW
                                    val row = y * sampleW
                                    val rowDn = (y + 1) * sampleW
                                    for (x in 2 until sampleW - 2) {
                                        val tl = smoothLuma[rowUp + x - 1]
                                        val tc = smoothLuma[rowUp + x]
                                        val tr = smoothLuma[rowUp + x + 1]
                                        val ml = smoothLuma[row + x - 1]
                                        val mr = smoothLuma[row + x + 1]
                                        val bl = smoothLuma[rowDn + x - 1]
                                        val bc = smoothLuma[rowDn + x]
                                        val br = smoothLuma[rowDn + x + 1]

                                        val gx = (tr + (mr shl 1) + br) - (tl + (ml shl 1) + bl)
                                        val gy = (bl + (bc shl 1) + br) - (tl + (tc shl 1) + tr)
                                        val ax = abs(gx)
                                        val ay = abs(gy)
                                        // Smooth fast Euclidean norm approximation (normalized roughly 0..255)
                                        val mag = (maxOf(ax, ay) + ((minOf(ax, ay) * 3) shr 3)) shr 2

                                        val idx = row + x
                                        gradMag[idx] = mag
                                        peakPixels[idx] = 0

                                        // Quantize edge normal direction into 4 bins for crisp NMS thinning
                                        gradDir[idx] = when {
                                            ax > ay * 2 -> 0 // horizontal normal (vertical edge)
                                            ay > ax * 2 -> 1 // vertical normal (horizontal edge)
                                            (gx >= 0) == (gy >= 0) -> 2 // 45 deg diagonal
                                            else -> 3 // 135 deg diagonal
                                        }

                                        if ((x and 1) == 0 && (y and 1) == 0) {
                                            hist[mag.coerceIn(0, 255)]++
                                            histSamples++
                                        }
                                    }
                                }

                                // Step 3: Log-aware percentile threshold (~93.5th percentile) with gentle noise floor
                                // Ensures peaking stays crisp in flat Log footage AND clean in high-contrast sunlight.
                                val targetCount = (histSamples * 0.935f).toInt()
                                var running = 0
                                var p93 = 28
                                for (bin in 0..255) {
                                    running += hist[bin]
                                    if (running >= targetCount) {
                                        p93 = bin
                                        break
                                    }
                                }
                                val threshold = p93.coerceIn(18, 95)
                                val softSpan = (threshold * 0.85f).coerceAtLeast(16f)

                                // Step 4: Directional non-maximum suppression with soft anti-aliased edge alpha
                                for (y in 2 until sampleH - 2) {
                                    val row = y * sampleW
                                    for (x in 2 until sampleW - 2) {
                                        val idx = row + x
                                        val m = gradMag[idx]
                                        if (m <= threshold) continue

                                        val isLocalMax = when (gradDir[idx].toInt()) {
                                            0 -> m >= gradMag[idx - 1] && m >= gradMag[idx + 1]
                                            1 -> m >= gradMag[idx - sampleW] && m >= gradMag[idx + sampleW]
                                            2 -> m >= gradMag[idx - sampleW - 1] && m >= gradMag[idx + sampleW + 1]
                                            else -> m >= gradMag[idx - sampleW + 1] && m >= gradMag[idx + sampleW - 1]
                                        }
                                        if (!isLocalMax) continue

                                        val t = ((m - threshold) / softSpan).coerceIn(0f, 1f)
                                        // Smooth S-curve falloff produces clean cinema-EVF edge glow without blocky edges
                                        val smooth = t * t * (3f - 2f * t)
                                        val alpha = (95 + (smooth * 155f).toInt()).coerceIn(95, 250)
                                        peakPixels[idx] = (alpha shl 24) or peakRgb
                                    }
                                }

                                // Clear thin outer border pixels explicitly
                                for (x in 0 until sampleW) {
                                    peakPixels[x] = 0
                                    peakPixels[sampleW + x] = 0
                                    peakPixels[(sampleH - 1) * sampleW + x] = 0
                                    peakPixels[(sampleH - 2) * sampleW + x] = 0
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
                        if (hasHighlights || hasShadows) {
                            localPhase = (localPhase + 2) % 28
                            stripeOffsetPx = localPhase
                        }
                        frameTick++
                    }
                }
                delay(if (peakingEnabled) 66L else 95L)
            }
        } finally {
            peakingImage = null
            highlightMaskImage = null
            shadowMaskImage = null
            hasHighlights = false
            hasShadows = false
            frameBmp?.takeIf { !it.isRecycled }?.recycle()
            frameBmp = null
            recycleAll()
        }
    }

    if (active && (peakingEnabled || clippingEnabled)) {
        val layerPaint = remember { Paint() }
        // Vivid Red-Orange highlight zebras & Electric Blue shadow zebras — completely distinct from Neon Green peaking!
        val hiStripeColor = remember { Color(0xE0FF453A) }
        val loStripeColor = remember { Color(0xD83B82F6) }
        val dstInPaint = remember {
            Paint().apply { blendMode = BlendMode.DstIn }
        }
        val layerBoundsCache = remember { arrayOf(Rect.Zero) }

        Canvas(modifier = modifier.fillMaxSize().clipToBounds()) {
            @Suppress("UNUSED_EXPRESSION")
            frameTick

            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val dstSize = IntSize(w.roundToInt(), h.roundToInt())
            val cachedRect = layerBoundsCache[0]
            val layerRect = if (cachedRect.width == w && cachedRect.height == h) {
                cachedRect
            } else {
                Rect(0f, 0f, w, h).also { layerBoundsCache[0] = it }
            }

            // 1. Fine native-resolution +45° Highlight Clipping Zebras masked smoothly via DstIn
            val hiMask = highlightMaskImage
            if (clippingEnabled && hasHighlights && hiMask != null) {
                val spacing = 18f
                val strokeW = 4.5f
                val phase = (stripeOffsetPx.toFloat() / 28f) * spacing
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(layerRect, layerPaint)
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

            // 2. Fine native-resolution -45° Shadow Crush Zebras
            val loMask = shadowMaskImage
            if (clippingEnabled && hasShadows && loMask != null) {
                val spacing = 20f
                val strokeW = 4.0f
                val phase = (stripeOffsetPx.toFloat() / 28f) * spacing
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(layerRect, layerPaint)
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

            // 3. Smooth high-clarity Focus Peaking edge map (exact aspect match, high filter quality)
            val peakImg = peakingImage
            if (peakingEnabled && peakImg != null) {
                drawImage(
                    image = peakImg,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(peakImg.width, peakImg.height),
                    dstOffset = IntOffset.Zero,
                    dstSize = dstSize,
                    filterQuality = FilterQuality.High
                )
            }
        }
    }
}

/** Draws a box around each detected face, matching the preview's center crop. */
@Composable
fun FaceBoxOverlay(engine: app.reframe.camera.engine.Camera2Engine, buffer: IntSize) {
    val faces = remember {
        mutableStateOf(Triple(emptyList<FloatArray>(), 90, false))
    }
    androidx.compose.runtime.DisposableEffect(engine) {
        engine.onFaces = { list, rotation, front -> faces.value = Triple(list, rotation, front) }
        onDispose { engine.onFaces = null }
    }
    if (buffer.width <= 0 || buffer.height <= 0) return
    val longSide = maxOf(buffer.width, buffer.height).toFloat()
    val shortSide = minOf(buffer.width, buffer.height).toFloat()
    engine.previewAspect = longSide / shortSide
    Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
        val (list, rotation, front) = faces.value
        val scale = maxOf(size.width / shortSide, size.height / longSide)
        val w = shortSide * scale
        val h = longSide * scale
        list.forEach { f ->
            // Turn sensor coordinates upright, then mirror for the selfie preview
            fun upright(u: Float, v: Float): Pair<Float, Float> {
                val p = if (rotation == 270) v to 1f - u else 1f - v to u
                return (if (front) 1f - p.first else p.first) to p.second
            }
            val a = upright(f[0], f[1])
            val b = upright(f[2], f[3])
            val x = minOf(a.first, b.first) * w - (w - size.width) / 2f
            val y = minOf(a.second, b.second) * h - (h - size.height) / 2f
            drawRoundRect(
                color = Color(0xFFFFD60A),
                topLeft = Offset(x, y),
                size = androidx.compose.ui.geometry.Size(
                    abs(a.first - b.first) * w, abs(a.second - b.second) * h
                ),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.5f)
            )
        }
    }
}
