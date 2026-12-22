# System Requirements and UML Architecture Diagrams

This document defines the formal software-hardware codesign architecture, system requirements, and UML diagrams for the SecureNotes Vault (updated through Phase 2: Screen-Locking, Extensible Triggers, OS Biometrics & Settings).

---

## 1. Components View and Component Interactions

The following high-level component diagram illustrates the primary functional blocks of the Mobile Systems and Apps (MSA) architecture and the consolidated relationships between them.

```mermaid
flowchart TD
    subgraph SoftwareDomain["Software Architecture (com.example.securevault)"]
        UIView["UI / Presentation Layer (Jetpack Compose)<br/>VaultScreenScaffold (Persistent Bottom Lock Button)<br/>12 Screens: Intro, Login, Reset, SetPw, Main,<br/>NoteLogin, NoteMain, NoteEdit, NotePrivacy, NoteCreation,<br/>BiometricSetup (1st run), Settings (Post-login)"]
        CommandLayer["Command Pattern Layer (command/)<br/>VaultCommand, ScreenLockCommand / LockScreenCommand,<br/>ResumeAfterLockCommand, AuthCommands, SettingsCommands,<br/>MainThreadCommandInvoker (Looper Dispatch + Debounce)"]
        CoreApp["Core Application & Session Layer (viewmodel/, lock/)<br/>VaultViewModel, SessionLockManager (Exact Resume & lockEpoch),<br/>Note Models (PublicNote / PrivateNote), ScreenStateBroadcastReceiver"]
        TriggerEngine["Extensible Trigger Engine (triggers/)<br/>ScreenLockTrigger, AbstractScreenLockTrigger (Runnable: Polling & Interrupt),<br/>Registry & Orchestrator, ManualButtonLockTrigger,<br/>ProximityLockTrigger, FaceDownLockTrigger + FaceDownDetector, BatteryPolicyGuard"]
        BiometricLayer["OS Biometrics Layer (biometrics/)<br/>BiometricCapabilityDetector (Startup Auto-Detect),<br/>BiometricAuthService (BiometricPrompt Wrapper)"]
        DataLayer["Local Persistence Layer (data/)<br/>VaultRepository & SettingsRepository<br/>Room DB v2 (app_auth, notes, app_settings + MIGRATION_1_2)"]
    end

    subgraph PlatformDomain["Platform Services & Hardware Abstraction"]
        HAL["Android Platform Services & HAL<br/>DevicePolicyManager (VaultDeviceAdminReceiver), SensorManager,<br/>BiometricManager / BiometricPrompt, BatteryManager / PowerManager,<br/>VibratorManager, SQLite / Room"]
        Hardware["Physical Device Hardware<br/>Touchscreen, Power/Display Controller, Fingerprint/Face/Iris TEE,<br/>Proximity Sensor, Gyroscope, Accelerometer, Battery, Haptic Motor"]
    end

    UIView <-->|"StateFlows, Drafts & Navigation"| CoreApp
    UIView -->|"Bottom Lock Click & Settings/Auth Actions"| CommandLayer
    TriggerEngine -->|"Worker Threads -> Main-Thread Dispatch"| CommandLayer
    CommandLayer -->|"Lock/Resume/Auth/Settings Execution"| CoreApp
    CommandLayer -->|"Device Screen-Off & Haptics"| HAL
    CoreApp <-->|"CRUD & Settings Persistence"| DataLayer
    CoreApp <-->|"Startup Detection & Auth Prompts"| BiometricLayer
    DataLayer <-->|"Live Settings Stream"| TriggerEngine
    TriggerEngine <-->|"Sensor Streams & Battery Telemetry"| HAL
    BiometricLayer <-->|"OS Biometric HAL / TEE"| HAL
    DataLayer <-->|"SQLite Storage"| HAL
    HAL <-->|"OS Drivers & Hardware Buses"| Hardware
```

### High-Level Component Interactions
* **UI / Presentation Layer & Core Application**: Renders all 12 screens inside `VaultScreenScaffold` (anchoring a persistent bottom "Lock Screen" button everywhere), hoists unsaved note drafts in `VaultViewModel`, and enforces global-login access control for `SettingsScreen`.
* **Command Layer (`command/`)**: Encapsulates screen-locking (`ScreenLockCommand`), session resume, authentication, and settings updates; `MainThreadCommandInvoker` marshals background trigger thread events onto Android's main thread with debounce protection.
* **Extensible Trigger Engine (`triggers/`)**: Launches enabled `AbstractScreenLockTrigger` worker threads on app start / screen turn-on and stops them cleanly on screen turn-off / backgrounding, supporting both `POLLING` and `INTERRUPT_DRIVEN` execution modes plus battery-aware face-down sensor fusion (`Gyroscope AND (Accel Variation OR Proximity)`).
* **OS Biometrics Layer (`biometrics/`)**: Auto-detects available/enrolled hardware modalities at startup, routes first-time users to `BiometricSetupScreen`, and delegates login validation strictly to Android's `BiometricPrompt`.
* **Local Persistence Layer (`data/`)**: Persists credentials (`app_auth`), notes (`notes`), and user preferences (`app_settings`) in Room SQLite v2 with non-destructive `MIGRATION_1_2`.

