package com.example.securevault.command

/**
 * Step 1 Command interface for activating a screen-lock.
 * Every Step 2 screen-lock trigger depends strictly on this interface.
 */
interface ScreenLockCommand : VaultCommand {
    val source: LockTriggerSource
}

/**
 * Receiver contract for shutting off / locking the physical device screen.
 */
enum class ScreenLockOutcome {
    HARDWARE_SCREEN_OFF,
    APP_LOCK_ONLY_ADMIN_MISSING
}

/**
 * Concrete [ScreenLockCommand] that coordinates session locking, optional haptic
 * feedback, and physical screen shut-off through decoupled receivers.
 */
class LockScreenCommand(
    override val source: LockTriggerSource,
    private val onSessionLock: (LockTriggerSource) -> Unit,
    private val onHapticFeedback: () -> Unit = {},
    private val onDeviceScreenOff: () -> ScreenLockOutcome
) : ScreenLockCommand {

    override fun execute(): CommandResult {
        return try {
            onSessionLock(source)
            onHapticFeedback()
            val outcome = onDeviceScreenOff()
            CommandResult.Success(detail = "Locked via $source ($outcome)")
        } catch (t: Throwable) {
            CommandResult.Failure(reason = "Screen lock failed: ${t.message}", cause = t)
        }
    }
}
