package com.example.securevault.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.securevault.biometrics.BiometricDetectionReport
import com.example.securevault.biometrics.BiometricMethod
import com.example.securevault.model.AppSettings
import com.example.securevault.triggers.TriggerExecutionMode
import com.example.securevault.triggers.TriggerRuntimeStatus
import com.example.securevault.triggers.sensor.FaceDownLockTrigger
import com.example.securevault.triggers.sensor.ProximityLockTrigger
import com.example.securevault.ui.components.VaultScreenScaffold
import kotlin.math.roundToInt

/**
 * Screen 12: SettingsScreen
 *
 * Accessible exclusively after global login from [MainScreen].
 * Organized into two clearly separated sections:
 * 1. User Settings — everyday security, biometric, screen-lock, trigger, and battery preferences.
 * 2. Debug Settings — developer-only controls (thread execution modes, sensor fusion calibration,
 *    live sensor diagnostics, and legacy Device Admin fallback), hidden in release builds.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    isDebugBuild: Boolean = true,
    isAccessibilityLockSupported: Boolean = true,
    isAccessibilityLockActive: Boolean = false,
    isDeviceAdminActive: Boolean,
    triggerStatuses: List<TriggerRuntimeStatus>,
    proximityDiagnostic: String? = null,
    biometricReport: BiometricDetectionReport?,
    onRequestAccessibilityLock: () -> Unit = {},
    onRequestDeviceAdmin: () -> Unit,
    onDeactivateDeviceAdmin: () -> Unit = {},
    onUpdateSetting: (key: String, transform: (AppSettings) -> AppSettings) -> Unit,
    onToggleTrigger: (triggerId: String, enabled: Boolean) -> Unit,
    onBack: () -> Unit,
    onLockScreen: () -> Unit = {}
) {
    val proxStatus = triggerStatuses.firstOrNull { it.id == ProximityLockTrigger.ID }
    val faceDownStatus = triggerStatuses.firstOrNull { it.id == FaceDownLockTrigger.ID }
    val proxSupported = proxStatus?.isHardwareSupported ?: true
    val faceSupported = faceDownStatus?.isHardwareSupported ?: true

    VaultScreenScaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text("Back", fontWeight = FontWeight.Bold)
                    }
                }
            )
        },
        onLockScreen = onLockScreen
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // =================================================================
            // SECTION 1: USER SETTINGS
            // =================================================================
            SettingsGroupHeader(
                title = "User Settings",
                subtitle = "Security, authentication, automatic lock gestures, and battery preferences"
            )

            // 1A. Biometric Authentication
            SettingsSectionCard(title = "Biometric Authentication") {
                val hasBioHardware = biometricReport?.hasAnyBiometricHardware ?: false
                val hasEnrolled = biometricReport?.hasEnrolledBiometrics ?: false

                Text(
                    text = biometricReport?.statusSummary ?: "Checking device biometrics...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(8.dp))

                SettingsSwitchRow(
                    title = "Enable Biometric Login",
                    subtitle = if (hasEnrolled) {
                        "Use the device's OS Biometric API to sign in."
                    } else {
                        "Enroll biometrics in Android Settings to use biometric login."
                    },
                    checked = settings.biometricEnabled,
                    enabled = hasBioHardware,
                    onCheckedChange = { enabled ->
                        val fallbackMethod = biometricReport?.availableMethods?.firstOrNull()?.method
                            ?: BiometricMethod.DEVICE_BIOMETRIC_STRONG
                        onUpdateSetting("biometric_enabled") {
                            it.copy(
                                biometricEnabled = enabled,
                                preferredBiometricMethod = if (enabled && it.preferredBiometricMethod == BiometricMethod.NONE) {
                                    fallbackMethod
                                } else if (!enabled) {
                                    BiometricMethod.NONE
                                } else {
                                    it.preferredBiometricMethod
                                }
                            )
                        }
                    }
                )

                if (settings.biometricEnabled && biometricReport != null && biometricReport.availableMethods.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Preferred Biometric Method",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    biometricReport.availableMethods.forEach { capability ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.preferredBiometricMethod == capability.method,
                                onClick = {
                                    onUpdateSetting("preferred_biometric_method") {
                                        it.copy(preferredBiometricMethod = capability.method)
                                    }
                                }
                            )
                            Text(
                                text = capability.method.displayName,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                    SettingsSwitchRow(
                        title = "Auto-Prompt Biometrics on Login",
                        subtitle = "Automatically open the OS biometric prompt when LoginScreen appears.",
                        checked = settings.biometricAutoPromptOnLogin,
                        onCheckedChange = { enabled ->
                            onUpdateSetting("biometric_auto_prompt_on_login") {
                                it.copy(biometricAutoPromptOnLogin = enabled)
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    SettingsSwitchRow(
                        title = "Allow Biometrics for Private Notes",
                        subtitle = "Offer OS biometric unlock alongside the note password on NoteLoginScreen.",
                        checked = settings.biometricForPrivateNotes,
                        onCheckedChange = { enabled ->
                            onUpdateSetting("biometric_for_private_notes") {
                                it.copy(biometricForPrivateNotes = enabled)
                            }
                        }
                    )
                }
            }

            // 1B. Screen-Lock & Feedback
            SettingsSectionCard(title = "Screen-Lock & Feedback") {
                if (isAccessibilityLockSupported) {
                    Text(
                        text = if (isAccessibilityLockActive) {
                            "Screen-Lock Permission: Active — turns off the screen while preserving Fingerprint/Face unlock."
                        } else {
                            "Screen-Lock Permission: Inactive — enable \"SecureVault Screen Lock\" in Accessibility -> Installed apps to turn off the screen while keeping Fingerprint/Face unlock."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isAccessibilityLockActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )

                    if (!isAccessibilityLockActive) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = onRequestAccessibilityLock,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Enable Screen-Lock Permission")
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                }

                SettingsSwitchRow(
                    title = "Require Sign-In After Screen-Lock",
                    subtitle = "Requires global login after any screen-lock and resumes exactly where you left off.",
                    checked = settings.requireSignInOnScreenLock,
                    onCheckedChange = { enabled ->
                        onUpdateSetting("require_sign_in_on_screen_lock") {
                            it.copy(requireSignInOnScreenLock = enabled)
                        }
                    }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                SettingsSwitchRow(
                    title = "Haptic Feedback",
                    subtitle = "Short vibration pulse on screen-lock and double pulse on auth error.",
                    checked = settings.enableHapticFeedback,
                    onCheckedChange = { enabled ->
                        onUpdateSetting("enable_haptic_feedback") {
                            it.copy(enableHapticFeedback = enabled)
                        }
                    }
                )
            }

            // 1C. Automatic Screen-Lock Gestures & Battery Protection
            SettingsSectionCard(title = "Automatic Screen-Lock Gestures") {
                SettingsSwitchRow(
                    title = "Proximity Sensor Trigger",
                    subtitle = when {
                        !proxSupported -> "Proximity sensor hardware not available on this device."
                        settings.proximityTriggerEnabled -> "Locks the screen when the proximity sensor is covered."
                        else -> "Locks screen when proximity sensor activates (like during calls)."
                    },
                    checked = settings.proximityTriggerEnabled,
                    enabled = proxSupported,
                    onCheckedChange = { enabled ->
                        onToggleTrigger(ProximityLockTrigger.ID, enabled)
                    }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                SettingsSwitchRow(
                    title = "Face-Down Trigger",
                    subtitle = when {
                        !faceSupported -> "Requires Gyroscope plus Accelerometer or Proximity sensor."
                        faceDownStatus?.pausedByBattery == true -> faceDownStatus.pauseReason ?: "Paused due to battery policy."
                        else -> "Locks when the phone is placed face-down (ignores lying upside-down in bed)."
                    },
                    checked = settings.faceDownTriggerEnabled,
                    enabled = faceSupported,
                    onCheckedChange = { enabled ->
                        onToggleTrigger(FaceDownLockTrigger.ID, enabled)
                    }
                )

                if (faceDownStatus?.pausedByBattery == true && !faceDownStatus.pauseReason.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = faceDownStatus.pauseReason,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                SettingsSwitchRow(
                    title = "Auto-Disable Face-Down on Low Battery",
                    subtitle = "Automatically pauses face-down monitoring when battery is low or Power Saver is active.",
                    checked = settings.disableFaceDownOnLowBattery,
                    onCheckedChange = { enabled ->
                        onUpdateSetting("disable_face_down_on_low_battery") {
                            it.copy(disableFaceDownOnLowBattery = enabled)
                        }
                    }
                )

                if (settings.disableFaceDownOnLowBattery) {
                    Spacer(modifier = Modifier.height(6.dp))
                    var batteryThresholdSlider by remember(settings.lowBatteryThresholdPct) {
                        mutableFloatStateOf(settings.lowBatteryThresholdPct.toFloat())
                    }
                    Text(
                        text = "Low Battery Pause Threshold: ${batteryThresholdSlider.roundToInt()}%",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = batteryThresholdSlider,
                        onValueChange = { batteryThresholdSlider = it },
                        onValueChangeFinished = {
                            val finalPct = batteryThresholdSlider.roundToInt().coerceIn(10, 40)
                            onUpdateSetting("low_battery_threshold_pct") {
                                it.copy(lowBatteryThresholdPct = finalPct)
                            }
                        },
                        valueRange = 10f..40f
                    )
                }
            }

            // =================================================================
            // SECTION 2: DEBUG-ONLY SETTINGS
            // =================================================================
            if (isDebugBuild) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                SettingsGroupHeader(
                    title = "Debug Settings",
                    subtitle = "Developer-only sensor threading, calibration, diagnostics, and legacy lock controls",
                    isDebug = true
                )

                // 2A. Trigger Thread Execution Modes
                SettingsSectionCard(
                    title = "Trigger Thread Modes",
                    isDebug = true
                ) {
                    ExecutionModeSelector(
                        label = "Proximity Thread Mode",
                        selected = settings.proximityExecutionMode,
                        onSelect = { mode ->
                            onUpdateSetting("proximity_execution_mode") {
                                it.copy(proximityExecutionMode = mode)
                            }
                        }
                    )

                    if (settings.proximityExecutionMode == TriggerExecutionMode.POLLING) {
                        Spacer(modifier = Modifier.height(8.dp))
                        var proxPollSlider by remember(settings.proximityPollIntervalMs) {
                            mutableFloatStateOf(settings.proximityPollIntervalMs.toFloat())
                        }
                        val snappedPollMs = ((proxPollSlider / 50f).roundToInt() * 50L).coerceIn(50L, 1000L)
                        Text(
                            text = "Proximity Poll Interval: $snappedPollMs ms",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Slider(
                            value = proxPollSlider,
                            onValueChange = { proxPollSlider = it },
                            onValueChangeFinished = {
                                val finalMs = ((proxPollSlider / 50f).roundToInt() * 50L).coerceIn(50L, 1000L)
                                onUpdateSetting("proximity_poll_interval_ms") {
                                    it.copy(proximityPollIntervalMs = finalMs)
                                }
                            },
                            valueRange = 50f..1000f
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                    ExecutionModeSelector(
                        label = "Face-Down Thread Mode",
                        selected = settings.faceDownExecutionMode,
                        onSelect = { mode ->
                            onUpdateSetting("face_down_execution_mode") {
                                it.copy(faceDownExecutionMode = mode)
                            }
                        }
                    )
                }

                // 2B. Face-Down Sensor Fusion Calibration
                SettingsSectionCard(
                    title = "Face-Down Sensor Calibration",
                    isDebug = true
                ) {
                    SettingsSwitchRow(
                        title = "Proximity Assist for Face-Down",
                        subtitle = "Confirm flip immediately when screen touches surface.",
                        checked = settings.faceDownUseProximityAssist,
                        onCheckedChange = { enabled ->
                            onUpdateSetting("face_down_use_proximity_assist") {
                                it.copy(faceDownUseProximityAssist = enabled)
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    var flipAngleSlider by remember(settings.faceDownFlipAngleDeg) {
                        mutableFloatStateOf(settings.faceDownFlipAngleDeg)
                    }
                    Text(
                        text = "Flip Rotation Threshold: ${flipAngleSlider.roundToInt()}°",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = flipAngleSlider,
                        onValueChange = { flipAngleSlider = it },
                        onValueChangeFinished = {
                            val finalDeg = flipAngleSlider.roundToInt().toFloat()
                            onUpdateSetting("face_down_flip_angle_deg") {
                                it.copy(faceDownFlipAngleDeg = finalDeg)
                            }
                        },
                        valueRange = 90f..160f
                    )

                    var accelVarSlider by remember(settings.faceDownAccelVariationThreshold) {
                        mutableFloatStateOf(settings.faceDownAccelVariationThreshold)
                    }
                    val snappedAccelVar = (accelVarSlider * 10f).roundToInt() / 10f
                    Text(
                        text = "Accelerometer Variation Sensitivity: ${"%.1f".format(snappedAccelVar)} m/s²",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = accelVarSlider,
                        onValueChange = { accelVarSlider = it },
                        onValueChangeFinished = {
                            val finalThresh = (accelVarSlider * 10f).roundToInt() / 10f
                            onUpdateSetting("face_down_accel_variation_threshold") {
                                it.copy(faceDownAccelVariationThreshold = finalThresh)
                            }
                        },
                        valueRange = 1.0f..5.0f
                    )
                }

                // 2C. Live Sensor & Trigger Diagnostics
                SettingsSectionCard(
                    title = "Sensor & Trigger Diagnostics",
                    isDebug = true
                ) {
                    Text(
                        text = "Proximity Worker: ${formatRuntimeStatus(proxStatus)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!proximityDiagnostic.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = proximityDiagnostic,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Face-Down Worker: ${formatRuntimeStatus(faceDownStatus)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // 2D. Legacy Device Admin Lock (Fallback / Testing)
                SettingsSectionCard(
                    title = "Legacy Device Admin Lock",
                    isDebug = true
                ) {
                    Text(
                        text = if (isDeviceAdminActive) {
                            if (isAccessibilityLockActive) {
                                "Legacy Device Admin: Active (unused while Accessibility Screen-Lock is active; safe to deactivate)."
                            } else {
                                "Legacy Device Admin: Active (Android enforces PIN/password unlock after Device Admin locks — prefer Accessibility Screen-Lock above)."
                            }
                        } else {
                            "Legacy Device Admin: Inactive (only needed on Android 8 or for fallback testing)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    if (isDeviceAdminActive) {
                        OutlinedButton(
                            onClick = onDeactivateDeviceAdmin,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Deactivate Legacy Device Admin")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onRequestDeviceAdmin,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Enable Legacy Device Admin (Forces PIN/Password)")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SettingsGroupHeader(
    title: String,
    subtitle: String,
    isDebug: Boolean = false
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = if (isDebug) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    isDebug: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val cardColors = if (isDebug) {
        CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        )
    } else {
        CardDefaults.elevatedCardColors()
    }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = cardColors
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (isDebug) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun ExecutionModeSelector(
    label: String,
    selected: TriggerExecutionMode,
    onSelect: (TriggerExecutionMode) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selected == TriggerExecutionMode.INTERRUPT_DRIVEN,
                onClick = { onSelect(TriggerExecutionMode.INTERRUPT_DRIVEN) },
                label = { Text("HW/OS Interrupt") },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = selected == TriggerExecutionMode.POLLING,
                onClick = { onSelect(TriggerExecutionMode.POLLING) },
                label = { Text("Periodic Polling") },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private fun formatRuntimeStatus(status: TriggerRuntimeStatus?): String {
    if (status == null) return "Unavailable"
    if (!status.isHardwareSupported) return "Unsupported on device"
    if (status.pausedByBattery) return "Paused (${status.pauseReason ?: "battery policy"})"
    return if (status.isRunning) {
        "Running (${status.executionMode.displayLabel()})"
    } else {
        "Stopped (${status.executionMode.displayLabel()})"
    }
}

private fun TriggerExecutionMode.displayLabel(): String = when (this) {
    TriggerExecutionMode.INTERRUPT_DRIVEN -> "Interrupt-driven"
    TriggerExecutionMode.POLLING -> "Polling"
}
