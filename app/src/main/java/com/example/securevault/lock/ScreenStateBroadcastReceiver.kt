package com.example.securevault.lock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/**
 * Receives OS screen lifecycle broadcasts:
 * - [Intent.ACTION_SCREEN_OFF]: triggers session lock and pauses sensor trigger threads.
 * - [Intent.ACTION_SCREEN_ON] / [Intent.ACTION_USER_PRESENT]: notifies the app to re-arm triggers.
 */
class ScreenStateBroadcastReceiver(
    private val onScreenOff: () -> Unit,
    private val onScreenOn: () -> Unit,
    private val onUserPresent: () -> Unit = {}
) : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SCREEN_OFF -> onScreenOff()
            Intent.ACTION_SCREEN_ON -> onScreenOn()
            Intent.ACTION_USER_PRESENT -> onUserPresent()
        }
    }

    fun register(context: Context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            context,
            this,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    fun unregister(context: Context) {
        try {
            context.unregisterReceiver(this)
        } catch (_: IllegalArgumentException) {
            // Already unregistered
        }
    }
}
