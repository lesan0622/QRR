package com.quest.refreshrate.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.quest.refreshrate.R
import com.quest.refreshrate.data.RefreshPreferences

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val prefs = RefreshPreferences(context)
        if (!prefs.autoApplyOnBoot) {
            Log.i(TAG, "Auto-apply on boot is disabled; skipping.")
            return
        }
        val targetHz = prefs.targetHz
        if (targetHz !in RefreshPreferences.SUPPORTED_RATES) {
            Log.i(TAG, "No forced refresh rate saved (targetHz=$targetHz); skipping boot apply.")
            return
        }

        Log.i(TAG, "Received $action -> starting BootApplyService for ${targetHz}Hz")
        val serviceIntent = Intent(context, BootApplyService::class.java).apply {
            putExtra(BootApplyService.EXTRA_TARGET_HZ, targetHz)
            putExtra(BootApplyService.EXTRA_TRIGGER, action)
        }
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start BootApplyService", e)
            prefs.lastStatusMessage = context.getString(
                R.string.boot_service_start_failed,
                e.message ?: context.getString(R.string.err_unknown)
            )
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
