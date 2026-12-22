package com.example.securevault.command

/**
 * Command executed after global re-authentication succeeds to restore
 * the user's exact pre-lock screen and preserved state.
 */
class ResumeAfterLockCommand(
    private val onResume: () -> Boolean
) : VaultCommand {
    override fun execute(): CommandResult {
        val resumed = onResume()
        return if (resumed) {
            CommandResult.Success("Resumed pre-lock session")
        } else {
            CommandResult.Ignored("No pending resume target")
        }
    }
}

/**
 * Command that clears transient password inputs on credential/sign-in screens.
 */
class ClearSensitiveInputsCommand(
    private val onClear: () -> Unit
) : VaultCommand {
    override fun execute(): CommandResult {
        onClear()
        return CommandResult.Success("Cleared sensitive inputs")
    }
}
