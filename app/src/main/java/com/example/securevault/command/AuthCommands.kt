package com.example.securevault.command

/**
 * Command encapsulating a password-based authentication attempt
 * (global login or private note unlock).
 */
class AuthenticateWithPasswordCommand(
    private val passwordCandidate: String,
    private val authenticateAction: (String) -> Unit
) : VaultCommand {
    override fun execute(): CommandResult {
        authenticateAction(passwordCandidate)
        return CommandResult.Success("Password authentication dispatched")
    }
}

/**
 * Command encapsulating an OS Biometric API authentication attempt.
 */
class AuthenticateWithBiometricsCommand(
    private val launchBiometricPrompt: () -> Unit
) : VaultCommand {
    override fun execute(): CommandResult {
        launchBiometricPrompt()
        return CommandResult.Success("Biometric prompt dispatched")
    }
}
