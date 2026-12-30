# Formal Specifications: SecureNotes Vault

## 1. Core Note & Vault Management
* 1.1 Note Organization & Content Categorization
  * 1.1.1 The system shall provide standard personal note authoring and lifecycle management (title, category, body content, timestamps).
  * 1.1.2 Every note shall support a security flag designating it as either Standard or Secured (Vault).
  * 1.1.3 Standard notes shall be accessible immediately upon application launch and authentication.
  * 1.1.4 Vault notes shall display masked preview content (`••••••••`) and lock indicators on the main dashboard.
* 1.2 Note CRUD & Validation
  * 1.2.1 The system shall enforce non-empty title and content constraints upon note creation and modification.
  * 1.2.2 Deletion of any secured note shall require explicit user confirmation and biometric re-verification.

## 2. Authentication & Access Control Subsystem
* 2.1 Multi-Tier Authentication & OS Biometrics
  * 2.1.1 Primary app launch shall authenticate via master password or native platform biometrics (Fingerprint / Face Recognition / Iris via OS `BiometricPrompt` API) with master password fallback.
  * 2.1.2 At application start-up, the system shall auto-detect available and enrolled device biometric methods via the OS Biometric API. On **first start-up only**, if biometric methods are available, the app shall present the detected list so the user can choose their preferred biometric login method (or skip).
  * 2.1.3 Biometric login validation shall delegate strictly to the device's OS Biometric API without app-level access to raw biometric data.
  * 2.1.4 Accessing, editing, or revealing any Vault (`PrivateNote`) note shall enforce note-level password verification, with optional biometric unlock configurable in Settings.
* 2.2 Operational Access Modes
  * 2.2.1 Single-Owner Mode: Local master password persistence with optional delegation to the mobile device's enrolled biometric credentials.
  * 2.2.2 Multi-User Mode (Future Scope): Isolated user workspaces with securely stored credentials; device owner can delegate biometrics to their profile.

## 3. Screen-Locking, Extensible Triggers & Sensor Subsystem
* 3.1 Screen-Locking Measures & Exact Session Resumption
  * 3.1.1 The system shall provide a unified screen-lock action (following the Command design pattern) that immediately activates device screen-lock, preferring Android `AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN` (API 28+) so OS Fingerprint/Face unlock remains available upon screen wake, with legacy `DevicePolicyManager.lockNow()` and app-level lock fallbacks.
  * 3.1.2 After any screen-lock (whether triggered by the user/OS power button or by an in-app trigger), the application shall require global sign-in using the general `LoginScreen`, and upon successful authentication shall resume activity from the exact screen and state where it left off (preserving active note, unsaved note edits/drafts, and navigation context).
  * 3.1.3 Exception for sign-in / credential screens upon screen-lock: entered passwords in text boxes (`NoteLoginScreen`, `ResetPasswordScreen`, `SetPasswordScreen`, `NotePrivacyScreen`) shall be cleared/deleted; when locked while already on the global `LoginScreen`, the screen shall be restarted cleanly.
* 3.2 Extensible Trigger Architecture & Threading Model
  * 3.2.1 Screen-lock triggers shall adhere to an extensible interface (`ScreenLockTrigger`) backed by an abstract base class (`AbstractScreenLockTrigger`) containing shared refactoring and invoking the Step 3.1 screen-lock Command interface.
  * 3.2.2 Active triggers shall be launched on dedicated worker threads at app start and re-activated upon screen turn-on, executing the abstract base class's `run` loop (and cleanly stopped on screen turn-off / backgrounding).
  * 3.2.3 The abstract trigger loop shall support two execution modes:
    * **Polling mode**: Periodically checks sensor(s) status and dispatches the lock event onto the app's main thread.
    * **Interrupt-driven mode**: Registers a hardware/OS listener/interrupt callback that dispatches the lock event onto the app's main thread.
