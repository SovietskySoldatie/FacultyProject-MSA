# Phase 2 Development Plan: Screen-Locking, Extensible Triggers, Biometrics & Settings

## 1. Overview & Architectural Principles

This document defines the modular development plan, package/file organization, and per-component responsibilities for **Phase 2** of **SecureNotes Vault** (`com.example.securevault`, Android / Kotlin / Jetpack Compose / Room).

Phase 2 introduces four tightly coordinated subsystems:
1. **Screen-Locking Measures & Exact Session Resumption** (hardware screen shut-off + mandatory global sign-in on unlock + deterministic state restoration).
2. **Extensible Screen-Lock Triggers & Threaded Execution Engine** (persistent lock button on every screen, proximity sensor, battery-aware face-down sensor fusion via gyroscope + accelerometer variation / proximity, executed on worker threads supporting both polling and HW/OS interrupt modes).
3. **OS Biometrics Auto-Detection & Authentication** (startup hardware/enrollment detection, first-start-up method selection screen, OS `BiometricPrompt` verification).
4. **Post-Login Settings Screen & Persistence** (accessible exclusively from `MainScreen` after global authentication, managing all security, trigger, battery, and biometric preferences).

### Core Design Patterns & Engineering Rules
* **Command Pattern (Primary Behavioral Pattern)**: All user-initiated, sensor-initiated, and OS-initiated security/state transitions are encapsulated as `VaultCommand` implementations (especially `ScreenLockCommand` from Step 1, invoked uniformly by every trigger in Step 2, plus authentication, session-resume, and settings-update commands).
* **Template Method Pattern**: `AbstractScreenLockTrigger` implements `ScreenLockTrigger` and `Runnable`, factoring out thread management, debounce/cooldown, main-thread marshaling, and the two execution modes (`POLLING` vs. `INTERRUPT_DRIVEN`). Concrete triggers implement only their hardware/UI-specific detection logic.
* **Dependency Inversion & Testability**: Android OS APIs (`DevicePolicyManager`, `SensorManager`, `BiometricManager`/`BiometricPrompt`, `BatteryManager`, `PowerManager`) sit behind small, cohesive interfaces so domain logic, state restoration, sensor fusion math, and commands can be unit-tested on the JVM without an emulator.
* **Strict Single Responsibility**: UI composables render state and emit intents/commands; `VaultViewModel` coordinates UI state and delegates to specialized controllers (`SessionLockManager`, `ScreenLockTriggerOrchestrator`, `BiometricAuthController`, `SettingsRepository`).

---

## 2. High-Level Architecture & Class Relationships

```mermaid
flowchart TD
    subgraph UI["Presentation Layer (Jetpack Compose)"]
        Scaffold["VaultScreenScaffold<br/>(Persistent Bottom Lock Button)"]
        Screens["Existing 10 Screens +<br/>BiometricSetupScreen + SettingsScreen"]
    end

    subgraph Commands["Command Layer (command/)"]
        Invoker["MainThreadCommandInvoker<br/>(Main Looper Dispatch + Debounce)"]
        LockCmd["LockScreenCommand<br/>(implements ScreenLockCommand)"]
        ResumeCmd["ResumeAfterLockCommand"]
        BioCmd["AuthenticateWithBiometricsCommand"]
        SetCmd["UpdateSettingCommand"]
    end

    subgraph Lock["Screen-Lock & Session Layer (lock/)"]
        SessionMgr["SessionLockManager<br/>(LockSnapshot & Screen Resume Policy)"]
        DeviceLock["DeviceScreenLockController<br/>(DevicePolicyManager / Fallback)"]
        ScreenRcv["ScreenStateBroadcastReceiver<br/>(SCREEN_OFF / SCREEN_ON / USER_PRESENT)"]
    end

    subgraph Triggers["Extensible Triggers Layer (triggers/)"]
        Orchestrator["ScreenLockTriggerOrchestrator<br/>(Lifecycle & Thread Coordinator)"]
        AbstractTrig["AbstractScreenLockTrigger<br/>(Polling & Interrupt Template Method)"]
        BtnTrig["ManualButtonLockTrigger"]
        ProxTrig["ProximityLockTrigger"]
        FaceTrig["FaceDownLockTrigger<br/>(Gyro + Accel Variation / Prox + BatteryGuard)"]
    end

    subgraph Bio["Biometrics Layer (biometrics/)"]
        BioDetect["BiometricCapabilityDetector"]
        BioAuth["BiometricAuthService<br/>(BiometricPrompt Wrapper)"]
    end

    subgraph Data["Persistence Layer (data/)"]
        SettingsRepo["SettingsRepository + SettingsDao<br/>(Room Schema 3: app_settings)"]
        VaultRepo["VaultRepository (Existing Schemas 1 & 2)"]
    end

    Scaffold --> BtnTrig
    Screens <--> SessionMgr
    BtnTrig --> AbstractTrig
    ProxTrig --> AbstractTrig
    FaceTrig --> AbstractTrig
    Orchestrator --> AbstractTrig
    AbstractTrig -->|"Main-thread dispatch"| Invoker
    Invoker --> LockCmd
    LockCmd --> DeviceLock
    LockCmd --> SessionMgr
    ScreenRcv -->|"User/OS screen-off"| SessionMgr
    ScreenRcv -->|"Screen-on"| Orchestrator
    ResumeCmd --> SessionMgr
    BioCmd --> BioAuth
    Screens --> BioDetect
    SetCmd --> SettingsRepo
    SettingsRepo --> Orchestrator
```

### Trigger & Command Hierarchy

```mermaid
classDiagram
    class VaultCommand {
        <<interface>>
        +execute() CommandResult
    }
    class ScreenLockCommand {
        <<interface>>
        +lockSource() LockTriggerSource
    }
    class LockScreenCommand {
        -deviceLockController: DeviceScreenLockController
        -sessionLockManager: SessionLockManager
        -hapticFeedback: HapticFeedbackController
        +execute() CommandResult
    }
    class ScreenLockTrigger {
        <<interface>>
        +id: String
        +displayName: String
        +executionMode: TriggerExecutionMode
        +isHardwareSupported() Boolean
        +start()
        +stop()
        +isRunning() Boolean
    }
    class AbstractScreenLockTrigger {
        <<abstract>>
        #lockCommand: ScreenLockCommand
        #commandInvoker: MainThreadCommandInvoker
        +run()
        #triggerScreenLock()
        #pollConditionMet() Boolean
        #pollIntervalMs() Long
        #registerInterrupt(onTriggered)
        #unregisterInterrupt()
    }
    class ManualButtonLockTrigger
    class ProximityLockTrigger
    class FaceDownLockTrigger

    VaultCommand <|-- ScreenLockCommand
    ScreenLockCommand <|.. LockScreenCommand
    ScreenLockTrigger <|.. AbstractScreenLockTrigger
    AbstractScreenLockTrigger --> ScreenLockCommand : invokes on Main Thread
    AbstractScreenLockTrigger <|-- ManualButtonLockTrigger
    AbstractScreenLockTrigger <|-- ProximityLockTrigger
    AbstractScreenLockTrigger <|-- FaceDownLockTrigger
```

