package com.example.securevault.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.securevault.biometrics.BiometricCapabilityInfo
import com.example.securevault.biometrics.BiometricDetectionReport
import com.example.securevault.biometrics.BiometricMethod
import com.example.securevault.ui.components.VaultScreenScaffold

/**
 * Screen 11: BiometricSetupScreen (Shown ONLY at first start-up when biometric methods are auto-detected).
 *
 * Presents the list of OS-detected biometric login methods so the user can choose their preferred
 * method or skip and use password-only authentication.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BiometricSetupScreen(
    detectionReport: BiometricDetectionReport,
    onConfirmSelection: (BiometricMethod) -> Unit,
    onSkip: () -> Unit,
    onLockScreen: () -> Unit = {}
) {
    val defaultSelection = remember(detectionReport) {
        detectionReport.availableMethods.firstOrNull { it.isEnrolled }?.method
            ?: detectionReport.availableMethods.firstOrNull()?.method
            ?: BiometricMethod.NONE
    }
    var selectedMethod by remember(defaultSelection) { mutableStateOf(defaultSelection) }

    VaultScreenScaffold(
        topBar = {
            TopAppBar(
                title = { Text("Biometric Login Setup") }
            )
        },
        onLockScreen = onLockScreen
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Choose Biometric Login Method",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = detectionReport.statusSummary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = "This setup appears only on first start-up. You can change your choice anytime in Settings after logging in.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(4.dp))

            detectionReport.availableMethods.forEach { capability ->
                BiometricOptionCard(
                    capability = capability,
                    selected = selectedMethod == capability.method,
                    onSelect = { selectedMethod = capability.method }
                )
            }

            // Password-only option
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { selectedMethod = BiometricMethod.NONE },
                colors = CardDefaults.cardColors(
                    containerColor = if (selectedMethod == BiometricMethod.NONE) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    }
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = selectedMethod == BiometricMethod.NONE,
                        onClick = { selectedMethod = BiometricMethod.NONE }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = BiometricMethod.NONE.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Use your master password only (biometrics disabled).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = { onConfirmSelection(selectedMethod) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Save & Continue")
            }

            OutlinedButton(
                onClick = onSkip,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Skip for Now")
            }
        }
    }
}

@Composable
private fun BiometricOptionCard(
    capability: BiometricCapabilityInfo,
    selected: Boolean,
    onSelect: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = selected,
                onClick = onSelect
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = capability.method.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (capability.isEnrolled) {
                        "Detected & enrolled — ready to use with OS Biometric API"
                    } else {
                        "Hardware detected — enroll in Android Settings before unlocking with biometrics"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
