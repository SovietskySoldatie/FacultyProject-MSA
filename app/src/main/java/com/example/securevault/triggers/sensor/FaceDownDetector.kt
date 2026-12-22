package com.example.securevault.triggers.sensor

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Calibration parameters for [FaceDownDetector].
 */
data class FaceDownConfig(
    val flipAngleDeg: Float = 120f,
    val flipWindowMs: Long = 1800L,
    val minFlipPeakAngularSpeedRadPerSec: Float = 1.8f,
    val motionVariationThreshold: Float = 2.0f,
    val stillnessMaxDeltaThreshold: Float = 0.35f,
    val stillnessDurationMs: Long = 300L,
    val faceDownGravityZThreshold: Float = -8.2f,
    val flipArmDurationMs: Long = 2200L,
    val useProximityAssist: Boolean = true
)

/**
 * Pure Kotlin sensor-fusion state machine implementing Step 2a(iii):
 *
 *   Trigger <=> GyroscopeFlip AND (AccelerometerVariationSettlement OR ProximityNear)
 *
 * Explicitly avoids false locks when a user is lying in bed holding the phone upside-down
 * by requiring:
 * 1. An active deliberate rotation detected by the gyroscope (angle + angular velocity), AND
 * 2. Either accelerometer variation showing a flip/placement delta spike followed by flat
 *    inverted stillness (rejecting handheld micro-tremor and static upside-down holding), OR
 *    proximity sensor obstruction (phone placed screen-down onto a surface).
 */
