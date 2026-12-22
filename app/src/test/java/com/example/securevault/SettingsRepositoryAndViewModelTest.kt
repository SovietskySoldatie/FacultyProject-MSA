package com.example.securevault

import android.app.Application
import com.example.securevault.biometrics.BiometricAuthResult
import com.example.securevault.biometrics.BiometricMethod
import com.example.securevault.command.LockScreenCommand
import com.example.securevault.command.LockTriggerSource
import com.example.securevault.command.MainThreadCommandInvoker
import com.example.securevault.command.MainThreadPoster
import com.example.securevault.command.ScreenLockOutcome
import com.example.securevault.command.ToggleTriggerCommand
import com.example.securevault.command.UpdateSettingCommand
import com.example.securevault.data.dao.SettingsDao
import com.example.securevault.data.db.AppDatabase
import com.example.securevault.data.entity.SettingsEntity
import com.example.securevault.data.repository.DefaultSettingsRepository
import com.example.securevault.data.repository.DefaultVaultRepository
import com.example.securevault.lock.SessionLockManager
import com.example.securevault.triggers.ScreenLockTriggerOrchestrator
import com.example.securevault.triggers.ScreenLockTriggerRegistry
import com.example.securevault.triggers.TriggerExecutionMode
import com.example.securevault.triggers.battery.BatteryPolicyGuard
import com.example.securevault.triggers.sensor.FaceDownLockTrigger
import com.example.securevault.triggers.sensor.ProximityLockTrigger
import com.example.securevault.viewmodel.AppScreen
import com.example.securevault.viewmodel.VaultViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsRepositoryAndViewModelTest {

    private val testDispatcher: TestDispatcher = StandardTestDispatcher()
    private lateinit var fakeAuthDao: FakeAuthDao
    private lateinit var fakeNoteDao: FakeNoteDao
    private lateinit var fakeSettingsDao: FakeSettingsDao
    private lateinit var repository: DefaultVaultRepository
    private lateinit var settingsRepository: DefaultSettingsRepository
    private lateinit var viewModel: VaultViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeAuthDao = FakeAuthDao()
        fakeNoteDao = FakeNoteDao()
        fakeSettingsDao = FakeSettingsDao()
        repository = DefaultVaultRepository(fakeAuthDao, fakeNoteDao)
        settingsRepository = DefaultSettingsRepository(fakeSettingsDao)
        viewModel = VaultViewModel(Application(), repository, settingsRepository, SessionLockManager())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun settingsAccessIsStrictlyBlockedBeforeGlobalLogin() = runTest(testDispatcher) {
        repository.setPassword("master")
        advanceUntilIdle()

        assertFalse(viewModel.isGloballyAuthenticated.value)

        // Attempt direct openSettings() before login -> redirected to LOGIN
        viewModel.openSettings()
        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)
        assertNotNull(viewModel.loginError.value)

        // Attempt navigateTo(SETTINGS) before login -> redirected to LOGIN
        viewModel.navigateTo(AppScreen.SETTINGS)
        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)
    }

    @Test
    fun settingsAccessibleAfterGlobalLoginAndBlockedAgainAfterExit() = runTest(testDispatcher) {
        repository.setPassword("master")
        advanceUntilIdle()

        // Global password login -> MAIN -> openSettings() allowed
        viewModel.navigateTo(AppScreen.LOGIN)
        viewModel.login("master")
        advanceUntilIdle()
        assertEquals(AppScreen.MAIN, viewModel.currentScreen.value)
        assertTrue(viewModel.isGloballyAuthenticated.value)

        viewModel.openSettings()
        assertEquals(AppScreen.SETTINGS, viewModel.currentScreen.value)

        // Return to MAIN, then Exit to APP_INTRODUCTION -> global auth revoked
        viewModel.navigateTo(AppScreen.MAIN)
        viewModel.navigateTo(AppScreen.APP_INTRODUCTION)
        assertFalse(viewModel.isGloballyAuthenticated.value)

        // Settings blocked again until re-login
        viewModel.openSettings()
        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)

        // Global biometric login also grants Settings access
        viewModel.handleGlobalBiometricResult(BiometricAuthResult.Success)
        assertEquals(AppScreen.MAIN, viewModel.currentScreen.value)
        viewModel.openSettings()
        assertEquals(AppScreen.SETTINGS, viewModel.currentScreen.value)
    }

    @Test
    fun settingsUpdatesPersistAndReconfigureTriggerOrchestratorLive() = runTest(testDispatcher) {
        val sensorProvider = FakeSensorProvider()
        val batteryGuard = BatteryPolicyGuard(FakeBatteryStateProvider(batteryPct = 85))
        val invoker = MainThreadCommandInvoker(MainThreadPoster { it() })
        val dummyCmd = LockScreenCommand(LockTriggerSource.CUSTOM, {}, onDeviceScreenOff = { ScreenLockOutcome.HARDWARE_SCREEN_OFF })

        val proxTrigger = ProximityLockTrigger(sensorProvider, dummyCmd, invoker)
        val faceTrigger = FaceDownLockTrigger(sensorProvider, batteryGuard, dummyCmd, invoker)
        val orchestrator = ScreenLockTriggerOrchestrator(
            ScreenLockTriggerRegistry(listOf(proxTrigger, faceTrigger)),
            batteryGuard
        )

        orchestrator.onAppStartOrScreenOn(viewModel.settings.value)
        assertFalse(proxTrigger.isRunning())
        assertFalse(faceTrigger.isRunning())

        // Enable proximity trigger via ToggleTriggerCommand
        ToggleTriggerCommand(ProximityLockTrigger.ID, true) { _, enabled ->
            viewModel.updateSettings { it.copy(proximityTriggerEnabled = enabled) }
        }.execute()
        advanceUntilIdle()

        orchestrator.onSettingsChanged(viewModel.settings.value)
        assertTrue(viewModel.settings.value.proximityTriggerEnabled)
        assertTrue("Proximity trigger must start live", proxTrigger.isRunning())
        assertEquals(TriggerExecutionMode.INTERRUPT_DRIVEN, proxTrigger.executionMode)

        // Switch proximity mode to POLLING via UpdateSettingCommand
        UpdateSettingCommand("proximity_execution_mode") {
            viewModel.updateSettings {
                it.copy(
                    proximityExecutionMode = TriggerExecutionMode.POLLING,
                    proximityPollIntervalMs = 150L,
                    biometricEnabled = true,
                    preferredBiometricMethod = BiometricMethod.FINGERPRINT
                )
            }
        }.execute()
        advanceUntilIdle()

        orchestrator.onSettingsChanged(viewModel.settings.value)
        assertTrue(proxTrigger.isRunning())
        assertEquals(TriggerExecutionMode.POLLING, proxTrigger.executionMode)
        assertEquals(150L, viewModel.settings.value.proximityPollIntervalMs)
        assertEquals(BiometricMethod.FINGERPRINT, viewModel.settings.value.preferredBiometricMethod)

        // Disable proximity trigger -> stops live
        ToggleTriggerCommand(ProximityLockTrigger.ID, false) { _, enabled ->
            viewModel.updateSettings { it.copy(proximityTriggerEnabled = enabled) }
        }.execute()
        advanceUntilIdle()

        orchestrator.onSettingsChanged(viewModel.settings.value)
        assertFalse(proxTrigger.isRunning())

        orchestrator.onScreenOffOrBackground()
    }

    @Test
    fun roomMigration1To2HasExpectedVersions() {
        assertEquals(1, AppDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, AppDatabase.MIGRATION_1_2.endVersion)
    }

    @Test
    fun concurrentSettingsUpdatesPreserveAllMutationsWithoutLostUpdates() = runTest(testDispatcher) {
        val slowDao = object : SettingsDao {
            private val state = MutableStateFlow<SettingsEntity?>(null)
            override fun getSettingsFlow(): Flow<SettingsEntity?> = state.asStateFlow()
            override suspend fun getSettings(): SettingsEntity? {
                delay(15)
                return state.value
            }
            override suspend fun upsertSettings(settings: SettingsEntity) {
                delay(15)
                state.value = settings
            }
        }
        val repo = DefaultSettingsRepository(slowDao)

        val jobs = listOf(
            async { repo.updateSettings { it.copy(proximityTriggerEnabled = true) } },
            async { repo.updateSettings { it.copy(faceDownTriggerEnabled = true) } },
            async { repo.updateSettings { it.copy(biometricEnabled = true, preferredBiometricMethod = BiometricMethod.FACE) } },
            async { repo.updateSettings { it.copy(lowBatteryThresholdPct = 35) } }
        )
        jobs.awaitAll()

        val finalSettings = repo.getSettings()
        assertTrue(finalSettings.proximityTriggerEnabled)
        assertTrue(finalSettings.faceDownTriggerEnabled)
        assertTrue(finalSettings.biometricEnabled)
        assertEquals(BiometricMethod.FACE, finalSettings.preferredBiometricMethod)
        assertEquals(35, finalSettings.lowBatteryThresholdPct)
    }
}
