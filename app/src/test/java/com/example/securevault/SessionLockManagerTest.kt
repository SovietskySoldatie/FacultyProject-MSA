package com.example.securevault

import android.app.Application
import com.example.securevault.command.LockTriggerSource
import com.example.securevault.data.repository.DefaultVaultRepository
import com.example.securevault.data.repository.InMemorySettingsRepository
import com.example.securevault.lock.LoginMode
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
class SessionLockManagerTest {

    private val testDispatcher: TestDispatcher = StandardTestDispatcher()
    private lateinit var fakeAuthDao: FakeAuthDao
    private lateinit var fakeNoteDao: FakeNoteDao
    private lateinit var repository: DefaultVaultRepository
    private lateinit var settingsRepository: InMemorySettingsRepository
    private lateinit var sessionLockManager: SessionLockManager
    private lateinit var viewModel: VaultViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeAuthDao = FakeAuthDao()
        fakeNoteDao = FakeNoteDao()
        repository = DefaultVaultRepository(fakeAuthDao, fakeNoteDao)
        settingsRepository = InMemorySettingsRepository(AppSettings(requireSignInOnScreenLock = true))
        sessionLockManager = SessionLockManager()
        viewModel = VaultViewModel(Application(), repository, settingsRepository, sessionLockManager)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun lockOnGlobalLoginRestartsLoginCleanlyAndGoesToMainAfterAuth() = runTest(testDispatcher) {
        repository.setPassword("master")
        advanceUntilIdle()

        viewModel.navigateTo(AppScreen.LOGIN)
        viewModel.login("wrong")
        advanceUntilIdle()
        assertNotNull(viewModel.loginError.value)
        val epochBefore = viewModel.lockEpoch.value

        // Trigger lock while already on global LoginScreen
        viewModel.onScreenLocked(LockTriggerSource.MANUAL_BUTTON)

        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)
        assertEquals(LoginMode.NORMAL, viewModel.loginMode.value)
        assertNull(viewModel.pendingResumeScreen.value)
        assertNull("Error message must clear when global login restarts", viewModel.loginError.value)
        assertEquals(epochBefore + 1, viewModel.lockEpoch.value)

