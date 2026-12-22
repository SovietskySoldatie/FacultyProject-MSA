package com.example.securevault.triggers

/**
 * Execution strategy used by [AbstractScreenLockTrigger]'s worker thread loop:
 * - [POLLING]: Periodically evaluates trigger/sensor state and dispatches lock events on the main thread.
 * - [INTERRUPT_DRIVEN]: Registers a hardware/OS listener/interrupt callback that dispatches lock events on the main thread.
 */
enum class TriggerExecutionMode {
    POLLING,
    INTERRUPT_DRIVEN;

    companion object {
        fun fromStoredName(name: String?): TriggerExecutionMode {
            return entries.firstOrNull { it.name == name } ?: INTERRUPT_DRIVEN
        }
    }
}
