package com.example.securevault.command

import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicLong

/**
 * Abstraction for posting work onto the application's main/UI thread.
 * Injectable for deterministic JVM unit tests.
 */
fun interface MainThreadPoster {
    fun post(action: () -> Unit)
}

/**
 * Default Android implementation marshaling actions onto [Looper.getMainLooper].
 */
class AndroidMainThreadPoster : MainThreadPoster {
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun post(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }
}

/**
 * Invoker contract for dispatching [VaultCommand] instances safely to the main thread.
 */
interface CommandDispatcher {
    fun dispatch(command: VaultCommand, onComplete: ((CommandResult) -> Unit)? = null)
}

/**
 * Thread-safe command invoker that marshals execution onto the main thread and
 * deduplicates rapid bursts of [ScreenLockCommand] invocations within [lockDebounceMs].
 */
class MainThreadCommandInvoker(
    private val mainThreadPoster: MainThreadPoster = AndroidMainThreadPoster(),
    private val lockDebounceMs: Long = 1000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : CommandDispatcher {

    private val lastLockTimestampMs = AtomicLong(Long.MIN_VALUE / 2)

    override fun dispatch(command: VaultCommand, onComplete: ((CommandResult) -> Unit)?) {
        if (command is ScreenLockCommand) {
            val now = clockMs()
            val prev = lastLockTimestampMs.get()
            if (now - prev < lockDebounceMs || !lastLockTimestampMs.compareAndSet(prev, now)) {
                onComplete?.invoke(CommandResult.Ignored("Debounced duplicate lock from ${command.source}"))
                return
            }
        }

        mainThreadPoster.post {
            val result = command.execute()
            onComplete?.invoke(result)
        }
    }

    /**
     * Resets the lock debounce window (e.g., after screen turns back on).
     */
    fun resetLockDebounce() {
        lastLockTimestampMs.set(Long.MIN_VALUE / 2)
    }
}