---

## 3. Code Organization & File Locations

All new production code resides under `app/src/main/java/com/example/securevault/`, grouped into cohesive packages with clear boundaries. Existing files that require minimal, well-scoped updates are marked `(Modified)`.

```text
app/
├── build.gradle.kts                                         (Modified: add androidx.biometric, fragment-ktx, material-icons-extended)
└── src/
    ├── main/
    │   ├── AndroidManifest.xml                              (Modified: declare VaultDeviceAdminReceiver, USE_BIOMETRIC, VIBRATE)
    │   ├── res/
    │   │   └── xml/
    │   │       └── device_admin_policies.xml                (New: <force-lock /> policy declaration)
    │   └── java/com/example/securevault/
    │       ├── MainActivity.kt                              (Modified: extend FragmentActivity; wire Lifecycle, ScreenStateReceiver, TriggerOrchestrator, BiometricPrompt host, CommandInvoker)
    │       │
    │       ├── command/                                     (New: Command Design Pattern core)
    │       │   ├── VaultCommand.kt                          (VaultCommand, CommandResult, LockTriggerSource)
    │       │   ├── ScreenLockCommand.kt                     (Step 1 interface + LockScreenCommand implementation)
    │       │   ├── SessionCommands.kt                       (ResumeAfterLockCommand, ClearSensitiveInputsCommand)
    │       │   ├── AuthCommands.kt                          (AuthenticateWithPasswordCommand, AuthenticateWithBiometricsCommand)
    │       │   ├── SettingsCommands.kt                      (UpdateSettingCommand, ToggleTriggerCommand)
    │       │   └── MainThreadCommandInvoker.kt              (Thread-safe Main Looper dispatcher with cooldown/debounce)
    │       │
    │       ├── lock/                                        (New: Step 1 Screen-Locking & Session Resume)
    │       │   ├── DeviceScreenLockController.kt            (Interface + AndroidDeviceScreenLockController using DevicePolicyManager + fallback)
    │       │   ├── VaultDeviceAdminReceiver.kt              (DeviceAdminReceiver subclass for lockNow() capability)
    │       │   ├── SessionLockManager.kt                    (Lock state machine, LockSessionSnapshot, per-screen resume & password-clear policy)
    │       │   ├── ScreenStateBroadcastReceiver.kt          (Receives ACTION_SCREEN_OFF, ACTION_SCREEN_ON, ACTION_USER_PRESENT)
    │       │   └── HapticFeedbackController.kt              (Interface + AndroidHapticFeedbackController for lock/error pulses)
    │       │
    │       ├── triggers/                                    (New: Step 2 Extensible Screen-Lock Triggers & Threads)
    │       │   ├── ScreenLockTrigger.kt                     (Interface + TriggerExecutionMode enum: POLLING, INTERRUPT_DRIVEN)
    │       │   ├── AbstractScreenLockTrigger.kt             (Abstract Runnable base class implementing thread loop, polling/interrupt dispatch, cooldown)
    │       │   ├── ScreenLockTriggerRegistry.kt             (Extensible catalog registering all triggers; easy to add future triggers)
    │       │   ├── ScreenLockTriggerOrchestrator.kt         (Starts/stops trigger threads on app start, screen-on, screen-off, and settings changes)
    │       │   ├── ui/
    │       │   │   └── ManualButtonLockTrigger.kt           (Trigger backed by persistent bottom lock button on every screen)
    │       │   ├── sensor/
    │       │   │   ├── SensorProvider.kt                    (Hardware abstraction wrapper around Android SensorManager for testability)
    │       │   │   ├── ProximityLockTrigger.kt              (Proximity sensor near-detection trigger: interrupt-driven or polling)
    │       │   │   ├── FaceDownDetector.kt                  (Pure Kotlin sensor-fusion state machine: Gyroscope + (Accel Variation OR Proximity))
    │       │   │   └── FaceDownLockTrigger.kt               (Threaded trigger combining FaceDownDetector + BatteryPolicyGuard)
    │       │   └── battery/
    │       │       └── BatteryPolicyGuard.kt                (Monitors battery level & OS Power Saver to auto-disable heavy sensor triggers)
    │       │
    │       ├── biometrics/                                  (New: Step 3 OS Biometrics Detection & Auth)
    │       │   ├── BiometricMethod.kt                       (Enum/model: FINGERPRINT, FACE, IRIS, STRONG_GENERIC, WEAK_GENERIC, NONE)
    │       │   ├── BiometricCapabilityDetector.kt           (Auto-detects available & enrolled OS biometric methods at startup)
    │       │   ├── BiometricAuthService.kt                  (Interface + AndroidBiometricAuthService wrapping androidx.biometric.BiometricPrompt)
    │       │   └── BiometricAuthResult.kt                   (Sealed result: Success, Failed, Cancelled, Error, NotAvailable)
    │       │
    │       ├── data/
    │       │   ├── db/
    │       │   │   └── AppDatabase.kt                       (Modified: bump to v2, register SettingsEntity & SettingsDao, add MIGRATION_1_2)
    │       │   ├── entity/
    │       │   │   └── SettingsEntity.kt                    (New: Room Schema 3 `app_settings` table)
    │       │   ├── dao/
    │       │   │   └── SettingsDao.kt                       (New: Reactive Flow + upsert queries for settings)
    │       │   └── repository/
    │       │       └── SettingsRepository.kt                (New: Interface + DefaultSettingsRepository mapping entity <-> AppSettings)
    │       │
    │       ├── model/
    │       │   └── AppSettings.kt                           (New: Immutable domain model holding all user preferences & first-run flags)
    │       │
    │       ├── viewmodel/
    │       │   └── VaultViewModel.kt                        (Modified: integrate SessionLockManager, SettingsRepository, hoisted editor/password clear epoch, new AppScreen entries, auth guard for SETTINGS)
    │       │
    │       └── ui/
    │           ├── components/
    │           │   └── VaultScreenScaffold.kt               (New: Shared screen container placing the persistent Lock button in the exact same bottom location on every screen)
    │           ├── BiometricSetupScreen.kt                  (New: First-start-up biometric method selector screen)
    │           ├── SettingsScreen.kt                        (New: Post-login Settings screen accessible only from MainScreen)
    │           ├── AppIntroductionScreen.kt                 (Modified: wrap with VaultScreenScaffold)
    │           ├── AuthScreens.kt                           (Modified: integrate Biometric button on LoginScreen, clear password boxes via lockEpoch, wrap with VaultScreenScaffold)
    │           ├── MainScreen.kt                            (Modified: add Settings action button in TopAppBar, wrap with VaultScreenScaffold)
    │           └── NoteScreens.kt                           (Modified: hoist NoteEditScreen draft state for exact lock resume, clear NoteLoginScreen/NotePrivacyScreen password boxes on lock, optional bio unlock on NoteLoginScreen, wrap with VaultScreenScaffold)
    │
    └── test/java/com/example/securevault/
        ├── CommandAndLockTest.kt                            (New: Command execution, MainThreadCommandInvoker debounce, LockScreenCommand)
        ├── SessionLockManagerTest.kt                        (New: Lock & resume matrix across all 12 screens, password clearing, global login restart)
        ├── TriggerEngineTest.kt                             (New: AbstractScreenLockTrigger polling & interrupt thread modes, lifecycle start/stop)
        ├── FaceDownDetectorTest.kt                          (New: Gyro + Accel variation, Gyro + Proximity, lying-in-bed rejection, battery guard disable)
        ├── BiometricDetectorAndAuthTest.kt                  (New: First-startup detection, selection persistence, Bio API result handling)
        └── SettingsRepositoryAndViewModelTest.kt            (New: Settings persistence, MainScreen-only access guard, reactive trigger reconfiguration)
```

