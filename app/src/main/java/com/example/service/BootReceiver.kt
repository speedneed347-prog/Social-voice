package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.local.BackgroundMode
import com.example.data.local.PreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Reschedules WorkManager checks on device reboot.
 * Foreground services are started cleanly only when user enables Always Connected mode.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = PreferencesRepository(context)
                val mode = prefs.backgroundMode.first()
                PendingRetryWorker.schedule(context)
                if (mode == BackgroundMode.ALWAYS_CONNECTED) {
                    runCatching { PrivateLinkForegroundService.start(context) }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
