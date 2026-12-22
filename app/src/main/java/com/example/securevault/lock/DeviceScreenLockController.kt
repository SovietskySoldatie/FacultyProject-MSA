package com.example.securevault.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import com.example.securevault.command.ScreenLockOutcome

/**
 * Hardware abstraction for shutting off / locking the device screen.
 */
interface DeviceScreenLockController {
    fun isDeviceAdminActive(): Boolean
    fun createEnableAdminIntent(): Intent
    fun lockDeviceScreen(): ScreenLockOutcome
}

/**
 * Android implementation backed by [DevicePolicyManager.lockNow].
 * Falls back cleanly to app-level locking when Device Admin has not been granted yet.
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
                "Allow SecureVault to immediately turn off and lock the device screen when a screen-lock trigger activates."
            )
        }
    }

    override fun lockDeviceScreen(): ScreenLockOutcome {
        return if (isDeviceAdminActive()) {
            try {
                devicePolicyManager.lockNow()
                ScreenLockOutcome.HARDWARE_SCREEN_OFF
            } catch (_: SecurityException) {
                ScreenLockOutcome.APP_LOCK_ONLY_ADMIN_MISSING
            }
        } else {
            ScreenLockOutcome.APP_LOCK_ONLY_ADMIN_MISSING
        }
    }
}
