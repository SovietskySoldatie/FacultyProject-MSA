package com.example.securevault.model

import com.example.securevault.biometrics.BiometricMethod
import com.example.securevault.triggers.TriggerExecutionMode

/**
 * Immutable domain model holding all user-configurable security, trigger,
 * battery-protection, and biometric preferences.
 */
data class AppSettings(
    // Biometrics & first-startup setup
    val biometricSetupCompleted: Boolean = false,
    val biometricEnabled: Boolean = false,
    val preferredBiometricMethod: BiometricMethod = BiometricMethod.NONE,
    val biometricAutoPromptOnLogin: Boolean = false,
    val biometricForPrivateNotes: Boolean = false,

    // Screen-lock & feedback behavior
    val requireSignInOnScreenLock: Boolean = true,
    val enableHapticFeedback: Boolean = true,

    // Proximity sensor trigger
    val proximityTriggerEnabled: Boolean = false,
    val proximityExecutionMode: TriggerExecutionMode = TriggerExecutionMode.INTERRUPT_DRIVEN,
    val proximityPollIntervalMs: Long = 250L,

    // Face-down sensor trigger
    val faceDownTriggerEnabled: Boolean = false,
    val faceDownExecutionMode: TriggerExecutionMode = TriggerExecutionMode.INTERRUPT_DRIVEN,
    val faceDownUseProximityAssist: Boolean = true,
    val faceDownFlipAngleDeg: Float = 120f,
    val faceDownAccelVariationThreshold: Float = 2.0f,

    // Battery-usage protection for heavy sensors
    val disableFaceDownOnLowBattery: Boolean = true,
    val lowBatteryThresholdPct: Int = 20
)
