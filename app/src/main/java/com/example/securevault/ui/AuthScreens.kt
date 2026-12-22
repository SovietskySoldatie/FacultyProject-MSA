package com.example.securevault.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.securevault.ui.components.VaultScreenScaffold

/**
 * Screen 2: LoginScreen
 *
 * Requirements:
 * - Master password textbox; on correct password navigates to MainScreen (or resumes pre-lock screen).
 * - On screen-lock, restarted cleanly (password cleared via [lockEpoch]).
 * - Supports optional OS Biometric API button when enabled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    errorMessage: String?,
    onLogin: (password: String) -> Unit,
    onBack: () -> Unit,
    lockEpoch: Int = 0,
    isReauthResume: Boolean = false,
    showBiometricButton: Boolean = false,
    biometricMethodLabel: String = "Biometrics",
    autoTriggerBiometrics: Boolean = false,
    onBiometricLogin: () -> Unit = {},
    onLockScreen: () -> Unit = {}
) {
    var password by remember(lockEpoch) { mutableStateOf("") }

    // Gate auto-prompt strictly on RESUMED + focused window so it never fires mid-screen-off
    // and cleanly triggers once when the user wakes the phone onto LoginScreen.
    val lifecycleOwner = LocalLifecycleOwner.current
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var lastAutoPromptedEpoch by remember { mutableIntStateOf(-1) }

    LaunchedEffect(lockEpoch, showBiometricButton, autoTriggerBiometrics, isResumed, isWindowFocused) {
        if (showBiometricButton &&
            autoTriggerBiometrics &&
            isResumed &&
            isWindowFocused &&
            lastAutoPromptedEpoch != lockEpoch
        ) {
            lastAutoPromptedEpoch = lockEpoch
            onBiometricLogin()
        }
    }

    VaultScreenScaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(if (isReauthResume) "Unlock Session" else "App Login")
                }
            )
        },
        onLockScreen = onLockScreen
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (isReauthResume) {
                    "Sign in to resume where you left off"
                } else {
                    "Enter Master Password"
                },
                style = MaterialTheme.typography.titleLarge
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )

            if (!errorMessage.isNullOrEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = { onLogin(password) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Log In")
            }

            if (showBiometricButton) {
                Spacer(modifier = Modifier.height(12.dp))

                FilledTonalButton(
                    onClick = onBiometricLogin,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Log In with $biometricMethodLabel")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(if (isReauthResume) "Cancel & Exit" else "Back")
            }
        }
    }
}

/**
 * Screen 3: ResetPasswordScreen
 *
 * Password box is cleared upon screen-lock via [lockEpoch].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResetPasswordScreen(
    errorMessage: String?,
    onVerifyOldPassword: (oldPassword: String) -> Unit,
    onBack: () -> Unit,
    lockEpoch: Int = 0,
    onLockScreen: () -> Unit = {}
) {
    var oldPassword by remember(lockEpoch) { mutableStateOf("") }

    VaultScreenScaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reset Password") }
            )
        },
        onLockScreen = onLockScreen
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Verify Old Password",
                style = MaterialTheme.typography.titleLarge
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = oldPassword,
                onValueChange = { oldPassword = it },
                label = { Text("Old Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )

            if (!errorMessage.isNullOrEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = { onVerifyOldPassword(oldPassword) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Verify & Continue")
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Back")
            }
        }
    }
}

/**
 * Screen 4: SetPasswordScreen
 *
 * Retains inserted passwords on mismatch error, but deletes them on screen-lock via [lockEpoch].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetPasswordScreen(
    errorMessage: String?,
    onSavePassword: (newPass: String, confirmPass: String) -> Unit,
    onBack: () -> Unit,
    lockEpoch: Int = 0,
    onLockScreen: () -> Unit = {}
) {
    var newPassword by remember(lockEpoch) { mutableStateOf("") }
    var confirmPassword by remember(lockEpoch) { mutableStateOf("") }

    VaultScreenScaffold(
        topBar = {
            TopAppBar(
                title = { Text("Set Vault Password") }
            )
        },
        onLockScreen = onLockScreen
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Enter New Password",
                style = MaterialTheme.typography.titleLarge
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = newPassword,
                onValueChange = { newPassword = it },
                label = { Text("New Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = confirmPassword,
                onValueChange = { confirmPassword = it },
                label = { Text("Confirm New Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )

            if (!errorMessage.isNullOrEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = { onSavePassword(newPassword, confirmPassword) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Save Password")
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Back")
            }
        }
    }
}