---

## 2. Command & Extensible Trigger Class Diagram

```mermaid
classDiagram
    class VaultCommand {
        <<interface>>
        +execute() CommandResult
    }
    class ScreenLockCommand {
        <<interface>>
        +source: LockTriggerSource
    }
    class LockScreenCommand {
        +source: LockTriggerSource
        -onSessionLock
        -onHapticFeedback
        -onDeviceScreenOff
        +execute() CommandResult
    }
    class MainThreadCommandInvoker {
        -mainThreadPoster: MainThreadPoster
        -lockDebounceMs: Long
        +dispatch(command, onComplete)
        +resetLockDebounce()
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
        +configure(settings: AppSettings)
    }
    class AbstractScreenLockTrigger {
        <<abstract>>
        #lockCommand: ScreenLockCommand
        #commandInvoker: CommandDispatcher
        +run()
        #triggerScreenLock()
        #pollConditionMet() Boolean
        #pollIntervalMs() Long
        #registerInterrupt(onTriggered)
        #unregisterInterrupt()
    }
    class ManualButtonLockTrigger
    class ProximityLockTrigger
    class FaceDownLockTrigger {
        +detector: FaceDownDetector
        -batteryPolicyGuard: BatteryPolicyGuard
    }
    class ScreenLockTriggerRegistry {
        +register(trigger)
        +getAll() List~ScreenLockTrigger~
    }
    class ScreenLockTriggerOrchestrator {
        +onAppStartOrScreenOn(settings)
        +onScreenOffOrBackground()
        +onSettingsChanged(settings)
        +onBatteryStateChanged()
    }

    VaultCommand <|-- ScreenLockCommand
    ScreenLockCommand <|.. LockScreenCommand
    ScreenLockTrigger <|.. AbstractScreenLockTrigger
    AbstractScreenLockTrigger --> ScreenLockCommand : invokes Step 1 interface
    AbstractScreenLockTrigger --> MainThreadCommandInvoker : dispatches to Main Thread
    AbstractScreenLockTrigger <|-- ManualButtonLockTrigger
    AbstractScreenLockTrigger <|-- ProximityLockTrigger
    AbstractScreenLockTrigger <|-- FaceDownLockTrigger
    ScreenLockTriggerOrchestrator --> ScreenLockTriggerRegistry
    ScreenLockTriggerRegistry o-- ScreenLockTrigger
```

---

## 3. Main State Machine

The state machine defines the operational lifecycle of SecureNotes Vault across startup biometric detection, authentication, note management, settings, and screen-lock / exact session resumption.

```mermaid
stateDiagram-v2
    [*] --> StartupDetection : App Launched
    StartupDetection --> BiometricSetup : First Start-Up & Biometrics Detected
    StartupDetection --> AppIntroduction : Setup Already Completed / No Bio HW
    BiometricSetup --> AppIntroduction : Save Selection / Skip

    AppIntroduction --> SetPassword : No Master Password Set
    AppIntroduction --> ResetPassword : Reset Password
    AppIntroduction --> GlobalLogin : Log In (Normal Mode)
    SetPassword --> AppIntroduction : Password Saved / Back
    ResetPassword --> SetPassword : Old Password Verified
    ResetPassword --> AppIntroduction : Back

    GlobalLogin --> MainDashboard : Password or Biometric Verified (Normal)
    GlobalLogin --> AppIntroduction : Back / Cancel

    MainDashboard --> Settings : Tap Settings (Requires Global Auth)
    Settings --> MainDashboard : Back
    MainDashboard --> NoteCreation : Tap '+'
    NoteCreation --> NotePrivacy : Privacy Settings
    NoteCreation --> MainDashboard : Create / Back
    MainDashboard --> NoteMain : Open PublicNote
    MainDashboard --> NoteLogin : Open PrivateNote
    NoteLogin --> NoteMain : Note Password / Biometric Verified
    NoteLogin --> MainDashboard : Back
    NoteMain --> NoteEdit : Edit
    NoteMain --> NotePrivacy : Privacy
    NoteMain --> MainDashboard : Back / Delete
    NoteEdit --> NoteMain : Save / Back
    NotePrivacy --> NoteMain : Save / Back (from NoteMain)
    NotePrivacy --> NoteCreation : Save / Back (from NoteCreation)
    MainDashboard --> AppIntroduction : Exit (Revokes Global Auth)

    state ScreenLocked <<choice>>
    MainDashboard --> ScreenLocked : Button / Proximity / Face-Down / OS Screen-Off
    NoteMain --> ScreenLocked : Button / Proximity / Face-Down / OS Screen-Off
    NoteEdit --> ScreenLocked : Button / Proximity / Face-Down / OS Screen-Off
    NoteCreation --> ScreenLocked : Button / Proximity / Face-Down / OS Screen-Off
    NoteLogin --> ScreenLocked : Button / Proximity / Face-Down / OS Screen-Off
    NotePrivacy --> ScreenLocked : Button / Proximity / Face-Down / OS Screen-Off
    Settings --> ScreenLocked : Button / Proximity / Face-Down / OS Screen-Off
    GlobalLogin --> GlobalLogin : Lock Event -> Restart Login (Clear Box & Error)

    ScreenLocked --> ReauthLogin : Snapshot Screen & Clear Password Boxes (lockEpoch++)
    ReauthLogin --> MainDashboard : Global Auth Success -> Resume Exact Pre-Lock Screen
    ReauthLogin --> AppIntroduction : Back (Cancels Pending Resume Safely)
```

