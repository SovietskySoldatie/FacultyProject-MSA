# Phase 2 Architecture & Implementation Reference: Screen-Locking, Extensible Triggers, Biometrics & Settings

## 1. Overview & Architectural Principles

This document describes the modular implementation, package/file organization, cross-product structural & data flow views, and per-component responsibilities for **Phase 2** of **SecureNotes Vault** (`com.example.securevault`, Android / Kotlin / Jetpack Compose / Room).

Phase 2 delivers four coordinated subsystems:
1. **Screen-Locking Measures & Exact Session Resumption** (hardware screen shut-off preserving OS biometrics via `VaultLockAccessibilityService`, mandatory global sign-in on unlock, deterministic state restoration, and credential-box wiping).
2. **Extensible Screen-Lock Triggers & Threaded Execution Engine** (persistent bottom lock button on every screen, proximity sensor, battery-aware face-down sensor fusion via gyroscope + accelerometer variation / proximity, executed on worker threads supporting both `POLLING` and `INTERRUPT_DRIVEN` modes).
3. **OS Biometrics Auto-Detection & Authentication** (startup hardware/enrollment detection, first-start-up-only method selection screen, OS `BiometricPrompt` verification).
4. **Post-Login Settings Screen & Persistence** (accessible exclusively from `MainScreen` after global authentication, split into **User Settings** and debug-only **Debug Settings**).

### Core Design Patterns
* **Command Pattern (`command/`)**: Encapsulates screen-locking (`ScreenLockCommand` / `LockScreenCommand`), session resumption (`ResumeAfterLockCommand`), authentication (`AuthenticateWithPasswordCommand`, `AuthenticateWithBiometricsCommand`), and settings changes (`UpdateSettingCommand`, `ToggleTriggerCommand`).
* **Template Method Pattern (`triggers/AbstractScreenLockTrigger.kt`)**: Factors worker-thread lifecycle, generation-token concurrency safety, cooldown protection, main-thread marshaling, and both `POLLING` and `INTERRUPT_DRIVEN` loops into one abstract base class implementing `ScreenLockTrigger` and `Runnable`.
* **Dependency Inversion**: Platform APIs (`AccessibilityService`, `DevicePolicyManager`, `SensorManager`, `BiometricManager`/`BiometricPrompt`, `BatteryManager`, `PowerManager`) sit behind interfaces for deterministic JVM testing.

---

## 2. Structural & Data Flow Views

High-level and low-level cross-product structural and data flow diagrams are maintained in [reqs.md](../reqs/reqs.md) (§1–§4). Below is the focused Phase 2 subsystem overview and Face-Down sensor-fusion data flow:

### High-Level Phase 2 Component View

```mermaid
flowchart TD
    subgraph UI["Presentation Layer (Jetpack Compose)"]
        Scaffold["VaultScreenScaffold<br/>(Persistent Bottom Lock Bar + IME/Nav Insets)"]
        Screens["12 Screens incl. BiometricSetupScreen<br/>& SettingsScreen (User + Debug sections)"]
    end

    subgraph Commands["Command Layer (command/)"]
        Invoker["MainThreadCommandInvoker<br/>(Main Looper Dispatch + Debounce)"]
        LockCmd["LockScreenCommand<br/>(implements ScreenLockCommand)"]
        OtherCmds["ResumeAfterLock / Auth / Settings Commands"]
    end

    subgraph Lock["Screen-Lock & Session Layer (lock/)"]
        SessionMgr["SessionLockManager<br/>(LockTransition, pendingResumeScreen, lockEpoch)"]
        DeviceLock["AndroidDeviceScreenLockController<br/>(1. VaultLockAccessibilityService, 2. Legacy DeviceAdmin, 3. App Lock)"]
        ScreenRcv["ScreenStateBroadcastReceiver<br/>(SCREEN_OFF / SCREEN_ON / USER_PRESENT)"]
    end

    subgraph Triggers["Extensible Triggers Layer (triggers/)"]
        Orchestrator["ScreenLockTriggerOrchestrator<br/>(Lifecycle & Live Settings Reconciler)"]
        AbstractTrig["AbstractScreenLockTrigger<br/>(Runnable: Polling & Interrupt Template)"]
        ImplTrigs["ManualButton / Proximity / FaceDown Triggers<br/>+ FaceDownDetector + BatteryPolicyGuard"]
    end

    subgraph Bio["Biometrics Layer (biometrics/)"]
        BioDetect["BiometricCapabilityDetector"]
        BioAuth["BiometricAuthService (BiometricPrompt)"]
    end

    subgraph Data["Persistence Layer (data/)"]
        SettingsRepo["SettingsRepository (Mutex) + SettingsDao<br/>(Room v2 Schema 3: app_settings)"]
        VaultRepo["VaultRepository (Schemas 1 & 2)"]
    end

    Scaffold --> ImplTrigs
    Screens <--> SessionMgr
    ImplTrigs --> AbstractTrig
    Orchestrator --> AbstractTrig
    AbstractTrig -->|"Main-thread dispatch"| Invoker
    Invoker --> LockCmd
    LockCmd --> DeviceLock
    LockCmd --> SessionMgr
    ScreenRcv -->|"OS screen-off"| SessionMgr
    ScreenRcv -->|"Screen-on"| Orchestrator
    OtherCmds --> SessionMgr
    OtherCmds --> BioAuth
    Screens --> BioDetect
    OtherCmds --> SettingsRepo
    SettingsRepo --> Orchestrator
```

