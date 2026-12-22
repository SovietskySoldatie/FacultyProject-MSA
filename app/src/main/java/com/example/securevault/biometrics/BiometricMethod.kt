package com.example.securevault.biometrics

/**
 * Supported OS biometric modalities detected at startup.
 */
enum class BiometricMethod(val displayName: String, val requiresStrongAuthenticator: Boolean) {
    FINGERPRINT("Fingerprint", true),
    FACE("Face Recognition", false),
    IRIS("Iris Recognition", true),
    DEVICE_BIOMETRIC_STRONG("Device Biometrics (Strong)", true),
    DEVICE_BIOMETRIC_WEAK("Device Biometrics (Standard)", false),
    NONE("Password Only (Disabled)", false);

    companion object {
        fun fromStoredName(name: String?): BiometricMethod {
            return entries.firstOrNull { it.name == name } ?: NONE
        }
    }
}

/**
 * Capability descriptor for a single detected biometric modality.
 */
data class BiometricCapabilityInfo(
    val method: BiometricMethod,
    val isHardwarePresent: Boolean,
    val isEnrolled: Boolean
)