class FaceDownDetector(
    @Volatile var config: FaceDownConfig = FaceDownConfig()
) {
    private data class GyroSample(
        val dtSec: Float,
        val wx: Float,
        val wy: Float,
        val timestampMs: Long
    )

    private data class AccelDeltaSample(
        val deltaMagnitude: Float,
        val az: Float,
        val timestampMs: Long
    )

    private val gyroWindow = ArrayDeque<GyroSample>()
    private val accelDeltaWindow = ArrayDeque<AccelDeltaSample>()

    private var lastGyroTimestampMs: Long? = null
    private var lastFlipArmedMs: Long = Long.MIN_VALUE / 2

    private var lastAccel: Triple<Float, Float, Float>? = null
    private var lastMotionSpikeMs: Long = Long.MIN_VALUE / 2
    private var latestAz: Float = 9.8f

    private var isProximityNear: Boolean = false

    @Synchronized
    fun onGyroscopeSample(
        wx: Float,
        wy: Float,
        wz: Float,
        timestampMs: Long,
        evaluateImmediately: Boolean = true
    ): Boolean {
        val cfg = config
        val prevTs = lastGyroTimestampMs
        lastGyroTimestampMs = timestampMs

        if (prevTs != null && timestampMs > prevTs) {
            val dtSec = ((timestampMs - prevTs) / 1000f).coerceAtMost(0.5f)
            gyroWindow.addLast(GyroSample(dtSec = dtSec, wx = wx, wy = wy, timestampMs = timestampMs))
        }

        // Prune samples outside sliding flip window
        val cutoff = timestampMs - cfg.flipWindowMs
        while (gyroWindow.isNotEmpty() && gyroWindow.first().timestampMs < cutoff) {
            gyroWindow.removeFirst()
        }

        var pitchRad = 0f
        var rollRad = 0f
        var peakSpeed = 0f
        for (sample in gyroWindow) {
            pitchRad += sample.wx * sample.dtSec
            rollRad += sample.wy * sample.dtSec
            val planarSpeed = sqrt(sample.wx * sample.wx + sample.wy * sample.wy)
            if (planarSpeed > peakSpeed) {
                peakSpeed = planarSpeed
            }
        }

        val flipAngleRad = Math.toRadians(cfg.flipAngleDeg.toDouble()).toFloat()
        if (maxOf(abs(pitchRad), abs(rollRad)) >= flipAngleRad &&
            peakSpeed >= cfg.minFlipPeakAngularSpeedRadPerSec
        ) {
            lastFlipArmedMs = timestampMs
        }

        return if (evaluateImmediately) evaluateInternal(timestampMs) else false
    }

    @Synchronized
    fun onAccelerometerSample(
        ax: Float,
        ay: Float,
        az: Float,
        timestampMs: Long,
        evaluateImmediately: Boolean = true
    ): Boolean {
        val cfg = config
        latestAz = az

        val prev = lastAccel
        lastAccel = Triple(ax, ay, az)

        if (prev != null) {
            val dx = ax - prev.first
            val dy = ay - prev.second
            val dz = az - prev.third
            val deltaMag = sqrt(dx * dx + dy * dy + dz * dz)

            if (deltaMag >= cfg.motionVariationThreshold) {
                lastMotionSpikeMs = timestampMs
            }

            accelDeltaWindow.addLast(
                AccelDeltaSample(
                    deltaMagnitude = deltaMag,
                    az = az,
                    timestampMs = timestampMs
                )
            )

            // Keep recent stillness window plus slight buffer
            val keepCutoff = timestampMs - (cfg.stillnessDurationMs + 1000L)
            while (accelDeltaWindow.isNotEmpty() && accelDeltaWindow.first().timestampMs < keepCutoff) {
                accelDeltaWindow.removeFirst()
            }
        }

        return if (evaluateImmediately) evaluateInternal(timestampMs) else false
    }

    @Synchronized
    fun onProximitySample(
        isNear: Boolean,
        timestampMs: Long,
        evaluateImmediately: Boolean = true
    ): Boolean {
        isProximityNear = isNear
        return if (evaluateImmediately) evaluateInternal(timestampMs) else false
    }

    @Synchronized
    fun evaluate(nowMs: Long): Boolean {
        return evaluateInternal(nowMs)
    }

    @Synchronized
    fun reset() {
        gyroWindow.clear()
        accelDeltaWindow.clear()
        lastGyroTimestampMs = null
        lastFlipArmedMs = Long.MIN_VALUE / 2
        lastAccel = null
        lastMotionSpikeMs = Long.MIN_VALUE / 2
        latestAz = 9.8f
        isProximityNear = false
    }

    private fun evaluateInternal(nowMs: Long): Boolean {
        val cfg = config
        val gyroFlipArmed = (nowMs - lastFlipArmedMs) in 0L..cfg.flipArmDurationMs
        if (!gyroFlipArmed) {
            return false
        }

        val proximityConfirmed = cfg.useProximityAssist && isProximityNear
        val accelVariationConfirmed = isAccelVariationSettlementMet(nowMs, cfg)

        if (proximityConfirmed || accelVariationConfirmed) {
            // Consume flip arming state so a single physical gesture fires once
            lastFlipArmedMs = Long.MIN_VALUE / 2
            lastMotionSpikeMs = Long.MIN_VALUE / 2
            gyroWindow.clear()
            return true
        }
        return false
    }

    private fun isAccelVariationSettlementMet(nowMs: Long, cfg: FaceDownConfig): Boolean {
        // Must have observed a flip/placement acceleration variation spike recently
        val spikeRecent = (nowMs - lastMotionSpikeMs) in 0L..cfg.flipArmDurationMs
        if (!spikeRecent) return false

        // Must be inverted (face-down) right now
        if (latestAz > cfg.faceDownGravityZThreshold) return false

        if (accelDeltaWindow.isEmpty()) return false

        // Latest sample must be recent (rejects stale buffers from well before nowMs)
        val latestSample = accelDeltaWindow.last()
        if (nowMs - latestSample.timestampMs > cfg.flipArmDurationMs) return false

        // Walk backwards from the most recent sample to measure the contiguous quiet inverted tail
        // strictly after the motion variation spike. This works reliably for arbitrary sensor
        // sampling rates/jitter and for asynchronous polling evaluation.
        var quietCount = 0
        var firstQuietTs = latestSample.timestampMs
        for (i in accelDeltaWindow.lastIndex downTo 0) {
            val sample = accelDeltaWindow[i]
            if (sample.timestampMs <= lastMotionSpikeMs) break
            val isQuietInverted = sample.deltaMagnitude <= cfg.stillnessMaxDeltaThreshold &&
                sample.az <= cfg.faceDownGravityZThreshold
            if (!isQuietInverted) break
            quietCount++
            firstQuietTs = sample.timestampMs
        }

        if (quietCount < 3) return false

        val quietSpanMs = latestSample.timestampMs - firstQuietTs
        return quietSpanMs >= cfg.stillnessDurationMs
    }
}
