package com.example.securevault.lock

import com.example.securevault.command.LockTriggerSource
import com.example.securevault.viewmodel.AppScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Operational mode of [AppScreen.LOGIN].
 */
enum class LoginMode {
    /** Standard login flow entered from AppIntroductionScreen -> navigates to MAIN on success. */
    NORMAL,

    /** Mandatory re-authentication after a screen-lock -> restores [SessionLockManager.pendingResumeScreen] on success. */
    REAUTH_RESUME
}

/**
 * Outcome returned by [SessionLockManager.onLockRequested] describing how the UI should transition.
 */
data class LockTransition(
    val targetScreen: AppScreen,
    val loginMode: LoginMode,
    val shouldClearPasswords: Boolean,
    val restartedGlobalLogin: Boolean,
    val clearedNotePrivacyPassword: Boolean
)

/**
 * Manages global authentication state, screen-lock transitions, exact session resumption,
 * and password-box clearing epochs across all [AppScreen] categories.
 */
class SessionLockManager {

    private val _isGloballyAuthenticated = MutableStateFlow(false)
    val isGloballyAuthenticated: StateFlow<Boolean> = _isGloballyAuthenticated.asStateFlow()

    private val _loginMode = MutableStateFlow(LoginMode.NORMAL)
    val loginMode: StateFlow<LoginMode> = _loginMode.asStateFlow()

    private val _pendingResumeScreen = MutableStateFlow<AppScreen?>(null)
    val pendingResumeScreen: StateFlow<AppScreen?> = _pendingResumeScreen.asStateFlow()

    private val _lockEpoch = MutableStateFlow(0)
    val lockEpoch: StateFlow<Int> = _lockEpoch.asStateFlow()

    private val _lastLockSource = MutableStateFlow<LockTriggerSource?>(null)
    val lastLockSource: StateFlow<LockTriggerSource?> = _lastLockSource.asStateFlow()

    private val _notePrivacyPasswordClearedByLock = MutableStateFlow(false)
    val notePrivacyPasswordClearedByLock: StateFlow<Boolean> = _notePrivacyPasswordClearedByLock.asStateFlow()

    /**
     * Handles a screen-lock triggered by either an in-app trigger or the OS/user power button.
     *
     * Rules:
     * 1. Always increments [lockEpoch] so sign-in/credential screens clear password inputs.
     * 2. If no master password exists yet, cannot require global sign-in; stays on [currentScreen].
     * 3. If locked while already on [AppScreen.LOGIN]: restarts LoginScreen cleanly (clears box & error).
     *    If already in [LoginMode.REAUTH_RESUME], preserves [pendingResumeScreen] so the user still
     *    resumes their pre-lock screen once they authenticate.
     * 4. Otherwise (when [requireSignInOnScreenLock] is true): snapshots [currentScreen] into
     *    [pendingResumeScreen], revokes [isGloballyAuthenticated], sets [LoginMode.REAUTH_RESUME],
     *    and routes to [AppScreen.LOGIN].
     */
    fun onLockRequested(
        currentScreen: AppScreen,
        isPasswordSet: Boolean,
        requireSignInOnScreenLock: Boolean,
        source: LockTriggerSource
    ): LockTransition {
        _lastLockSource.value = source
        _lockEpoch.value = _lockEpoch.value + 1

        val wasOnNotePrivacy = currentScreen == AppScreen.NOTE_PRIVACY ||
            _pendingResumeScreen.value == AppScreen.NOTE_PRIVACY
        if (wasOnNotePrivacy) {
            _notePrivacyPasswordClearedByLock.value = true
        }

        if (!isPasswordSet) {
            _isGloballyAuthenticated.value = false
            _pendingResumeScreen.value = null
            _loginMode.value = LoginMode.NORMAL
            return LockTransition(
                targetScreen = currentScreen,
                loginMode = LoginMode.NORMAL,
                shouldClearPasswords = true,
                restartedGlobalLogin = false,
                clearedNotePrivacyPassword = wasOnNotePrivacy
            )
        }

        if (currentScreen == AppScreen.LOGIN) {
            _isGloballyAuthenticated.value = false
            // Keep existing pendingResumeScreen if we were already waiting to resume after lock;
            // otherwise stay in NORMAL mode (global login simply restarted).
            val preservedMode = if (_loginMode.value == LoginMode.REAUTH_RESUME && _pendingResumeScreen.value != null) {
                LoginMode.REAUTH_RESUME
            } else {
                _pendingResumeScreen.value = null
                LoginMode.NORMAL
            }
            _loginMode.value = preservedMode
            return LockTransition(
                targetScreen = AppScreen.LOGIN,
                loginMode = preservedMode,
                shouldClearPasswords = true,
                restartedGlobalLogin = true,
                clearedNotePrivacyPassword = wasOnNotePrivacy
            )
        }

        if (!requireSignInOnScreenLock) {
            return LockTransition(
                targetScreen = currentScreen,
                loginMode = _loginMode.value,
                shouldClearPasswords = true,
                restartedGlobalLogin = false,
                clearedNotePrivacyPassword = wasOnNotePrivacy
            )
        }

        _isGloballyAuthenticated.value = false
        _pendingResumeScreen.value = currentScreen
        _loginMode.value = LoginMode.REAUTH_RESUME

        return LockTransition(
            targetScreen = AppScreen.LOGIN,
            loginMode = LoginMode.REAUTH_RESUME,
            shouldClearPasswords = true,
            restartedGlobalLogin = false,
            clearedNotePrivacyPassword = wasOnNotePrivacy
        )
    }

    /**
     * Marks global sign-in as successful and resolves the destination screen:
     * returns [pendingResumeScreen] if resuming after screen-lock, otherwise [AppScreen.MAIN].
     */
    fun onGlobalAuthSucceeded(): AppScreen {
        val resumeTarget = if (_loginMode.value == LoginMode.REAUTH_RESUME) {
            _pendingResumeScreen.value
        } else {
            null
        }
        val destination = resumeTarget ?: AppScreen.MAIN
        _isGloballyAuthenticated.value = (destination != AppScreen.APP_INTRODUCTION)
        _pendingResumeScreen.value = null
        _loginMode.value = LoginMode.NORMAL
        return destination
    }

    /**
     * Invoked when the user presses Back on [AppScreen.LOGIN].
     * In [LoginMode.REAUTH_RESUME], clears pending resume state and logs out safely so
     * pressing Back never leaks back into the locked screen.
     */
    fun onLoginCancelled(): AppScreen {
        _isGloballyAuthenticated.value = false
        _pendingResumeScreen.value = null
        _loginMode.value = LoginMode.NORMAL
        _notePrivacyPasswordClearedByLock.value = false
        return AppScreen.APP_INTRODUCTION
    }

    /**
     * Explicitly logs out the current global session (e.g., Exit button on MainScreen).
     */
    fun onExplicitLogout() {
        _isGloballyAuthenticated.value = false
        _pendingResumeScreen.value = null
        _loginMode.value = LoginMode.NORMAL
        _notePrivacyPasswordClearedByLock.value = false
    }

    /**
     * Resets the NotePrivacyScreen lock-clear flag when entering NotePrivacyScreen fresh.
     */
    fun clearNotePrivacyLockFlag() {
        _notePrivacyPasswordClearedByLock.value = false
    }
}
