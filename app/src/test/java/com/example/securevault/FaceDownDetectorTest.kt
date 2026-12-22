package com.example.securevault

import android.hardware.Sensor
import com.example.securevault.command.LockScreenCommand
import com.example.securevault.command.LockTriggerSource
import com.example.securevault.command.MainThreadCommandInvoker
import com.example.securevault.command.MainThreadPoster
import com.example.securevault.command.ScreenLockOutcome
import com.example.securevault.model.AppSettings
import com.example.securevault.triggers.battery.BatteryPolicyGuard
import com.example.securevault.triggers.sensor.FaceDownConfig
import com.example.securevault.triggers.sensor.FaceDownDetector
import com.example.securevault.triggers.sensor.FaceDownLockTrigger
import org.junit.Assert.*
import org.junit.Test

class FaceDownDetectorTest {

    @Test
    fun deliberateFlipFollowedByAccelVariationSettlementTriggersFaceDown() {
        val detector = FaceDownDetector(
            FaceDownConfig(
                flipAngleDeg = 120f,
                motionVariationThreshold = 2.0f,
                stillnessMaxDeltaThreshold = 0.35f,
                stillnessDurationMs = 300L,
                useProximityAssist = true
            )
        )

        var t = 1000L
        var triggered = false

        // 1. User holds phone upright
        detector.onAccelerometerSample(0f, 0f, 9.8f, t)
        detector.onGyroscopeSample(0f, 0f, 0f, t)

        // 2. Deliberate flip over ~700ms (wx = 3.5 rad/s -> ~140 deg rotation)
        for (step in 1..7) {
            t += 100L
            triggered = detector.onGyroscopeSample(3.5f, 0.1f, 0f, t) || triggered
            val zProgress = 9.8f - (step * 2.8f) // swings from +9.8 to -9.8 -> large accel variation
            triggered = detector.onAccelerometerSample(0.2f, 0.3f, zProgress, t) || triggered
        }
        assertFalse("Should not trigger mid-flip before settling without proximity", triggered)

        // 3. Phone hits table (impact delta spike) then settles flat face-down (az = -9.8, tiny variation)
        t += 100L
        detector.onAccelerometerSample(0.0f, 0.0f, -12.5f, t) // impact spike
        t += 100L
        detector.onAccelerometerSample(0.0f, 0.0f, -9.8f, t) // settle start

        // 4. Flat stillness for > 300ms
        for (step in 1..4) {
            t += 100L
            detector.onGyroscopeSample(0.01f, 0.01f, 0f, t)
            triggered = detector.onAccelerometerSample(0.01f, -0.01f, -9.81f, t) || triggered
        }

        assertTrue("Deliberate flip + accel variation settlement must trigger face-down lock", triggered)
    }

    @Test
    fun deliberateFlipPlusProximityNearTriggersImmediately() {
        val detector = FaceDownDetector()
        var t = 2000L
        var triggered = false

        detector.onGyroscopeSample(0f, 0f, 0f, t)
        // Deliberate flip > 120 deg (wy = 4.0 rad/s for 0.6s = 2.4 rad = 137.5 deg)
        for (i in 1..6) {
            t += 100L
            triggered = detector.onGyroscopeSample(0f, 4.0f, 0f, t) || triggered
        }
        assertFalse(triggered)

        // Screen placed onto desk/bed -> proximity sensor activates
        t += 50L
        triggered = detector.onProximitySample(isNear = true, timestampMs = t)
        assertTrue("Gyro flip + proximity near must trigger face-down lock", triggered)
    }

    @Test
    fun lyingInBedHoldingPhoneUpsideDownDoesNotTrigger() {
        val detector = FaceDownDetector()
        var t = 5000L
        var triggered = false

        // User is already lying in bed holding phone face-down/upside-down above face (az ~ -9.7)
        // with natural slight hand micro-motion and slow angle drift, proximity FAR
        detector.onProximitySample(isNear = false, timestampMs = t)
        detector.onGyroscopeSample(0.05f, -0.05f, 0.02f, t)
        detector.onAccelerometerSample(0.2f, -0.3f, -9.6f, t)

        for (i in 1..30) {
            t += 100L
            // Gentle hand tremor / small drift (never deliberate flip)
            val gyroDrift = if (i % 2 == 0) 0.15f else -0.12f
            val handTremor = if (i % 2 == 0) 0.25f else -0.25f
            triggered = detector.onGyroscopeSample(gyroDrift, 0.08f, 0f, t) || triggered
            triggered = detector.onAccelerometerSample(handTremor, -0.2f, -9.7f + handTremor * 0.5f, t) || triggered
        }

        assertFalse("Lying in bed holding phone upside-down MUST NOT trigger face-down lock", triggered)
    }

