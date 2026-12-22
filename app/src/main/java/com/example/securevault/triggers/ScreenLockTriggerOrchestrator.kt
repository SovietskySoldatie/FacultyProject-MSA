package com.example.securevault.triggers

import com.example.securevault.model.AppSettings
import com.example.securevault.triggers.battery.BatteryPolicyGuard
import com.example.securevault.triggers.sensor.FaceDownLockTrigger
import com.example.securevault.triggers.sensor.ProximityLockTrigger
import com.example.securevault.triggers.ui.ManualButtonLockTrigger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live runtime diagnostic status of a single trigger (displayed in SettingsScreen).
 */
data class TriggerRuntimeStatus(
    val id: String,
    val displayName: String,
    val isHardwareSupported: Boolean,
    val isRunning: Boolean,
    val executionMode: TriggerExecutionMode,
    val pausedByBattery: Boolean = false,
    val pauseReason: String? = null
)

/**
 * Coordinates lifecycle of all registered [ScreenLockTrigger] worker threads:
 * - Launches enabled trigger threads on app start and on screen turn-on.
 * - Stops all worker threads cleanly on screen turn-off or app backgrounding.
 * - Reconfigures triggers live when [AppSettings] or battery state changes.
 */
class ScreenLockTriggerOrchestrator(
    private val registry: ScreenLockTriggerRegistry,
    private val batteryPolicyGuard: BatteryPolicyGuard
) {
    private var isActiveWindow: Boolean = false
    private var latestSettings: AppSettings = AppSettings()

    private val _triggerStatuses = MutableStateFlow<List<TriggerRuntimeStatus>>(emptyList())
    val triggerStatuses: StateFlow<List<TriggerRuntimeStatus>> = _triggerStatuses.asStateFlow()

    @Synchronized
    fun onAppStartOrScreenOn(settings: AppSettings = latestSettings) {
        latestSettings = settings
        isActiveWindow = true
        reconcileTriggers()
    }

    @Synchronized
    fun onScreenOffOrBackground() {
        isActiveWindow = false
        registry.getAll().forEach { it.stop() }
        publishStatuses()
    }

    @Synchronized
    fun onSettingsChanged(settings: AppSettings) {
        latestSettings = settings
        reconcileTriggers()
    }

    @Synchronized
    fun onBatteryStateChanged() {
        reconcileTriggers()
    }

    private fun reconcileTriggers() {
        val settings = latestSettings
        for (trigger in registry.getAll()) {
            val previousMode = trigger.executionMode
            trigger.configure(settings)
            val modeChanged = previousMode != trigger.executionMode

            val shouldRun = isActiveWindow &&
                trigger.isHardwareSupported() &&
                isTriggerEnabledByPolicy(trigger.id, settings)

            if (!shouldRun) {
                if (trigger.isRunning()) {
                    trigger.stop()
                }
            } else {
                if (modeChanged && trigger.isRunning()) {
                    trigger.stop()
                }
                if (!trigger.isRunning()) {
                    trigger.start()
                }
            }
        }
        publishStatuses()
    }

    private fun isTriggerEnabledByPolicy(triggerId: String, settings: AppSettings): Boolean {
        return when (triggerId) {
            ManualButtonLockTrigger.ID -> true
            ProximityLockTrigger.ID -> settings.proximityTriggerEnabled
            FaceDownLockTrigger.ID -> {
                settings.faceDownTriggerEnabled && batteryPolicyGuard.isFaceDownAllowed(settings)
            }
            else -> true
        }
    }

    private fun publishStatuses() {
        val settings = latestSettings
        val pauseReason = batteryPolicyGuard.getFaceDownPauseReason(settings)
        val statuses = registry.getAll().map { trigger ->
            val pausedByBattery = trigger.id == FaceDownLockTrigger.ID &&
                settings.faceDownTriggerEnabled &&
                !batteryPolicyGuard.isFaceDownAllowed(settings)
            TriggerRuntimeStatus(
                id = trigger.id,
                displayName = trigger.displayName,
                isHardwareSupported = trigger.isHardwareSupported(),
                isRunning = trigger.isRunning(),
                executionMode = trigger.executionMode,
                pausedByBattery = pausedByBattery,
                pauseReason = if (pausedByBattery) pauseReason else null
            )
        }
        _triggerStatuses.value = statuses
    }
}