---

## 4. Detailed Module Responsibilities & Design Specifications

### Phase 2.0 — Command Pattern Infrastructure (`command/`)

| File | Types | Responsibility |
| :--- | :--- | :--- |
| `VaultCommand.kt` | `interface VaultCommand`, `sealed class CommandResult`, `enum class LockTriggerSource` | Base contract for all executable commands (`execute(): CommandResult`). Defines sources (`MANUAL_BUTTON`, `PROXIMITY_SENSOR`, `FACE_DOWN_SENSOR`, `OS_SCREEN_OFF`) for telemetry/logging and state-machine decisions. |
| `ScreenLockCommand.kt` | `interface ScreenLockCommand : VaultCommand`, `class LockScreenCommand` | **Step 1 command interface** consumed by all Step 2 triggers. `LockScreenCommand.execute()` atomically: (1) notifies `SessionLockManager.onLockRequested(source)` so app state transitions to locked and sensitive fields are flagged for wipe, (2) fires optional lock haptic pulse via `HapticFeedbackController`, and (3) invokes `DeviceScreenLockController.lockDeviceScreen()` to shut off the screen. |
| `SessionCommands.kt` | `ResumeAfterLockCommand`, `ClearSensitiveInputsCommand` | Encapsulates post-authentication restoration of the exact pre-lock screen/draft state, and explicit clearing of password fields across sign-in screens. |
| `AuthCommands.kt` | `AuthenticateWithPasswordCommand`, `AuthenticateWithBiometricsCommand` | Encapsulates global login and note-unlock attempts under a uniform command contract so password and biometric paths converge on the same success/failure post-conditions (including resuming after screen-lock). |
| `SettingsCommands.kt` | `UpdateSettingCommand`, `ToggleTriggerCommand` | Persists a setting update to `SettingsRepository` and immediately synchronizes affected runtime subsystems (e.g., starting/stopping a trigger thread in `ScreenLockTriggerOrchestrator`). |
| `MainThreadCommandInvoker.kt` | `interface CommandDispatcher`, `class MainThreadCommandInvoker` | Accepts `VaultCommand` invocations from **any background thread** (e.g., sensor polling/interrupt threads) and posts `command.execute()` onto `Looper.getMainLooper()`. Enforces a configurable debounce window (e.g., 1000 ms for lock commands) so simultaneous proximity + face-down events execute only once. |

---

### Phase 2.1 — Screen-Locking Measures & Exact State Resumption (`lock/`, `viewmodel/`)

#### 1a. Device Screen Shut-Off (`DeviceScreenLockController.kt`, `VaultDeviceAdminReceiver.kt`)
* **Platform Constraint**: Non-system Android apps cannot invoke `PowerManager.goToSleep()`. The official Android API to immediately lock the device and turn off the screen is `DevicePolicyManager.lockNow()`.
* **`VaultDeviceAdminReceiver`**: Extends `DeviceAdminReceiver`, registered in `AndroidManifest.xml` with `res/xml/device_admin_policies.xml` declaring `<force-lock />`.
* **`AndroidDeviceScreenLockController`**:
  * `isDeviceAdminActive(): Boolean` — queries `devicePolicyManager.isAdminActive(componentName)`.
  * `createEnableAdminIntent(): Intent` — creates `DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN` intent with clear user explanation text (invoked from Settings or first-time prompt).
  * `lockDeviceScreen(): ScreenLockOutcome`:
    * If Device Admin is active: calls `devicePolicyManager.lockNow()` -> physically turns off the device screen and triggers OS keyguard. Returns `ScreenLockOutcome.HARDWARE_SCREEN_OFF`.
    * If Device Admin is **not** active: enforces app-level lock immediately (navigates to `LOGIN` / obscures content via `FLAG_SECURE`) and returns `ScreenLockOutcome.APP_LOCK_ONLY_ADMIN_MISSING` so the app never silently fails to protect sensitive notes.
* **Window Security**: Apply `WindowManager.LayoutParams.FLAG_SECURE` in `MainActivity` (configurable or default ON) so Android's Recents switcher snapshot never leaks decrypted notes when locking.

