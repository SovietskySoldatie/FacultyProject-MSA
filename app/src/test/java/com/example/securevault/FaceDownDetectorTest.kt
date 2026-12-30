package com.example.securevault

import android.hardware.Sensor
import com.example.securevault.command.LockScreenCommand
import com.example.securevault.command.LockTriggerSource
import com.example.securevault.command.MainThreadCommandInvoker
import com.example.securevault.command.MainThreadPoster
import com.example.securevault.command.ScreenLockOutcome
import com.example.securevault.model.AppSettings
import com.example.securevault.triggers.TriggerExecutionMode
import com.example.securevault.triggers.battery.BatteryPolicyGuard
import com.example.securevault.triggers.sensor.FaceDownConfig
import com.example.securevault.triggers.sensor.FaceDownDetector
import com.example.securevault.triggers.sensor.FaceDownLockTrigger
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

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

    @Test
    fun realisticNonUniformSensorIntervalsTriggerAccelSettlement() {
        val detector = FaceDownDetector(
            FaceDownConfig(
                flipAngleDeg = 120f,
                motionVariationThreshold = 2.0f,
                stillnessMaxDeltaThreshold = 0.35f,
                stillnessDurationMs = 300L,
                useProximityAssist = false
            )
        )

        var t = 10_000L
        var triggered = false

        detector.onAccelerometerSample(0f, 0f, 9.8f, t)
        detector.onGyroscopeSample(0f, 0f, 0f, t)

        // Flip over ~630ms with non-round 70ms steps (never lands on exact t - 300 boundaries)
        for (step in 1..9) {
            t += 70L
            triggered = detector.onGyroscopeSample(3.8f, 0f, 0f, t) || triggered
            val z = (9.8f - step * 2.2f).coerceAtLeast(-9.8f)
            triggered = detector.onAccelerometerSample(0.1f, 0f, z, t) || triggered
        }
        assertFalse(triggered)

        // Impact spike followed by quiet inverted readings at non-uniform 70ms/23ms/19ms intervals
        t += 70L
        detector.onAccelerometerSample(0f, 0f, -12.6f, t)
        t += 70L
        detector.onAccelerometerSample(0f, 0f, -9.8f, t)

        val jitteredSteps = listOf(70L, 68L, 73L, 69L, 72L, 71L)
        for (dt in jitteredSteps) {
            t += dt
            detector.onGyroscopeSample(0.01f, 0f, 0f, t)
            triggered = detector.onAccelerometerSample(0.02f, -0.02f, -9.81f, t) || triggered
        }

        assertTrue(
            "Non-uniform realistic sensor intervals must trigger once contiguous quiet span >= 300ms",
            triggered
        )
    }

    @Test
    fun faceDownLockTriggerFiresEndToEndInBothInterruptAndPollingModes() {
        val sensorProvider = FakeSensorProvider()
        val guard = BatteryPolicyGuard(FakeBatteryStateProvider(batteryPct = 85))
        val invoker = MainThreadCommandInvoker(MainThreadPoster { it() }, lockDebounceMs = 0L)

        // 1. POLLING mode with accelerometer variation settlement (previously broken because samples consumed state)
        val pollClock = AtomicLong(20_000L)
        val pollLatch = CountDownLatch(1)
        val pollCmd = LockScreenCommand(
            source = LockTriggerSource.FACE_DOWN_SENSOR,
            onSessionLock = { pollLatch.countDown() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )
        val pollTrigger = FaceDownLockTrigger(
            sensorProvider = sensorProvider,
            batteryPolicyGuard = guard,
            lockCommand = pollCmd,
            commandInvoker = invoker,
            initialSettings = AppSettings(
                faceDownTriggerEnabled = true,
                faceDownExecutionMode = TriggerExecutionMode.POLLING,
                faceDownUseProximityAssist = false
            ),
            pollIntervalOverrideMs = 20L,
            minCooldownMs = 0L,
            clockMs = { pollClock.get() }
        )

        pollTrigger.start()
        val deadline1 = System.currentTimeMillis() + 1000L
        while (sensorProvider.listenerCount(Sensor.TYPE_GYROSCOPE) == 0 && System.currentTimeMillis() < deadline1) {
            Thread.sleep(10)
        }
        assertEquals(1, sensorProvider.listenerCount(Sensor.TYPE_GYROSCOPE))
        assertEquals(1, sensorProvider.listenerCount(Sensor.TYPE_ACCELEROMETER))

        var t = pollClock.get()
        sensorProvider.emit(Sensor.TYPE_GYROSCOPE, floatArrayOf(0f, 0f, 0f), t)
        sensorProvider.emit(Sensor.TYPE_ACCELEROMETER, floatArrayOf(0f, 0f, 9.8f), t)
        for (step in 1..7) {
            t += 100L
            pollClock.set(t)
            sensorProvider.emit(Sensor.TYPE_GYROSCOPE, floatArrayOf(3.8f, 0f, 0f), t)
            sensorProvider.emit(Sensor.TYPE_ACCELEROMETER, floatArrayOf(0f, 0f, 9.8f - step * 2.8f), t)
        }
        t += 70L
        pollClock.set(t)
        sensorProvider.emit(Sensor.TYPE_ACCELEROMETER, floatArrayOf(0f, 0f, -12.5f), t)
        t += 70L
        pollClock.set(t)
        sensorProvider.emit(Sensor.TYPE_ACCELEROMETER, floatArrayOf(0f, 0f, -9.8f), t)
        for (step in 1..6) {
            t += 70L
            pollClock.set(t)
            sensorProvider.emit(Sensor.TYPE_ACCELEROMETER, floatArrayOf(0.01f, -0.01f, -9.81f), t)
        }
        // Advance polling clock slightly past last sample timestamp (realistic async poll timing)
        pollClock.set(t + 35L)

        assertTrue(
            "FaceDownLockTrigger in POLLING mode must fire after gyro flip + accel settlement",
            pollLatch.await(2, TimeUnit.SECONDS)
        )
        pollTrigger.stop()
        assertEquals(0, sensorProvider.listenerCount(Sensor.TYPE_GYROSCOPE))

        // 2. INTERRUPT_DRIVEN mode with gyro + proximity
        val irqLatch = CountDownLatch(1)
        val irqCmd = LockScreenCommand(
            source = LockTriggerSource.FACE_DOWN_SENSOR,
            onSessionLock = { irqLatch.countDown() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )
        val irqTrigger = FaceDownLockTrigger(
            sensorProvider = sensorProvider,
            batteryPolicyGuard = guard,
            lockCommand = irqCmd,
            commandInvoker = invoker,
            initialSettings = AppSettings(
                faceDownTriggerEnabled = true,
                faceDownExecutionMode = TriggerExecutionMode.INTERRUPT_DRIVEN,
                faceDownUseProximityAssist = true
            ),
            minCooldownMs = 0L
        )
        irqTrigger.start()
        val deadline2 = System.currentTimeMillis() + 1000L
        while (sensorProvider.listenerCount(Sensor.TYPE_GYROSCOPE) == 0 && System.currentTimeMillis() < deadline2) {
            Thread.sleep(10)
        }
        var t2 = 50_000L
        sensorProvider.emit(Sensor.TYPE_GYROSCOPE, floatArrayOf(0f, 0f, 0f), t2)
        for (step in 1..6) {
            t2 += 100L
            sensorProvider.emit(Sensor.TYPE_GYROSCOPE, floatArrayOf(0f, 4.0f, 0f), t2)
        }
        t2 += 50L
        sensorProvider.emit(Sensor.TYPE_PROXIMITY, floatArrayOf(0.0f), t2)

        assertTrue(
            "FaceDownLockTrigger in INTERRUPT_DRIVEN mode must fire on gyro flip + proximity near",
            irqLatch.await(2, TimeUnit.SECONDS)
        )
        irqTrigger.stop()
        assertEquals(0, sensorProvider.listenerCount(Sensor.TYPE_GYROSCOPE))
    }

    @Test
    fun smoothGentleFlipAt50HzTriggersFastWithoutHardDeskSlam() {
        val detector = FaceDownDetector() // default fast config (stillnessDurationMs = 140ms)
        var t = 60_000L
        var triggered = false

        detector.onGyroscopeSample(0f, 0f, 0f, t)
        detector.onAccelerometerSample(0f, 0f, 9.8f, t)

        // Smooth 50Hz (20ms step) 180-degree flip over 500ms: per-step accel delta is only ~0.78 m/s²
        // (< 2.0 threshold), but 250ms variation window exceeds threshold cleanly.
        for (step in 1..25) {
            t += 20L
            triggered = detector.onGyroscopeSample(4.5f, 0f, 0f, t) || triggered
            val z = 9.8f - (step * (19.6f / 25f))
            triggered = detector.onAccelerometerSample(0f, 0f, z, t) || triggered
        }
        assertFalse("Should not trigger before resting flat", triggered)

        // Brief quiet inverted settlement (~160ms at 50Hz with realistic ±0.15 m/s² sensor noise)
        for (step in 1..8) {
            t += 20L
            val noise = if (step % 2 == 0) 0.15f else -0.15f
            detector.onGyroscopeSample(0.02f, 0f, 0f, t)
            triggered = detector.onAccelerometerSample(noise, -noise, -9.7f, t) || triggered
        }

        assertTrue("Smooth gentle 50Hz flip + 160ms stillness must trigger quickly", triggered)
    }

    @Test
    fun proximityAssistFastPathTriggersImmediatelyUponFaceDownSurfaceContact() {
        val detector = FaceDownDetector()
        var t = 70_000L
        var triggered = false

        detector.onGyroscopeSample(0f, 0f, 0f, t)
        detector.onAccelerometerSample(0f, 0f, 9.8f, t)

        // Active flip reaches ~85 degrees (past 65% of 120 deg) and inverted orientation
        for (step in 1..5) {
            t += 80L
            triggered = detector.onGyroscopeSample(3.7f, 0f, 0f, t) || triggered
            val z = (9.8f - step * 3.8f).coerceAtLeast(-9.2f)
            triggered = detector.onAccelerometerSample(0f, 0f, z, t) || triggered
        }
        assertFalse(triggered)

        // Screen touches surface -> proximity NEAR fires immediately (0ms wait)
        t += 20L
        triggered = detector.onProximitySample(isNear = true, timestampMs = t)
        assertTrue("Proximity assist fast-path must fire immediately on inverted surface contact", triggered)
    }
}
