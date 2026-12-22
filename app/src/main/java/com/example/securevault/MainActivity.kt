package com.example.securevault

import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.securevault.command.AuthenticateWithPasswordCommand
import com.example.securevault.command.LockScreenCommand
import com.example.securevault.command.LockTriggerSource
import com.example.securevault.command.MainThreadCommandInvoker
import com.example.securevault.command.ScreenLockCommand
import com.example.securevault.command.ScreenLockOutcome
import com.example.securevault.lock.AndroidDeviceScreenLockController
import com.example.securevault.lock.AndroidHapticFeedbackController
import com.example.securevault.lock.DeviceScreenLockController
import com.example.securevault.lock.HapticFeedbackController
import com.example.securevault.lock.LoginMode
import com.example.securevault.lock.ScreenStateBroadcastReceiver
import com.example.securevault.model.PrivateNote
import com.example.securevault.ui.*
import com.example.securevault.ui.theme.SecureVaultTheme
import com.example.securevault.viewmodel.AppScreen
import com.example.securevault.viewmodel.VaultViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: VaultViewModel by viewModels()

    private lateinit var deviceLockController: DeviceScreenLockController
    private lateinit var hapticController: HapticFeedbackController
    private lateinit var commandInvoker: MainThreadCommandInvoker
    private lateinit var screenStateReceiver: ScreenStateBroadcastReceiver

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Prevent Android Recents switcher screenshots from leaking sensitive notes on lock
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        deviceLockController = AndroidDeviceScreenLockController(this)
        hapticController = AndroidHapticFeedbackController(
            context = this,
            isEnabledProvider = { viewModel.settings.value.enableHapticFeedback }
        )
        commandInvoker = MainThreadCommandInvoker()

        screenStateReceiver = ScreenStateBroadcastReceiver(
            onScreenOff = {
                // User power-button or OS screen-off: enforce session lock & clear password inputs
                viewModel.onScreenLocked(LockTriggerSource.OS_SCREEN_OFF)
            },
            onScreenOn = {
                commandInvoker.resetLockDebounce()
            }
        )
        screenStateReceiver.register(this)

        enableEdgeToEdge()
        setContent {
            SecureVaultTheme {
                VaultApp(
                    viewModel = viewModel,
                    onManualLockScreen = {
                        dispatchScreenLock(LockTriggerSource.MANUAL_BUTTON)
                    },
                    onAuthErrorFeedback = {
                        hapticController.vibrateAuthErrorPulse()
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        if (::screenStateReceiver.isInitialized) {
            screenStateReceiver.unregister(this)
        }
        super.onDestroy()
    }

    private fun createLockCommand(source: LockTriggerSource): ScreenLockCommand {
        return LockScreenCommand(
            source = source,
            onSessionLock = { lockSource ->
                viewModel.onScreenLocked(lockSource)
            },
            onHapticFeedback = {
                hapticController.vibrateLockPulse()
            },
            onDeviceScreenOff = {
                val outcome = deviceLockController.lockDeviceScreen()
                if (outcome == ScreenLockOutcome.APP_LOCK_ONLY_ADMIN_MISSING &&
                    source == LockTriggerSource.MANUAL_BUTTON
                ) {
                    Toast.makeText(
                        this,
                        "App locked. Enable Device Admin in Settings to shut off the device screen.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                outcome
            }
        )
    }

    private fun dispatchScreenLock(source: LockTriggerSource) {
        commandInvoker.dispatch(createLockCommand(source))
    }
}

@Composable
fun VaultApp(
    viewModel: VaultViewModel,
    onManualLockScreen: () -> Unit = { viewModel.onScreenLocked(LockTriggerSource.MANUAL_BUTTON) },
    onAuthErrorFeedback: () -> Unit = {}
) {
    val isPasswordSet by viewModel.isPasswordSet.collectAsState()
    val notes by viewModel.notes.collectAsState()
    val currentScreen by viewModel.currentScreen.collectAsState()
    val activeNote by viewModel.activeNote.collectAsState()
    val lockEpoch by viewModel.lockEpoch.collectAsState()
    val loginMode by viewModel.loginMode.collectAsState()
    val notePrivacyClearedByLock by viewModel.notePrivacyPasswordClearedByLock.collectAsState()

    val loginError by viewModel.loginError.collectAsState()
    val resetPasswordError by viewModel.resetPasswordError.collectAsState()
    val setPasswordError by viewModel.setPasswordError.collectAsState()
    val noteLoginError by viewModel.noteLoginError.collectAsState()

    when (currentScreen) {
        // Screen 1: AppIntroductionScreen
        AppScreen.APP_INTRODUCTION -> {
            AppIntroductionScreen(
                isPasswordSet = isPasswordSet,
                onNavigateToSetPassword = { viewModel.navigateTo(AppScreen.SET_PASSWORD) },
                onNavigateToLogin = { viewModel.navigateTo(AppScreen.LOGIN) },
                onNavigateToResetPassword = { viewModel.navigateTo(AppScreen.RESET_PASSWORD) },
                onLockScreen = onManualLockScreen
            )
        }

        // Screen 2: LoginScreen
        AppScreen.LOGIN -> {
            BackHandler { viewModel.onLoginBackPressed() }
            LoginScreen(
                errorMessage = loginError,
                onLogin = { pass ->
                    AuthenticateWithPasswordCommand(pass) { candidate ->
                        viewModel.login(candidate, onError = onAuthErrorFeedback)
                    }.execute()
                },
                onBack = { viewModel.onLoginBackPressed() },
                lockEpoch = lockEpoch,
                isReauthResume = loginMode == LoginMode.REAUTH_RESUME,
                onLockScreen = onManualLockScreen
            )
        }

        // Screen 3: ResetPasswordScreen
        AppScreen.RESET_PASSWORD -> {
            BackHandler { viewModel.navigateTo(AppScreen.APP_INTRODUCTION) }
            ResetPasswordScreen(
                errorMessage = resetPasswordError,
                onVerifyOldPassword = { oldPass -> viewModel.verifyOldPassword(oldPass) },
                onBack = { viewModel.navigateTo(AppScreen.APP_INTRODUCTION) },
                lockEpoch = lockEpoch,
                onLockScreen = onManualLockScreen
            )
        }

        // Screen 4: SetPasswordScreen
        AppScreen.SET_PASSWORD -> {
            BackHandler { viewModel.navigateTo(AppScreen.APP_INTRODUCTION) }
            SetPasswordScreen(
                errorMessage = setPasswordError,
                onSavePassword = { newPass, confirmPass ->
                    viewModel.setNewPassword(newPass, confirmPass)
                },
                onBack = { viewModel.navigateTo(AppScreen.APP_INTRODUCTION) },
                lockEpoch = lockEpoch,
                onLockScreen = onManualLockScreen
            )
        }

        // Screen 5: MainScreen
        AppScreen.MAIN -> {
            BackHandler { viewModel.navigateTo(AppScreen.APP_INTRODUCTION) }
            MainScreen(
                notes = notes,
                onAccessNote = { note -> viewModel.accessNote(note) },
                onCreateNote = { viewModel.openNoteCreation() },
                onExit = { viewModel.navigateTo(AppScreen.APP_INTRODUCTION) },
                onLockScreen = onManualLockScreen
            )
        }

        // Screen 6: NoteLoginScreen
        AppScreen.NOTE_LOGIN -> {
            BackHandler { viewModel.navigateTo(AppScreen.MAIN) }
            val note = activeNote
            NoteLoginScreen(
                noteTitle = note?.title ?: "Note",
                errorMessage = noteLoginError,
                onUnlock = { passwordCandidate ->
                    AuthenticateWithPasswordCommand(passwordCandidate) { candidate ->
                        viewModel.unlockNote(candidate, onError = onAuthErrorFeedback)
                    }.execute()
                },
                onBack = { viewModel.navigateTo(AppScreen.MAIN) },
                lockEpoch = lockEpoch,
                onLockScreen = onManualLockScreen
            )
        }

        // Screen 7: NoteMainScreen
        AppScreen.NOTE_MAIN -> {
            BackHandler { viewModel.navigateTo(AppScreen.MAIN) }
            val note = activeNote
            if (note != null) {
                NoteMainScreen(
                    note = note,
                    onBack = { viewModel.navigateTo(AppScreen.MAIN) },
                    onEdit = { viewModel.openNoteEdit(note) },
                    onPrivacy = { viewModel.openPrivacyFromMain(note) },
                    onDelete = { viewModel.deleteNote(note) },
                    onLockScreen = onManualLockScreen
                )
            } else {
                viewModel.navigateTo(AppScreen.MAIN)
            }
        }

        // Screen 8: NoteEditScreen
        AppScreen.NOTE_EDIT -> {
            BackHandler { viewModel.navigateTo(AppScreen.NOTE_MAIN) }
            val note = activeNote
            val editTitle by viewModel.editDraftTitle.collectAsState()
            val editContent by viewModel.editDraftContent.collectAsState()
            if (note != null) {
                NoteEditScreen(
                    draftTitle = editTitle,
                    draftContent = editContent,
                    onDraftChange = { title, content ->
                        viewModel.updateEditDraft(title, content)
                    },
                    onSave = { newTitle, newContent ->
                        viewModel.updateNoteContent(note, newTitle, newContent)
                    },
                    onBack = { viewModel.navigateTo(AppScreen.NOTE_MAIN) },
                    onLockScreen = onManualLockScreen
                )
            } else {
                viewModel.navigateTo(AppScreen.MAIN)
            }
        }

        // Screen 9: NotePrivacyScreen
        AppScreen.NOTE_PRIVACY -> {
            BackHandler { viewModel.cancelPrivacy() }
            val isFromCreation = viewModel.privacyReturnScreen == AppScreen.NOTE_CREATION
            val draftTitle by viewModel.creationDraftTitle.collectAsState()
            val draftPassword by viewModel.creationDraftPassword.collectAsState()

            val title = if (isFromCreation) draftTitle.ifBlank { "New Note" } else (activeNote?.title ?: "Note")
            val currentPassword = if (isFromCreation) draftPassword else ((activeNote as? PrivateNote)?.password ?: "")
            val isPrivate = if (isFromCreation) currentPassword.isNotBlank() else (activeNote?.isPrivate() ?: false)

            NotePrivacyScreen(
                noteTitle = title,
                initialPassword = currentPassword,
                isCurrentlyPrivate = isPrivate,
                onSavePrivacy = { passwordInput ->
                    viewModel.savePrivacy(passwordInput)
                },
                onBack = { viewModel.cancelPrivacy() },
                lockEpoch = lockEpoch,
                clearedByLock = notePrivacyClearedByLock,
                onLockScreen = onManualLockScreen
            )
        }

        // Screen 10: NoteCreationScreen
        AppScreen.NOTE_CREATION -> {
            BackHandler { viewModel.navigateTo(AppScreen.MAIN) }
            val draftTitle by viewModel.creationDraftTitle.collectAsState()
            val draftContent by viewModel.creationDraftContent.collectAsState()
            val draftPassword by viewModel.creationDraftPassword.collectAsState()

            NoteCreationScreen(
                draftTitle = draftTitle,
                draftContent = draftContent,
                privacyPassword = draftPassword,
                onDraftChange = { title, content ->
                    viewModel.updateCreationDraft(title, content)
                },
                onOpenPrivacyScreen = { title, content ->
                    viewModel.openPrivacyFromCreation(title, content)
                },
                onCreateNote = { title, content, isPrivate, password ->
                    viewModel.createNote(title, content, isPrivate, password)
                },
                onBack = { viewModel.navigateTo(AppScreen.MAIN) },
                onLockScreen = onManualLockScreen
            )
        }

        // Screen 11 & 12 placeholders routed safely until dedicated UI branches are merged
        AppScreen.BIOMETRIC_SETUP -> {
            viewModel.navigateTo(AppScreen.APP_INTRODUCTION)
        }

        AppScreen.SETTINGS -> {
            viewModel.navigateTo(AppScreen.MAIN)
        }
    }
}