#### 1b. OS/User Screen-Off Detection & Exact Resume Behavior (`ScreenStateBroadcastReceiver.kt`, `SessionLockManager.kt`)
* **`ScreenStateBroadcastReceiver`**:
  * Dynamically registered in `MainActivity` (or `Application`) for:
    * `Intent.ACTION_SCREEN_OFF` -> invokes `SessionLockManager.onScreenTurnedOff()` (covers both hardware power-button press, OS inactivity timeout, AND app-triggered `lockNow()`) and invokes `ScreenLockTriggerOrchestrator.stopAll()` to avoid running sensors while the screen is dark.
    * `Intent.ACTION_SCREEN_ON` / `Intent.ACTION_USER_PRESENT` -> notifies `ScreenLockTriggerOrchestrator.startEnabledTriggers()` when the app is in the foreground.
* **`SessionLockManager`**:
  * Maintains:
    * `isGloballyAuthenticated: StateFlow<Boolean>` — tracks whether the user has passed global login in the current unlocked session.
    * `pendingResumeScreen: AppScreen?` — the exact screen active prior to screen-lock.
    * `loginMode: StateFlow<LoginMode>` — `NORMAL` (goes to `MAIN` on success) vs. `REAUTH_RESUME` (executes `ResumeAfterLockCommand` to return to `pendingResumeScreen` on success).
    * `lockEpoch: StateFlow<Int>` — monotonically incremented on every screen-lock event. Sign-in screens key their local password `remember(lockEpoch)` state on this counter (or clear hoisted password state) so passwords in boxes are **guaranteed to be deleted** on lock.

#### Screen-by-Screen Lock & Resume Matrix

| Screen Active at Screen-Lock | Master Password Set? | Action on Screen-Lock | Behavior After Global Sign-In (`LoginScreen`) | State Preserved? |
| :--- | :--- | :--- | :--- | :--- |
| `LOGIN` (Global Sign-In) | Yes | **Restart `LOGIN`**: clear password input box, clear error message, reset biometric prompt state, stay in `LoginMode.NORMAL`. | Navigates to `MAIN` (standard login flow). | No (intentionally restarted). |
| `APP_INTRODUCTION` | Yes | Set `pendingResumeScreen = APP_INTRODUCTION` (or stay ready for login), require `LOGIN` in `REAUTH_RESUME` (or `NORMAL` if user was not authenticated yet; see note below). | Resumes `APP_INTRODUCTION` (or `MAIN` if direct login). | Yes. |
| `APP_INTRODUCTION` / `SET_PASSWORD` | **No** (initial setup) | Clear password boxes on `SET_PASSWORD` (`lockEpoch++`). Cannot require global sign-in because no master password exists yet. | N/A (remains on current setup screen with empty password fields). | Password boxes cleared. |
| `RESET_PASSWORD` | Yes | Clear old-password box (`lockEpoch++`), save `pendingResumeScreen = RESET_PASSWORD`, switch to `LOGIN` (`REAUTH_RESUME`). | Resumes `RESET_PASSWORD` with **empty password box**. | Screen restored; password deleted. |
| `SET_PASSWORD` (during reset) | Yes | Clear new & confirm password boxes (`lockEpoch++`), save `pendingResumeScreen = SET_PASSWORD`, switch to `LOGIN` (`REAUTH_RESUME`). | Resumes `SET_PASSWORD` with **empty password boxes**. | Screen restored; passwords deleted. |
| `NOTE_LOGIN` | Yes | Clear note-password box (`lockEpoch++`), preserve `activeNote`, save `pendingResumeScreen = NOTE_LOGIN`, switch to `LOGIN` (`REAUTH_RESUME`). | Resumes `NOTE_LOGIN` for the same `activeNote` with **empty password box**. | `activeNote` preserved; password deleted. |
| `MAIN` | Yes | Save `pendingResumeScreen = MAIN`, switch to `LOGIN` (`REAUTH_RESUME`). | Resumes `MAIN` exactly as left (same note list & scroll position). | Full state preserved. |
| `NOTE_MAIN` | Yes | Preserve `activeNote`, save `pendingResumeScreen = NOTE_MAIN`, switch to `LOGIN` (`REAUTH_RESUME`). | Resumes `NOTE_MAIN` for the exact same `activeNote`. | Full state preserved. |
| `NOTE_EDIT` | Yes | Preserve `activeNote` AND hoisted unsaved `editDraftTitle` / `editDraftContent` in `VaultViewModel`, save `pendingResumeScreen = NOTE_EDIT`, switch to `LOGIN` (`REAUTH_RESUME`). | Resumes `NOTE_EDIT` with unsaved title & content intact. | Full state preserved. |
| `NOTE_PRIVACY` | Yes | Preserve `activeNote`, `privacyReturnScreen`, and creation drafts; clear password textbox (`lockEpoch++`), save `pendingResumeScreen = NOTE_PRIVACY`, switch to `LOGIN` (`REAUTH_RESUME`). | Resumes `NOTE_PRIVACY` for the same note/draft with cleared password input. | Context preserved; password box cleared. |
| `NOTE_CREATION` | Yes | Preserve hoisted `creationDraftTitle`, `creationDraftContent`, `creationDraftPassword`, save `pendingResumeScreen = NOTE_CREATION`, switch to `LOGIN` (`REAUTH_RESUME`). | Resumes `NOTE_CREATION` with all unsaved draft fields intact. | Full state preserved. |
| `SETTINGS` | Yes | Save `pendingResumeScreen = SETTINGS`, switch to `LOGIN` (`REAUTH_RESUME`). | Resumes `SETTINGS` exactly as left. | Full state preserved. |
| `BIOMETRIC_SETUP` | No / Yes | If password set: save `pendingResumeScreen = BIOMETRIC_SETUP`, switch to `LOGIN` (`REAUTH_RESUME`). If password not set: stay on `BIOMETRIC_SETUP`. | Resumes `BIOMETRIC_SETUP`. | Full state preserved. |

> **Important Refactoring Note for `NoteEditScreen`**: Currently `NoteEditScreen` stores `title` and `content` inside local `remember(initialNote.id)` state. Moving them to `VaultViewModel` (`editDraftTitle`, `editDraftContent`, initialized when entering `NOTE_EDIT`) is required so switching to `LOGIN` and back does not destroy unsaved edits.
> **Back-Button Guard in `REAUTH_RESUME` Mode**: When `LoginScreen` is displayed in `REAUTH_RESUME` mode, pressing Back must **never** return to the locked screen; instead, it clears `pendingResumeScreen` and navigates safely to `APP_INTRODUCTION` (logging out the session).

