package com.example.securevault

import com.example.securevault.biometrics.BiometricMethod
import com.example.securevault.command.*
import com.example.securevault.data.dao.SettingsDao
import com.example.securevault.data.entity.SettingsEntity
import com.example.securevault.data.repository.DefaultSettingsRepository
import com.example.securevault.model.AppSettings
import com.example.securevault.triggers.TriggerExecutionMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class FakeSettingsDao : SettingsDao {
    private val state = MutableStateFlow<SettingsEntity?>(null)

    override fun getSettingsFlow(): Flow<SettingsEntity?> = state.asStateFlow()

    override suspend fun getSettings(): SettingsEntity? = state.value

    override suspend fun upsertSettings(settings: SettingsEntity) {
        state.value = settings
    }
}

class CommandAndLockTest {

    @Test
    fun lockScreenCommandExecutesSessionHapticAndDeviceLockInOrder() {
        val events = mutableListOf<String>()
        val command = LockScreenCommand(
            source = LockTriggerSource.MANUAL_BUTTON,
            onSessionLock = { src -> events.add("session:$src") },
            onHapticFeedback = { events.add("haptic") },
            onDeviceScreenOff = {
                events.add("device_off")
                ScreenLockOutcome.HARDWARE_SCREEN_OFF
            }
        )

        val result = command.execute()

        assertTrue(result is CommandResult.Success)
        assertEquals(listOf("session:MANUAL_BUTTON", "haptic", "device_off"), events)
    }

    @Test
    fun lockScreenCommandCapturesFailuresGracefully() {
        val command = LockScreenCommand(
            source = LockTriggerSource.PROXIMITY_SENSOR,
            onSessionLock = { throw IllegalStateException("Simulated lock failure") },
            onDeviceScreenOff = { ScreenLockOutcome.APP_LOCK_ONLY_ADMIN_MISSING }
        )

        val result = command.execute()

        assertTrue(result is CommandResult.Failure)
        assertTrue((result as CommandResult.Failure).reason.contains("Simulated lock failure"))
    }

    @Test
    fun mainThreadCommandInvokerMarshalsAndDebouncesLockBursts() {
        var nowMs = 10_000L
        var postedCount = 0
        val invoker = MainThreadCommandInvoker(
            mainThreadPoster = MainThreadPoster { action ->
                postedCount++
                action()
            },
            lockDebounceMs = 1000L,
            clockMs = { nowMs }
        )

        val lockExecutions = AtomicInteger(0)
        val proxLock = LockScreenCommand(
            source = LockTriggerSource.PROXIMITY_SENSOR,
            onSessionLock = { lockExecutions.incrementAndGet() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )
        val faceDownLock = LockScreenCommand(
            source = LockTriggerSource.FACE_DOWN_SENSOR,
            onSessionLock = { lockExecutions.incrementAndGet() },
            onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
        )

        val results = mutableListOf<CommandResult>()
        invoker.dispatch(proxLock) { results.add(it) }
        // 200 ms later: simultaneous sensor lock must be debounced
        nowMs += 200L
        invoker.dispatch(faceDownLock) { results.add(it) }

        assertEquals(1, lockExecutions.get())
        assertEquals(1, postedCount)
        assertTrue(results[0] is CommandResult.Success)
        assertTrue(results[1] is CommandResult.Ignored)

        // After debounce window passes, next lock succeeds
        nowMs += 900L
        invoker.dispatch(faceDownLock) { results.add(it) }
        assertEquals(2, lockExecutions.get())
        assertTrue(results[2] is CommandResult.Success)

        // Explicit reset allows immediate re-lock
        invoker.resetLockDebounce()
        invoker.dispatch(proxLock) { results.add(it) }
        assertEquals(3, lockExecutions.get())
    }

    @Test
    fun mainThreadCommandInvokerIsThreadSafeUnderConcurrentTriggers() {
        val invoker = MainThreadCommandInvoker(
            mainThreadPoster = MainThreadPoster { it() },
            lockDebounceMs = 5000L,
            clockMs = { 50_000L }
        )
        val executions = AtomicInteger(0)
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(8)

        val threads = (1..8).map {
            Thread {
                startGate.await()
                invoker.dispatch(
                    LockScreenCommand(
                        source = LockTriggerSource.FACE_DOWN_SENSOR,
                        onSessionLock = { executions.incrementAndGet() },
                        onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF }
                    )
                )
                doneGate.countDown()
            }.apply { start() }
        }

        startGate.countDown()
        assertTrue(doneGate.await(5, TimeUnit.SECONDS))
        threads.forEach { it.join() }

        assertEquals("Only one concurrent lock burst should execute", 1, executions.get())
    }

