package com.example.securevault.lock

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

/**
 * Minimal [AccessibilityService] used strictly to invoke
 * [AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN] (API 28+).
 *
 * Unlike [android.app.admin.DevicePolicyManager.lockNow], this locks and turns off the
 * screen just like pressing the physical Power button — preserving OS Fingerprint / Face
 * unlock on the lock screen instead of enforcing Device Admin's "password required by
 * security policy" lockout.
 */
class VaultLockAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instanceRef.get() === this) {
            instanceRef.clear()
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instanceRef.get() === this) {
            instanceRef.clear()
        }
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<VaultLockAccessibilityService?> = WeakReference(null)

        fun isSupportedOnApi(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

        fun isServiceConnected(): Boolean = instanceRef.get() != null

        fun isServiceEnabledInSettings(context: Context): Boolean {
            if (isServiceConnected()) return true
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expectedComponent = ComponentName(context, VaultLockAccessibilityService::class.java)
            val flattened = expectedComponent.flattenToString()
            val flattenedShort = expectedComponent.flattenToShortString()
            return enabledServices.split(':').any { entry ->
                entry.equals(flattened, ignoreCase = true) ||
                    entry.equals(flattenedShort, ignoreCase = true)
            }
        }

        fun lockScreenNow(): Boolean {
            if (!isSupportedOnApi()) return false
            val service = instanceRef.get() ?: return false
            return service.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        }
    }
}
