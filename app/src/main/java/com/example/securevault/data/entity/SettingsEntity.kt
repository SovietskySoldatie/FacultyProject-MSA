package com.example.securevault.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.securevault.biometrics.BiometricMethod
import com.example.securevault.model.AppSettings
import com.example.securevault.triggers.TriggerExecutionMode

/**
 * Schema 3: Application Settings Table (single-row configuration table, id = 1).
 */
@Entity(tableName = "app_settings")
data class SettingsEntity(
    @PrimaryKey
    val id: Int = 1,

    @ColumnInfo(name = "biometric_setup_completed")
    val biometricSetupCompleted: Boolean = false,

    @ColumnInfo(name = "biometric_enabled")
    val biometricEnabled: Boolean = false,

    @ColumnInfo(name = "preferred_biometric_method")
    val preferredBiometricMethod: String = BiometricMethod.NONE.name,

    @ColumnInfo(name = "biometric_auto_prompt_on_login")
    val biometricAutoPromptOnLogin: Boolean = false,

    @ColumnInfo(name = "biometric_for_private_notes")
    val biometricForPrivateNotes: Boolean = false,

    @ColumnInfo(name = "require_sign_in_on_screen_lock")
    val requireSignInOnScreenLock: Boolean = true,

    @ColumnInfo(name = "enable_haptic_feedback")
    val enableHapticFeedback: Boolean = true,

    @ColumnInfo(name = "proximity_trigger_enabled")
    val proximityTriggerEnabled: Boolean = false,

    @ColumnInfo(name = "proximity_execution_mode")
    val proximityExecutionMode: String = TriggerExecutionMode.INTERRUPT_DRIVEN.name,

    @ColumnInfo(name = "proximity_poll_interval_ms")
    val proximityPollIntervalMs: Long = 250L,

    @ColumnInfo(name = "face_down_trigger_enabled")
    val faceDownTriggerEnabled: Boolean = false,

    @ColumnInfo(name = "face_down_execution_mode")
    val faceDownExecutionMode: String = TriggerExecutionMode.INTERRUPT_DRIVEN.name,

    @ColumnInfo(name = "face_down_use_proximity_assist")
    val faceDownUseProximityAssist: Boolean = true,

    @ColumnInfo(name = "face_down_flip_angle_deg")
    val faceDownFlipAngleDeg: Float = 120f,

    @ColumnInfo(name = "face_down_accel_variation_threshold")
    val faceDownAccelVariationThreshold: Float = 2.0f,

    @ColumnInfo(name = "disable_face_down_on_low_battery")
    val disableFaceDownOnLowBattery: Boolean = true,

    @ColumnInfo(name = "low_battery_threshold_pct")
    val lowBatteryThresholdPct: Int = 20
) {
    fun toDomain(): AppSettings {
        return AppSettings(
            biometricSetupCompleted = biometricSetupCompleted,
            biometricEnabled = biometricEnabled,
            preferredBiometricMethod = BiometricMethod.fromStoredName(preferredBiometricMethod),
            biometricAutoPromptOnLogin = biometricAutoPromptOnLogin,
            biometricForPrivateNotes = biometricForPrivateNotes,
            requireSignInOnScreenLock = requireSignInOnScreenLock,
            enableHapticFeedback = enableHapticFeedback,
            proximityTriggerEnabled = proximityTriggerEnabled,
            proximityExecutionMode = TriggerExecutionMode.fromStoredName(proximityExecutionMode),
            proximityPollIntervalMs = proximityPollIntervalMs.coerceIn(50L, 5000L),
            faceDownTriggerEnabled = faceDownTriggerEnabled,
            faceDownExecutionMode = TriggerExecutionMode.fromStoredName(faceDownExecutionMode),
            faceDownUseProximityAssist = faceDownUseProximityAssist,
            faceDownFlipAngleDeg = faceDownFlipAngleDeg.coerceIn(70f, 170f),
            faceDownAccelVariationThreshold = faceDownAccelVariationThreshold.coerceIn(0.5f, 8.0f),
            disableFaceDownOnLowBattery = disableFaceDownOnLowBattery,
            lowBatteryThresholdPct = lowBatteryThresholdPct.coerceIn(5, 50)
        )
    }

    companion object {
        fun fromDomain(settings: AppSettings): SettingsEntity {
            return SettingsEntity(
                id = 1,
                biometricSetupCompleted = settings.biometricSetupCompleted,
                biometricEnabled = settings.biometricEnabled,
                preferredBiometricMethod = settings.preferredBiometricMethod.name,
                biometricAutoPromptOnLogin = settings.biometricAutoPromptOnLogin,
                biometricForPrivateNotes = settings.biometricForPrivateNotes,
                requireSignInOnScreenLock = settings.requireSignInOnScreenLock,
                enableHapticFeedback = settings.enableHapticFeedback,
                proximityTriggerEnabled = settings.proximityTriggerEnabled,
                proximityExecutionMode = settings.proximityExecutionMode.name,
                proximityPollIntervalMs = settings.proximityPollIntervalMs.coerceIn(50L, 5000L),
                faceDownTriggerEnabled = settings.faceDownTriggerEnabled,
                faceDownExecutionMode = settings.faceDownExecutionMode.name,
                faceDownUseProximityAssist = settings.faceDownUseProximityAssist,
                faceDownFlipAngleDeg = settings.faceDownFlipAngleDeg.coerceIn(70f, 170f),
                faceDownAccelVariationThreshold = settings.faceDownAccelVariationThreshold.coerceIn(0.5f, 8.0f),
                disableFaceDownOnLowBattery = settings.disableFaceDownOnLowBattery,
                lowBatteryThresholdPct = settings.lowBatteryThresholdPct.coerceIn(5, 50)
            )
        }
    }
}