```mermaid
sequenceDiagram
    participant Trigger as Trigger / OS Screen-Off
    participant Invoker as MainThreadCommandInvoker
    participant LockCmd as LockScreenCommand
    participant Session as SessionLockManager
    participant Device as DeviceScreenLockController
    participant UI as VaultApp / LoginScreen

    Trigger->>Invoker: dispatch(LockScreenCommand)
    Invoker->>LockCmd: execute() [on Main Thread]
    LockCmd->>Session: onLockRequested(source)
    Session->>Session: increment lockEpoch (clears password boxes)
    Session->>Session: snapshot currentScreen (unless LOGIN)
    Session->>UI: emit currentScreen = LOGIN (mode = REAUTH_RESUME)
    LockCmd->>Device: lockDeviceScreen() [DevicePolicyManager.lockNow()]
    Note over UI,Device: Device screen turns off; TriggerOrchestrator stops worker threads

    Note over UI,Device: User wakes phone -> ACTION_SCREEN_ON -> TriggerOrchestrator restarts enabled threads
    UI->>UI: User authenticates via Password or BiometricPrompt
    UI->>Session: onGlobalAuthSucceeded()
    Session->>UI: ResumeAfterLockCommand -> restore pendingResumeScreen & drafts
```

---

### Phase 2.2 — Extensible Screen-Lock Triggers & Threading Engine (`triggers/`)

#### 2a, 2b, 2c, 2d. Abstract Base & Execution Modes
* **`ScreenLockTrigger` (interface)**:
  * `val id: String` (unique stable key, e.g., `"manual_button"`, `"proximity"`, `"face_down"`).
  * `val displayName: String`
  * `val executionMode: TriggerExecutionMode` (`POLLING` or `INTERRUPT_DRIVEN`)
  * `fun isHardwareSupported(): Boolean`
  * `fun start()` / `fun stop()` / `fun isRunning(): Boolean`
* **`AbstractScreenLockTrigger` (abstract class implementing `ScreenLockTrigger` and `Runnable`)**:
  * Owns a dedicated worker `Thread` (`"VaultTrigger-$id"`) started in `start()` and interrupted/joined cleanly in `stop()`.
  * `final override fun run()` implements the **Template Method** for the two required execution paths:
    1. **`TriggerExecutionMode.POLLING`**:
       ```kotlin
       onStartPolling()
       try {
           while (running && !Thread.currentThread().isInterrupted) {
               if (pollConditionMet()) {
                   triggerScreenLock()
               }
               Thread.sleep(pollIntervalMs())
           }
       } catch (_: InterruptedException) {
           // Clean shutdown
       } finally {
           onStopPolling()
       }
       ```
    2. **`TriggerExecutionMode.INTERRUPT_DRIVEN`**:
       * Prepares a dedicated thread `HandlerThread` / `Looper` (or `CountDownLatch` shutdown barrier) on the worker thread.
       * Calls `registerInterrupt { triggerScreenLock() }` so HW/OS callbacks execute off the UI thread and marshal the lock event to the app's main thread.
       * Blocks/loops until `stop()` triggers cleanup, then executes `unregisterInterrupt()` in a `finally` block so sensors/listeners never leak.
  * `protected fun triggerScreenLock()`:
    * Checks cooldown timestamp (`minCooldownMs`), then calls `commandInvoker.dispatch(lockCommand)` to invoke the Step 1 `ScreenLockCommand` on the **app's main thread**.
* **`ScreenLockTriggerRegistry` & `ScreenLockTriggerOrchestrator`**:
  * `ScreenLockTriggerRegistry` holds the extensible list of all `ScreenLockTrigger` instances; adding a future trigger (e.g., Shake, Light, Geofence) only requires adding one subclass and registering it here.
  * `ScreenLockTriggerOrchestrator` subscribes to `SettingsRepository` and Activity/Screen lifecycle events:
    * **On App Start (`onStart`/`onResume`) & Screen Turn-On (`ACTION_SCREEN_ON`)**: Launches threads for all triggers that are both hardware-supported and enabled in `AppSettings` (and allowed by `BatteryPolicyGuard`).
    * **On Screen Turn-Off (`ACTION_SCREEN_OFF`) or App Background (`onStop`)**: Stops all sensor threads cleanly to conserve battery and prevent background lock loops.
    * **On Settings Change**: Starts or stops individual trigger threads live without restarting the app.

#### 2a(i). Persistent Lock Button on Every Screen (`ManualButtonLockTrigger.kt`, `VaultScreenScaffold.kt`)
* **`VaultScreenScaffold`**:
  * A reusable Compose wrapper used by **every** screen (`AppIntroductionScreen`, `LoginScreen`, `ResetPasswordScreen`, `SetPasswordScreen`, `MainScreen`, `NoteLoginScreen`, `NoteMainScreen`, `NoteEditScreen`, `NotePrivacyScreen`, `NoteCreationScreen`, `BiometricSetupScreen`, `SettingsScreen`).
  * Renders a consistent Material 3 `bottomBar` (`Surface` with `navigationBarsPadding()`) containing a prominent **"Lock Screen"** button anchored in the exact same bottom location across every screen.
  * Because it occupies `Scaffold`'s `bottomBar`, Material 3 automatically raises all existing screen content, action buttons (`NoteMainScreen` 2x2 grid, `NoteEditScreen` Back/Save, `AuthScreens` buttons), and `MainScreen`'s `+` `FloatingActionButton` above the lock bar with zero overlap.
* **`ManualButtonLockTrigger`**:
  * Extends `AbstractScreenLockTrigger` with `TriggerExecutionMode.INTERRUPT_DRIVEN`.
  * `registerInterrupt` binds an event callback invoked by the `VaultScreenScaffold` button's `onClick`, routing the click through the exact same `triggerScreenLock()` -> `MainThreadCommandInvoker` -> `LockScreenCommand` pipeline.

