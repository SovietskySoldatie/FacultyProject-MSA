package com.example.securevault.triggers.ui

import com.example.securevault.command.CommandDispatcher
import com.example.securevault.command.ScreenLockCommand
import com.example.securevault.triggers.AbstractScreenLockTrigger
import com.example.securevault.triggers.TriggerExecutionMode
import java.util.concurrent.atomic.AtomicReference

/**
 * Step 2a(i): Screen-lock trigger backed by the persistent Lock Screen button
 * displayed at the bottom of every screen.
 */
class ManualButtonLockTrigger(
    lockCommand: ScreenLockCommand,
    commandInvoker: CommandDispatcher,
    minCooldownMs: Long = 500L,
    clockMs: () -> Long = { System.currentTimeMillis() }
) : AbstractScreenLockTrigger(
    lockCommand = lockCommand,
    commandInvoker = commandInvoker,
    minCooldownMs = minCooldownMs,
    clockMs = clockMs
) {
    override val id: String = ID
    override val displayName: String = "Manual Lock Button"
    override val executionMode: TriggerExecutionMode = TriggerExecutionMode.INTERRUPT_DRIVEN

    private val interruptCallback = AtomicReference<(() -> Unit)?>(null)

    override fun isHardwareSupported(): Boolean = true

    override fun registerInterrupt(onTriggered: () -> Unit) {
        interruptCallback.set(onTriggered)
    }

    override fun unregisterInterrupt() {
        interruptCallback.set(null)
    }

    /**
     * Invoked when the user taps the persistent bottom Lock Screen button.
     */
    fun onButtonClicked() {
        val callback = interruptCallback.get()
        if (callback != null) {
            callback.invoke()
        } else {
            // Always honor explicit manual lock button even if thread is transitioning
            triggerScreenLock()
        }
    }

    companion object {
        const val ID = "manual_button"
    }
}
