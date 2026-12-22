package com.example.securevault.triggers.battery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.example.securevault.model.AppSettings

/**
 * Abstraction over Android battery & power-saver telemetry for JVM testability.
 */
interface BatteryStateProvider {
    fun getBatteryLevelPct(): Int
    fun isCharging(): Boolean
    fun isPowerSaveMode(): Boolean
}

/**
 * Android implementation querying [BatteryManager] sticky intent and [PowerManager.isPowerSaveMode].
 */
class AndroidBatteryStateProvider(
    private val context: Context
) : BatteryStateProvider {

    override fun getBatteryLevelPct(): Int {
        val batteryIntent = context.applicationContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ) ?: return 100

        val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return 100
        return ((level * 100f) / scale).toInt().coerceIn(0, 100)
    }

    override fun isCharging(): Boolean {
        val batteryIntent = context.applicationContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ) ?: return false

        val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    override fun isPowerSaveMode(): Boolean {
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isPowerSaveMode ?: false
    }
}

/**
 * Evaluates whether battery-intensive sensor triggers (such as Face-Down sensor fusion)
 * are allowed to run under the user's current battery policy.
 */
class BatteryPolicyGuard(
    private val batteryStateProvider: BatteryStateProvider
) {
    fun isFaceDownAllowed(settings: AppSettings): Boolean {
        if (!settings.disableFaceDownOnLowBattery) return true
        if (batteryStateProvider.isPowerSaveMode()) return false
        if (batteryStateProvider.isCharging()) return true
        return batteryStateProvider.getBatteryLevelPct() > settings.lowBatteryThresholdPct
    }

    fun getFaceDownPauseReason(settings: AppSettings): String? {
        if (!settings.disableFaceDownOnLowBattery) return null
        if (batteryStateProvider.isPowerSaveMode()) {
            return "Paused automatically: OS Power Saver is enabled"
        }
        if (!batteryStateProvider.isCharging()) {
            val pct = batteryStateProvider.getBatteryLevelPct()
            if (pct <= settings.lowBatteryThresholdPct) {
                return "Paused automatically: Battery at $pct% (threshold ${settings.lowBatteryThresholdPct}%)"
            }
        }
        return null
    }
}

/**
 * Receives OS battery & power-saver state broadcasts so sensor triggers pause/resume live.
 */
class BatteryStateBroadcastReceiver(
    private val onBatteryStateChanged: () -> Unit
) : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BATTERY_CHANGED,
            Intent.ACTION_BATTERY_LOW,
            Intent.ACTION_BATTERY_OKAY,
            Intent.ACTION_POWER_CONNECTED,
            Intent.ACTION_POWER_DISCONNECTED,
            PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> onBatteryStateChanged()
        }
    }

    fun register(context: Context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_OKAY)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        ContextCompat.registerReceiver(
            context,
            this,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    fun unregister(context: Context) {
        try {
            context.unregisterReceiver(this)
        } catch (_: IllegalArgumentException) {
            // Already unregistered
        }
    }
}
