package com.example.securevault.triggers.sensor

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Calibration parameters for [FaceDownDetector].
 */
data class FaceDownConfig(
    val flipAngleDeg: Float = 120f,
    val flipWindowMs: Long = 1800L,
    val minFlipPeakAngularSpeedRadPerSec: Float = 1.2f,
    val motionVariationThreshold: Float = 2.0f,
    val variationWindowMs: Long = 250L,
    val stillnessMaxDeltaThreshold: Float = 0.55f,
    val stillnessDurationMs: Long = 140L,
    val faceDownGravityZThreshold: Float = -7.8f,
    val flipArmDurationMs: Long = 2200L,
    val proximityAssistAngleFactor: Float = 0.65f,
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
 * 2. Either accelerometer variation showing a flip/placement delta spike (measured across both
 *    consecutive samples and a short 250ms variation window so smooth placements are caught)
 *    followed by brief flat inverted stillness (~140ms, rejecting handheld micro-tremor and
 *    static upside-down holding), OR proximity sensor obstruction (immediate 0ms trigger).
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
        val ax: Float,
        val ay: Float,
        val az: Float,
        val deltaMagnitude: Float,
        val timestampMs: Long
    )

    private val gyroWindow = ArrayDeque<GyroSample>()
    private val accelDeltaWindow = ArrayDeque<AccelDeltaSample>()

    private var lastGyroTimestampMs: Long? = null
    private var lastFlipArmedMs: Long = Long.MIN_VALUE / 2
    private var lastPartialFlipArmedMs: Long = Long.MIN_VALUE / 2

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

        val maxRotationRad = maxOf(abs(pitchRad), abs(rollRad))
        val flipAngleRad = Math.toRadians(cfg.flipAngleDeg.toDouble()).toFloat()
        if (peakSpeed >= cfg.minFlipPeakAngularSpeedRadPerSec) {
            if (maxRotationRad >= flipAngleRad) {
                lastFlipArmedMs = timestampMs
                lastPartialFlipArmedMs = timestampMs
            } else if (maxRotationRad >= flipAngleRad * cfg.proximityAssistAngleFactor) {
                // Fast-path arming when proximity confirms screen contact right as the flip completes
                lastPartialFlipArmedMs = timestampMs
            }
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

            // Also measure variation across the short sliding window (catches smooth 50Hz flips
            // where individual 20ms step deltas are moderate even though total variation is large)
            var maxWindowDelta = deltaMag
            val varCutoff = timestampMs - cfg.variationWindowMs
            for (i in accelDeltaWindow.lastIndex downTo 0) {
                val earlier = accelDeltaWindow[i]
                if (earlier.timestampMs < varCutoff) break
                val wdx = ax - earlier.ax
                val wdy = ay - earlier.ay
                val wdz = az - earlier.az
                val spanDelta = sqrt(wdx * wdx + wdy * wdy + wdz * wdz)
                if (spanDelta > maxWindowDelta) {
                    maxWindowDelta = spanDelta
                }
            }

            if (deltaMag >= cfg.motionVariationThreshold || maxWindowDelta >= cfg.motionVariationThreshold) {
                lastMotionSpikeMs = timestampMs
            }

            accelDeltaWindow.addLast(
                AccelDeltaSample(
                    ax = ax,
                    ay = ay,
                    az = az,
                    deltaMagnitude = deltaMag,
                    timestampMs = timestampMs
                )
            )

            // Keep recent stillness window plus buffer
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
        lastPartialFlipArmedMs = Long.MIN_VALUE / 2
        lastAccel = null
        lastMotionSpikeMs = Long.MIN_VALUE / 2
        latestAz = 9.8f
        isProximityNear = false
    }

    private fun evaluateInternal(nowMs: Long): Boolean {
        val cfg = config
        val fullFlipArmed = (nowMs - lastFlipArmedMs) in 0L..cfg.flipArmDurationMs
        val partialFlipArmed = (nowMs - lastPartialFlipArmedMs) in 0L..cfg.flipArmDurationMs

        // Fast proximity assist path: triggers immediately (0ms wait) on full flip + proximity,
        // or when an active flip reaches inverted orientation and touches a surface.
        val proximityConfirmed = cfg.useProximityAssist && isProximityNear && (
            fullFlipArmed || (partialFlipArmed && latestAz <= cfg.faceDownGravityZThreshold)
            )

        val accelVariationConfirmed = fullFlipArmed && isAccelVariationSettlementMet(nowMs, cfg)

        if (proximityConfirmed || accelVariationConfirmed) {
            // Consume flip arming state so a single physical gesture fires once
            lastFlipArmedMs = Long.MIN_VALUE / 2
            lastPartialFlipArmedMs = Long.MIN_VALUE / 2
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

        // Walk backwards from the most recent sample to measure the contiguous quiet inverted tail.
        // Works reliably for arbitrary sensor sampling rates/jitter and async polling evaluation.
        var quietCount = 0
        var firstQuietTs = latestSample.timestampMs
        for (i in accelDeltaWindow.lastIndex downTo 0) {
            val sample = accelDeltaWindow[i]
            val isQuietInverted = sample.deltaMagnitude <= cfg.stillnessMaxDeltaThreshold &&
                sample.az <= cfg.faceDownGravityZThreshold
            if (!isQuietInverted) break
            quietCount++
            firstQuietTs = sample.timestampMs
        }

        if (quietCount < 2) return false

        val quietSpanMs = latestSample.timestampMs - firstQuietTs
        return quietSpanMs >= cfg.stillnessDurationMs
    }
}
