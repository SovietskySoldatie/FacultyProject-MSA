# FacultyProject-MSA — SecureNotes Vault

MSA (ro. SMA) project — Year 4, Sem 1, Politehnica University of Timișoara.
Designed and developed as a single-student Android project (`SovietskySoldatie`).

## Overview
**SecureNotes Vault** (`com.example.securevault`) is an Android (Kotlin, Jetpack Compose, Room SQLite) personal notes and private vault application featuring:
- **Public & Private Notes (CRUD)**: Polymorphic `PublicNote` / `PrivateNote` models persisted in Room (`secure_vault.db` v2) with atomic `@Transaction` privacy conversion and hoisted unsaved drafts.
- **Screen-Locking & Exact Session Resumption**: Command-pattern screen-lock preferring `AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN` (preserves OS Fingerprint/Face unlock on wake) with legacy Device Admin and app-lock fallbacks; mandatory global sign-in on unlock with exact screen/draft resumption and credential-box wiping (`lockEpoch`).
- **Extensible Threaded Lock Triggers**: `ScreenLockTrigger` + `AbstractScreenLockTrigger` (`Runnable` supporting `POLLING` and `INTERRUPT_DRIVEN` modes marshaled onto the main thread): persistent bottom-of-screen Lock button on all 12 screens, Proximity sensor trigger, and lying-in-bed-safe battery-aware Face-Down sensor fusion (`Gyroscope AND (Accelerometer Variation OR Proximity)`).
- **OS Biometrics**: Startup auto-detection, first-start-up-only `BiometricSetupScreen`, and OS `BiometricPrompt` login/note-unlock validation.
- **Post-Login Settings**: Accessible strictly from `MainScreen`, separated into **User Settings** and debug-build-only **Debug Settings**.

## Documentation & Diagrams
- [specs/original specs.txt](specs/original%20specs.txt) & [specs/formal specs.md](specs/formal%20specs.md) — Project specifications
- [reqs/reqs.md](reqs/reqs.md) — Cross-product **High-Level & Low-Level Structural and Data Flow (DFD)** diagrams, plus State Machine, Sequence, and Use-Case UMLs
- [docs/crud_and_db_architecture.md](docs/crud_and_db_architecture.md) — Room v2 database schemas (ER diagram), CRUD/privacy data flow, 12 screens, and 92-test summary
- [docs/phase2_development_plan.md](docs/phase2_development_plan.md) — Phase 2 modular architecture, file map, sensor fusion details, and hardware engineering notes
- [TO-DOs.md](TO-DOs.md) — Project progress tracker

## Build & Verification
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug lintDebug
```