### Low-Level Face-Down Sensor Fusion Data Flow

```mermaid
flowchart LR
    Gyro["Gyroscope<br/>(SENSOR_DELAY_GAME, latency=0)"] -->|"1800ms window:<br/>|Δθ| ≥ flipAngleDeg & peak ω ≥ 1.2 rad/s<br/>(65% fast-path for proximity)"| G{"Gyro Flip<br/>Armed?"}
    Accel["Accelerometer<br/>(SENSOR_DELAY_GAME, latency=0)"] -->|"250ms variation window Δa ≥ threshold<br/>-> inverted az ≤ -7.8 m/s²<br/>& quiet tail ≥ 140ms (Δa ≤ 0.55)"| A{"Accel Variation<br/>Settled?"}
    Prox["Proximity<br/>(SENSOR_DELAY_FASTEST, latency=0)"] -->|"isNearDistance(cm, maxRange)<br/>(0/5, 0/8, 5/8, 0/1 cm)"| P{"Proximity<br/>NEAR?"}

    G -->|"Yes"| Combine{"Proximity Assist<br/>OR Accel Settled?"}
    A --> Combine
    P --> Combine
    Combine -->|"Yes (0ms on Prox / ~140ms on Accel)"| Lock["triggerScreenLock()<br/>(Main Thread)"]
    G -->|"No (lying in bed / slow roll)"| Ignore["Ignore"]
    Combine -->|"No (held mid-air)"| Ignore
```

---

## 3. Code Organization & File Locations

