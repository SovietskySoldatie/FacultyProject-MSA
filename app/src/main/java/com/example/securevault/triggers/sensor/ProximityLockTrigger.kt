package com.example.securevault.triggers.sensor

import android.hardware.Sensor
import android.hardware.SensorManager
import com.example.securevault.command.CommandDispatcher
import com.example.securevault.command.ScreenLockCommand
import com.example.securevault.model.AppSettings
import com.example.securevault.triggers.AbstractScreenLockTrigger
import com.example.securevault.triggers.TriggerExecutionMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Step 2a(ii): Screen-lock trigger activated when the device's proximity sensor reports
 * an obstruction / near state (similar to placing the phone to the ear during calls).
 *
 * Supports both [TriggerExecutionMode.INTERRUPT_DRIVEN] (default) and [TriggerExecutionMode.POLLING].
 */
class ProximityLockTrigger(
    private val sensorProvider: SensorProvider,
    lockCommand: ScreenLockCommand,
    commandInvoker: CommandDispatcher,
    initialMode: TriggerExecutionMode = TriggerExecutionMode.INTERRUPT_DRIVEN,
    initialPollIntervalMs: Long = 250L,
    private val armingDelayMs: Long = 200L,
    minCooldownMs: Long = 1000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : AbstractScreenLockTrigger(
    lockCommand = lockCommand,
    commandInvoker = commandInvoker,
    minCooldownMs = minCooldownMs,
    clockMs = clockMs
) {
    override val id: String = ID
    override val displayName: String = "Proximity Sensor"

    @Volatile
    private var _executionMode: TriggerExecutionMode = initialMode
    override val executionMode: TriggerExecutionMode
        get() = _executionMode

    @Volatile
    private var _pollIntervalMs: Long = initialPollIntervalMs

    private val isCurrentlyNear = AtomicBoolean(false)
    private val pendingNearSinceLastPoll = AtomicBoolean(false)
    private val wasNearOnLastCheck = AtomicBoolean(false)
    private val startedAtMs = AtomicLong(0L)

    private val activeListener = AtomicReference<SensorSampleListener?>(null)

    private val _diagnosticText = MutableStateFlow<String?>(null)
    val diagnosticText: StateFlow<String?> = _diagnosticText.asStateFlow()

    override fun isHardwareSupported(): Boolean {
        return sensorProvider.hasSensor(Sensor.TYPE_PROXIMITY)
    }

    override fun configure(settings: AppSettings) {
        _executionMode = settings.proximityExecutionMode
        _pollIntervalMs = settings.proximityPollIntervalMs.coerceIn(50L, 5000L)
    }

    override fun pollIntervalMs(): Long = _pollIntervalMs

    override fun onStartPolling() {
        resetState()
        val listener = SensorSampleListener { sample ->
            if (sample.sensorType == Sensor.TYPE_PROXIMITY && sample.values.isNotEmpty()) {
                val distance = sample.values[0]
                val near = isNearDistance(distance)
                updateDiagnostic(distance, near)
                val armed = (clockMs() - startedAtMs.get()) >= armingDelayMs

                if (!near) {
                    isCurrentlyNear.set(false)
                    wasNearOnLastCheck.set(false)
                } else {
                    isCurrentlyNear.set(true)
                    if (!armed) {
                        // Covered already at start: require FAR -> NEAR transition
                        wasNearOnLastCheck.set(true)
                    } else if (!wasNearOnLastCheck.get()) {
                        // Latch brief near transitions between poll ticks
                        pendingNearSinceLastPoll.set(true)
                    }
                }
            }
        }
        activeListener.getAndSet(listener)?.let { sensorProvider.unregisterListener(it) }
        sensorProvider.registerListener(Sensor.TYPE_PROXIMITY, SensorManager.SENSOR_DELAY_FASTEST, listener)
    }

    override fun onStopPolling() {
        activeListener.getAndSet(null)?.let { sensorProvider.unregisterListener(it) }
        isCurrentlyNear.set(false)
        pendingNearSinceLastPoll.set(false)
    }

    override fun pollConditionMet(): Boolean {
        val now = clockMs()
        val armed = (now - startedAtMs.get()) >= armingDelayMs

        if (pendingNearSinceLastPoll.getAndSet(false)) {
            if (armed) {
                wasNearOnLastCheck.set(true)
                return true
            }
        }

        val near = isCurrentlyNear.get()
        if (!near) {
            wasNearOnLastCheck.set(false)
            return false
        }

        if (!armed) {
            wasNearOnLastCheck.set(true)
            return false
        }

        val previouslyNear = wasNearOnLastCheck.getAndSet(true)
        return !previouslyNear
    }

    override fun registerInterrupt(onTriggered: () -> Unit) {
        resetState()
        val listener = SensorSampleListener { sample ->
            if (sample.sensorType == Sensor.TYPE_PROXIMITY && sample.values.isNotEmpty()) {
                val distance = sample.values[0]
                val near = isNearDistance(distance)
                updateDiagnostic(distance, near)
                val now = clockMs()
                val armed = (now - startedAtMs.get()) >= armingDelayMs

                if (!near) {
                    isCurrentlyNear.set(false)
                    wasNearOnLastCheck.set(false)
                } else {
                    isCurrentlyNear.set(true)
                    val previouslyNear = wasNearOnLastCheck.getAndSet(true)
                    if (!previouslyNear && armed) {
                        onTriggered()
                    }
                }
            }
        }
        activeListener.getAndSet(listener)?.let { sensorProvider.unregisterListener(it) }
        sensorProvider.registerListener(Sensor.TYPE_PROXIMITY, SensorManager.SENSOR_DELAY_FASTEST, listener)
    }

    override fun unregisterInterrupt() {
        activeListener.getAndSet(null)?.let { sensorProvider.unregisterListener(it) }
        isCurrentlyNear.set(false)
        pendingNearSinceLastPoll.set(false)
    }

    private fun resetState() {
        startedAtMs.set(clockMs())
        isCurrentlyNear.set(false)
        pendingNearSinceLastPoll.set(false)
        wasNearOnLastCheck.set(false)
        val sensorName = sensorProvider.getSensorName(Sensor.TYPE_PROXIMITY)
        val maxRange = sensorProvider.getMaximumRange(Sensor.TYPE_PROXIMITY)
        _diagnosticText.value = if (sensorName != null) {
            "Sensor: $sensorName (range ${"%.1f".format(maxRange)} cm) — waiting for reading"
        } else {
            null
        }
    }

    private fun updateDiagnostic(distanceCm: Float, isNear: Boolean) {
        val sensorName = sensorProvider.getSensorName(Sensor.TYPE_PROXIMITY) ?: "Proximity"
        val maxRange = sensorProvider.getMaximumRange(Sensor.TYPE_PROXIMITY)
        val stateLabel = if (isNear) "NEAR" else "FAR"
        _diagnosticText.value = "$sensorName: ${"%.1f".format(distanceCm)} / ${"%.1f".format(maxRange)} cm ($stateLabel)"
    }

    internal fun isNearDistance(distanceCm: Float): Boolean {
        return isNearDistance(distanceCm, sensorProvider.getMaximumRange(Sensor.TYPE_PROXIMITY))
    }

    companion object {
        const val ID = "proximity"
        const val NEAR_THRESHOLD_CM = 5.0f

        /**
         * Determines whether a proximity reading represents NEAR across standard Android
         * sensors (`0/5 cm`, `0/1 cm`, `0/8 cm`) and vendor sensors that report `5.0 cm`
         * for NEAR against an `8.0 cm` maximum range (common on several Samsung devices).
         */
        fun isNearDistance(distanceCm: Float, maxRange: Float): Boolean {
            if (distanceCm <= 0f) return true
            val threshold = if (maxRange > 0f) {
                minOf(maxRange - 0.01f, maxOf(NEAR_THRESHOLD_CM, maxRange * 0.75f))
            } else {
                NEAR_THRESHOLD_CM
            }
            return distanceCm < threshold
        }
    }
}