* 3.3 Built-In Screen-Lock Triggers
  * 3.3.1 **Persistent Manual Lock Button**: A dedicated lock button shall be displayed in the same fixed location at the bottom of every screen (raising other buttons/controls above it where necessary).
  * 3.3.2 **Proximity Gesture Detection**: The system shall monitor the onboard proximity sensor (similar to in-call ear detection) and trigger screen-lock when an obstruction/near state is detected.
  * 3.3.3 **Face-Down Detection (Lying-in-Bed Safe & Battery-Aware)**: The system shall detect placing the phone face-down via sensor fusion combining **gyroscope** (deliberate flip rotation) AND (**accelerometer variation** — transition/stabilization delta rather than raw instant gravity — OR **proximity sensor** near detection), explicitly avoiding false locks when the user is lying in bed holding the phone upside-down. Face-down monitoring shall support automatic disabling based on battery usage / low battery / OS Power Saver state.
* 3.4 Panic Execution & Haptic Feedback
  * 3.4.1 Triggering a screen-lock shall preserve in-progress edits safely in state/storage, clear sensitive credential inputs, and route immediately to the lock/re-auth flow.
  * 3.4.2 When enabled in Settings, the vibration motor shall deliver a short haptic pulse upon emergency lock, and double pulses upon authentication error.

## 4. Cryptographic Storage & Security Subsystem
* 4.1 On-Device Database Encryption
  * 4.1.1 Local persistent data shall be stored in an encrypted SQLite database (SQLCipher / AES-256-GCM).
  * 4.1.2 Encryption keys shall be managed via platform hardware security (Android KeyStore / iOS Keychain Secure Enclave).
* 4.2 Sensitive Buffer Hygiene
  * 4.2.1 Decrypted note contents shall reside in volatile memory only while actively viewed and immediately zeroed out upon lock.

## 5. Location-Based Access Fencing (Geofencing)
* 5.1 Geographic Access Constraints
  * 5.1.1 The system shall support associating specific notes with designated geographic safe zones (GPS/Network coordinates and radius).
  * 5.1.2 Access to location-fenced notes shall be restricted or hidden when the device is outside the authorized perimeter.

## 6. Mobile Platform & UI Architecture
* 6.1 View Layer Hierarchy
  * 6.1.1 The interface shall consist of the Phase 1 core screens (`AppIntroductionScreen`, `LoginScreen`, `ResetPasswordScreen`, `SetPasswordScreen`, `MainScreen`, `NoteLoginScreen`, `NoteMainScreen`, `NoteEditScreen`, `NotePrivacyScreen`, `NoteCreationScreen`), plus Phase 2 screens: `BiometricSetupScreen` (first start-up only) and `SettingsScreen`.
  * 6.1.2 Every screen shall expose a persistent Screen-Lock button anchored at the exact same location at the bottom of the screen (raising other controls/buttons above it).
  * 6.1.3 The `SettingsScreen` shall be accessible **exclusively after global login from `MainScreen`**, organized into **User Settings** (biometric login preferences, Accessibility screen-lock permission, lock/resume and haptic behavior, automatic trigger toggles, low-battery auto-disable) followed by **Debug Settings** (debug builds only: trigger thread modes, sensor fusion calibration, live sensor/worker diagnostics, and legacy Device Admin fallback).
  * 6.1.4 On `NoteCreationScreen`, the Note Title shall remain statically pinned at the top above a scrollable area whose top dynamic Privacy section displays the privacy status with the "Privacy Settings" link underneath it.
  * 6.1.5 Release builds shall enforce `WindowManager.LayoutParams.FLAG_SECURE` to prevent screenshot and Recents thumbnail leakage while keeping debuggable builds visible for IDE debugging.
* 6.2 Platform Interoperability & Privacy
  * 6.2.1 The system targets modern mobile operating systems (current active implementation: Android via Kotlin & Jetpack Compose).
  * 6.2.2 Biometric verification shall occur strictly inside OS secure enclaves via the platform Biometric API without app-level access to raw biometric data.
