# System Requirements and Architecture Diagrams (UML & Data Flow)

This document defines the formal software-hardware codesign architecture, system requirements, and **cross-product structural & data flow diagrams** for **SecureNotes Vault** (`com.example.securevault`, Android / Kotlin / Jetpack Compose / Room), covering both Phase 1 (CRUD & Local Vault) and Phase 2 (Screen-Locking, Extensible Threaded Triggers, OS Biometrics & Settings).

### Diagram Coverage Matrix (Cross-Product)

| Abstraction Level | Structural View | Data Flow View |
| :--- | :--- | :--- |
| **High-Level** | [§1. High-Level Structural Architecture (Components & HW/SW Partitioning)](#1-high-level-structural-architecture) | [§2. High-Level Data Flow Diagram (DFD Level 0 / 1)](#2-high-level-data-flow-diagram-dfd-level-0--1) |
| **Low-Level** | [§3. Low-Level Structural Diagrams (Classes, Interfaces & Packages)](#3-low-level-structural-diagrams) | [§4. Low-Level Data Flow Diagrams (DFD Level 2 Pipelines)](#4-low-level-data-flow-diagrams-dfd-level-2) |

Behavioral views (Main State Machine, Sequence Flow, and Use Cases) are provided in [§5. Behavioral & Use-Case UML Diagrams](#5-behavioral--use-case-uml-diagrams).

---

## 1. High-Level Structural Architecture

High-level Hardware-Software codesign partitioning showing all major software subsystems, Android Platform HAL services, and physical silicon components.

```mermaid
flowchart TD
    subgraph SoftwareDomain["Software Architecture (com.example.securevault)"]
        UIView["UI / Presentation Layer (Jetpack Compose)<br/>VaultScreenScaffold (Persistent Bottom Lock Button)<br/>12 Screens: Intro, Login, Reset, SetPw, Main,<br/>NoteLogin, NoteMain, NoteEdit, NotePrivacy, NoteCreation,<br/>BiometricSetup (1st run), Settings (User + Debug sections)"]
        CommandLayer["Command Pattern Layer (command/)<br/>VaultCommand, ScreenLockCommand / LockScreenCommand,<br/>Session/Auth/Settings Commands,<br/>MainThreadCommandInvoker (Main Looper + Debounce)"]
        CoreApp["Core Application & Session Layer (viewmodel/, lock/, model/)<br/>VaultViewModel, SessionLockManager (Exact Resume & lockEpoch),<br/>DeviceScreenLockController, VaultLockAccessibilityService,<br/>VaultDeviceAdminReceiver (Legacy), ScreenStateBroadcastReceiver,<br/>Note Models (PublicNote / PrivateNote), AppSettings"]
        TriggerEngine["Extensible Trigger Engine (triggers/)<br/>ScreenLockTrigger, AbstractScreenLockTrigger (Polling & Interrupt),<br/>Registry & Orchestrator, ManualButtonLockTrigger,<br/>ProximityLockTrigger, FaceDownLockTrigger + FaceDownDetector,<br/>SensorProvider, BatteryPolicyGuard"]
        BiometricLayer["OS Biometrics Layer (biometrics/)<br/>BiometricCapabilityDetector (Startup Auto-Detect),<br/>BiometricAuthService (BiometricPrompt Wrapper)"]
        DataLayer["Local Persistence Layer (data/)<br/>VaultRepository & SettingsRepository (Mutex-serialized)<br/>Room DB v2 (app_auth, notes, app_settings + MIGRATION_1_2)"]
    end

    subgraph PlatformDomain["Android Platform Services & HAL"]
        HAL["Android OS Services & HAL<br/>AccessibilityService (GLOBAL_ACTION_LOCK_SCREEN),<br/>DevicePolicyManager (Legacy fallback), SensorManager,<br/>BiometricManager / BiometricPrompt, BatteryManager / PowerManager,<br/>VibratorManager, SQLite / Room"]
        Hardware["Physical Device Hardware<br/>Touchscreen, Display/Power Controller, Fingerprint/Face/Iris TEE,<br/>Proximity Sensor, Gyroscope, Accelerometer, Battery, Haptic Motor"]
    end

    UIView <-->|"StateFlows, Drafts & Navigation"| CoreApp
    UIView -->|"Bottom Lock Click & Auth/Settings Commands"| CommandLayer
    TriggerEngine -->|"Worker Threads -> Main-Thread Dispatch"| CommandLayer
    CommandLayer -->|"Lock/Resume/Auth/Settings Execution"| CoreApp
    CoreApp <-->|"Screen-Off, Broadcasts & Haptics"| HAL
    CoreApp <-->|"CRUD & Settings Persistence"| DataLayer
    CoreApp <-->|"Startup Detection & Auth Prompts"| BiometricLayer
    DataLayer <-->|"Reactive AppSettings Stream"| TriggerEngine
    TriggerEngine <-->|"Zero-Batching Sensor Streams & Battery State"| HAL
    BiometricLayer <-->|"OS Biometric HAL / TEE"| HAL
    DataLayer <-->|"SQLite File I/O"| HAL
    HAL <-->|"OS Drivers & Hardware Buses"| Hardware
```

### High-Level Component Responsibilities
* **UI / Presentation Layer**: Renders all 12 screens inside `VaultScreenScaffold` (consistent bottom **Lock Screen** button with IME+nav insets), enforces static Note Title above dynamic scrollable Privacy settings on `NoteCreationScreen`, and splits `SettingsScreen` into **User Settings** and debug-build-only **Debug Settings**.
* **Command Layer**: Decouples triggers and UI actions from receivers (`SessionLockManager`, `DeviceScreenLockController`, `VaultViewModel`); `MainThreadCommandInvoker` safely marshals background worker-thread commands onto Android's Main Looper with atomic debounce.
* **Core Application & Session Layer**: Manages note/auth state, hoisted unsaved drafts, `lockEpoch` credential clearing, global-auth guards, and screen shut-off (preferring `VaultLockAccessibilityService` `GLOBAL_ACTION_LOCK_SCREEN` to preserve OS biometrics, with legacy `DevicePolicyManager.lockNow()` fallback).
* **Extensible Trigger Engine**: Runs enabled `AbstractScreenLockTrigger` worker threads on app start / screen-on and stops them cleanly on screen-off / background, supporting both `POLLING` and `INTERRUPT_DRIVEN` modes plus battery-guarded face-down sensor fusion.
* **OS Biometrics Layer**: Auto-detects hardware & per-modality enrollment at startup (`onCreate` + `onStart` refresh), runs first-start-up-only `BiometricSetupScreen`, and delegates verification strictly to `BiometricPrompt`.
* **Local Persistence Layer**: Stores credentials (`app_auth`), notes (`notes`), and preferences (`app_settings`) in `secure_vault.db` (Room v2, non-destructive `MIGRATION_1_2`).

---

## 2. High-Level Data Flow Diagram (DFD Level 0 / 1)

High-level movement of data between external entities (User, Physical Sensors, Android OS), core processing subsystems, and persistent local data stores.

```mermaid
flowchart LR
    %% External Entities
    User["External: User"]
    Sensors["External: IMU & Proximity Hardware"]
    BatteryOS["External: Android Power / Broadcast OS"]
    BioTEE["External: OS Biometric TEE / Keyguard"]

    %% Processes
    P1(("1.0<br/>UI & Navigation<br/>(Compose + ViewModel)"))
    P2(("2.0<br/>Auth & Biometric<br/>Verification"))
    P3(("3.0<br/>Note & Privacy<br/>CRUD Processor"))
    P4(("4.0<br/>Sensor & Trigger<br/>Evaluation Engine"))
    P5(("5.0<br/>Command Dispatch &<br/>Session Lock Manager"))
    P6(("6.0<br/>Settings & Runtime<br/>Reconfiguration"))

    %% Data Stores
    D1[("D1: app_auth<br/>(Master Credential)")]
    D2[("D2: notes<br/>(Public & Private Notes)")]
    D3[("D3: app_settings<br/>(Preferences & Calibration)")]
    D4[("D4: Volatile Session<br/>(Active Note, Drafts, Resume Target)")]

    %% Flows
    User -->|"Credentials, Note Edits, Button Taps, Settings"| P1
    P1 -->|"Rendered Screens, Previews, Diagnostics"| User

    P1 -->|"Password / Biometric Auth Request"| P2
    P2 <-->|"Hash/Credential Check"| D1
    P2 <-->|"BiometricPrompt Challenge / Result"| BioTEE
    P2 -->|"Auth Success / Error + Haptic Pulse"| P1
    P2 -->|"Global Auth Granted -> Resume Target"| P5

    P1 -->|"Create / Edit / Delete / Privacy Change"| P3
    P3 <-->|"Insert / Update / Atomic Replace / Delete"| D2
    P3 <-->|"Drafts & Active Note"| D4
    D2 -->|"Reactive Notes Flow"| P1

    Sensors -->|"Raw Gyro, Accel, Proximity Samples"| P4
    BatteryOS -->|"Battery %, Charging, Power Saver"| P4
    D3 -->|"Trigger Modes, Thresholds, Battery Policy"| P4
    P4 -->|"ScreenLockCommand (Background Thread)"| P5
    P1 -->|"Manual Lock Button Click"| P5
    BatteryOS -->|"ACTION_SCREEN_OFF / ON"| P5

    P5 -->|"Save Resume Target, Increment lockEpoch"| D4
    P5 -->|"Lock Screen Action (Accessibility / Admin)"| BioTEE
    P5 -->|"Route to Login / Restore Pre-Lock Screen"| P1
    P5 -->|"Start / Stop Trigger Worker Threads"| P4

    P1 -->|"Preference Changes (Post-Login Only)"| P6
    P6 <-->|"Mutex-Serialized Read / Upsert"| D3
    D3 -->|"Reactive AppSettings Flow"| P1
```

---

## 3. Low-Level Structural Diagrams

### 3A. Command, Screen-Lock & Extensible Trigger Class Diagram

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
        -onSessionLock: Function
        -onHapticFeedback: Function
        -onDeviceScreenOff: Function
        +execute() CommandResult
    }
    class CommandDispatcher {
        <<interface>>
        +dispatch(command, onComplete)
    }
    class MainThreadCommandInvoker {
        -mainThreadPoster: MainThreadPoster
        -lockDebounceMs: Long
        -lastLockTimestampMs: AtomicLong
        +dispatch(command, onComplete)
        +resetLockDebounce()
    }
    class DeviceScreenLockController {
        <<interface>>
        +isAccessibilityLockSupported() Boolean
        +isAccessibilityLockActive() Boolean
        +isDeviceAdminActive() Boolean
        +deactivateDeviceAdmin() Boolean
        +lockDeviceScreen() ScreenLockOutcome
    }
    class AndroidDeviceScreenLockController
    class VaultLockAccessibilityService {
        +lockScreenNow() Boolean
        +isServiceConnected() Boolean
    }
    class VaultDeviceAdminReceiver
    class SessionLockManager {
        +isGloballyAuthenticated: StateFlow~Boolean~
        +loginMode: StateFlow~LoginMode~
        +pendingResumeScreen: StateFlow~AppScreen?~
        +lockEpoch: StateFlow~Int~
        +onLockRequested(...) LockTransition
        +onGlobalAuthSucceeded() AppScreen
        +onLoginCancelled() AppScreen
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
        -runGeneration: AtomicLong
        +run()
        #triggerScreenLock()
        #pollConditionMet() Boolean
        #registerInterrupt(onTriggered)
        #unregisterInterrupt()
    }
    class ManualButtonLockTrigger {
        +onButtonClicked()
    }
    class ProximityLockTrigger {
        +diagnosticText: StateFlow~String?~
        +isNearDistance(distanceCm, maxRange) Boolean
    }
    class FaceDownLockTrigger {
        +detector: FaceDownDetector
        -batteryPolicyGuard: BatteryPolicyGuard
    }
    class FaceDownDetector {
        +config: FaceDownConfig
        +onGyroscopeSample(...) Boolean
        +onAccelerometerSample(...) Boolean
        +onProximitySample(...) Boolean
        +evaluate(nowMs) Boolean
    }
    class BatteryPolicyGuard {
        +isFaceDownAllowed(settings) Boolean
        +getFaceDownPauseReason(settings) String?
    }
    class SensorProvider {
        <<interface>>
        +hasSensor(sensorType) Boolean
        +getMaximumRange(sensorType) Float
        +getSensorName(sensorType) String?
        +registerListener(...) Boolean
        +unregisterListener(listener)
    }
    class AndroidSensorProvider
    class ScreenLockTriggerRegistry
    class ScreenLockTriggerOrchestrator

    VaultCommand <|-- ScreenLockCommand
    ScreenLockCommand <|.. LockScreenCommand
    CommandDispatcher <|.. MainThreadCommandInvoker
    DeviceScreenLockController <|.. AndroidDeviceScreenLockController
    AndroidDeviceScreenLockController --> VaultLockAccessibilityService : preferred (API 28+)
    AndroidDeviceScreenLockController --> VaultDeviceAdminReceiver : legacy fallback
    LockScreenCommand --> SessionLockManager : locks session
    LockScreenCommand --> DeviceScreenLockController : turns off screen

    ScreenLockTrigger <|.. AbstractScreenLockTrigger
    AbstractScreenLockTrigger --> ScreenLockCommand : invokes Step 1 contract
    AbstractScreenLockTrigger --> CommandDispatcher : marshals to Main Looper
    AbstractScreenLockTrigger <|-- ManualButtonLockTrigger
    AbstractScreenLockTrigger <|-- ProximityLockTrigger
    AbstractScreenLockTrigger <|-- FaceDownLockTrigger
    ProximityLockTrigger --> SensorProvider
    FaceDownLockTrigger --> SensorProvider
    FaceDownLockTrigger --> FaceDownDetector
    FaceDownLockTrigger --> BatteryPolicyGuard
    SensorProvider <|.. AndroidSensorProvider
    ScreenLockTriggerOrchestrator --> ScreenLockTriggerRegistry
    ScreenLockTriggerOrchestrator --> BatteryPolicyGuard
    ScreenLockTriggerRegistry o-- ScreenLockTrigger
```

### 3B. Domain Models, Persistence & Biometrics Class Diagram

```mermaid
classDiagram
    class Note {
        <<abstract>>
        +id: Long
        +title: String
        +content: String
        +isPrivate() Boolean
        +getPreview() String?
        +update(newTitle, newContent)
        +copyWith(newTitle, newContent) Note
        +toPublic() PublicNote
        +toPrivate(password) PrivateNote
    }
    class PublicNote {
        +isPrivate() Boolean
        +getPreview() String
    }
    class PrivateNote {
        +password: String
        +isPrivate() Boolean
        +getPreview() String?
        +verifyPassword(candidate) Boolean
    }
    class AppSettings {
        +biometricSetupCompleted: Boolean
        +biometricEnabled: Boolean
        +preferredBiometricMethod: BiometricMethod
        +requireSignInOnScreenLock: Boolean
        +proximityTriggerEnabled: Boolean
        +faceDownTriggerEnabled: Boolean
        +disableFaceDownOnLowBattery: Boolean
        +lowBatteryThresholdPct: Int
    }
    class AppDatabase {
        <<RoomDatabase v2>>
        +MIGRATION_1_2: Migration
        +authDao() AuthDao
        +noteDao() NoteDao
        +settingsDao() SettingsDao
    }
    class VaultRepository {
        <<interface>>
        +verifyPassword(password) Boolean
        +getNotesFlow() Flow~List~Note~~
        +changeNotePrivacy(oldNote, newPassword) Note
    }
    class SettingsRepository {
        <<interface>>
        +getSettingsFlow() Flow~AppSettings~
        +updateSettings(transform) AppSettings
    }
    class DefaultVaultRepository
    class DefaultSettingsRepository {
        -writeMutex: Mutex
    }
    class BiometricCapabilityDetector {
        <<interface>>
        +detect() BiometricDetectionReport
    }
    class BiometricAuthService {
        <<interface>>
        +authenticate(title, subtitle, method, onResult)
    }
    class VaultViewModel {
        +currentScreen: StateFlow~AppScreen~
        +notes: StateFlow~List~Note~~
        +settings: StateFlow~AppSettings~
        +activeNote: StateFlow~Note?~
        +editDraftTitle: StateFlow~String~
        +editDraftContent: StateFlow~String~
        +onScreenLocked(source)
        +completeGlobalAuthentication()
        +openSettings()
    }

    Note <|-- PublicNote
    Note <|-- PrivateNote
    VaultRepository <|.. DefaultVaultRepository
    SettingsRepository <|.. DefaultSettingsRepository
    DefaultVaultRepository --> AppDatabase
    DefaultSettingsRepository --> AppDatabase
    VaultViewModel --> VaultRepository
    VaultViewModel --> SettingsRepository
    VaultViewModel --> SessionLockManager
    VaultViewModel ..> BiometricCapabilityDetector
    VaultViewModel ..> BiometricAuthService
    DefaultSettingsRepository ..> AppSettings
```

---

## 4. Low-Level Data Flow Diagrams (DFD Level 2)

### 4A. Low-Level Sensor Fusion, Battery Guard & Threaded Screen-Lock Pipeline

Shows exact sample types, thread boundaries, fusion conditions, debounce gates, and lock receivers.

```mermaid
flowchart TD
    subgraph HW["Hardware & Android SensorThread (HandlerThread, maxReportLatencyUs = 0)"]
        Gyro["Sensor.TYPE_GYROSCOPE<br/>(SENSOR_DELAY_GAME: wx, wy, wz)"]
        Accel["Sensor.TYPE_ACCELEROMETER<br/>(SENSOR_DELAY_GAME: ax, ay, az)"]
        Prox["Sensor.TYPE_PROXIMITY<br/>(Non-wake-up preferred, SENSOR_DELAY_FASTEST: cm)"]
        Batt["BatteryManager / PowerManager<br/>(levelPct, isCharging, isPowerSaveMode)"]
    end

    subgraph WorkerThreads["Trigger Worker Threads (AbstractScreenLockTrigger.run)"]
        ProxTrig["ProximityLockTrigger<br/>isNearDistance(cm, maxRange)<br/>(handles 0/5, 0/8, 5/8, 0/1 cm)<br/>Interrupt or Polling (latched)"]
        BattGuard["BatteryPolicyGuard<br/>isFaceDownAllowed(settings)<br/>(powerSave OR !charging && pct <= threshold)"]
        GyroGate["FaceDownDetector: Gyro Gate<br/>1800ms window: |Δθ| ≥ flipAngleDeg<br/>& peak ω ≥ 1.2 rad/s<br/>(65% fast-path for proximity assist)"]
        AccelGate["FaceDownDetector: Accel Variation Gate<br/>250ms window Δa ≥ threshold<br/>-> inverted az ≤ -7.8 m/s²<br/>& contiguous quiet tail ≥ 140ms (Δa ≤ 0.55)"]
        ProxGate["FaceDownDetector: Proximity Gate<br/>useProximityAssist && isProximityNear"]
        Combine{"Gyro Gate AND<br/>(Accel Variation OR Proximity)?"}
        BtnTrig["ManualButtonLockTrigger<br/>(Persistent bottom bar click)"]
    end

    subgraph MainThread["Android Main Looper (UI Thread)"]
        Invoker["MainThreadCommandInvoker<br/>AtomicLong debounce (1000ms)"]
        LockCmd["LockScreenCommand.execute()"]
        Session["SessionLockManager.onLockRequested()<br/>lockEpoch++ (clear password boxes)<br/>snapshot pendingResumeScreen<br/>route -> AppScreen.LOGIN (REAUTH_RESUME)"]
        Haptic["HapticFeedbackController<br/>vibrateLockPulse() (50ms)"]
        DevLock["AndroidDeviceScreenLockController<br/>1. VaultLockAccessibilityService (GLOBAL_ACTION_LOCK_SCREEN)<br/>2. Legacy DevicePolicyManager.lockNow()<br/>3. App-lock fallback"]
    end

    Prox --> ProxTrig
    Prox --> ProxGate
    Gyro --> GyroGate
    Accel --> AccelGate
    Batt --> BattGuard
    BattGuard -->|"Allowed"| GyroGate
    BattGuard -->|"Paused -> Stop Worker"| Invoker

    GyroGate --> Combine
    AccelGate --> Combine
    ProxGate --> Combine

    ProxTrig -->|"triggerScreenLock()"| Invoker
    Combine -->|"Yes (consume flip state)"| Invoker
    BtnTrig -->|"triggerScreenLock()"| Invoker

    Invoker -->|"Not debounced -> Main Looper"| LockCmd
    LockCmd --> Session
    LockCmd --> Haptic
    LockCmd --> DevLock
```

### 4B. Low-Level Note CRUD, Atomic Privacy Mutation & Auth/Settings Data Flow

```mermaid
flowchart TD
    subgraph UI["Compose UI Screens"]
        LoginUI["LoginScreen / NoteLoginScreen<br/>(keyed on lockEpoch)"]
        NoteUI["MainScreen / NoteMainScreen /<br/>NoteEditScreen / NoteCreationScreen / NotePrivacyScreen"]
        SetUI["SettingsScreen<br/>(User Settings + Debug-only Settings)"]
    end

    subgraph VM["VaultViewModel & Commands"]
        AuthCmd["AuthenticateWithPasswordCommand /<br/>AuthenticateWithBiometricsCommand"]
        BioSvc["AndroidBiometricAuthService<br/>(BiometricPrompt.PromptInfo)"]
        Drafts["Hoisted StateFlows<br/>editDraft*, creationDraft*, activeNote"]
        LockMgr["SessionLockManager<br/>isGloballyAuthenticated, pendingResumeScreen"]
        SetCmd["UpdateSettingCommand / ToggleTriggerCommand"]
    end

    subgraph RepoDB["Repositories & Room SQLite (secure_vault.db v2)"]
        VaultRepo["DefaultVaultRepository"]
        SetRepo["DefaultSettingsRepository<br/>(Mutex-serialized read-modify-write)"]
        AuthTbl[("app_auth (id=1)<br/>master password")]
        NoteTbl[("notes (auto-increment id)<br/>@Transaction replaceNoteWithNewPrivacy:<br/>INSERT new NoteEntity -> DELETE old id")]
        SetTbl[("app_settings (id=1)<br/>18 persisted columns")]
    end

    LoginUI --> AuthCmd
    AuthCmd -->|"Password"| VaultRepo
    AuthCmd -->|"Biometric"| BioSvc
    VaultRepo <--> AuthTbl
    BioSvc -->|"BiometricAuthResult.Success"| LockMgr
    VaultRepo -->|"Verified"| LockMgr
    LockMgr -->|"ResumeAfterLockCommand -> pendingResumeScreen"| NoteUI

    NoteUI <-->|"Unsaved edits survive lock"| Drafts
    NoteUI -->|"Create / Update / Delete / Privacy"| VaultRepo
    VaultRepo <--> NoteTbl
    NoteTbl -->|"Flow<List<Note>>"| NoteUI

    SetUI -->|"Guarded by isGloballyAuthenticated"| SetCmd
    SetCmd --> SetRepo
    SetRepo <--> SetTbl
    SetTbl -->|"Flow<AppSettings>"| SetUI
```

---

## 5. Behavioral & Use-Case UML Diagrams

### 5A. Main State Machine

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

### 5B. Screen-Lock & Re-Authentication Sequence Diagram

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
    Cmd->>Device: lockDeviceScreen() [Accessibility GLOBAL_ACTION_LOCK_SCREEN / fallback]
    Device-->>Orch: ACTION_SCREEN_OFF -> stopAll() worker threads

    Note over Device,UI: User wakes screen (OS biometrics preserved) -> ACTION_SCREEN_ON -> Orchestrator restarts threads
    UI->>UI: User authenticates via Master Password or OS BiometricPrompt
    UI->>Session: completeGlobalAuthentication()
    Session->>UI: ResumeAfterLockCommand -> restore exact pre-lock screen & drafts
```

### 5C. Use-Cases Diagram

```mermaid
flowchart LR
    User((User))
    Sensors((Device Sensors))
    MobileOS((Android OS / Biometric & Lock APIs))

    subgraph SecureVault["SecureNotes Vault"]
        UC1(["UC-1: Authenticate User (Password / OS Biometrics)"])
        UC2(["UC-2: First-Startup Biometric Detection & Selection"])
        UC3(["UC-3: Manage Standard & Private Notes (CRUD)"])
        UC4(["UC-4: Trigger Screen-Lock (Button / Proximity / Face-Down)"])
        UC5(["UC-5: Resume Exact Session After Screen-Lock"])
        UC6(["UC-6: Configure User & Debug Settings"])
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
| **UC-1** | Authenticate User | User / Android OS | Authenticates identity via master password or OS `BiometricPrompt` (Fingerprint, Face, Iris) with password fallback. |
| **UC-2** | First-Startup Biometric Setup | User / Android OS | Auto-detects hardware/enrolled biometrics at startup and presents selectable options on first start-up only. |
| **UC-3** | Manage Standard & Private Notes | User | Creates, views, edits, deletes, and atomically changes privacy of `PublicNote` and `PrivateNote` entries. |
| **UC-4** | Trigger Screen-Lock | User / Sensors / OS | Activates device screen shut-off (preferring `VaultLockAccessibilityService` `GLOBAL_ACTION_LOCK_SCREEN` to preserve OS biometrics) via persistent bottom button, proximity sensor, or lying-in-bed-safe battery-aware face-down sensor fusion. |
| **UC-5** | Exact Session Resumption | User | Requires global sign-in after any screen-lock, clears credential boxes (restarting global login), and resumes the exact pre-lock screen and hoisted drafts. |
| **UC-6** | Configure Settings | User | Accessible exclusively from `MainScreen` after global login; separates everyday **User Settings** from debug-build-only **Debug Settings**. |