#### 2a(ii). Proximity Sensor Trigger (`ProximityLockTrigger.kt`)
* Uses `SensorProvider` (`Sensor.TYPE_PROXIMITY`).
* **Default Mode**: `INTERRUPT_DRIVEN` — registers a `SensorEventListener` on the trigger's worker `Handler` (Android's proximity sensor is an on-change hardware wake-up interrupt sensor, drawing minimal power).
* **Optional Polling Mode**: Also supports `POLLING` mode (reads cached latest proximity state periodically) to demonstrate both modes configurable via Settings if desired.
* **Trigger Condition**: `distance < min(sensor.maximumRange, NEAR_THRESHOLD_CM)` (typically `distance == 0f` or `< 5.0f cm`).
* **Anti-Accidental-Tap Guard**: Optional brief hold/confirmation or immediate trigger (configurable, default immediate like phone calls, ignoring stale initial `NEAR` event if the app starts already covered until it transitions `FAR -> NEAR` or after a short arming delay of ~500 ms so the user doesn't get stuck in an instant re-lock loop).

#### 2a(iii). Face-Down Trigger with Lying-in-Bed Rejection & Battery Awareness (`FaceDownDetector.kt`, `FaceDownLockTrigger.kt`, `BatteryPolicyGuard.kt`)
* **Problem to Solve**: Checking raw gravity ($a_z < -9.0\text{ m/s}^2$) alone falsely locks the phone when a user is lying in bed holding the phone upside-down above their face.
* **Sensor-Fusion Rule**:
  $$\text{Trigger} \iff G_{\text{flip}} \land \bigl(A_{\text{variation}} \lor P_{\text{near}}\bigr)$$

```mermaid
flowchart LR
    Gyro["Gyroscope<br/>(TYPE_GYROSCOPE)"] -->|"Integrate pitch/roll |Δθ| ≥ 120°<br/>within 1.8 s window"| G{"G_flip:<br/>Active Flip Motion?"}
    Accel["Accelerometer<br/>(TYPE_ACCELEROMETER)"] -->|"Sliding-window Δa variation:<br/>flip-impact spike -> flat stillness<br/>(σ_a < σ_still & a_z < -8.5 m/s²)"| A{"A_variation:<br/>Placed Still?"}
    Prox["Proximity Sensor<br/>(TYPE_PROXIMITY)"] -->|"d < maxRange"| P{"P_near:<br/>Screen Covered?"}

    G -->|"Yes"| Combine{"A_variation OR P_near?"}
    A --> Combine
    P --> Combine
    Combine -->|"Yes"| Lock["triggerScreenLock()<br/>(Main Thread)"]
    G -->|"No (e.g., steady in bed)"| Ignore["Ignore"]
    Combine -->|"No (held in air, hand micro-motion)"| Ignore
```

* **`FaceDownDetector` (Pure Kotlin, 100% JVM unit-testable)**:
  * **Gyroscope Gate ($G_{\text{flip}}$)**: Integrates angular velocity $(\omega_x, \omega_y)$ over `dt` inside a sliding time window (`WINDOW_MS = 1800ms`). Marks a recent intentional flip gesture if cumulative pitch or roll exceeds `flipAngleThresholdRad` (default $\approx 120^\circ = 2.09\text{ rad}$), paired with peak angular velocity exceeding a minimum deliberate-turn rate (`minAngularSpeedRadPerSec`) so slow repositioning in bed does not arm the gate.
  * **Accelerometer Variation Gate ($A_{\text{variation}}$)**: Operates on **variation** (not just instantaneous reading):
    * Maintains a short ring buffer of recent accelerometer magnitude deltas $\Delta a_i = \|\vec{a}_i - \vec{a}_{i-1}\|$ and rolling variance $\sigma_a$.
    * Requires: (1) a transition variation spike during the flip/placement phase ($\max \Delta a > \Delta a_{\text{motion}}$), followed by (2) stabilization on a flat surface ($\sigma_a < \sigma_{\text{still}}$ for ~300–400 ms) while inverted ($a_z < -8.5\text{ m/s}^2$).
    * Holding the phone upside-down in bed exhibits continuous hand micro-tremor/drift without a placement impact-to-stillness profile, preventing false triggers.
  * **Proximity Gate ($P_{\text{near}}$)**: If the device's proximity sensor reports `NEAR` concurrently with $G_{\text{flip}}$ (screen placed face-down onto desk/bed/surface), confirms face-down immediately without waiting for full stillness stabilization.
  * **Graceful Sensor Degradation**: `isHardwareSupported()` requires `TYPE_GYROSCOPE` AND (`TYPE_ACCELEROMETER` OR `TYPE_PROXIMITY`). If gyroscope is absent on a device, `FaceDownLockTrigger` cleanly reports unsupported in Settings.
* **`BatteryPolicyGuard`**:
  * Reads battery percentage (`BatteryManager`) and OS Power Saver state (`PowerManager.isPowerSaveMode`), plus listens to `ACTION_BATTERY_LOW`, `ACTION_BATTERY_OKAY`, and `PowerManager.ACTION_POWER_SAVE_MODE_CHANGED`.
  * When `settings.disableFaceDownOnLowBattery` is enabled and (`batteryPct <= settings.lowBatteryThresholdPct` OR `isPowerSaveMode`), automatically pauses `FaceDownLockTrigger` and surfaces an explanatory status note in `SettingsScreen` ("Paused automatically due to low battery / Power Saver"). Resumes automatically once charging / above threshold.
* **Execution Mode**: Supports both `INTERRUPT_DRIVEN` (registering batched `SensorEventListener` at `SENSOR_DELAY_GAME`/`SENSOR_DELAY_UI` on the worker thread) and `POLLING` (evaluating the `FaceDownDetector` sliding window at `pollIntervalMs`, e.g., 50–100 ms, while reading buffered sensor values).

---

### Phase 2.3 — Biometrics Auto-Detection & OS Bio API Authentication (`biometrics/`, `ui/BiometricSetupScreen.kt`)

#### Platform Prerequisite
* Update `MainActivity` from `ComponentActivity` to `FragmentActivity` (required by `androidx.biometric.BiometricPrompt`), and add `androidx.biometric:biometric` (e.g., `1.1.0` or `1.2.0-alpha05`) and `androidx.fragment:fragment-ktx` to `app/build.gradle.kts` and `gradle/libs.versions.toml`.
* Add `<uses-permission android:name="android.permission.USE_BIOMETRIC" />` to `AndroidManifest.xml`.

#### 3a. Startup Auto-Detection & First-Start-Up Selection
* **`BiometricMethod.kt`**:
  * Represents detected options: `FINGERPRINT`, `FACE`, `IRIS`, `DEVICE_BIOMETRIC_STRONG`, `DEVICE_BIOMETRIC_WEAK`, `NONE` (Password only), together with `BiometricCapabilityInfo(method, isHardwarePresent, isEnrolled, authenticatorStrength)`.
* **`BiometricCapabilityDetector.kt`**:
  * Runs automatically at app startup.
  * Queries `BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG)` and `canAuthenticate(BIOMETRIC_WEAK)` to determine OS-level biometric readiness and enrollment.
  * Queries `PackageManager.hasSystemFeature(...)` for `FEATURE_FINGERPRINT`, `FEATURE_FACE`, and `FEATURE_IRIS` (API 29+) to enumerate the concrete biometric modalities present on the hardware.
  * Produces a `BiometricDetectionReport(availableMethods, hasEnrolledBiometrics, osStatus)`.
* **First-Start-Up Flow (`BiometricSetupScreen.kt`)**:
  * Triggered **only when `settings.biometricSetupCompleted == false`** at startup (after detection completes):
    * If at least one biometric method is detected on the device, presents `AppScreen.BIOMETRIC_SETUP` showing the auto-detected list of available biometric methods (indicating whether biometrics are currently enrolled in Android Settings, with a radio/selectable list + "Skip / Use Password Only" option).
    * Upon confirmation ("Save & Continue" or "Skip"), persists `biometricSetupCompleted = true`, `biometricEnabled`, and `preferredBiometricMethod` in `SettingsRepository` and navigates to `AppScreen.APP_INTRODUCTION`.
    * If **no** biometric hardware is detected on the device, automatically persists `biometricSetupCompleted = true`, `biometricEnabled = false`, and routes straight to `AppScreen.APP_INTRODUCTION` without unnecessary friction.
  * Never shown again on subsequent startups; users can always adjust their choice later in `SettingsScreen`.

#### 3b. OS Biometric API Login Validation (`BiometricAuthService.kt`)
* **`AndroidBiometricAuthService`**:
  * Wraps `BiometricPrompt(fragmentActivity, ContextCompat.getMainExecutor(context), callback)`.
  * Maps the user's chosen `BiometricMethod` to the corresponding `BiometricPrompt.PromptInfo.Builder().setAllowedAuthenticators(...)` (`BIOMETRIC_STRONG` for Fingerprint/Iris/Strong, `BIOMETRIC_STRONG or BIOMETRIC_WEAK` when Face/Weak is selected), with `setNegativeButtonText("Use Password")` so password fallback is always available.
  * Translates OS callbacks strictly into `BiometricAuthResult`:
    * `onAuthenticationSucceeded` -> `BiometricAuthResult.Success` -> unlocks global session (or resumes `pendingResumeScreen` via `ResumeAfterLockCommand`) or unlocks `PrivateNote` on `NoteLoginScreen`.
    * `onAuthenticationFailed` -> `BiometricAuthResult.Failed` (triggers optional double haptic error pulse; prompt remains open for retry).
    * `onAuthenticationError` -> `BiometricAuthResult.Cancelled` or `BiometricAuthResult.Error(code, message)` (clean fallback to password textbox).
* **Zero Raw Biometric Handling**: All cryptographic/template matching happens strictly inside Android's Biometric HAL / TEE.

---

### Phase 2.4 — Settings Persistence & Settings Screen (`data/`, `model/AppSettings.kt`, `ui/SettingsScreen.kt`)

#### Data Model & Room Schema 3
* **`AppSettings` (`model/AppSettings.kt`)**:
  * `biometricSetupCompleted: Boolean = false`
  * `biometricEnabled: Boolean = false`
  * `preferredBiometricMethod: BiometricMethod = BiometricMethod.NONE`
  * `biometricAutoPromptOnLogin: Boolean = false`
  * `biometricForPrivateNotes: Boolean = false`
  * `requireSignInOnScreenLock: Boolean = true`
  * `enableHapticFeedback: Boolean = true`
  * `proximityTriggerEnabled: Boolean = false`
  * `proximityExecutionMode: TriggerExecutionMode = TriggerExecutionMode.INTERRUPT_DRIVEN`
  * `proximityPollIntervalMs: Long = 250L`
  * `faceDownTriggerEnabled: Boolean = false`
  * `faceDownExecutionMode: TriggerExecutionMode = TriggerExecutionMode.INTERRUPT_DRIVEN`
  * `faceDownUseProximityAssist: Boolean = true`
  * `faceDownFlipAngleDeg: Float = 120f`
  * `faceDownAccelVariationThreshold: Float = 2.0f`
  * `disableFaceDownOnLowBattery: Boolean = true`
  * `lowBatteryThresholdPct: Int = 20`
* **`SettingsEntity` & `SettingsDao` & `AppDatabase` (v1 -> v2)**:
  * Single-row Room table `app_settings` (`id = 1`) in `secure_vault.db`.
  * Explicit `MIGRATION_1_2` creating `app_settings` with safe defaults so existing user notes and master password are never wiped on upgrade.
  * Exposed reactively as `Flow<AppSettings>` via `SettingsRepository`.

#### Settings UI & Access Control (`SettingsScreen.kt`, `MainScreen.kt`, `VaultViewModel.kt`)
* **Strict Access Guard (4a)**:
  * Settings button (gear icon / "Settings" action) is rendered **only** in `MainScreen`'s `TopAppBar`.
  * `VaultViewModel.openSettings()` checks `sessionLockManager.isGloballyAuthenticated.value`; if `false`, refuses navigation and redirects to `AppScreen.LOGIN`.
  * Back button & system `BackHandler` return directly to `AppScreen.MAIN`.
* **Settings Sections (4b)**:
  1. **Screen-Lock & Device Permissions**:
     * Device Administrator status indicator + button to grant/manage screen-off permission (`DevicePolicyManager`).
     * Toggle: Require sign-in after screen-lock (default ON).
     * Toggle: Haptic feedback on emergency lock / auth error.
  2. **Automatic Lock Triggers**:
     * **Proximity Sensor**: Toggle ON/OFF, execution mode selector (`Interrupt-driven` vs `Polling`), polling interval slider (when `Polling` selected), hardware support status.
     * **Face-Down Detection**: Toggle ON/OFF, execution mode selector (`Interrupt-driven` vs `Polling`), flip-angle & accelerometer-variation sensitivity sliders, toggle for Proximity assist, hardware support status, live Battery Guard paused badge if triggered.
     * **Battery Protection**: Toggle "Auto-disable Face-Down on low battery / Power Saver" + battery threshold slider (10%–40%).
  3. **Biometrics**:
     * Toggle: Enable Biometric Login (disabled with explanation if no biometrics enrolled on device).
     * Selector: Preferred biometric method (populated from `BiometricCapabilityDetector` results).
     * Toggle: Auto-open biometric prompt on `LoginScreen`.
     * Toggle: Allow biometrics to unlock `PrivateNote`s (in addition to note password).

---

## 5. Phased Implementation Roadmap (Incremental Milestones)

To keep changes modular, reviewable, and continuously verified by tests:

1. **Milestone A — Command Infrastructure & Settings Persistence**
   * Implement `command/` interfaces & `MainThreadCommandInvoker`.
   * Add `AppSettings`, `SettingsEntity`, `SettingsDao`, `SettingsRepository`, and `AppDatabase` v2 (`MIGRATION_1_2`).
   * Write unit tests for commands, debouncing, and settings persistence.
2. **Milestone B — Screen-Locking Action & Session Resumption (Step 1)**
   * Implement `VaultDeviceAdminReceiver`, `DeviceScreenLockController`, `HapticFeedbackController`, `ScreenStateBroadcastReceiver`, and `SessionLockManager`.
   * Hoist `NoteEditScreen` drafts into `VaultViewModel` and add `lockEpoch` password clearing across all sign-in screens.
   * Implement `VaultScreenScaffold` with the persistent bottom Lock button across all screens.
   * Write `SessionLockManagerTest` validating every row of the Screen-by-Screen Lock & Resume Matrix.
3. **Milestone C — Extensible Trigger Engine, Threads & Sensors (Step 2)**
   * Implement `ScreenLockTrigger`, `AbstractScreenLockTrigger` (`POLLING` + `INTERRUPT_DRIVEN`), `ScreenLockTriggerRegistry`, `ScreenLockTriggerOrchestrator`, and `ManualButtonLockTrigger`.
   * Implement `SensorProvider`, `ProximityLockTrigger`, `FaceDownDetector`, `BatteryPolicyGuard`, and `FaceDownLockTrigger`.
   * Wire lifecycle start/stop in `MainActivity` (app start, `ACTION_SCREEN_ON`, `ACTION_SCREEN_OFF`).
   * Write `TriggerEngineTest` and `FaceDownDetectorTest` (including lying-in-bed negative test cases and battery-saver cutoff tests).
4. **Milestone D — Biometrics Auto-Detection & Auth (Step 3)**
   * Migrate `MainActivity` to `FragmentActivity` and add `androidx.biometric`.
   * Implement `BiometricCapabilityDetector`, `BiometricAuthService`, `BiometricSetupScreen`, and integrate biometric login into `LoginScreen` (and optionally `NoteLoginScreen`).
   * Write `BiometricDetectorAndAuthTest`.
5. **Milestone E — Settings Screen & End-to-End Integration (Step 4)**
   * Implement `SettingsScreen`, add `MainScreen` entry point with global-auth guard, wire all `UpdateSettingCommand` / `ToggleTriggerCommand` actions.
   * Write `SettingsRepositoryAndViewModelTest` and perform full device/emulator verification across all Phase 1 + Phase 2 flows.

---

## 6. Verification & Testing Strategy

### Automated JVM Unit Tests (`app/src/test/`)
* **`CommandAndLockTest`**: Verifies `LockScreenCommand` invokes session lock + device screen lock, verifies `MainThreadCommandInvoker` dispatches onto main thread and suppresses duplicate bursts within the debounce window.
* **`SessionLockManagerTest`**: Exhaustively tests all 12 `AppScreen` states on screen-lock -> confirms `LOGIN` restarts cleanly, sign-in screens (`RESET_PASSWORD`, `SET_PASSWORD`, `NOTE_LOGIN`, `NOTE_PRIVACY`) clear password boxes via `lockEpoch`, authenticated screens (`MAIN`, `NOTE_MAIN`, `NOTE_EDIT`, `NOTE_CREATION`, `SETTINGS`) resume with preserved drafts/active note, and Back on `REAUTH_RESUME` login never leaks back to locked content.
* **`TriggerEngineTest`**: Tests `AbstractScreenLockTrigger` in both `POLLING` mode (periodic evaluation + clean `Thread.interrupt()` shutdown) and `INTERRUPT_DRIVEN` mode (register/trigger/unregister lifecycle), plus `ScreenLockTriggerOrchestrator` start on screen-on / stop on screen-off.
* **`FaceDownDetectorTest`**: Feeds synthetic gyroscope + accelerometer + proximity time-series:
  * Deliberate flip + placement stillness -> **triggers**.
  * Deliberate flip + proximity near -> **triggers**.
  * Lying in bed (steady $a_z \approx -9.8$, no flip gyro impulse, proximity far, slight hand tremor) -> **does NOT trigger**.
  * Gentle tilt without full flip -> **does NOT trigger**.
  * Low battery / Power Saver active with battery guard enabled -> **trigger paused**.
* **`BiometricDetectorAndAuthTest`**: Tests capability detection mapping, first-startup-only `BIOMETRIC_SETUP` routing (skipped when already completed or no hardware), and `BiometricAuthResult` handling (`Success` resumes pre-lock screen, `Error`/`Cancelled` preserves password fallback).
* **`SettingsRepositoryAndViewModelTest`**: Verifies `SETTINGS` access is blocked before global login and allowed from `MAIN`, verifies Room persistence defaults & updates, and verifies live trigger reconfiguration.

### On-Device Hardware Verification Checklist
* Grant Device Admin -> tap bottom "Lock Screen" button on each screen -> verify physical screen shut-off -> wake device -> verify `LoginScreen` appears -> authenticate -> verify exact screen & unsaved edit resumption (and cleared password boxes on sign-in screens).
* Press physical power button while on `NOTE_EDIT` and `NOTE_LOGIN` -> wake device -> verify identical re-auth & resume behavior.
* Cover proximity sensor -> verify instant screen-off & lock.
* Flip phone face-down onto a desk -> verify lock; lie down holding phone upside-down overhead -> verify NO false lock.
* Enable OS Battery Saver -> verify Face-Down trigger pauses gracefully.
* Fresh install on biometric-capable device -> verify `BiometricSetupScreen` appears once at first start-up, saves choice, does not reappear on next launch, and validates login via OS biometric prompt.