```text
app/
├── build.gradle.kts                                         (androidx.biometric, fragment-ktx, Room + KSP, Compose)
└── src/
    ├── main/
    │   ├── AndroidManifest.xml                              (VaultLockAccessibilityService, VaultDeviceAdminReceiver, USE_BIOMETRIC, VIBRATE)
    │   ├── res/
    │   │   ├── values/strings.xml                           (App, Accessibility Lock, and Legacy Device Admin labels)
    │   │   └── xml/
    │   │       ├── lock_accessibility_service.xml           (Minimal AccessibilityService config for GLOBAL_ACTION_LOCK_SCREEN)
    │   │       └── device_admin_policies.xml                (<force-lock /> legacy policy declaration)
    │   └── java/com/example/securevault/
    │       ├── MainActivity.kt                              (FragmentActivity; release-only FLAG_SECURE; wires Lifecycle, BroadcastReceivers, TriggerOrchestrator, Biometrics, Commands)
    │       ├── command/
    │       │   ├── VaultCommand.kt                          (VaultCommand, CommandResult, LockTriggerSource)
    │       │   ├── ScreenLockCommand.kt                     (Step 1 ScreenLockCommand interface + LockScreenCommand + ScreenLockOutcome)
    │       │   ├── SessionCommands.kt                       (ResumeAfterLockCommand, ClearSensitiveInputsCommand)
    │       │   ├── AuthCommands.kt                          (AuthenticateWithPasswordCommand, AuthenticateWithBiometricsCommand)
    │       │   ├── SettingsCommands.kt                      (UpdateSettingCommand, ToggleTriggerCommand)
    │       │   └── MainThreadCommandInvoker.kt              (CommandDispatcher + MainThreadPoster + AtomicLong debounce)
    │       ├── lock/
    │       │   ├── VaultLockAccessibilityService.kt         (Preferred API 28+ GLOBAL_ACTION_LOCK_SCREEN preserving OS biometrics)
    │       │   ├── DeviceScreenLockController.kt            (Interface + AndroidDeviceScreenLockController: Accessibility -> Legacy Admin -> App Lock)
    │       │   ├── VaultDeviceAdminReceiver.kt              (Legacy DeviceAdminReceiver fallback)
    │       │   ├── SessionLockManager.kt                    (Global auth state, LoginMode, pendingResumeScreen, lockEpoch)
    │       │   ├── ScreenStateBroadcastReceiver.kt          (ACTION_SCREEN_OFF, ACTION_SCREEN_ON, ACTION_USER_PRESENT)
    │       │   └── HapticFeedbackController.kt              (Lock pulse & auth-error double pulse)
    │       ├── triggers/
    │       │   ├── TriggerExecutionMode.kt                  (POLLING, INTERRUPT_DRIVEN)
    │       │   ├── ScreenLockTrigger.kt                     (Extensible trigger interface)
    │       │   ├── AbstractScreenLockTrigger.kt             (Runnable template method with runGeneration token & cooldown reset)
    │       │   ├── ScreenLockTriggerRegistry.kt             (Extensible catalog of registered triggers)
    │       │   ├── ScreenLockTriggerOrchestrator.kt         (Lifecycle start/stop, live settings reconciliation, TriggerRuntimeStatus)
    │       │   ├── ui/
    │       │   │   └── ManualButtonLockTrigger.kt           (Persistent bottom button trigger)
    │       │   ├── sensor/
    │       │   │   ├── SensorProvider.kt                    (SensorManager abstraction; non-wake-up proximity preference; maxReportLatencyUs=0)
    │       │   │   ├── ProximityLockTrigger.kt              (Near detection across vendor ranges, polling latch, live diagnostics)
    │       │   │   ├── FaceDownDetector.kt                  (Pure Kotlin Gyro + (250ms Accel Variation / 140ms Stillness OR Proximity fast-path))
    │       │   │   └── FaceDownLockTrigger.kt               (Threaded face-down trigger + BatteryPolicyGuard)
    │       │   └── battery/
    │       │       └── BatteryPolicyGuard.kt                (BatteryStateProvider, BatteryStateBroadcastReceiver incl. ACTION_BATTERY_CHANGED, low-battery/Power Saver policy)
    │       ├── biometrics/
    │       │   ├── BiometricMethod.kt                       (FINGERPRINT, FACE, IRIS, DEVICE_BIOMETRIC_STRONG/WEAK, NONE)
    │       │   ├── BiometricCapabilityDetector.kt           (Startup detection + per-modality Strong/Weak enrollment check)
    │       │   ├── BiometricAuthService.kt                  (androidx.biometric.BiometricPrompt wrapper)
    │       │   └── BiometricAuthResult.kt                   (Success, Failed, Cancelled, Error, NotAvailable)
    │       ├── data/
    │       │   ├── db/AppDatabase.kt                        (Room v2 with MIGRATION_1_2)
    │       │   ├── entity/SettingsEntity.kt                 (Room Schema 3: app_settings)
    │       │   ├── dao/SettingsDao.kt                       (Reactive Flow + upsert)
    │       │   └── repository/SettingsRepository.kt         (Default + InMemory repositories with Mutex write serialization)
    │       ├── model/AppSettings.kt                         (Immutable settings domain model)
    │       ├── viewmodel/VaultViewModel.kt                  (SessionLockManager, SettingsRepository, hoisted drafts, biometric refresh, Settings auth guard)
    │       └── ui/
    │           ├── components/VaultScreenScaffold.kt        (Persistent bottom Lock button with nav+IME insets)
    │           ├── BiometricSetupScreen.kt                  (First start-up biometric selector)
    │           ├── SettingsScreen.kt                        (Section 1: User Settings; Section 2: Debug-only Settings)
    │           ├── AppIntroductionScreen.kt                 (Wrapped in VaultScreenScaffold)
    │           ├── AuthScreens.kt                           (Biometrics + RESUMED/window-focus auto-prompt + lockEpoch clearing + verticalScroll)
    │           ├── MainScreen.kt                            (Exclusive Settings button + VaultScreenScaffold)
    │           └── NoteScreens.kt                           (Static Title above dynamic Privacy card on NoteCreationScreen; hoisted edit drafts; lockEpoch clearing)
    └── test/java/com/example/securevault/
        ├── NoteModelTest.kt, VaultRepositoryTest.kt, VaultViewModelTest.kt, VaultEdgeCasesTest.kt
        ├── CommandAndLockTest.kt
        ├── SessionLockManagerTest.kt
        ├── TriggerEngineTest.kt
        ├── FaceDownDetectorTest.kt
        ├── BiometricDetectorAndAuthTest.kt
        └── SettingsRepositoryAndViewModelTest.kt
```

