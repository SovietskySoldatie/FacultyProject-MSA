package com.example.securevault.triggers

import com.example.securevault.command.CommandDispatcher
import com.example.securevault.command.ScreenLockCommand
import com.example.securevault.model.AppSettings
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Abstract Template Method base class implementing [ScreenLockTrigger] and [Runnable].
 *
 * Encapsulates worker thread lifecycle, cooldown protection, main-thread Command dispatch,
 * and both required execution modes:
 * 1. [TriggerExecutionMode.POLLING] — periodically evaluates [pollConditionMet] on the worker thread
 *    and dispatches [lockCommand] onto the app's main thread.
 * 2. [TriggerExecutionMode.INTERRUPT_DRIVEN] — registers a hardware/OS interrupt callback via
 *    [registerInterrupt] that dispatches [lockCommand] onto the app's main thread.
 */
abstract class AbstractScreenLockTrigger(
    protected val lockCommand: ScreenLockCommand,
    protected val commandInvoker: CommandDispatcher,
    private val minCooldownMs: Long = 1000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : ScreenLockTrigger, Runnable {

    private val running = AtomicBoolean(false)
    private val lastTriggerTimestampMs = AtomicLong(Long.MIN_VALUE / 2)

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var interruptStopLatch: CountDownLatch? = null

    private val lifecycleLock = Any()

    override fun start() {
        synchronized(lifecycleLock) {
            if (!isHardwareSupported()) return
            if (running.get()) return

            running.set(true)
            interruptStopLatch = CountDownLatch(1)
            val thread = Thread(this, "VaultTrigger-$id").apply {
                isDaemon = true
            }
            workerThread = thread
            thread.start()
        }
    }

    override fun stop() {
        val threadToJoin: Thread?
        synchronized(lifecycleLock) {
            if (!running.getAndSet(false) && workerThread == null) {
                return
            }
            interruptStopLatch?.countDown()
            threadToJoin = workerThread
            threadToJoin?.interrupt()
            workerThread = null
        }

        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try {
                threadToJoin.join(500L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    override fun isRunning(): Boolean = running.get()

    override fun configure(settings: AppSettings) {
        // Subclasses override to apply settings dynamically
    }

    /**
     * Worker thread entry point implementing the two execution modes.
     */
    final override fun run() {
        when (executionMode) {
            TriggerExecutionMode.POLLING -> runPollingLoop()
            TriggerExecutionMode.INTERRUPT_DRIVEN -> runInterruptDrivenLoop()
        }
    }

    private fun runPollingLoop() {
        onStartPolling()
        try {
            while (running.get() && !Thread.currentThread().isInterrupted) {
                if (pollConditionMet()) {
                    triggerScreenLock()
                }
                val intervalMs = pollIntervalMs().coerceAtLeast(10L)
                Thread.sleep(intervalMs)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            onStopPolling()
            running.set(false)
        }
    }

    private fun runInterruptDrivenLoop() {
        val latch = interruptStopLatch ?: CountDownLatch(1)
        registerInterrupt {
            if (running.get()) {
                triggerScreenLock()
            }
        }
        try {
            while (running.get() && !Thread.currentThread().isInterrupted) {
                if (latch.await(250L, TimeUnit.MILLISECONDS)) {
                    break
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            unregisterInterrupt()
            running.set(false)
        }
    }

    /**
     * Dispatches the Step 1 [ScreenLockCommand] onto the app's main thread, respecting cooldown.
     */
    protected fun triggerScreenLock() {
        val now = clockMs()
        val prev = lastTriggerTimestampMs.get()
        if (now - prev < minCooldownMs || !lastTriggerTimestampMs.compareAndSet(prev, now)) {
            return
        }
        commandInvoker.dispatch(lockCommand)
    }

    protected fun resetCooldown() {
        lastTriggerTimestampMs.set(Long.MIN_VALUE / 2)
    }

    // --- Hooks for POLLING mode ---
    protected open fun onStartPolling() {}
    protected open fun onStopPolling() {}
    protected open fun pollConditionMet(): Boolean = false
    protected open fun pollIntervalMs(): Long = 200L

    // --- Hooks for INTERRUPT_DRIVEN mode ---
    protected open fun registerInterrupt(onTriggered: () -> Unit) {}
    protected open fun unregisterInterrupt() {}
}