    @Test
    fun slowRollInBedDoesNotTriggerEvenWhenInverted() {
        val detector = FaceDownDetector()
        var t = 10_000L
        var triggered = false

        detector.onGyroscopeSample(0f, 0f, 0f, t)
        detector.onAccelerometerSample(0f, 0f, 9.8f, t)

        // Very slow turn over 3 seconds (0.8 rad/s < 1.8 rad/s min deliberate flip speed)
        for (i in 1..30) {
            t += 100L
            triggered = detector.onGyroscopeSample(0.8f, 0f, 0f, t) || triggered
            val z = (9.8f - i * 0.65f).coerceAtLeast(-9.8f)
            triggered = detector.onAccelerometerSample(0f, 0f, z, t) || triggered
        }

        assertFalse("Slow gentle rolling over in bed must not trigger face-down lock", triggered)
    }

    @Test
    fun flipInMidAirWithoutSettlingAndProximityFarDoesNotTrigger() {
        val detector = FaceDownDetector()
        var t = 15_000L
        var triggered = false

        detector.onProximitySample(isNear = false, timestampMs = t)
        detector.onGyroscopeSample(0f, 0f, 0f, t)
        detector.onAccelerometerSample(0f, 0f, 9.8f, t)

        // Flip phone in mid-air
        for (i in 1..6) {
            t += 100L
            triggered = detector.onGyroscopeSample(4.0f, 0f, 0f, t) || triggered
            triggered = detector.onAccelerometerSample(0f, 0f, 9.8f - i * 3.2f, t) || triggered
        }

        // Held in hand mid-air with continuous hand motion (delta > stillnessMaxDeltaThreshold = 0.35)
        for (i in 1..6) {
            t += 100L
            val jitter = if (i % 2 == 0) 0.6f else -0.6f
            triggered = detector.onAccelerometerSample(jitter, jitter, -9.5f + jitter, t) || triggered
        }

        assertFalse("Holding inverted phone in hand without surface settlement or proximity must not trigger", triggered)
    }

    @Test
    fun proximityNearAloneWithoutGyroFlipDoesNotTriggerFaceDownDetector() {
        val detector = FaceDownDetector()
        var t = 20_000L
        detector.onGyroscopeSample(0f, 0f, 0f, t)
        val triggered = detector.onProximitySample(isNear = true, timestampMs = t + 100L)
        assertFalse("Proximity alone without gyro flip must not trigger FaceDownDetector", triggered)
    }

    @Test
    fun hardwareSupportRequiresGyroscopeAndAccelOrProximity() {
        val invoker = MainThreadCommandInvoker(MainThreadPoster { it() })
        val cmd = LockScreenCommand(LockTriggerSource.FACE_DOWN_SENSOR, {}, onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF })
        val guard = BatteryPolicyGuard(FakeBatteryStateProvider())

        val noGyro = FaceDownLockTrigger(
            FakeSensorProvider(setOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_PROXIMITY)),
            guard, cmd, invoker
        )
        assertFalse("Must require gyroscope", noGyro.isHardwareSupported())

        val gyroAndProxOnly = FaceDownLockTrigger(
            FakeSensorProvider(setOf(Sensor.TYPE_GYROSCOPE, Sensor.TYPE_PROXIMITY)),
            guard, cmd, invoker
        )
        assertTrue("Gyroscope + Proximity is sufficient", gyroAndProxOnly.isHardwareSupported())

        val gyroOnly = FaceDownLockTrigger(
            FakeSensorProvider(setOf(Sensor.TYPE_GYROSCOPE)),
            guard, cmd, invoker
        )
        assertFalse("Gyroscope alone without accel or proximity is insufficient", gyroOnly.isHardwareSupported())
    }

    @Test
    fun batteryPolicyGuardDisablesFaceDownOnPowerSaveOrLowBattery() {
        val state = FakeBatteryStateProvider(batteryPct = 18, charging = false, powerSave = false)
        val guard = BatteryPolicyGuard(state)
        val settings = AppSettings(disableFaceDownOnLowBattery = true, lowBatteryThresholdPct = 20)

        assertFalse(guard.isFaceDownAllowed(settings))
        assertTrue(guard.getFaceDownPauseReason(settings)!!.contains("18%"))

        // User disables battery protection -> allowed even at 18%
        assertTrue(guard.isFaceDownAllowed(settings.copy(disableFaceDownOnLowBattery = false)))

        // Power Saver mode pauses even when battery is 90% and charging
        state.batteryPct = 90
        state.charging = true
        state.powerSave = true
        assertFalse(guard.isFaceDownAllowed(settings))
        assertTrue(guard.getFaceDownPauseReason(settings)!!.contains("Power Saver"))
    }
}