---

## 4. Screen-Lock & Re-Authentication Sequence Diagram

```mermaid
sequenceDiagram
    participant Thread as Trigger Worker Thread / OS Broadcast
    participant Invoker as MainThreadCommandInvoker
    participant Cmd as LockScreenCommand
    participant Session as SessionLockManager
    participant Device as DeviceScreenLockController
    participant Orch as ScreenLockTriggerOrchestrator
    participant UI as VaultApp / LoginScreen

    Thread->>Invoker: dispatch(LockScreenCommand)
    Invoker->>Cmd: execute() [on Main Thread]
    Cmd->>Session: onLockRequested(currentScreen, source)
    Session->>Session: lockEpoch++ (wipes password boxes), snapshot pendingResumeScreen
    Session->>UI: route to LOGIN (mode = REAUTH_RESUME)
    Cmd->>Device: lockDeviceScreen() [DevicePolicyManager.lockNow()]
    Device-->>Orch: ACTION_SCREEN_OFF -> stopAll() worker threads

    Note over Device,UI: User wakes screen -> ACTION_SCREEN_ON -> Orchestrator restarts enabled threads
    UI->>UI: User authenticates via Master Password or OS BiometricPrompt
    UI->>Session: completeGlobalAuthentication()
    Session->>UI: ResumeAfterLockCommand -> restore exact pre-lock screen & drafts
```

---

## 5. Use-Cases Diagram

The following use-case model illustrates the core functional capabilities of the system and primary interactions with the User, Device Sensors, and the Mobile Platform OS.

```mermaid
flowchart LR
    User((User))
    Sensors((Device Sensors))
    MobileOS((Mobile OS / Biometric & Admin APIs))

    subgraph SecureVault["SecureNotes Vault"]
        UC1(["UC-1: Authenticate User (Password / OS Biometrics)"])
        UC2(["UC-2: First-Startup Biometric Detection & Selection"])
        UC3(["UC-3: Manage Standard & Private Notes (CRUD)"])
        UC4(["UC-4: Trigger Screen-Lock (Button / Proximity / Face-Down)"])
        UC5(["UC-5: Resume Exact Session After Screen-Lock"])
        UC6(["UC-6: Configure Security, Triggers, Battery & Biometrics (Settings)"])
    end

    User --> UC1
    User --> UC2
    User --> UC3
    User --> UC4
    User --> UC5
    User --> UC6

    Sensors --> UC4
    MobileOS --> UC1
    MobileOS --> UC2
    MobileOS --> UC4

    UC3 -.->|"Requires Auth"| UC1
    UC4 -.->|"Locks Screen & Invokes"| UC5
    UC5 -.->|"Requires Global Re-auth"| UC1
    UC6 -.->|"Accessible Only After Global Login (MainScreen)"| UC1
```

### Use Case Summary

| Use Case ID | Name | Primary Actor | Description |
| :--- | :--- | :--- | :--- |
| **UC-1** | Authenticate User | User / Mobile OS | Authenticates identity via master password or OS `BiometricPrompt` (Fingerprint, Face, Iris) with password fallback. |
| **UC-2** | First-Startup Biometric Setup | User / Mobile OS | Auto-detects hardware/enrolled biometrics at startup and presents selectable options on first start-up only. |
| **UC-3** | Manage Standard & Private Notes | User | Creates, views, edits, deletes, and atomically changes privacy of `PublicNote` and `PrivateNote` entries. |
| **UC-4** | Trigger Screen-Lock | User / Sensors / OS | Activates device screen shut-off (`DevicePolicyManager.lockNow()`) via persistent bottom button, proximity sensor, or lying-in-bed-safe battery-aware face-down sensor fusion. |
| **UC-5** | Exact Session Resumption | User | Requires global sign-in after any screen-lock, clears credential boxes (restarting global login), and resumes the exact pre-lock screen and drafts. |
| **UC-6** | Configure Settings | User | Accessible exclusively from `MainScreen` after global login; controls Device Admin, lock rules, haptics, trigger toggles/modes/sensitivities, battery protection, and biometrics. |
