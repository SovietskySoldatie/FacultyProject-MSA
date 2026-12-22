package com.example.securevault.command

/**
 * Command encapsulating a generic settings update mutation.
 */
class UpdateSettingCommand(
    private val settingKey: String,
    private val applyUpdate: () -> Unit
) : VaultCommand {
    override fun execute(): CommandResult {
        applyUpdate()
        return CommandResult.Success("Updated setting: $settingKey")
    }
}

/**
 * Command encapsulating enabling or disabling a specific screen-lock trigger
 * and synchronizing runtime worker threads.
 */
class ToggleTriggerCommand(
    private val triggerId: String,
    private val enabled: Boolean,
    private val applyToggle: (String, Boolean) -> Unit
) : VaultCommand {
    override fun execute(): CommandResult {
        applyToggle(triggerId, enabled)
        return CommandResult.Success("Trigger '$triggerId' set to enabled=$enabled")
    }
}
