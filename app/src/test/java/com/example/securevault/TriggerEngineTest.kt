package com.example.securevault

import android.hardware.Sensor
import com.example.securevault.command.CommandDispatcher
import com.example.securevault.command.LockScreenCommand
import com.example.securevault.command.LockTriggerSource
import com.example.securevault.command.MainThreadCommandInvoker
import com.example.securevault.command.MainThreadPoster
import com.example.securevault.command.ScreenLockCommand
import com.example.securevault.command.ScreenLockOutcome
import com.example.securevault.model.AppSettings
import com.example.securevault.triggers.AbstractScreenLockTrigger
import com.example.securevault.triggers.ScreenLockTriggerOrchestrator
import com.example.securevault.triggers.ScreenLockTriggerRegistry
import com.example.securevault.triggers.TriggerExecutionMode
import com.example.securevault.triggers.battery.BatteryPolicyGuard
import com.example.securevault.triggers.battery.BatteryStateProvider
import com.example.securevault.triggers.sensor.FaceDownLockTrigger
import com.example.securevault.triggers.sensor.ProximityLockTrigger
import com.example.securevault.triggers.sensor.SensorProvider
import com.example.securevault.triggers.sensor.SensorSample
import com.example.securevault.triggers.sensor.SensorSampleListener
import com.example.securevault.triggers.ui.ManualButtonLockTrigger
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class FakeSensorProvider(
    private val supportedSensors: Set<Int> = setOf(
        Sensor.TYPE_PROXIMITY,
        Sensor.TYPE_GYROSCOPE,
        Sensor.TYPE_ACCELEROMETER
    ),
    private val maxRanges: Map<Int, Float> = mapOf(Sensor.TYPE_PROXIMITY to 5.0f)
) : SensorProvider {

    private val listeners = CopyOnWriteArrayList<Pair<Int, SensorSampleListener>>()

    override fun hasSensor(sensorType: Int): Boolean = supportedSensors.contains(sensorType)

    override fun getMaximumRange(sensorType: Int): Float = maxRanges[sensorType] ?: 0f

    override fun registerListener(
        sensorType: Int,
        samplingPeriodUs: Int,
        listener: SensorSampleListener
    ): Boolean {
        if (!hasSensor(sensorType)) return false
        listeners.add(sensorType to listener)
        return true
    }

    override fun unregisterListener(listener: SensorSampleListener) {
        listeners.removeIf { it.second === listener }
    }

    fun emit(sensorType: Int, values: FloatArray, timestampMs: Long = System.currentTimeMillis()) {
        val sample = SensorSample(sensorType, values, timestampMs)
        listeners.filter { it.first == sensorType }.forEach { it.second.onSample(sample) }
    }

    fun listenerCount(sensorType: Int): Int = listeners.count { it.first == sensorType }
}

class FakeBatteryStateProvider(
    var batteryPct: Int = 80,
    var charging: Boolean = false,
    var powerSave: Boolean = false
) : BatteryStateProvider {
    override fun getBatteryLevelPct(): Int = batteryPct
    override fun isCharging(): Boolean = charging
    override fun isPowerSaveMode(): Boolean = powerSave
}

class TriggerEngineTest {

