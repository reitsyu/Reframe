package app.reframe.camera.ui

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Lightweight, zero-overhead-when-off viewfinder overlay providing:
 *  - Focus Peaking: fast Sobel edge luminance gradient detector rendered in crisp accent/cyan-red highlights
 *  - Sensor Clipping: diagonal amber/red zebra stripes on clipped highlights (luma >= 246)
 *    plus subtle blue tint on deeply crushed blacks (luma <= 6)
 *
 * Samples a heavily downscaled TextureView frame (~160px wide) every ~100ms on Dispatchers.Default.
 * When both assists are disabled, zero bitmap readbacks run.
 */
@Composable
fun ViewfinderAssistsOverlay(
    textureView: TextureView?,
    active: Boolean,
    peakingEnabled: Boolean,
    clippingEnabled: Boolean,
    peakingColorArgb: Int = 0xFF00E5FF.toInt(),
    modifier: Modifier = Modifier
) {
    var overlayBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(textureView, active, peakingEnabled, clippingEnabled, peakingColorArgb) {
        if (!active || textureView == null || (!peakingEnabled && !clippingEnabled)) {
            overlayBitmap = null
            return@LaunchedEffect
        }

        var stripePhase = 0
        var outBmp: Bitmap? = null
        var inPixels = IntArray(0)
        var lumaBuf = IntArray(0)
        var outPixels = IntArray(0)

        while (isActive) {
            val tvW = textureView.width
            val tvH = textureView.height
            if (textureView.isAvailable && tvW > 32 && tvH > 32) {
                val sampleW = 160
                val sampleH = ((sampleW.toFloat() * tvH.toFloat()) / tvW.toFloat())
                    .toInt()
                    .coerceIn(90, 220)

                val sampled = try {
                    textureView.getBitmap(sampleW, sampleH)
                } catch (_: Throwable) {
                    null
                }

                if (sampled != null) {
                    val count = sampleW * sampleH
                    if (inPixels.size != count) {
                        inPixels = IntArray(count)
                        lumaBuf = IntArray(count)
                        outPixels = IntArray(count)
                        outBmp = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                    }

                    val currentPhase = stripePhase
                    stripePhase = (stripePhase + 1) and 7

                    val rendered = withContext(Dispatchers.Default) {
                        try {
                            sampled.getPixels(inPixels, 0, sampleW, 0, 0, sampleW, sampleH)
                        } finally {
                            sampled.recycle()
                        }

                        // Fast integer Rec.709 luma approximation
                        for (i in 0 until count) {
                            val px = inPixels[i]
                            val r = (px shr 16) and 0xFF
                            val g = (px shr 8) and 0xFF
                            val b = px and 0xFF
                            lumaBuf[i] = (r * 54 + g * 183 + b * 19) shr 8
                            outPixels[i] = 0
                        }

                        // Sensor clipping zebras (highlights >= 246, crushed shadows <= 6)
                        if (clippingEnabled) {
                            for (y in 0 until sampleH) {
                                val row = y * sampleW
                                for (x in 0 until sampleW) {
                                    val idx = row + x
                                    val yVal = lumaBuf[idx]
                                    if (yVal >= 246) {
                                        val stripe = ((x + y + currentPhase) and 5) < 3
                                        outPixels[idx] = if (stripe) 0xCCFF3B30.toInt() else 0x55FFD60A
                                    } else if (yVal <= 6) {
                                        val stripe = ((x - y + currentPhase + 64) and 5) < 2
                                        if (stripe) {
                                            outPixels[idx] = 0xAA3B82F6.toInt()
                                        }
                                    }
                                }
                            }
                        }

                        // Sobel edge gradient focus peaking
                        if (peakingEnabled) {
                            val peakRgb = peakingColorArgb and 0x00FFFFFF
                            val threshold = 72
                            for (y in 1 until sampleH - 1) {
                                val rowUp = (y - 1) * sampleW
                                val row = y * sampleW
                                val rowDn = (y + 1) * sampleW
                                for (x in 1 until sampleW - 1) {
                                    val tl = lumaBuf[rowUp + x - 1]
                                    val tc = lumaBuf[rowUp + x]
                                    val tr = lumaBuf[rowUp + x + 1]
                                    val ml = lumaBuf[row + x - 1]
                                    val mr = lumaBuf[row + x + 1]
                                    val bl = lumaBuf[rowDn + x - 1]
                                    val bc = lumaBuf[rowDn + x]
                                    val br = lumaBuf[rowDn + x + 1]

                                    val gx = (tr + (mr shl 1) + br) - (tl + (ml shl 1) + bl)
                                    val gy = (bl + (bc shl 1) + br) - (tl + (tc shl 1) + tr)
                                    val mag = abs(gx) + abs(gy)

                                    if (mag > threshold) {
                                        val alpha = (((mag - threshold) * 2).coerceIn(115, 245)) shl 24
                                        outPixels[row + x] = alpha or peakRgb
                                    }
                                }
                            }
                        }

                        val target = outBmp ?: Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888).also {
                            outBmp = it
                        }
                        target.setPixels(outPixels, 0, sampleW, 0, 0, sampleW, sampleH)
                        // Create immutable copy for safe Compose drawing without tearing
                        target.copy(Bitmap.Config.ARGB_8888, false)
                    }

                    overlayBitmap = rendered?.asImageBitmap()
                }
            }
            delay(105L)
        }

        overlayBitmap = null
    }

    val bmp = overlayBitmap
    if (active && (peakingEnabled || clippingEnabled) && bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = modifier.fillMaxSize()
        )
    }
}
