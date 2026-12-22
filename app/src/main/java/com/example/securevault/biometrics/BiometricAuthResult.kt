package com.example.securevault.biometrics

/**
 * Outcome returned by [BiometricAuthService] delegating strictly to the OS Biometric API.
 */
sealed class BiometricAuthResult {
    data object Success : BiometricAuthResult()
    data object Failed : BiometricAuthResult()
    data object Cancelled : BiometricAuthResult()
    data class Error(val errorCode: Int, val message: String) : BiometricAuthResult()
    data class NotAvailable(val reason: String) : BiometricAuthResult()
}
