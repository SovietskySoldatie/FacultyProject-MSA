package com.example.securevault.triggers.sensor

import android.hardware.Sensor
import android.hardware.SensorManager
import com.example.securevault.command.CommandDispatcher
import com.example.securevault.command.ScreenLockCommand
import com.example.securevault.model.AppSettings
import com.example.securevault.triggers.AbstractScreenLockTrigger
import com.example.securevault.triggers.TriggerExecutionMode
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
    private val armingDelayMs: Long = 400L,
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
    private val wasNearOnLastCheck = AtomicBoolean(false)
    private val startedAtMs = AtomicLong(0L)

    private val activeListener = AtomicReference<SensorSampleListener?>(null)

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
                val near = isNearDistance(sample.values[0])
                isCurrentlyNear.set(near)
                if (!near) {
                    wasNearOnLastCheck.set(false)
                }
            }
        }
        activeListener.getAndSet(listener)?.let { sensorProvider.unregisterListener(it) }
        sensorProvider.registerListener(Sensor.TYPE_PROXIMITY, SensorManager.SENSOR_DELAY_NORMAL, listener)
    }

    override fun onStopPolling() {
        activeListener.getAndSet(null)?.let { sensorProvider.unregisterListener(it) }
        isCurrentlyNear.set(false)
    }

    override fun pollConditionMet(): Boolean {
        val near = isCurrentlyNear.get()
        val now = clockMs()
        val armed = (now - startedAtMs.get()) >= armingDelayMs

        if (!near) {
            wasNearOnLastCheck.set(false)
            return false
        }

        if (!armed) {
            // Sensor was already covered at startup; wait for FAR -> NEAR transition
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
                val near = isNearDistance(sample.values[0])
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
        sensorProvider.registerListener(Sensor.TYPE_PROXIMITY, SensorManager.SENSOR_DELAY_NORMAL, listener)
    }

    override fun unregisterInterrupt() {
        activeListener.getAndSet(null)?.let { sensorProvider.unregisterListener(it) }
        isCurrentlyNear.set(false)
    }

    private fun resetState() {
        startedAtMs.set(clockMs())
        isCurrentlyNear.set(false)
        wasNearOnLastCheck.set(false)
    }

    internal fun isNearDistance(distanceCm: Float): Boolean {
        val maxRange = sensorProvider.getMaximumRange(Sensor.TYPE_PROXIMITY)
        val threshold = if (maxRange > 0f) minOf(maxRange, NEAR_THRESHOLD_CM) else NEAR_THRESHOLD_CM
        return distanceCm < threshold
    }

    companion object {
        const val ID = "proximity"
        const val NEAR_THRESHOLD_CM = 5.0f
    }
}
