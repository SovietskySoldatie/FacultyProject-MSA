package com.example.securevault.triggers

/**
 * Extensible registry of all [ScreenLockTrigger] implementations.
 * Adding a new screen-lock trigger requires only subclassing [AbstractScreenLockTrigger]
 * and registering it here.
 */
class ScreenLockTriggerRegistry(
    initialTriggers: List<ScreenLockTrigger> = emptyList()
) {
    private val triggers = LinkedHashMap<String, ScreenLockTrigger>()

    init {
        initialTriggers.forEach { register(it) }
    }

    @Synchronized
    fun register(trigger: ScreenLockTrigger) {
        triggers[trigger.id] = trigger
    }

    @Synchronized
    fun unregister(triggerId: String) {
        triggers.remove(triggerId)?.stop()
    }

    @Synchronized
    fun getAll(): List<ScreenLockTrigger> = triggers.values.toList()

    @Synchronized
    fun findById(triggerId: String): ScreenLockTrigger? = triggers[triggerId]
}
