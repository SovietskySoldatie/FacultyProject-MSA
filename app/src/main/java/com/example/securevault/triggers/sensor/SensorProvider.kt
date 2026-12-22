package com.example.securevault.triggers.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.ConcurrentHashMap

/**
 * Platform-independent representation of a sensor reading for deterministic JVM testing.
 */
data class SensorSample(
    val sensorType: Int,
    val values: FloatArray,
    val timestampMs: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SensorSample) return false
        return sensorType == other.sensorType &&
            values.contentEquals(other.values) &&
            timestampMs == other.timestampMs
    }

    override fun hashCode(): Int {
        var result = sensorType
        result = 31 * result + values.contentHashCode()
        result = 31 * result + timestampMs.hashCode()
        return result
    }
}

fun interface SensorSampleListener {
    fun onSample(sample: SensorSample)
}

/**
 * Hardware abstraction over Android's [SensorManager].
 */
interface SensorProvider {
    fun hasSensor(sensorType: Int): Boolean
    fun getMaximumRange(sensorType: Int): Float
    fun registerListener(
        sensorType: Int,
        samplingPeriodUs: Int = SensorManager.SENSOR_DELAY_UI,
        listener: SensorSampleListener
    ): Boolean

    fun unregisterListener(listener: SensorSampleListener)
}

/**
 * Android implementation delivering hardware sensor interrupts on a dedicated background
 * [HandlerThread] rather than the main UI thread.
 */
class AndroidSensorProvider(
    context: Context
) : SensorProvider {

    private val sensorManager: SensorManager? =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val handlerThread = HandlerThread("VaultSensorThread").apply { start() }
    private val sensorHandler = Handler(handlerThread.looper)

    private val activeListeners = ConcurrentHashMap<SensorSampleListener, MutableList<SensorEventListener>>()

    override fun hasSensor(sensorType: Int): Boolean {
        return sensorManager?.getDefaultSensor(sensorType) != null
    }

    override fun getMaximumRange(sensorType: Int): Float {
        return sensorManager?.getDefaultSensor(sensorType)?.maximumRange ?: 0f
    }

    override fun registerListener(
        sensorType: Int,
        samplingPeriodUs: Int,
        listener: SensorSampleListener
    ): Boolean {
        val manager = sensorManager ?: return false
        val sensor = manager.getDefaultSensor(sensorType) ?: return false

        val androidListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                if (event == null) return
                listener.onSample(
                    SensorSample(
                        sensorType = event.sensor.type,
                        values = event.values.copyOf(),
                        timestampMs = System.currentTimeMillis()
                    )
                )
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        val registered = manager.registerListener(
            androidListener,
            sensor,
            samplingPeriodUs,
            sensorHandler
        )
        if (registered) {
            activeListeners.computeIfAbsent(listener) { mutableListOf() }.add(androidListener)
        }
        return registered
    }

    override fun unregisterListener(listener: SensorSampleListener) {
        val manager = sensorManager ?: return
        val androidListeners = activeListeners.remove(listener) ?: return
        androidListeners.forEach { manager.unregisterListener(it) }
    }

    fun release() {
        val manager = sensorManager
        activeListeners.values.flatten().forEach { manager?.unregisterListener(it) }
        activeListeners.clear()
        handlerThread.quitSafely()
    }
}
