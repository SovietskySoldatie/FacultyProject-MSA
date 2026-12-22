package com.example.securevault.triggers

import com.example.securevault.model.AppSettings

/**
 * Extensible contract for any action or sensor capable of triggering a screen-lock
 * via Step 1's [com.example.securevault.command.ScreenLockCommand].
 */
interface ScreenLockTrigger {
    val id: String
    val displayName: String
    val executionMode: TriggerExecutionMode

    fun isHardwareSupported(): Boolean
    fun start()
    fun stop()
    fun isRunning(): Boolean
    fun configure(settings: AppSettings)
}