    @Test
    fun abstractTriggerPollingModeRunsOnWorkerThreadAndDispatchesToMainThread() {
        val mainThreadPosted = AtomicBoolean(false)
        val lockedLatch = CountDownLatch(1)
        val workerThreadName = AtomicBoolean(false)

        val invoker = MainThreadCommandInvoker(
            mainThreadPoster = MainThreadPoster { action ->
                mainThreadPosted.set(true)
                action()
            },
            lockDebounceMs = 0L
        )
        val lockCmd = LockScreenCommand(
            source = LockTriggerSource.CUSTOM,
            onSessionLock = { lockedLatch.countDown() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )

        val conditionMet = AtomicBoolean(false)
        val cleanedUp = CountDownLatch(1)

        val trigger = object : AbstractScreenLockTrigger(lockCmd, invoker, minCooldownMs = 0L) {
            override val id: String = "test_poll"
            override val displayName: String = "Test Poll"
            override val executionMode: TriggerExecutionMode = TriggerExecutionMode.POLLING
            override fun isHardwareSupported(): Boolean = true
            override fun pollIntervalMs(): Long = 15L
            override fun pollConditionMet(): Boolean {
                workerThreadName.set(Thread.currentThread().name == "VaultTrigger-test_poll")
                return conditionMet.getAndSet(false)
            }
            override fun onStopPolling() {
                cleanedUp.countDown()
            }
        }

        trigger.start()
        assertTrue(trigger.isRunning())

        conditionMet.set(true)
        assertTrue("Polling trigger must invoke ScreenLockCommand", lockedLatch.await(2, TimeUnit.SECONDS))
        assertTrue("Command must be marshaled via MainThreadPoster", mainThreadPosted.get())
        assertTrue("Poll loop must execute on dedicated trigger worker thread", workerThreadName.get())

        trigger.stop()
        assertTrue("Polling cleanup hook must run on stop", cleanedUp.await(2, TimeUnit.SECONDS))
        assertFalse(trigger.isRunning())
    }

    @Test
    fun abstractTriggerInterruptModeRegistersFiresAndUnregistersCleanly() {
        val registeredLatch = CountDownLatch(1)
        val unregisteredLatch = CountDownLatch(1)
        val lockLatch = CountDownLatch(1)
        var capturedCallback: (() -> Unit)? = null

        val invoker = MainThreadCommandInvoker(
            mainThreadPoster = MainThreadPoster { it() },
            lockDebounceMs = 0L
        )
        val lockCmd: ScreenLockCommand = LockScreenCommand(
            source = LockTriggerSource.CUSTOM,
            onSessionLock = { lockLatch.countDown() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )

        val trigger = object : AbstractScreenLockTrigger(lockCmd, invoker, minCooldownMs = 0L) {
            override val id: String = "test_irq"
            override val displayName: String = "Test IRQ"
            override val executionMode: TriggerExecutionMode = TriggerExecutionMode.INTERRUPT_DRIVEN
            override fun isHardwareSupported(): Boolean = true
            override fun registerInterrupt(onTriggered: () -> Unit) {
                capturedCallback = onTriggered
                registeredLatch.countDown()
            }
            override fun unregisterInterrupt() {
                capturedCallback = null
                unregisteredLatch.countDown()
            }
        }

        trigger.start()
        assertTrue(registeredLatch.await(2, TimeUnit.SECONDS))

        // Simulate HW/OS interrupt firing
        capturedCallback!!.invoke()
        assertTrue(lockLatch.await(2, TimeUnit.SECONDS))

        trigger.stop()
        assertTrue(unregisteredLatch.await(2, TimeUnit.SECONDS))
        assertFalse(trigger.isRunning())
    }

    @Test
    fun proximityTriggerFiresInBothInterruptAndPollingModes() {
        val sensorProvider = FakeSensorProvider()
        val lockCount = AtomicInteger(0)
        val latch1 = CountDownLatch(1)
        val invoker = MainThreadCommandInvoker(MainThreadPoster { it() }, lockDebounceMs = 0L)
        val cmd = LockScreenCommand(
            source = LockTriggerSource.PROXIMITY_SENSOR,
            onSessionLock = {
                lockCount.incrementAndGet()
                latch1.countDown()
            },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )

        // 1. Interrupt-driven mode
        val irqTrigger = ProximityLockTrigger(
            sensorProvider = sensorProvider,
            lockCommand = cmd,
            commandInvoker = invoker,
            initialMode = TriggerExecutionMode.INTERRUPT_DRIVEN,
            armingDelayMs = 0L,
            minCooldownMs = 0L
        )
        irqTrigger.start()
        // Wait briefly for worker thread to register sensor listener
        val deadline = System.currentTimeMillis() + 1000L
        while (sensorProvider.listenerCount(Sensor.TYPE_PROXIMITY) == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertEquals(1, sensorProvider.listenerCount(Sensor.TYPE_PROXIMITY))

        // Far reading -> no lock
        sensorProvider.emit(Sensor.TYPE_PROXIMITY, floatArrayOf(5.0f))
        assertEquals(0, lockCount.get())

        // Near reading -> lock triggered
        sensorProvider.emit(Sensor.TYPE_PROXIMITY, floatArrayOf(0.0f))
        assertTrue(latch1.await(2, TimeUnit.SECONDS))
        assertEquals(1, lockCount.get())

        irqTrigger.stop()
        assertEquals(0, sensorProvider.listenerCount(Sensor.TYPE_PROXIMITY))

        // 2. Polling mode
        val latch2 = CountDownLatch(1)
        val pollCmd = LockScreenCommand(
            source = LockTriggerSource.PROXIMITY_SENSOR,
            onSessionLock = { latch2.countDown() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )
        val pollTrigger = ProximityLockTrigger(
            sensorProvider = sensorProvider,
            lockCommand = pollCmd,
            commandInvoker = invoker,
            initialMode = TriggerExecutionMode.POLLING,
            initialPollIntervalMs = 20L,
            armingDelayMs = 0L,
            minCooldownMs = 0L
        )
        pollTrigger.start()
        val deadline2 = System.currentTimeMillis() + 1000L
        while (sensorProvider.listenerCount(Sensor.TYPE_PROXIMITY) == 0 && System.currentTimeMillis() < deadline2) {
            Thread.sleep(10)
        }
        sensorProvider.emit(Sensor.TYPE_PROXIMITY, floatArrayOf(0.5f))
        assertTrue("Polling proximity trigger should fire on near reading", latch2.await(2, TimeUnit.SECONDS))
        pollTrigger.stop()
    }

    @Test
    fun manualButtonTriggerDispatchesThroughCommandPipeline() {
        val lockLatch = CountDownLatch(1)
        val invoker = MainThreadCommandInvoker(MainThreadPoster { it() }, lockDebounceMs = 0L)
        val cmd = LockScreenCommand(
            source = LockTriggerSource.MANUAL_BUTTON,
            onSessionLock = { lockLatch.countDown() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )

        val btnTrigger = ManualButtonLockTrigger(cmd, invoker, minCooldownMs = 0L)
        btnTrigger.start()
        btnTrigger.onButtonClicked()

        assertTrue(lockLatch.await(2, TimeUnit.SECONDS))
        btnTrigger.stop()
    }

    @Test
    fun orchestratorStartsOnScreenOnStopsOnScreenOffAndRespectsBatteryGuard() {
        val sensorProvider = FakeSensorProvider()
        val batteryState = FakeBatteryStateProvider(batteryPct = 80, charging = false, powerSave = false)
        val batteryGuard = BatteryPolicyGuard(batteryState)
        val invoker = MainThreadCommandInvoker(MainThreadPoster { it() }, lockDebounceMs = 0L)

        val dummyCmd = LockScreenCommand(
            source = LockTriggerSource.CUSTOM,
            onSessionLock = {},
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )

        val btnTrigger = ManualButtonLockTrigger(dummyCmd, invoker)
        val proxTrigger = ProximityLockTrigger(sensorProvider, dummyCmd, invoker)
        val faceTrigger = FaceDownLockTrigger(sensorProvider, batteryGuard, dummyCmd, invoker)

        val registry = ScreenLockTriggerRegistry(listOf(btnTrigger, proxTrigger, faceTrigger))
        val orchestrator = ScreenLockTriggerOrchestrator(registry, batteryGuard)

        val settings = AppSettings(
            proximityTriggerEnabled = true,
            faceDownTriggerEnabled = true,
            disableFaceDownOnLowBattery = true,
            lowBatteryThresholdPct = 20
        )

        // Screen ON -> all enabled triggers run
        orchestrator.onAppStartOrScreenOn(settings)
        assertTrue(btnTrigger.isRunning())
        assertTrue(proxTrigger.isRunning())
        assertTrue(faceTrigger.isRunning())

        // Low battery -> face-down pauses automatically while proximity & manual keep running
        batteryState.batteryPct = 15
        orchestrator.onBatteryStateChanged()
        assertTrue(btnTrigger.isRunning())
        assertTrue(proxTrigger.isRunning())
        assertFalse("Face-down must pause on low battery", faceTrigger.isRunning())
        val faceStatus = orchestrator.triggerStatuses.value.first { it.id == FaceDownLockTrigger.ID }
        assertTrue(faceStatus.pausedByBattery)
        assertNotNull(faceStatus.pauseReason)

        // Plugged into charger -> face-down resumes automatically
        batteryState.charging = true
        orchestrator.onBatteryStateChanged()
        assertTrue("Face-down should resume when charging", faceTrigger.isRunning())

        // Screen OFF -> ALL trigger threads stop cleanly
        orchestrator.onScreenOffOrBackground()
        assertFalse(btnTrigger.isRunning())
        assertFalse(proxTrigger.isRunning())
        assertFalse(faceTrigger.isRunning())
    }

    @Test
    fun rapidStopStartAndModeSwitchingNeverClobbersNewWorkerThread() {
        val sensorProvider = FakeSensorProvider()
        val invoker = MainThreadCommandInvoker(MainThreadPoster { it() }, lockDebounceMs = 0L)
        val lockLatch = CountDownLatch(1)
        val cmd = LockScreenCommand(
            source = LockTriggerSource.PROXIMITY_SENSOR,
            onSessionLock = { lockLatch.countDown() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )

        val trigger = ProximityLockTrigger(
            sensorProvider = sensorProvider,
            lockCommand = cmd,
            commandInvoker = invoker,
            initialMode = TriggerExecutionMode.INTERRUPT_DRIVEN,
            armingDelayMs = 0L,
            minCooldownMs = 0L
        )

        // Rapidly alternate modes and stop/start cycles
        repeat(8) { idx ->
            val mode = if (idx % 2 == 0) TriggerExecutionMode.POLLING else TriggerExecutionMode.INTERRUPT_DRIVEN
            trigger.configure(
                AppSettings(
                    proximityTriggerEnabled = true,
                    proximityExecutionMode = mode,
                    proximityPollIntervalMs = 20L
                )
            )
            trigger.stop()
            trigger.start()
        }

        val deadline = System.currentTimeMillis() + 1000L
        while (sensorProvider.listenerCount(Sensor.TYPE_PROXIMITY) == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertTrue("Trigger must remain running after rapid restarts", trigger.isRunning())
        assertEquals("No stale sensor listeners should leak", 1, sensorProvider.listenerCount(Sensor.TYPE_PROXIMITY))

        sensorProvider.emit(Sensor.TYPE_PROXIMITY, floatArrayOf(0.0f))
        assertTrue("Active worker thread must still dispatch lock after restarts", lockLatch.await(2, TimeUnit.SECONDS))

        trigger.stop()
        assertEquals(0, sensorProvider.listenerCount(Sensor.TYPE_PROXIMITY))
    }

    @Test
    fun proximityTriggerDetectsVendorFiveOverEightCmNearValuesInBothModes() {
        // Several Samsung sensors report maxRange = 8.0 cm with NEAR = 5.0 cm and FAR = 8.0 cm
        assertTrue(ProximityLockTrigger.isNearDistance(distanceCm = 5.0f, maxRange = 8.0f))
        assertTrue(ProximityLockTrigger.isNearDistance(distanceCm = 0.0f, maxRange = 8.0f))
        assertFalse(ProximityLockTrigger.isNearDistance(distanceCm = 8.0f, maxRange = 8.0f))
        assertTrue(ProximityLockTrigger.isNearDistance(distanceCm = 0.0f, maxRange = 5.0f))
        assertFalse(ProximityLockTrigger.isNearDistance(distanceCm = 5.0f, maxRange = 5.0f))

        val samsungSensorProvider = FakeSensorProvider(
            maxRanges = mapOf(Sensor.TYPE_PROXIMITY to 8.0f)
        )
        val invoker = MainThreadCommandInvoker(MainThreadPoster { it() }, lockDebounceMs = 0L)

        // 1. Interrupt mode with 5.0 / 8.0 NEAR reading
        val irqLatch = CountDownLatch(1)
        val irqCmd = LockScreenCommand(
            source = LockTriggerSource.PROXIMITY_SENSOR,
            onSessionLock = { irqLatch.countDown() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )
        val irqTrigger = ProximityLockTrigger(
            sensorProvider = samsungSensorProvider,
            lockCommand = irqCmd,
            commandInvoker = invoker,
            initialMode = TriggerExecutionMode.INTERRUPT_DRIVEN,
            armingDelayMs = 0L,
            minCooldownMs = 0L
        )
        irqTrigger.start()
        val deadline1 = System.currentTimeMillis() + 1000L
        while (samsungSensorProvider.listenerCount(Sensor.TYPE_PROXIMITY) == 0 && System.currentTimeMillis() < deadline1) {
            Thread.sleep(10)
        }
        samsungSensorProvider.emit(Sensor.TYPE_PROXIMITY, floatArrayOf(8.0f))
        samsungSensorProvider.emit(Sensor.TYPE_PROXIMITY, floatArrayOf(5.0f))
        assertTrue("Interrupt mode must trigger on 5.0cm NEAR for 8.0cm range sensor", irqLatch.await(2, TimeUnit.SECONDS))
        irqTrigger.stop()

        // 2. Polling mode catching a brief NEAR -> FAR pulse between poll intervals
        val pollLatch = CountDownLatch(1)
        val pollCmd = LockScreenCommand(
            source = LockTriggerSource.PROXIMITY_SENSOR,
            onSessionLock = { pollLatch.countDown() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )
        val pollTrigger = ProximityLockTrigger(
            sensorProvider = samsungSensorProvider,
            lockCommand = pollCmd,
            commandInvoker = invoker,
            initialMode = TriggerExecutionMode.POLLING,
            initialPollIntervalMs = 80L,
            armingDelayMs = 0L,
            minCooldownMs = 0L
        )
        pollTrigger.start()
        val deadline2 = System.currentTimeMillis() + 1000L
        while (samsungSensorProvider.listenerCount(Sensor.TYPE_PROXIMITY) == 0 && System.currentTimeMillis() < deadline2) {
            Thread.sleep(10)
        }
        samsungSensorProvider.emit(Sensor.TYPE_PROXIMITY, floatArrayOf(8.0f))
        samsungSensorProvider.emit(Sensor.TYPE_PROXIMITY, floatArrayOf(5.0f))
        samsungSensorProvider.emit(Sensor.TYPE_PROXIMITY, floatArrayOf(8.0f))
        assertTrue("Polling mode must catch brief 5.0cm NEAR pulse", pollLatch.await(2, TimeUnit.SECONDS))
        pollTrigger.stop()
    }
}
