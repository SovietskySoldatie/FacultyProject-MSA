package com.example.securevault

import android.app.Application
import androidx.biometric.BiometricManager
import com.example.securevault.biometrics.AndroidBiometricAuthService
import com.example.securevault.biometrics.AndroidBiometricCapabilityDetector
import com.example.securevault.biometrics.BiometricAuthResult
import com.example.securevault.biometrics.BiometricMethod
import com.example.securevault.command.LockTriggerSource
import com.example.securevault.data.repository.DefaultVaultRepository
import com.example.securevault.data.repository.InMemorySettingsRepository
import com.example.securevault.lock.SessionLockManager
import com.example.securevault.model.AppSettings
import com.example.securevault.model.PrivateNote
import com.example.securevault.model.PublicNote
import com.example.securevault.viewmodel.AppScreen
import com.example.securevault.viewmodel.VaultViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class BiometricDetectorAndAuthTest {

    private val testDispatcher: TestDispatcher = StandardTestDispatcher()
    private lateinit var fakeAuthDao: FakeAuthDao
    private lateinit var fakeNoteDao: FakeNoteDao
    private lateinit var repository: DefaultVaultRepository
    private lateinit var settingsRepository: InMemorySettingsRepository
    private lateinit var viewModel: VaultViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeAuthDao = FakeAuthDao()
        fakeNoteDao = FakeNoteDao()
        repository = DefaultVaultRepository(fakeAuthDao, fakeNoteDao)
        settingsRepository = InMemorySettingsRepository(AppSettings())
        viewModel = VaultViewModel(Application(), repository, settingsRepository, SessionLockManager())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun detectorMapsConcreteHardwareAndEnrollmentStates() {
        val allReport = AndroidBiometricCapabilityDetector.buildDetectionReport(
            strongStatus = BiometricManager.BIOMETRIC_SUCCESS,
            weakStatus = BiometricManager.BIOMETRIC_SUCCESS,
            hasFingerprintFeature = true,
            hasFaceFeature = true,
            hasIrisFeature = true
        )
        assertEquals(3, allReport.availableMethods.size)
        assertTrue(allReport.hasEnrolledBiometrics)
        assertTrue(allReport.availableMethods.all { it.isEnrolled })
        assertEquals(
            listOf(BiometricMethod.FINGERPRINT, BiometricMethod.FACE, BiometricMethod.IRIS),
            allReport.availableMethods.map { it.method }
        )

        val unenrolledReport = AndroidBiometricCapabilityDetector.buildDetectionReport(
            strongStatus = BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            weakStatus = BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            hasFingerprintFeature = true,
            hasFaceFeature = false,
            hasIrisFeature = false
        )
        assertEquals(1, unenrolledReport.availableMethods.size)
        assertFalse(unenrolledReport.hasEnrolledBiometrics)
        assertTrue(unenrolledReport.hasAnyBiometricHardware)
        assertFalse(unenrolledReport.availableMethods[0].isEnrolled)

        val genericFallback = AndroidBiometricCapabilityDetector.buildDetectionReport(
            strongStatus = BiometricManager.BIOMETRIC_SUCCESS,
            weakStatus = BiometricManager.BIOMETRIC_SUCCESS,
            hasFingerprintFeature = false,
            hasFaceFeature = false,
            hasIrisFeature = false
        )
        assertEquals(listOf(BiometricMethod.DEVICE_BIOMETRIC_STRONG), genericFallback.availableMethods.map { it.method })

        val noneReport = AndroidBiometricCapabilityDetector.buildDetectionReport(
            strongStatus = BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            weakStatus = BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            hasFingerprintFeature = false,
            hasFaceFeature = false,
            hasIrisFeature = false
        )
        assertFalse(noneReport.hasAnyBiometricHardware)
        assertTrue(noneReport.availableMethods.isEmpty())
    }

    @Test
    fun firstStartupShowsBiometricSetupOnlyOnceAndPersistsChoice() = runTest(testDispatcher) {
        val report = AndroidBiometricCapabilityDetector.buildDetectionReport(
            strongStatus = BiometricManager.BIOMETRIC_SUCCESS,
            weakStatus = BiometricManager.BIOMETRIC_SUCCESS,
            hasFingerprintFeature = true,
            hasFaceFeature = true,
            hasIrisFeature = false
        )

        // First start-up -> routes to BIOMETRIC_SETUP
        viewModel.evaluateStartupBiometrics(report)
        advanceUntilIdle()
        assertEquals(AppScreen.BIOMETRIC_SETUP, viewModel.currentScreen.value)

        // User chooses Fingerprint
        viewModel.completeBiometricSetup(BiometricMethod.FINGERPRINT)
        advanceUntilIdle()
        assertEquals(AppScreen.APP_INTRODUCTION, viewModel.currentScreen.value)
        val saved = settingsRepository.getSettings()
        assertTrue(saved.biometricSetupCompleted)
        assertTrue(saved.biometricEnabled)
        assertEquals(BiometricMethod.FINGERPRINT, saved.preferredBiometricMethod)

        // Second start-up -> MUST NOT show BIOMETRIC_SETUP again
        val secondVm = VaultViewModel(Application(), repository, settingsRepository, SessionLockManager())
        secondVm.evaluateStartupBiometrics(report)
        advanceUntilIdle()
        assertEquals(AppScreen.APP_INTRODUCTION, secondVm.currentScreen.value)
    }

    @Test
    fun firstStartupWithoutBiometricHardwareSkipsSetupAutomatically() = runTest(testDispatcher) {
        val noHwReport = AndroidBiometricCapabilityDetector.buildDetectionReport(
            strongStatus = BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            weakStatus = BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            hasFingerprintFeature = false,
            hasFaceFeature = false,
            hasIrisFeature = false
        )

        viewModel.evaluateStartupBiometrics(noHwReport)
        advanceUntilIdle()

        assertEquals(AppScreen.APP_INTRODUCTION, viewModel.currentScreen.value)
        val saved = settingsRepository.getSettings()
        assertTrue(saved.biometricSetupCompleted)
        assertFalse(saved.biometricEnabled)
        assertEquals(BiometricMethod.NONE, saved.preferredBiometricMethod)
    }

    @Test
    fun biometricLoginSuccessAuthenticatesAndResumesAfterScreenLock() = runTest(testDispatcher) {
        repository.setPassword("master")
        val note = PublicNote(title = "Bio Note", content = "Original")
        repository.insertNote(note)
        advanceUntilIdle()

        // Normal biometric login -> MAIN
        viewModel.navigateTo(AppScreen.LOGIN)
        viewModel.handleGlobalBiometricResult(BiometricAuthResult.Success)
        assertEquals(AppScreen.MAIN, viewModel.currentScreen.value)
        assertTrue(viewModel.isGloballyAuthenticated.value)

        // Lock while editing note -> wake -> unlock via OS Biometric API -> resumes NOTE_EDIT with draft
        viewModel.accessNote(note)
        viewModel.openNoteEdit(note)
        viewModel.updateEditDraft("Edited Before Lock", "Keep This")
        viewModel.onScreenLocked(LockTriggerSource.PROXIMITY_SENSOR)
        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)

        viewModel.handleGlobalBiometricResult(BiometricAuthResult.Success)
        assertEquals(AppScreen.NOTE_EDIT, viewModel.currentScreen.value)
        assertEquals("Edited Before Lock", viewModel.editDraftTitle.value)
        assertEquals("Keep This", viewModel.editDraftContent.value)
    }

    @Test
    fun biometricErrorsAndCancelPreservePasswordFallback() = runTest(testDispatcher) {
        repository.setPassword("master")
        advanceUntilIdle()

        viewModel.navigateTo(AppScreen.LOGIN)
        var errorFeedbackCount = 0

        viewModel.handleGlobalBiometricResult(BiometricAuthResult.Failed) { errorFeedbackCount++ }
        assertEquals(1, errorFeedbackCount)
        assertNotNull(viewModel.loginError.value)
        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)

        viewModel.handleGlobalBiometricResult(BiometricAuthResult.Error(7, "Too many attempts")) { errorFeedbackCount++ }
        assertEquals(2, errorFeedbackCount)
        assertTrue(viewModel.loginError.value!!.contains("Too many attempts"))

        viewModel.handleGlobalBiometricResult(BiometricAuthResult.Cancelled) { errorFeedbackCount++ }
        assertEquals(2, errorFeedbackCount)

        // Password fallback still works cleanly
        viewModel.login("master")
        advanceUntilIdle()
        assertEquals(AppScreen.MAIN, viewModel.currentScreen.value)
    }

    @Test
    fun biometricNoteUnlockOpensPrivateNote() = runTest(testDispatcher) {
        val priv = PrivateNote(id = 9L, title = "Vault Entry", content = "Classified", password = "pw")
        viewModel.accessNote(priv)
        assertEquals(AppScreen.NOTE_LOGIN, viewModel.currentScreen.value)

        viewModel.handleNoteBiometricResult(BiometricAuthResult.Success)
        assertEquals(AppScreen.NOTE_MAIN, viewModel.currentScreen.value)
    }

    @Test
    fun authenticatorStrengthMappingMatchesBiometricMethod() {
        assertEquals(
            BiometricManager.Authenticators.BIOMETRIC_STRONG,
            AndroidBiometricAuthService.resolveAllowedAuthenticators(BiometricMethod.FINGERPRINT)
        )
        assertEquals(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK,
            AndroidBiometricAuthService.resolveAllowedAuthenticators(BiometricMethod.FACE)
        )
    }

    @Test
    fun mixedStrongUnenrolledAndWeakEnrolledMapsPerModalityAndRefreshesWithoutRerouting() = runTest(testDispatcher) {
        val mixedReport = AndroidBiometricCapabilityDetector.buildDetectionReport(
            strongStatus = BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            weakStatus = BiometricManager.BIOMETRIC_SUCCESS,
            hasFingerprintFeature = true,
            hasFaceFeature = true,
            hasIrisFeature = false
        )

        val fpInfo = mixedReport.availableMethods.first { it.method == BiometricMethod.FINGERPRINT }
        val faceInfo = mixedReport.availableMethods.first { it.method == BiometricMethod.FACE }
        assertFalse("Strong fingerprint must not be reported enrolled when strongStatus is NONE_ENROLLED", fpInfo.isEnrolled)
        assertTrue("Weak face recognition should be reported enrolled", faceInfo.isEnrolled)
        assertFalse(mixedReport.isMethodEnrolled(BiometricMethod.FINGERPRINT))
        assertTrue(mixedReport.isMethodEnrolled(BiometricMethod.FACE))

        // First startup routes to setup, user completes setup
        viewModel.evaluateStartupBiometrics(mixedReport)
        advanceUntilIdle()
        assertEquals(AppScreen.BIOMETRIC_SETUP, viewModel.currentScreen.value)

        viewModel.completeBiometricSetup(BiometricMethod.FINGERPRINT)
        advanceUntilIdle()
        assertEquals(AppScreen.APP_INTRODUCTION, viewModel.currentScreen.value)

        // User enrolls fingerprint in OS settings and returns -> refresh updates capability without re-showing setup
        val enrolledReport = AndroidBiometricCapabilityDetector.buildDetectionReport(
            strongStatus = BiometricManager.BIOMETRIC_SUCCESS,
            weakStatus = BiometricManager.BIOMETRIC_SUCCESS,
            hasFingerprintFeature = true,
            hasFaceFeature = true,
            hasIrisFeature = false
        )
        viewModel.refreshBiometricCapabilities(enrolledReport)
        assertEquals(AppScreen.APP_INTRODUCTION, viewModel.currentScreen.value)
        assertTrue(viewModel.biometricDetectionReport.value!!.isMethodEnrolled(BiometricMethod.FINGERPRINT))
    }
}
