package com.example.securevault.triggers.sensor

import android.hardware.Sensor
import android.hardware.SensorManager
import com.example.securevault.command.CommandDispatcher
import com.example.securevault.command.ScreenLockCommand
import com.example.securevault.model.AppSettings
import com.example.securevault.triggers.AbstractScreenLockTrigger
import com.example.securevault.triggers.TriggerExecutionMode
import com.example.securevault.triggers.battery.BatteryPolicyGuard
import java.util.concurrent.atomic.AtomicReference

/**
 * Step 2a(iii): Face-Down screen-lock trigger combining [FaceDownDetector]
 * (gyroscope + (accelerometer variation OR proximity)) with [BatteryPolicyGuard].
 *
 * Supports both [TriggerExecutionMode.INTERRUPT_DRIVEN] and [TriggerExecutionMode.POLLING].
 */
class FaceDownLockTrigger(
    private val sensorProvider: SensorProvider,
    private val batteryPolicyGuard: BatteryPolicyGuard,
    lockCommand: ScreenLockCommand,
    commandInvoker: CommandDispatcher,
    val detector: FaceDownDetector = FaceDownDetector(),
    initialSettings: AppSettings = AppSettings(),
    private val pollIntervalOverrideMs: Long = 100L,
    minCooldownMs: Long = 1200L,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : AbstractScreenLockTrigger(
    lockCommand = lockCommand,
    commandInvoker = commandInvoker,
    minCooldownMs = minCooldownMs,
    clockMs = clockMs
) {
    override val id: String = ID
    override val displayName: String = "Face-Down Detection"

    @Volatile
    private var currentSettings: AppSettings = initialSettings

    override val executionMode: TriggerExecutionMode
        get() = currentSettings.faceDownExecutionMode

    private val activeListener = AtomicReference<SensorSampleListener?>(null)

    init {
        applyDetectorConfig(initialSettings)
    }

    override fun isHardwareSupported(): Boolean {
        val hasGyro = sensorProvider.hasSensor(Sensor.TYPE_GYROSCOPE)
        val hasAccelOrProx = sensorProvider.hasSensor(Sensor.TYPE_ACCELEROMETER) ||
            sensorProvider.hasSensor(Sensor.TYPE_PROXIMITY)
        return hasGyro && hasAccelOrProx
    }

    override fun configure(settings: AppSettings) {
        currentSettings = settings
        applyDetectorConfig(settings)
    }

    private fun applyDetectorConfig(settings: AppSettings) {
        detector.config = FaceDownConfig(
            flipAngleDeg = settings.faceDownFlipAngleDeg,
            motionVariationThreshold = settings.faceDownAccelVariationThreshold,
            useProximityAssist = settings.faceDownUseProximityAssist
        )
    }

    override fun pollIntervalMs(): Long = pollIntervalOverrideMs

    override fun onStartPolling() {
        detector.reset()
        registerSensors(onTriggered = null)
    }

    override fun onStopPolling() {
        unregisterSensors()
        detector.reset()
    }

    override fun pollConditionMet(): Boolean {
        if (!batteryPolicyGuard.isFaceDownAllowed(currentSettings)) {
            return false
        }
        return detector.evaluate(clockMs())
    }

    override fun registerInterrupt(onTriggered: () -> Unit) {
        detector.reset()
        registerSensors(onTriggered = onTriggered)
    }

    override fun unregisterInterrupt() {
        unregisterSensors()
        detector.reset()
    }

    private fun registerSensors(onTriggered: (() -> Unit)?) {
        val evaluateImmediately = onTriggered != null
        val proxMaxRange = sensorProvider.getMaximumRange(Sensor.TYPE_PROXIMITY)
        val proxThreshold = if (proxMaxRange > 0f) {
            minOf(proxMaxRange, ProximityLockTrigger.NEAR_THRESHOLD_CM)
        } else {
            ProximityLockTrigger.NEAR_THRESHOLD_CM
        }

        val listener = SensorSampleListener { sample ->
            if (!batteryPolicyGuard.isFaceDownAllowed(currentSettings)) return@SensorSampleListener

            val triggered = when (sample.sensorType) {
                Sensor.TYPE_GYROSCOPE -> {
                    if (sample.values.size >= 3) {
                        detector.onGyroscopeSample(
                            sample.values[0],
                            sample.values[1],
                            sample.values[2],
                            sample.timestampMs,
                            evaluateImmediately = evaluateImmediately
                        )
                    } else false
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    if (sample.values.size >= 3) {
                        detector.onAccelerometerSample(
                            sample.values[0],
                            sample.values[1],
                            sample.values[2],
                            sample.timestampMs,
                            evaluateImmediately = evaluateImmediately
                        )
                    } else false
                }
                Sensor.TYPE_PROXIMITY -> {
                    if (sample.values.isNotEmpty()) {
                        detector.onProximitySample(
                            isNear = sample.values[0] < proxThreshold,
                            timestampMs = sample.timestampMs,
                            evaluateImmediately = evaluateImmediately
                        )
                    } else false
                }
                else -> false
            }

            if (triggered && onTriggered != null) {
                onTriggered.invoke()
            }
        }

        activeListener.getAndSet(listener)?.let { previous ->
            sensorProvider.unregisterListener(previous)
        }
        sensorProvider.registerListener(Sensor.TYPE_GYROSCOPE, SensorManager.SENSOR_DELAY_GAME, listener)
        if (sensorProvider.hasSensor(Sensor.TYPE_ACCELEROMETER)) {
            sensorProvider.registerListener(Sensor.TYPE_ACCELEROMETER, SensorManager.SENSOR_DELAY_GAME, listener)
        }
        if (sensorProvider.hasSensor(Sensor.TYPE_PROXIMITY)) {
            sensorProvider.registerListener(Sensor.TYPE_PROXIMITY, SensorManager.SENSOR_DELAY_UI, listener)
        }
    }

    private fun unregisterSensors() {
        activeListener.getAndSet(null)?.let { sensorProvider.unregisterListener(it) }
    }

    companion object {
        const val ID = "face_down"
    }
}
