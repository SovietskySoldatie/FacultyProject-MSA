package com.example.securevault.biometrics

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Authentication contract delegating strictly to the mobile OS Biometric API.
 */
interface BiometricAuthService {
    fun authenticate(
        title: String,
        subtitle: String,
        method: BiometricMethod,
        onResult: (BiometricAuthResult) -> Unit
    )
}

/**
 * Android implementation wrapping [androidx.biometric.BiometricPrompt].
 */
class AndroidBiometricAuthService(
    private val activity: FragmentActivity
) : BiometricAuthService {

    override fun authenticate(
        title: String,
        subtitle: String,
        method: BiometricMethod,
        onResult: (BiometricAuthResult) -> Unit
    ) {
        if (method == BiometricMethod.NONE) {
            onResult(BiometricAuthResult.NotAvailable("Biometric authentication is disabled."))
            return
        }

        val authenticators = resolveAllowedAuthenticators(method)
        val biometricManager = BiometricManager.from(activity)
        when (biometricManager.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> Unit
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> {
                onResult(
                    BiometricAuthResult.NotAvailable(
                        "No biometrics enrolled in Android Settings. Please enroll or use your password."
                    )
                )
                return
            }
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> {
                onResult(
                    BiometricAuthResult.NotAvailable(
                        "Biometric hardware is currently unavailable. Please use your password."
                    )
                )
                return
            }
            else -> {
                onResult(
                    BiometricAuthResult.NotAvailable(
                        "Biometric authentication cannot be used right now."
                    )
                )
                return
            }
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onResult(BiometricAuthResult.Success)
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                onResult(BiometricAuthResult.Failed)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                ) {
                    onResult(BiometricAuthResult.Cancelled)
                } else {
                    onResult(BiometricAuthResult.Error(errorCode, errString.toString()))
                }
            }
        }

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText("Use Password")
            .setAllowedAuthenticators(authenticators)
            .build()

        BiometricPrompt(activity, executor, callback).authenticate(promptInfo)
    }

    companion object {
        fun resolveAllowedAuthenticators(method: BiometricMethod): Int {
            return if (method.requiresStrongAuthenticator) {
                BiometricManager.Authenticators.BIOMETRIC_STRONG
            } else {
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            }
        }
    }
}