    @Test
    fun nonLockCommandsAreNotDebounced() {
        val invoker = MainThreadCommandInvoker(
            mainThreadPoster = MainThreadPoster { it() },
            lockDebounceMs = 10_000L,
            clockMs = { 1000L }
        )
        var resumed = false
        var cleared = false
        var authPassword = ""
        var bioCalled = false
        var settingUpdated = false
        var toggledTrigger = ""

        val r1 = mutableListOf<CommandResult>()
        invoker.dispatch(ResumeAfterLockCommand { resumed = true; true }) { r1.add(it) }
        invoker.dispatch(ResumeAfterLockCommand { false }) { r1.add(it) }
        invoker.dispatch(ClearSensitiveInputsCommand { cleared = true }) { r1.add(it) }
        invoker.dispatch(AuthenticateWithPasswordCommand("pw123") { authPassword = it }) { r1.add(it) }
        invoker.dispatch(AuthenticateWithBiometricsCommand { bioCalled = true }) { r1.add(it) }
        invoker.dispatch(UpdateSettingCommand("haptics") { settingUpdated = true }) { r1.add(it) }
        invoker.dispatch(ToggleTriggerCommand("proximity", true) { id, en -> toggledTrigger = "$id:$en" }) { r1.add(it) }

        assertTrue(resumed)
        assertTrue(cleared)
        assertEquals("pw123", authPassword)
        assertTrue(bioCalled)
        assertTrue(settingUpdated)
        assertEquals("proximity:true", toggledTrigger)
        assertTrue(r1[0] is CommandResult.Success)
        assertTrue(r1[1] is CommandResult.Ignored)
        assertTrue(r1.drop(2).all { it is CommandResult.Success })
    }

    @Test
    fun defaultSettingsRepositoryPersistsAndClampsValues() = runBlocking {
        val dao = FakeSettingsDao()
        val repo = DefaultSettingsRepository(dao)

        // Default values before any write
        val initial = repo.getSettings()
        assertFalse(initial.biometricSetupCompleted)
        assertTrue(initial.requireSignInOnScreenLock)
        assertEquals(TriggerExecutionMode.INTERRUPT_DRIVEN, initial.proximityExecutionMode)
        assertEquals(BiometricMethod.NONE, initial.preferredBiometricMethod)

        // Update with out-of-range values to verify safe clamping
        val updated = repo.updateSettings {
            it.copy(
                biometricSetupCompleted = true,
                biometricEnabled = true,
                preferredBiometricMethod = BiometricMethod.FINGERPRINT,
                proximityTriggerEnabled = true,
                proximityExecutionMode = TriggerExecutionMode.POLLING,
                proximityPollIntervalMs = 10L, // clamped to 50
                faceDownTriggerEnabled = true,
                faceDownFlipAngleDeg = 300f, // clamped to 170
                lowBatteryThresholdPct = 90 // clamped to 50
            )
        }

        val reloaded = repo.getSettingsFlow().first()
        assertEquals(true, reloaded.biometricSetupCompleted)
        assertEquals(BiometricMethod.FINGERPRINT, reloaded.preferredBiometricMethod)
        assertEquals(TriggerExecutionMode.POLLING, reloaded.proximityExecutionMode)
        assertEquals(50L, reloaded.proximityPollIntervalMs)
        assertEquals(170f, reloaded.faceDownFlipAngleDeg, 0.01f)
        assertEquals(50, reloaded.lowBatteryThresholdPct)
        assertEquals(updated.biometricEnabled, reloaded.biometricEnabled)
    }

    @Test
    fun settingsEntityHandlesUnknownEnumNamesGracefully() {
        val corruptEntity = SettingsEntity(
            preferredBiometricMethod = "UNKNOWN_SENSOR",
            proximityExecutionMode = "LEGACY_MODE",
            faceDownExecutionMode = "INVALID"
        )
        val domain = corruptEntity.toDomain()
        assertEquals(BiometricMethod.NONE, domain.preferredBiometricMethod)
        assertEquals(TriggerExecutionMode.INTERRUPT_DRIVEN, domain.proximityExecutionMode)
        assertEquals(TriggerExecutionMode.INTERRUPT_DRIVEN, domain.faceDownExecutionMode)
    }
}
