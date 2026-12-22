package com.example.securevault.command

/**
 * Origin of a screen-lock event for telemetry, debouncing, and state-machine routing.
 */
enum class LockTriggerSource {
    MANUAL_BUTTON,
    PROXIMITY_SENSOR,
    FACE_DOWN_SENSOR,
    OS_SCREEN_OFF,
    CUSTOM
}

/**
 * Uniform execution outcome returned by any [VaultCommand].
 */
sealed class CommandResult {
    data class Success(val detail: String = "") : CommandResult()
    data class Ignored(val reason: String) : CommandResult()
    data class Failure(val reason: String, val cause: Throwable? = null) : CommandResult()
}

/**
 * Core Command design pattern contract for decoupled user, sensor, and OS actions.
 */
fun interface VaultCommand {
    fun execute(): CommandResult
}
