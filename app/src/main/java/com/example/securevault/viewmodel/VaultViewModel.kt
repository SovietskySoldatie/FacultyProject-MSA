package com.example.securevault.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.securevault.biometrics.BiometricAuthResult
import com.example.securevault.biometrics.BiometricDetectionReport
import com.example.securevault.biometrics.BiometricMethod
import com.example.securevault.command.LockTriggerSource
import com.example.securevault.command.ResumeAfterLockCommand
import com.example.securevault.data.db.AppDatabase
import com.example.securevault.data.repository.DefaultSettingsRepository
import com.example.securevault.data.repository.DefaultVaultRepository
import com.example.securevault.data.repository.InMemorySettingsRepository
import com.example.securevault.data.repository.SettingsRepository
import com.example.securevault.data.repository.VaultRepository
import com.example.securevault.lock.LoginMode
import com.example.securevault.lock.SessionLockManager
import com.example.securevault.model.AppSettings
import com.example.securevault.model.Note
import com.example.securevault.model.PrivateNote
import com.example.securevault.model.PublicNote
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Screen categories defined in the requirements (Phase 1 + Phase 2).
 */
enum class AppScreen {
    APP_INTRODUCTION,   // Screen 1
    LOGIN,              // Screen 2
    RESET_PASSWORD,     // Screen 3
    SET_PASSWORD,       // Screen 4
    MAIN,               // Screen 5
    NOTE_LOGIN,         // Screen 6
    NOTE_MAIN,          // Screen 7
    NOTE_EDIT,          // Screen 8
    NOTE_PRIVACY,       // Screen 9
    NOTE_CREATION,      // Screen 10
    BIOMETRIC_SETUP,    // Screen 11 (Phase 2: first start-up biometric selection)
    SETTINGS            // Screen 12 (Phase 2: post-login settings)
}

/**
 * ViewModel acting as Controller / Coordinator in the MVC / MVVM architecture.
 */
