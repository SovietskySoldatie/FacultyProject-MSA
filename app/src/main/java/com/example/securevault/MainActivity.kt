package com.example.securevault

import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.example.securevault.biometrics.AndroidBiometricAuthService
import com.example.securevault.biometrics.AndroidBiometricCapabilityDetector
import com.example.securevault.biometrics.BiometricAuthService
import com.example.securevault.biometrics.BiometricCapabilityDetector
import com.example.securevault.biometrics.BiometricMethod
import com.example.securevault.command.AuthenticateWithBiometricsCommand
import com.example.securevault.command.AuthenticateWithPasswordCommand
import com.example.securevault.command.LockScreenCommand
import com.example.securevault.command.LockTriggerSource
import com.example.securevault.command.MainThreadCommandInvoker
import com.example.securevault.command.ScreenLockCommand
import com.example.securevault.command.ScreenLockOutcome
import com.example.securevault.command.ToggleTriggerCommand
import com.example.securevault.command.UpdateSettingCommand
import com.example.securevault.lock.AndroidDeviceScreenLockController
import com.example.securevault.lock.AndroidHapticFeedbackController
import com.example.securevault.lock.DeviceScreenLockController
import com.example.securevault.lock.HapticFeedbackController
import com.example.securevault.lock.LoginMode
import com.example.securevault.lock.ScreenStateBroadcastReceiver
import com.example.securevault.model.PrivateNote
import com.example.securevault.triggers.ScreenLockTriggerOrchestrator
import com.example.securevault.triggers.ScreenLockTriggerRegistry
import com.example.securevault.triggers.TriggerRuntimeStatus
import com.example.securevault.triggers.battery.AndroidBatteryStateProvider
import com.example.securevault.triggers.battery.BatteryPolicyGuard
import com.example.securevault.triggers.battery.BatteryStateBroadcastReceiver
import com.example.securevault.triggers.sensor.AndroidSensorProvider
import com.example.securevault.triggers.sensor.FaceDownLockTrigger
import com.example.securevault.triggers.sensor.ProximityLockTrigger
import com.example.securevault.triggers.ui.ManualButtonLockTrigger
import com.example.securevault.ui.*
import com.example.securevault.ui.theme.SecureVaultTheme
import com.example.securevault.viewmodel.AppScreen
import com.example.securevault.viewmodel.VaultViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    private val viewModel: VaultViewModel by viewModels()

    private lateinit var deviceLockController: DeviceScreenLockController
    private lateinit var hapticController: HapticFeedbackController
    private lateinit var commandInvoker: MainThreadCommandInvoker
    private lateinit var screenStateReceiver: ScreenStateBroadcastReceiver
    private lateinit var batteryStateReceiver: BatteryStateBroadcastReceiver
    private lateinit var sensorProvider: AndroidSensorProvider
    private lateinit var batteryPolicyGuard: BatteryPolicyGuard
    private lateinit var manualButtonTrigger: ManualButtonLockTrigger
    private lateinit var proximityTrigger: ProximityLockTrigger
    private lateinit var triggerOrchestrator: ScreenLockTriggerOrchestrator
    private lateinit var biometricDetector: BiometricCapabilityDetector
    private lateinit var biometricAuthService: BiometricAuthService

    private var isActivityStarted: Boolean = false
    private val deviceAdminActiveState = MutableStateFlow(false)
    private val accessibilityLockActiveState = MutableStateFlow(false)

    private val deviceAdminLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshScreenLockPermissions()
    }

    private fun refreshScreenLockPermissions() {
        if (::deviceLockController.isInitialized) {
            deviceAdminActiveState.value = deviceLockController.isDeviceAdminActive()
            accessibilityLockActiveState.value = deviceLockController.isAccessibilityLockActive()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Apply FLAG_SECURE on release builds to block screenshots/Recents leakage,
        // while keeping debug builds visible in Android Studio's Running Devices mirroring.
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        }

        deviceLockController = AndroidDeviceScreenLockController(this)
        refreshScreenLockPermissions()
        hapticController = AndroidHapticFeedbackController(
            context = this,
            isEnabledProvider = { viewModel.settings.value.enableHapticFeedback }
        )
        commandInvoker = MainThreadCommandInvoker()
        sensorProvider = AndroidSensorProvider(this)
        batteryPolicyGuard = BatteryPolicyGuard(AndroidBatteryStateProvider(this))
        biometricDetector = AndroidBiometricCapabilityDetector(this)
        biometricAuthService = AndroidBiometricAuthService(this)

        // Auto-detect device biometric methods at startup (shows BiometricSetupScreen on first run only)
        val detectionReport = biometricDetector.detect()
        viewModel.evaluateStartupBiometrics(detectionReport)

        manualButtonTrigger = ManualButtonLockTrigger(
            lockCommand = createLockCommand(LockTriggerSource.MANUAL_BUTTON),
            commandInvoker = commandInvoker
        )
        proximityTrigger = ProximityLockTrigger(
            sensorProvider = sensorProvider,
            lockCommand = createLockCommand(LockTriggerSource.PROXIMITY_SENSOR),
            commandInvoker = commandInvoker
        )
        val faceDownTrigger = FaceDownLockTrigger(
            sensorProvider = sensorProvider,
            batteryPolicyGuard = batteryPolicyGuard,
            lockCommand = createLockCommand(LockTriggerSource.FACE_DOWN_SENSOR),
            commandInvoker = commandInvoker
        )

        val triggerRegistry = ScreenLockTriggerRegistry(
            listOf(manualButtonTrigger, proximityTrigger, faceDownTrigger)
        )
        triggerOrchestrator = ScreenLockTriggerOrchestrator(
            registry = triggerRegistry,
            batteryPolicyGuard = batteryPolicyGuard
        )

        lifecycleScope.launch {
            viewModel.settings.collect { latestSettings ->
                triggerOrchestrator.onSettingsChanged(latestSettings)
            }
        }

        screenStateReceiver = ScreenStateBroadcastReceiver(
            onScreenOff = {
                triggerOrchestrator.onScreenOffOrBackground()
                viewModel.onScreenLocked(LockTriggerSource.OS_SCREEN_OFF)
            },
            onScreenOn = {
                commandInvoker.resetLockDebounce()
                if (isActivityStarted) {
                    triggerOrchestrator.onAppStartOrScreenOn(viewModel.settings.value)
                }
            }
        )
        screenStateReceiver.register(this)

        batteryStateReceiver = BatteryStateBroadcastReceiver(
            onBatteryStateChanged = {
                triggerOrchestrator.onBatteryStateChanged()
            }
        )
        batteryStateReceiver.register(this)

        enableEdgeToEdge()
        setContent {
            SecureVaultTheme {
                val isDeviceAdminActive by deviceAdminActiveState.collectAsState()
                val isAccessibilityLockActive by accessibilityLockActiveState.collectAsState()
                val triggerStatuses by triggerOrchestrator.triggerStatuses.collectAsState()
                val proximityDiagnostic by proximityTrigger.diagnosticText.collectAsState()

                VaultApp(
                    viewModel = viewModel,
                    isDebugBuild = isDebuggable,
                    isAccessibilityLockSupported = deviceLockController.isAccessibilityLockSupported(),
                    isAccessibilityLockActive = isAccessibilityLockActive,
                    isDeviceAdminActive = isDeviceAdminActive,
                    triggerStatuses = triggerStatuses,
                    proximityDiagnostic = proximityDiagnostic,
                    onRequestAccessibilityLock = {
                        startActivity(deviceLockController.createOpenAccessibilitySettingsIntent())
                    },
                    onRequestDeviceAdmin = {
                        deviceAdminLauncher.launch(deviceLockController.createEnableAdminIntent())
                    },
                    onDeactivateDeviceAdmin = {
                        deviceLockController.deactivateDeviceAdmin()
                        refreshScreenLockPermissions()
                        Toast.makeText(
                            this,
                            "Device Admin deactivated. Enable Accessibility Screen-Lock to keep Fingerprint/Face unlock.",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onManualLockScreen = {
                        manualButtonTrigger.onButtonClicked()
                    },
                    onGlobalBiometricAuth = {
                        val method = viewModel.settings.value.preferredBiometricMethod
                        AuthenticateWithBiometricsCommand {
                            biometricAuthService.authenticate(
                                title = "SecureVault Sign-In",
                                subtitle = "Authenticate with ${method.displayName}",
                                method = method
                            ) { result ->
                                viewModel.handleGlobalBiometricResult(
                                    result = result,
                                    onErrorFeedback = { hapticController.vibrateAuthErrorPulse() }
                                )
                            }
                        }.execute()
                    },
                    onNoteBiometricAuth = { noteTitle ->
                        val method = viewModel.settings.value.preferredBiometricMethod
                        AuthenticateWithBiometricsCommand {
                            biometricAuthService.authenticate(
                                title = "Unlock Private Note",
                                subtitle = "Authenticate to open \"$noteTitle\"",
                                method = method
                            ) { result ->
                                viewModel.handleNoteBiometricResult(
                                    result = result,
                                    onErrorFeedback = { hapticController.vibrateAuthErrorPulse() }
                                )
                            }
                        }.execute()
                    },
                    onAuthErrorFeedback = {
                        hapticController.vibrateAuthErrorPulse()
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        refreshScreenLockPermissions()
        viewModel.refreshBiometricCapabilities(biometricDetector.detect())
        triggerOrchestrator.onAppStartOrScreenOn(viewModel.settings.value)
    }

    override fun onResume() {
        super.onResume()
        refreshScreenLockPermissions()
    }

    override fun onStop() {
        isActivityStarted = false
        triggerOrchestrator.onScreenOffOrBackground()
        super.onStop()
    }

    override fun onDestroy() {
        if (::triggerOrchestrator.isInitialized) {
            triggerOrchestrator.onScreenOffOrBackground()
        }
        if (::screenStateReceiver.isInitialized) {
            screenStateReceiver.unregister(this)
        }
        if (::batteryStateReceiver.isInitialized) {
            batteryStateReceiver.unregister(this)
        }
        if (::sensorProvider.isInitialized) {
            sensorProvider.release()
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
                        "App locked. Enable Accessibility Screen-Lock in Settings to shut off the screen.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                outcome
            }
        )
    }
}

@Composable
fun VaultApp(
    viewModel: VaultViewModel,
    isDebugBuild: Boolean = true,
    isAccessibilityLockSupported: Boolean = true,
    isAccessibilityLockActive: Boolean = false,
    isDeviceAdminActive: Boolean = false,
    triggerStatuses: List<TriggerRuntimeStatus> = emptyList(),
    proximityDiagnostic: String? = null,
    onRequestAccessibilityLock: () -> Unit = {},
    onRequestDeviceAdmin: () -> Unit = {},
    onDeactivateDeviceAdmin: () -> Unit = {},
    onManualLockScreen: () -> Unit = { viewModel.onScreenLocked(LockTriggerSource.MANUAL_BUTTON) },
    onGlobalBiometricAuth: () -> Unit = {},
    onNoteBiometricAuth: (noteTitle: String) -> Unit = {},
    onAuthErrorFeedback: () -> Unit = {}
) {
    val isPasswordSet by viewModel.isPasswordSet.collectAsState()
    val notes by viewModel.notes.collectAsState()
    val currentScreen by viewModel.currentScreen.collectAsState()
    val activeNote by viewModel.activeNote.collectAsState()
    val lockEpoch by viewModel.lockEpoch.collectAsState()
    val loginMode by viewModel.loginMode.collectAsState()
    val notePrivacyClearedByLock by viewModel.notePrivacyPasswordClearedByLock.collectAsState()
    val appSettings by viewModel.settings.collectAsState()
    val biometricReport by viewModel.biometricDetectionReport.collectAsState()

    val canUseBiometrics = appSettings.biometricEnabled &&
        appSettings.preferredBiometricMethod != BiometricMethod.NONE &&
        (biometricReport?.isMethodEnrolled(appSettings.preferredBiometricMethod) ?: true)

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
                showBiometricButton = canUseBiometrics,
                biometricMethodLabel = appSettings.preferredBiometricMethod.displayName,
                autoTriggerBiometrics = appSettings.biometricAutoPromptOnLogin,
                onBiometricLogin = onGlobalBiometricAuth,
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
                onOpenSettings = { viewModel.openSettings() },
                onLockScreen = onManualLockScreen
            )
        }

        // Screen 6: NoteLoginScreen
        AppScreen.NOTE_LOGIN -> {
            BackHandler { viewModel.navigateTo(AppScreen.MAIN) }
            val note = activeNote
            val title = note?.title ?: "Note"
            NoteLoginScreen(
                noteTitle = title,
                errorMessage = noteLoginError,
                onUnlock = { passwordCandidate ->
                    AuthenticateWithPasswordCommand(passwordCandidate) { candidate ->
                        viewModel.unlockNote(candidate, onError = onAuthErrorFeedback)
                    }.execute()
                },
                onBack = { viewModel.navigateTo(AppScreen.MAIN) },
                lockEpoch = lockEpoch,
                showBiometricButton = canUseBiometrics && appSettings.biometricForPrivateNotes,
                biometricMethodLabel = appSettings.preferredBiometricMethod.displayName,
                onBiometricUnlock = { onNoteBiometricAuth(title) },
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
                LaunchedEffect(Unit) { viewModel.navigateTo(AppScreen.MAIN) }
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
                LaunchedEffect(Unit) { viewModel.navigateTo(AppScreen.MAIN) }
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

        // Screen 11: BiometricSetupScreen (first start-up only)
        AppScreen.BIOMETRIC_SETUP -> {
            val report = biometricReport
            if (report != null && report.hasAnyBiometricHardware) {
                BiometricSetupScreen(
                    detectionReport = report,
                    onConfirmSelection = { method -> viewModel.completeBiometricSetup(method) },
                    onSkip = { viewModel.completeBiometricSetup(BiometricMethod.NONE) },
                    onLockScreen = onManualLockScreen
                )
            } else {
                LaunchedEffect(Unit) { viewModel.navigateTo(AppScreen.APP_INTRODUCTION) }
            }
        }

        // Screen 12: SettingsScreen (accessible strictly after global login from MainScreen)
        AppScreen.SETTINGS -> {
            BackHandler { viewModel.navigateTo(AppScreen.MAIN) }
            SettingsScreen(
                settings = appSettings,
                isDebugBuild = isDebugBuild,
                isAccessibilityLockSupported = isAccessibilityLockSupported,
                isAccessibilityLockActive = isAccessibilityLockActive,
                isDeviceAdminActive = isDeviceAdminActive,
                triggerStatuses = triggerStatuses,
                proximityDiagnostic = proximityDiagnostic,
                biometricReport = biometricReport,
                onRequestAccessibilityLock = onRequestAccessibilityLock,
                onRequestDeviceAdmin = onRequestDeviceAdmin,
                onDeactivateDeviceAdmin = onDeactivateDeviceAdmin,
                onUpdateSetting = { key, transform ->
                    UpdateSettingCommand(key) {
                        viewModel.updateSettings(transform)
                    }.execute()
                },
                onToggleTrigger = { triggerId, enabled ->
                    ToggleTriggerCommand(triggerId, enabled) { id, isEnabled ->
                        viewModel.updateSettings { current ->
                            when (id) {
                                ProximityLockTrigger.ID -> current.copy(proximityTriggerEnabled = isEnabled)
                                FaceDownLockTrigger.ID -> current.copy(faceDownTriggerEnabled = isEnabled)
                                else -> current
                            }
                        }
                    }.execute()
                },
                onBack = { viewModel.navigateTo(AppScreen.MAIN) },
                onLockScreen = onManualLockScreen
            )
        }
    }
}
