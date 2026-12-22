package com.example.securevault.biometrics

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.biometric.BiometricManager

/**
 * Summary of device biometric capabilities auto-detected at application start-up.
 */
data class BiometricDetectionReport(
    val availableMethods: List<BiometricCapabilityInfo>,
    val canAuthenticateStrong: Boolean,
    val canAuthenticateWeak: Boolean,
    val hasEnrolledBiometrics: Boolean,
    val statusSummary: String
) {
    val hasAnyBiometricHardware: Boolean
        get() = availableMethods.isNotEmpty()

    /**
     * Returns true iff [method] can actually authenticate using its required OS authenticator strength.
     */
    fun isMethodEnrolled(method: BiometricMethod): Boolean {
        if (method == BiometricMethod.NONE) return false
        return if (method.requiresStrongAuthenticator) {
            canAuthenticateStrong
        } else {
            canAuthenticateStrong || canAuthenticateWeak
        }
    }
}

/**
 * Contract for auto-detecting available and enrolled OS biometric modalities.
 */
interface BiometricCapabilityDetector {
    fun detect(): BiometricDetectionReport
}

/**
 * Android implementation backed by [BiometricManager] and [PackageManager].
 */
class AndroidBiometricCapabilityDetector(
    private val context: Context
) : BiometricCapabilityDetector {

    override fun detect(): BiometricDetectionReport {
        val biometricManager = BiometricManager.from(context.applicationContext)
        val strongStatus = biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        val weakStatus = biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)

        val pm = context.applicationContext.packageManager
        val hasFingerprint = pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        val hasFace = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pm.hasSystemFeature(PackageManager.FEATURE_FACE)
        } else {
            false
        }
        val hasIris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pm.hasSystemFeature(PackageManager.FEATURE_IRIS)
        } else {
            false
        }

        return buildDetectionReport(
            strongStatus = strongStatus,
            weakStatus = weakStatus,
            hasFingerprintFeature = hasFingerprint,
            hasFaceFeature = hasFace,
            hasIrisFeature = hasIris
        )
    }

    companion object {
        /**
         * Pure mapping function exposed for deterministic JVM unit testing.
         */
        fun buildDetectionReport(
            strongStatus: Int,
            weakStatus: Int,
            hasFingerprintFeature: Boolean,
            hasFaceFeature: Boolean,
            hasIrisFeature: Boolean
        ): BiometricDetectionReport {
            val strongReady = strongStatus == BiometricManager.BIOMETRIC_SUCCESS
            val weakReady = weakStatus == BiometricManager.BIOMETRIC_SUCCESS
            val strongHardwarePresent = strongReady || strongStatus == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
            val weakHardwarePresent = weakReady || weakStatus == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
            val anyHardware = strongHardwarePresent || weakHardwarePresent
            val anyEnrolled = strongReady || weakReady

            val methods = mutableListOf<BiometricCapabilityInfo>()

            if (hasFingerprintFeature && strongHardwarePresent) {
                methods.add(
                    BiometricCapabilityInfo(
                        method = BiometricMethod.FINGERPRINT,
                        isHardwarePresent = true,
                        isEnrolled = strongReady
                    )
                )
            }
            if (hasFaceFeature && anyHardware) {
                methods.add(
                    BiometricCapabilityInfo(
                        method = BiometricMethod.FACE,
                        isHardwarePresent = true,
                        isEnrolled = weakReady || strongReady
                    )
                )
            }
            if (hasIrisFeature && strongHardwarePresent) {
                methods.add(
                    BiometricCapabilityInfo(
                        method = BiometricMethod.IRIS,
                        isHardwarePresent = true,
                        isEnrolled = strongReady
                    )
                )
            }

            // Fallback generic modality when OS reports biometric hardware without explicit PackageManager feature flags
            if (methods.isEmpty() && anyHardware) {
                if (strongHardwarePresent) {
                    methods.add(
                        BiometricCapabilityInfo(
                            method = BiometricMethod.DEVICE_BIOMETRIC_STRONG,
                            isHardwarePresent = true,
                            isEnrolled = strongReady
                        )
                    )
                } else if (weakHardwarePresent) {
                    methods.add(
                        BiometricCapabilityInfo(
                            method = BiometricMethod.DEVICE_BIOMETRIC_WEAK,
                            isHardwarePresent = true,
                            isEnrolled = weakReady
                        )
                    )
                }
            }

            val summary = when {
                anyEnrolled -> "Biometric authentication is available and enrolled on this device."
                anyHardware -> "Biometric hardware detected, but no biometrics are currently enrolled in Android Settings."
                else -> "No compatible biometric hardware detected on this device."
            }

            return BiometricDetectionReport(
                availableMethods = methods,
                canAuthenticateStrong = strongReady,
                canAuthenticateWeak = weakReady,
                hasEnrolledBiometrics = anyEnrolled,
                statusSummary = summary
            )
        }
    }
}