open class VaultViewModel(
    application: Application,
    private val repository: VaultRepository,
    private val settingsRepository: SettingsRepository = InMemorySettingsRepository(),
    val sessionLockManager: SessionLockManager = SessionLockManager()
) : AndroidViewModel(application) {

    // Secondary constructor used by default Android ViewModelProvider
    constructor(application: Application) : this(
        application,
        DefaultVaultRepository(
            AppDatabase.getDatabase(application).authDao(),
            AppDatabase.getDatabase(application).noteDao()
        ),
        DefaultSettingsRepository(
            AppDatabase.getDatabase(application).settingsDao()
        ),
        SessionLockManager()
    )

    // Flow observing whether the login password is set in DB Schema 1
    val isPasswordSet: StateFlow<Boolean> = repository.isPasswordSetFlow().stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = false
    )

    // Flow observing all notes in DB Schema 2
    val notes: StateFlow<List<Note>> = repository.getNotesFlow().stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    // Flow observing persisted AppSettings in DB Schema 3
    val settings: StateFlow<AppSettings> = settingsRepository.getSettingsFlow().stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppSettings()
    )

    // Session lock & re-authentication flows
    val isGloballyAuthenticated: StateFlow<Boolean> = sessionLockManager.isGloballyAuthenticated
    val loginMode: StateFlow<LoginMode> = sessionLockManager.loginMode
    val lockEpoch: StateFlow<Int> = sessionLockManager.lockEpoch
    val pendingResumeScreen: StateFlow<AppScreen?> = sessionLockManager.pendingResumeScreen
    val notePrivacyPasswordClearedByLock: StateFlow<Boolean> = sessionLockManager.notePrivacyPasswordClearedByLock

    // Screen navigation state
    private val _currentScreen = MutableStateFlow(AppScreen.APP_INTRODUCTION)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    // Currently selected note for viewing / editing / privacy / unlocking
    private val _activeNote = MutableStateFlow<Note?>(null)
    val activeNote: StateFlow<Note?> = _activeNote.asStateFlow()

    // UI Feedback messages
    private val _loginError = MutableStateFlow<String?>(null)
    val loginError: StateFlow<String?> = _loginError.asStateFlow()

    private val _resetPasswordError = MutableStateFlow<String?>(null)
    val resetPasswordError: StateFlow<String?> = _resetPasswordError.asStateFlow()

    private val _setPasswordError = MutableStateFlow<String?>(null)
    val setPasswordError: StateFlow<String?> = _setPasswordError.asStateFlow()

    private val _noteLoginError = MutableStateFlow<String?>(null)
    val noteLoginError: StateFlow<String?> = _noteLoginError.asStateFlow()

    private val _lockStatusBanner = MutableStateFlow<String?>(null)
    val lockStatusBanner: StateFlow<String?> = _lockStatusBanner.asStateFlow()

    // Biometric capability detection report captured at startup
    private val _biometricDetectionReport = MutableStateFlow<BiometricDetectionReport?>(null)
    val biometricDetectionReport: StateFlow<BiometricDetectionReport?> = _biometricDetectionReport.asStateFlow()

    // Note Creation draft state (preserves inputs across NotePrivacyScreen & screen-lock)
    private val _creationDraftTitle = MutableStateFlow("")
    val creationDraftTitle: StateFlow<String> = _creationDraftTitle.asStateFlow()

    private val _creationDraftContent = MutableStateFlow("")
    val creationDraftContent: StateFlow<String> = _creationDraftContent.asStateFlow()

    private val _creationDraftPassword = MutableStateFlow("")
    val creationDraftPassword: StateFlow<String> = _creationDraftPassword.asStateFlow()

    // Note Edit hoisted draft state (preserves unsaved edits across screen-lock & re-auth)
    private val _editDraftTitle = MutableStateFlow("")
    val editDraftTitle: StateFlow<String> = _editDraftTitle.asStateFlow()

    private val _editDraftContent = MutableStateFlow("")
    val editDraftContent: StateFlow<String> = _editDraftContent.asStateFlow()

    // Tracks navigation source for NotePrivacyScreen (either NOTE_MAIN or NOTE_CREATION)
    private var privacySourceScreen: AppScreen = AppScreen.NOTE_MAIN
    val privacyReturnScreen: AppScreen get() = privacySourceScreen

    fun navigateTo(screen: AppScreen) {
        if (screen == AppScreen.SETTINGS && !sessionLockManager.isGloballyAuthenticated.value) {
            _loginError.value = null
            _currentScreen.value = AppScreen.LOGIN
            return
        }

        // Clear screen-specific errors on navigation
        when (screen) {
            AppScreen.APP_INTRODUCTION -> {
                sessionLockManager.onExplicitLogout()
            }
            AppScreen.LOGIN -> {
                _loginError.value = null
            }
            AppScreen.RESET_PASSWORD -> _resetPasswordError.value = null
            AppScreen.SET_PASSWORD -> _setPasswordError.value = null
            AppScreen.NOTE_LOGIN -> _noteLoginError.value = null
            AppScreen.NOTE_EDIT -> {
                val note = _activeNote.value
                if (note != null && _currentScreen.value != AppScreen.NOTE_EDIT) {
                    _editDraftTitle.value = note.title
                    _editDraftContent.value = note.content
                }
            }
            else -> {}
        }
        _currentScreen.value = screen
    }

    fun selectNote(note: Note) {
        _activeNote.value = note
    }

    // --- Screen-Lock & Session Resumption (Phase 2 Step 1) ---

    /**
     * Handles any screen-lock event (from bottom button, proximity, face-down, or OS ACTION_SCREEN_OFF).
     * Requires global sign-in on unlock and preserves state for exact resumption except password boxes.
     */
    fun onScreenLocked(source: LockTriggerSource) {
        val transition = sessionLockManager.onLockRequested(
            currentScreen = _currentScreen.value,
            isPasswordSet = isPasswordSet.value,
            requireSignInOnScreenLock = settings.value.requireSignInOnScreenLock,
            source = source
        )
        // Clear any visible credential errors so sign-in screens restart cleanly
        _loginError.value = null
        _resetPasswordError.value = null
        _setPasswordError.value = null
        _noteLoginError.value = null
        _currentScreen.value = transition.targetScreen
    }

    fun setLockStatusBanner(message: String?) {
        _lockStatusBanner.value = message
    }

    /**
     * Completes global authentication (via Master Password or OS Biometric API) and
     * runs [ResumeAfterLockCommand] when returning from a screen-lock.
     */
    fun completeGlobalAuthentication(onSuccess: () -> Unit = {}) {
        _loginError.value = null
        val wasReauthResume = sessionLockManager.loginMode.value == LoginMode.REAUTH_RESUME
        val targetScreen = sessionLockManager.onGlobalAuthSucceeded()
        if (wasReauthResume) {
            val resumeCommand = ResumeAfterLockCommand {
                _currentScreen.value = targetScreen
                true
            }
            resumeCommand.execute()
        } else {
            _currentScreen.value = targetScreen
        }
        onSuccess()
    }

    /**
     * Safe Back handling on [AppScreen.LOGIN]: cancels pending resume and exits to [AppScreen.APP_INTRODUCTION].
     */
    fun onLoginBackPressed() {
        _loginError.value = null
        _currentScreen.value = sessionLockManager.onLoginCancelled()
    }

    fun openSettings() {
        if (sessionLockManager.isGloballyAuthenticated.value) {
            _currentScreen.value = AppScreen.SETTINGS
        } else {
            _loginError.value = "Please log in first to access Settings."
            _currentScreen.value = AppScreen.LOGIN
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settingsRepository.updateSettings(transform)
        }
    }

    // --- Biometrics Startup Detection & OS Bio API Result Handling (Phase 2 Step 3) ---

    /**
     * Refreshes the auto-detected biometric capability report (e.g. when returning from Android
     * Settings after enrolling biometrics) without re-triggering first-startup navigation.
     */
    fun refreshBiometricCapabilities(report: BiometricDetectionReport) {
        _biometricDetectionReport.value = report
    }

    /**
     * Evaluates auto-detected biometric capabilities at startup.
     * Presents [AppScreen.BIOMETRIC_SETUP] ONLY on first start-up when biometric methods
     * are available on the device.
     */
    fun evaluateStartupBiometrics(report: BiometricDetectionReport) {
        _biometricDetectionReport.value = report
        viewModelScope.launch {
            val persisted = settingsRepository.getSettings()
            if (persisted.biometricSetupCompleted) {
                return@launch
            }
            if (report.hasAnyBiometricHardware) {
                _currentScreen.value = AppScreen.BIOMETRIC_SETUP
            } else {
                settingsRepository.updateSettings {
                    it.copy(
                        biometricSetupCompleted = true,
                        biometricEnabled = false,
                        preferredBiometricMethod = BiometricMethod.NONE
                    )
                }
            }
        }
    }

    /**
     * Persists the user's first-startup biometric method selection and proceeds to [AppScreen.APP_INTRODUCTION].
     */
    fun completeBiometricSetup(selectedMethod: BiometricMethod) {
        viewModelScope.launch {
            settingsRepository.updateSettings {
                it.copy(
                    biometricSetupCompleted = true,
                    biometricEnabled = selectedMethod != BiometricMethod.NONE,
                    preferredBiometricMethod = selectedMethod
                )
            }
            _currentScreen.value = AppScreen.APP_INTRODUCTION
        }
    }

    fun handleGlobalBiometricResult(
        result: BiometricAuthResult,
        onErrorFeedback: () -> Unit = {}
    ) {
        when (result) {
            BiometricAuthResult.Success -> {
                completeGlobalAuthentication()
            }
            BiometricAuthResult.Failed -> {
                _loginError.value = "Biometric not recognized. Please try again or use password."
                onErrorFeedback()
            }
            BiometricAuthResult.Cancelled -> {
                // Keep clean password fallback without intrusive error
            }
            is BiometricAuthResult.Error -> {
                _loginError.value = "Biometric error: ${result.message}"
                onErrorFeedback()
            }
            is BiometricAuthResult.NotAvailable -> {
                _loginError.value = result.reason
            }
        }
    }

    fun handleNoteBiometricResult(
        result: BiometricAuthResult,
        onErrorFeedback: () -> Unit = {}
    ) {
        when (result) {
            BiometricAuthResult.Success -> {
                unlockActiveNoteViaBiometrics()
            }
            BiometricAuthResult.Failed -> {
                _noteLoginError.value = "Biometric not recognized. Please try again or enter note password."
                onErrorFeedback()
            }
            BiometricAuthResult.Cancelled -> Unit
            is BiometricAuthResult.Error -> {
                _noteLoginError.value = "Biometric error: ${result.message}"
                onErrorFeedback()
            }
            is BiometricAuthResult.NotAvailable -> {
                _noteLoginError.value = result.reason
            }
        }
    }

    // --- Authentication Actions (Screen 1, 2, 3, 4) ---

    fun login(password: String, onSuccess: () -> Unit = {}, onError: () -> Unit = {}) {
        viewModelScope.launch {
            if (repository.verifyPassword(password)) {
                completeGlobalAuthentication(onSuccess)
            } else {
                _loginError.value = "Incorrect password. Please try again."
                onError()
            }
        }
    }

    fun verifyOldPassword(oldPassword: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            if (repository.verifyPassword(oldPassword)) {
                _resetPasswordError.value = null
                _currentScreen.value = AppScreen.SET_PASSWORD
                onSuccess()
            } else {
                _resetPasswordError.value = "Incorrect password. Please try again."
            }
        }
    }

    fun setNewPassword(newPass: String, confirmPass: String, onSuccess: () -> Unit = {}) {
        if (newPass.isEmpty()) {
            _setPasswordError.value = "Password cannot be empty."
            return
        }
        if (newPass != confirmPass) {
            // Note: Does NOT delete inserted passwords, preserves them
            _setPasswordError.value = "Passwords do not match."
            return
        }

        viewModelScope.launch {
            repository.setPassword(newPass)
            _setPasswordError.value = null
            sessionLockManager.onExplicitLogout()
            _currentScreen.value = AppScreen.APP_INTRODUCTION
            onSuccess()
        }
    }

    // --- Note Access Actions (Screen 5, 6) ---

    fun accessNote(note: Note) {
        _activeNote.value = note
        if (note is PrivateNote) {
            _noteLoginError.value = null
            _currentScreen.value = AppScreen.NOTE_LOGIN
        } else {
            _currentScreen.value = AppScreen.NOTE_MAIN
        }
    }

    fun unlockNote(passwordCandidate: String, onSuccess: () -> Unit = {}, onError: () -> Unit = {}) {
        val current = _activeNote.value
        if (current == null) {
            _noteLoginError.value = "No active note selected."
            onError()
            return
        }

        if (current is PrivateNote) {
            if (current.verifyPassword(passwordCandidate)) {
                _noteLoginError.value = null
                _currentScreen.value = AppScreen.NOTE_MAIN
                onSuccess()
            } else {
                _noteLoginError.value = "Incorrect note password."
                onError()
            }
        } else {
            _noteLoginError.value = null
            _currentScreen.value = AppScreen.NOTE_MAIN
            onSuccess()
        }
    }

    fun unlockActiveNoteViaBiometrics(onSuccess: () -> Unit = {}) {
        val current = _activeNote.value ?: return
        _noteLoginError.value = null
        _currentScreen.value = AppScreen.NOTE_MAIN
        onSuccess()
    }

    // --- Note CRUD Actions (Screen 7, 8, 9, 10) ---

    fun openNoteCreation() {
        _creationDraftTitle.value = ""
        _creationDraftContent.value = ""
        _creationDraftPassword.value = ""
        _currentScreen.value = AppScreen.NOTE_CREATION
    }

    fun updateCreationDraft(title: String, content: String) {
        _creationDraftTitle.value = title
        _creationDraftContent.value = content
    }

    fun openNoteEdit(note: Note) {
        _activeNote.value = note
        _editDraftTitle.value = note.title
        _editDraftContent.value = note.content
        _currentScreen.value = AppScreen.NOTE_EDIT
    }

    fun updateEditDraft(title: String, content: String) {
        _editDraftTitle.value = title
        _editDraftContent.value = content
    }

    fun openPrivacyFromMain(note: Note) {
        _activeNote.value = note
        privacySourceScreen = AppScreen.NOTE_MAIN
        sessionLockManager.clearNotePrivacyLockFlag()
        _currentScreen.value = AppScreen.NOTE_PRIVACY
    }

    fun openPrivacyFromCreation(title: String, content: String) {
        _creationDraftTitle.value = title
        _creationDraftContent.value = content
        privacySourceScreen = AppScreen.NOTE_CREATION
        sessionLockManager.clearNotePrivacyLockFlag()
        _currentScreen.value = AppScreen.NOTE_PRIVACY
    }

    fun cancelPrivacy() {
        sessionLockManager.clearNotePrivacyLockFlag()
        _currentScreen.value = privacySourceScreen
    }

    fun savePrivacy(passwordInput: String) {
        sessionLockManager.clearNotePrivacyLockFlag()
        if (privacySourceScreen == AppScreen.NOTE_CREATION) {
            _creationDraftPassword.value = passwordInput.trim()
            _currentScreen.value = AppScreen.NOTE_CREATION
        } else {
            val note = _activeNote.value
            if (note != null) {
                saveNotePrivacy(note, passwordInput)
            } else {
                _currentScreen.value = AppScreen.MAIN
            }
        }
    }

    fun createNote(title: String, content: String, isPrivate: Boolean, password: String = "") {
        viewModelScope.launch {
            val newNote: Note = if (isPrivate && password.isNotBlank()) {
                PrivateNote(
                    id = 0,
                    title = title,
                    content = content,
                    password = password.trim()
                )
            } else {
                PublicNote(
                    id = 0,
                    title = title,
                    content = content
                )
            }

            val generatedId = repository.insertNote(newNote)
            newNote.id = generatedId
            _activeNote.value = newNote
            _creationDraftTitle.value = ""
            _creationDraftContent.value = ""
            _creationDraftPassword.value = ""
            _currentScreen.value = AppScreen.MAIN
        }
    }

    fun updateNoteContent(note: Note, newTitle: String, newContent: String) {
        viewModelScope.launch {
            val updated = note.copyWith(newTitle, newContent)
            repository.updateNote(updated)
            _activeNote.value = updated
            _editDraftTitle.value = updated.title
            _editDraftContent.value = updated.content
            _currentScreen.value = AppScreen.NOTE_MAIN
        }
    }

    fun deleteNote(note: Note) {
        viewModelScope.launch {
            repository.deleteNote(note)
            _activeNote.value = null
            _currentScreen.value = AppScreen.MAIN
        }
    }

    fun saveNotePrivacy(note: Note, passwordInput: String) {
        viewModelScope.launch {
            val updated = repository.changeNotePrivacy(note, passwordInput)
            _activeNote.value = updated
            sessionLockManager.clearNotePrivacyLockFlag()
            _currentScreen.value = AppScreen.NOTE_MAIN
        }
    }
}
