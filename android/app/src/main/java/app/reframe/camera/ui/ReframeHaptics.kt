package app.reframe.camera.ui

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Reliable hardware haptic ticks tailored for Xiaomi/POCO HyperOS, MIUI, Samsung, and Pixel.
 * Compose's default HapticFeedbackType.TextHandleMove is frequently muted on HyperOS devices;
 * this uses Vibrator predefined effects (with one-shot amplitude fallback) plus View flag fallback.
 */
object ReframeHaptics {
    private fun getVibrator(context: Context): Vibrator? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val mgr = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                mgr?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Throwable) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun pulse(vib: Vibrator, ms: Long) {
        vib.vibrate(
            VibrationEffect.createOneShot(ms, 255),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        )
    }

    /** Crisp light tick for sliders, zoom stops, tabs, toggles, and accordions. */
    fun tick(context: Context, view: View? = null) {
        try {
            val vib = getVibrator(context)
            if (vib != null && vib.hasVibrator()) {
                pulse(vib, 20L)
                return
            }
        } catch (_: Throwable) {
            // Fall through to View haptic fallback
        }
        try {
            @Suppress("DEPRECATION")
            view?.performHapticFeedback(
                HapticFeedbackConstants.CLOCK_TICK,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            )
        } catch (_: Throwable) {
            // ignore
        }
    }

    /** Stronger click for shutter, magnet detents, reset, and long-press lock. */
    fun click(context: Context, view: View? = null) {
        try {
            val vib = getVibrator(context)
            if (vib != null && vib.hasVibrator()) {
                pulse(vib, 35L)
                return
            }
        } catch (_: Throwable) {
            // Fall through to View haptic fallback
        }
        try {
            @Suppress("DEPRECATION")
            view?.performHapticFeedback(
                HapticFeedbackConstants.VIRTUAL_KEY,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            )
        } catch (_: Throwable) {
            // ignore
        }
    }

    /** Heavy confirmation pulse for capture shutter and AE/AF lock. */
    fun heavy(context: Context, view: View? = null) {
        try {
            val vib = getVibrator(context)
            if (vib != null && vib.hasVibrator()) {
                pulse(vib, 55L)
                return
            }
        } catch (_: Throwable) {
            // Fall through to View haptic fallback
        }
        try {
            @Suppress("DEPRECATION")
            view?.performHapticFeedback(
                HapticFeedbackConstants.LONG_PRESS,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            )
        } catch (_: Throwable) {
            // ignore
        }
    }
}