        // Signing in proceeds to MAIN
        viewModel.login("master")
        advanceUntilIdle()
        assertEquals(AppScreen.MAIN, viewModel.currentScreen.value)
        assertTrue(viewModel.isGloballyAuthenticated.value)
    }

    @Test
    fun lockWhenNoMasterPasswordSetClearsInputsWithoutForcingLogin() = runTest(testDispatcher) {
        advanceUntilIdle()
        assertFalse(viewModel.isPasswordSet.value)

        viewModel.navigateTo(AppScreen.SET_PASSWORD)
        val epochBefore = viewModel.lockEpoch.value

        viewModel.onScreenLocked(LockTriggerSource.OS_SCREEN_OFF)

        assertEquals(AppScreen.SET_PASSWORD, viewModel.currentScreen.value)
        assertEquals(epochBefore + 1, viewModel.lockEpoch.value)
        assertNull(viewModel.pendingResumeScreen.value)
    }

    @Test
    fun lockOnNoteEditPreservesUnsavedDraftsAndResumesExactScreen() = runTest(testDispatcher) {
        repository.setPassword("master")
        val note = PublicNote(title = "Original", content = "Old body")
        repository.insertNote(note)
        advanceUntilIdle()

        viewModel.navigateTo(AppScreen.LOGIN)
        viewModel.login("master")
        advanceUntilIdle()

        viewModel.accessNote(note)
        viewModel.openNoteEdit(note)
        viewModel.updateEditDraft("Unsaved Title", "Unsaved Body Text")

        // App-triggered lock + subsequent OS ACTION_SCREEN_OFF broadcast
        viewModel.onScreenLocked(LockTriggerSource.PROXIMITY_SENSOR)
        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)
        assertEquals(LoginMode.REAUTH_RESUME, viewModel.loginMode.value)
        assertEquals(AppScreen.NOTE_EDIT, viewModel.pendingResumeScreen.value)
        assertFalse(viewModel.isGloballyAuthenticated.value)

        val epochAfterAppLock = viewModel.lockEpoch.value
        viewModel.onScreenLocked(LockTriggerSource.OS_SCREEN_OFF)
        // Double-lock keeps pending resume screen intact while restarting LOGIN box
        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)
        assertEquals(LoginMode.REAUTH_RESUME, viewModel.loginMode.value)
        assertEquals(AppScreen.NOTE_EDIT, viewModel.pendingResumeScreen.value)
        assertEquals(epochAfterAppLock + 1, viewModel.lockEpoch.value)

        // User re-authenticates -> resumes NOTE_EDIT with unsaved draft intact
        viewModel.login("master")
        advanceUntilIdle()

        assertEquals(AppScreen.NOTE_EDIT, viewModel.currentScreen.value)
        assertTrue(viewModel.isGloballyAuthenticated.value)
        assertEquals("Unsaved Title", viewModel.editDraftTitle.value)
        assertEquals("Unsaved Body Text", viewModel.editDraftContent.value)
        assertEquals(note, viewModel.activeNote.value)
    }

    @Test
    fun lockOnNoteCreationPreservesUnsavedCreationDrafts() = runTest(testDispatcher) {
        repository.setPassword("master")
        advanceUntilIdle()

        viewModel.openNoteCreation()
        viewModel.updateCreationDraft("New Secret", "Draft body")
        viewModel.openPrivacyFromCreation("New Secret", "Draft body")
        viewModel.savePrivacy("notePw")
        assertEquals(AppScreen.NOTE_CREATION, viewModel.currentScreen.value)

        viewModel.onScreenLocked(LockTriggerSource.FACE_DOWN_SENSOR)
        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)

        viewModel.login("master")
        advanceUntilIdle()

        assertEquals(AppScreen.NOTE_CREATION, viewModel.currentScreen.value)
        assertEquals("New Secret", viewModel.creationDraftTitle.value)
        assertEquals("Draft body", viewModel.creationDraftContent.value)
        assertEquals("notePw", viewModel.creationDraftPassword.value)
    }

    @Test
    fun lockOnSignInScreensResumesScreenWithClearedPasswordEpoch() = runTest(testDispatcher) {
        repository.setPassword("master")
        val privNote = PrivateNote(id = 7L, title = "Secret", content = "Hidden", password = "npw")
        advanceUntilIdle()

        val signInScreens = listOf(
            AppScreen.RESET_PASSWORD,
            AppScreen.SET_PASSWORD,
            AppScreen.NOTE_LOGIN,
            AppScreen.NOTE_PRIVACY
        )

        for (screen in signInScreens) {
            if (screen == AppScreen.NOTE_LOGIN) {
                viewModel.accessNote(privNote)
            } else if (screen == AppScreen.NOTE_PRIVACY) {
                viewModel.openPrivacyFromMain(privNote)
                assertFalse(viewModel.notePrivacyPasswordClearedByLock.value)
            } else {
                viewModel.navigateTo(screen)
            }

            val epochBefore = viewModel.lockEpoch.value
            viewModel.onScreenLocked(LockTriggerSource.MANUAL_BUTTON)

            assertEquals("Should redirect to LOGIN from $screen", AppScreen.LOGIN, viewModel.currentScreen.value)
            assertEquals(epochBefore + 1, viewModel.lockEpoch.value)
            if (screen == AppScreen.NOTE_PRIVACY) {
                assertTrue("NotePrivacyScreen password box must be flagged cleared", viewModel.notePrivacyPasswordClearedByLock.value)
            }

            viewModel.login("master")
            advanceUntilIdle()
            assertEquals("Should resume $screen after global login", screen, viewModel.currentScreen.value)
        }
    }

    @Test
    fun lockAndResumeMatrixCoversAllRemainingScreens() = runTest(testDispatcher) {
        repository.setPassword("master")
        val pubNote = PublicNote(id = 3L, title = "Pub", content = "Text")
        advanceUntilIdle()

        // Authenticate first so SETTINGS is reachable
        viewModel.navigateTo(AppScreen.LOGIN)
        viewModel.login("master")
        advanceUntilIdle()

        val screensToVerify = listOf(
            AppScreen.APP_INTRODUCTION,
            AppScreen.MAIN,
            AppScreen.NOTE_MAIN,
            AppScreen.BIOMETRIC_SETUP,
            AppScreen.SETTINGS
        )

        for (screen in screensToVerify) {
            if (screen == AppScreen.SETTINGS) {
                viewModel.navigateTo(AppScreen.LOGIN)
                viewModel.login("master")
                advanceUntilIdle()
                viewModel.openSettings()
            } else if (screen == AppScreen.NOTE_MAIN) {
                viewModel.accessNote(pubNote)
            } else {
                viewModel.navigateTo(screen)
            }

            assertEquals(screen, viewModel.currentScreen.value)
            viewModel.onScreenLocked(LockTriggerSource.OS_SCREEN_OFF)
            assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)

            viewModel.login("master")
            advanceUntilIdle()
            assertEquals("Must resume $screen", screen, viewModel.currentScreen.value)
        }
    }

    @Test
    fun backButtonOnReauthResumeLoginNeverLeaksBackToLockedScreen() = runTest(testDispatcher) {
        repository.setPassword("master")
        advanceUntilIdle()

        viewModel.navigateTo(AppScreen.LOGIN)
        viewModel.login("master")
        advanceUntilIdle()
        assertEquals(AppScreen.MAIN, viewModel.currentScreen.value)

        viewModel.onScreenLocked(LockTriggerSource.MANUAL_BUTTON)
        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)
        assertEquals(LoginMode.REAUTH_RESUME, viewModel.loginMode.value)

        // Pressing Back cancels re-auth and routes safely to APP_INTRODUCTION
        viewModel.onLoginBackPressed()

        assertEquals(AppScreen.APP_INTRODUCTION, viewModel.currentScreen.value)
        assertEquals(LoginMode.NORMAL, viewModel.loginMode.value)
        assertNull(viewModel.pendingResumeScreen.value)
        assertFalse(viewModel.isGloballyAuthenticated.value)
    }

    @Test
    fun disableRequireSignInOnScreenLockKeepsCurrentScreen() = runTest(testDispatcher) {
        repository.setPassword("master")
        settingsRepository.saveSettings(AppSettings(requireSignInOnScreenLock = false))
        advanceUntilIdle()

        viewModel.navigateTo(AppScreen.LOGIN)
        viewModel.login("master")
        advanceUntilIdle()
        assertEquals(AppScreen.MAIN, viewModel.currentScreen.value)

        viewModel.onScreenLocked(LockTriggerSource.OS_SCREEN_OFF)

        assertEquals(AppScreen.MAIN, viewModel.currentScreen.value)
    }

    @Test
    fun lockOnAppIntroductionResumesIntroWithoutLeakingAuthenticatedSession() = runTest(testDispatcher) {
        repository.setPassword("master")
        advanceUntilIdle()

        assertEquals(AppScreen.APP_INTRODUCTION, viewModel.currentScreen.value)
        viewModel.onScreenLocked(LockTriggerSource.OS_SCREEN_OFF)
        assertEquals(AppScreen.LOGIN, viewModel.currentScreen.value)

        viewModel.login("master")
        advanceUntilIdle()

        assertEquals(AppScreen.APP_INTRODUCTION, viewModel.currentScreen.value)
        assertFalse(
            "Resuming pre-auth AppIntroductionScreen must not leave global session authenticated",
            viewModel.isGloballyAuthenticated.value
        )
    }
}
