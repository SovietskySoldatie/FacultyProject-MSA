package com.example.securevault.lock

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Abstraction for tactile haptic feedback pulses on emergency lock and authentication error.
 */
interface HapticFeedbackController {
    fun vibrateLockPulse()
    fun vibrateAuthErrorPulse()
}

/**
 * No-op implementation for unit tests or disabled feedback states.
 */
object NoOpHapticFeedbackController : HapticFeedbackController {
    override fun vibrateLockPulse() = Unit
    override fun vibrateAuthErrorPulse() = Unit
}

/**
 * Android vibrator implementation supporting API 24+.
 */
class AndroidHapticFeedbackController(
    private val context: Context,
    private val isEnabledProvider: () -> Boolean
) : HapticFeedbackController {

    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.applicationContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.applicationContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    override fun vibrateLockPulse() {
        if (!isEnabledProvider()) return
        val vibrator = getVibrator() ?: return
        if (!vibrator.hasVibrator()) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(60L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(60L)
            }
        } catch (_: SecurityException) {
            // Ignore if vibration permission is unavailable
        }
    }

    override fun vibrateAuthErrorPulse() {
        if (!isEnabledProvider()) return
        val vibrator = getVibrator() ?: return
        if (!vibrator.hasVibrator()) return
        try {
            val timings = longArrayOf(0L, 50L, 70L, 50L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(timings, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(timings, -1)
            }
        } catch (_: SecurityException) {
            // Ignore if vibration permission is unavailable
        }
    }
}
