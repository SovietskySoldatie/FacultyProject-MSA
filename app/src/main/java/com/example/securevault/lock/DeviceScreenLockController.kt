package com.example.securevault.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.example.securevault.command.ScreenLockOutcome

/**
 * Hardware abstraction for shutting off / locking the device screen.
 */
interface DeviceScreenLockController {
    fun isAccessibilityLockSupported(): Boolean
    fun isAccessibilityLockActive(): Boolean
    fun createOpenAccessibilitySettingsIntent(): Intent
    fun isDeviceAdminActive(): Boolean
    fun createEnableAdminIntent(): Intent
    fun deactivateDeviceAdmin(): Boolean
    fun lockDeviceScreen(): ScreenLockOutcome
}

/**
 * Android implementation that prefers [VaultLockAccessibilityService]
 * (`GLOBAL_ACTION_LOCK_SCREEN`, API 28+) so locking behaves like the physical Power
 * button and preserves OS Fingerprint / Face unlock (avoiding Device Admin's
 * "password required by security policy" lockout).
 *
 * Falls back to [DevicePolicyManager.lockNow] only when Accessibility Screen-Lock is not
 * enabled and Device Admin is active, or to app-level locking otherwise.
 */
class AndroidDeviceScreenLockController(
    private val context: Context
) : DeviceScreenLockController {

    private val devicePolicyManager: DevicePolicyManager by lazy {
        context.applicationContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    }

    private val adminComponent by lazy {
        VaultDeviceAdminReceiver.getComponentName(context)
    }

    override fun isAccessibilityLockSupported(): Boolean {
        return VaultLockAccessibilityService.isSupportedOnApi()
    }

    override fun isAccessibilityLockActive(): Boolean {
        return VaultLockAccessibilityService.isServiceConnected() ||
            VaultLockAccessibilityService.isServiceEnabledInSettings(context)
    }

    override fun createOpenAccessibilitySettingsIntent(): Intent {
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    override fun isDeviceAdminActive(): Boolean {
        return try {
            devicePolicyManager.isAdminActive(adminComponent)
        } catch (_: SecurityException) {
            false
        }
    }

    override fun createEnableAdminIntent(): Intent {
        return Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Fallback screen-lock via Device Admin (note: Android requires PIN/password after Device Admin locks)."
            )
        }
    }

    override fun deactivateDeviceAdmin(): Boolean {
        return try {
            if (isDeviceAdminActive()) {
                devicePolicyManager.removeActiveAdmin(adminComponent)
                true
            } else {
                false
            }
        } catch (_: SecurityException) {
            false
        }
    }

    override fun lockDeviceScreen(): ScreenLockOutcome {
        // 1. Preferred: Accessibility GLOBAL_ACTION_LOCK_SCREEN (preserves OS biometrics)
        if (VaultLockAccessibilityService.lockScreenNow()) {
            return ScreenLockOutcome.HARDWARE_SCREEN_OFF
        }

        // 2. Fallback: Device Admin lockNow() (forces PIN/password per Android security policy)
        if (isDeviceAdminActive()) {
            return try {
                devicePolicyManager.lockNow()
                ScreenLockOutcome.HARDWARE_SCREEN_OFF
            } catch (_: SecurityException) {
                ScreenLockOutcome.APP_LOCK_ONLY_ADMIN_MISSING
            }
        }

        return ScreenLockOutcome.APP_LOCK_ONLY_ADMIN_MISSING
    }
}