---

## 4. Platform Engineering Notes (Verified on Hardware)

1. **Screen-Off Lock Without Disabling OS Biometrics (`VaultLockAccessibilityService`)**:
   - Calling `DevicePolicyManager.lockNow()` sets Android's `STRONG_AUTH_REQUIRED_AFTER_DPM_LOCK_NOW` flag, forcing PIN/password ("required by security policy") on screen wake.
   - `AndroidDeviceScreenLockController` therefore prefers `VaultLockAccessibilityService.lockScreenNow()` (`AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN`, API 28+), which turns off and locks the screen like the physical Power button while preserving OS Fingerprint/Face unlock. Legacy Device Admin remains available only as a debug/Android 8 fallback with one-click deactivation.
2. **Debug Screen Mirroring (`FLAG_SECURE`)**:
   - `MainActivity` applies `WindowManager.LayoutParams.FLAG_SECURE` only when `(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0`, allowing Android Studio's Running Devices screen mirroring during debugging while protecting release builds from screenshots and Recents thumbnails.
3. **Vendor Proximity Sensor Behavior**:
   - `ProximityLockTrigger.isNearDistance(distanceCm, maxRange)` supports both standard (`0/5 cm`, `0/1 cm`, `0/8 cm`) and vendor sensors reporting `5.0 cm` NEAR against `8.0 cm` max range.
   - `AndroidSensorProvider` prefers non-wake-up foreground proximity sensors and uses `maxReportLatencyUs = 0` + `SENSOR_DELAY_FASTEST`. Note: on Samsung models such as Galaxy Note 10 (`SM-N970F`), the physical under-display IR sensor (`TMD4910 Proximity`) is restricted behind `com.samsung.permission.SSENSOR`, so `Sensor.TYPE_PROXIMITY` maps to Samsung's virtual `Palm Proximity Sensor` (requiring full palm coverage or ear-call posture rather than a single finger). Live sensor diagnostics in Debug Settings expose the exact active hardware name and raw readings.
4. **Screen-by-Screen Lock & Resume Matrix**:
   - `LOGIN`: restarted cleanly (clears box & error; preserves `pendingResumeScreen` if already in `REAUTH_RESUME`).
   - `RESET_PASSWORD`, `SET_PASSWORD`, `NOTE_LOGIN`, `NOTE_PRIVACY`: password inputs cleared via `lockEpoch++`; resumes target screen after global sign-in (or stays on `SET_PASSWORD` if no master password exists yet).
   - `MAIN`, `NOTE_MAIN`, `NOTE_EDIT`, `NOTE_CREATION`, `SETTINGS`, `BIOMETRIC_SETUP`: preserves active note, hoisted drafts, and exact screen; resumes immediately via `ResumeAfterLockCommand` after global sign-in.
   - Pressing Back on `LOGIN` in `REAUTH_RESUME` mode safely clears `pendingResumeScreen` and routes to `APP_INTRODUCTION`.

---

## 5. Verification Status

- **Automated JVM Test Suite**: **92 / 92 tests passing** (44 Phase 1 + 48 Phase 2), `assembleDebug` clean, `lintDebug` 0 errors, and Room `MIGRATION_1_2` verified against KSP-generated `AppDatabase_Impl.kt`.
- **On-Device Hardware Verification**: Tested on Samsung Galaxy Note 10 (`SM-N970F`, Android 12) for debug mirroring, `NoteCreationScreen` layout, Settings User/Debug organization, Face-Down triggers, and live `dumpsys sensorservice` inspection.
