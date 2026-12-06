package com.quest.refreshrate.boot

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.quest.refreshrate.MainActivity
import com.quest.refreshrate.QuestRefreshApp
import com.quest.refreshrate.R
import com.quest.refreshrate.adb.ApplyResult
import com.quest.refreshrate.adb.RefreshRateController
import com.quest.refreshrate.data.RefreshPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs briefly after Meta Quest boots up:
 * 1. Waits until Wi-Fi is connected (since BOOT_COMPLETED fires before Wi-Fi associates).
 * 2. Enables adb_wifi_enabled=1 (using WRITE_SECURE_SETTINGS) and connects to local ADB.
 * 3. Re-applies `setprop debug.oculus.refreshRate <savedHz>` and shuts down cleanly.
 */
class BootApplyService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var isRunning = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = RefreshPreferences(this)
        val targetHz = intent?.getIntExtra(EXTRA_TARGET_HZ, prefs.targetHz) ?: prefs.targetHz

        val notification = buildNotification(getString(R.string.boot_notif_preparing, targetHz))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (targetHz !in RefreshPreferences.SUPPORTED_RATES) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (isRunning) {
            return START_NOT_STICKY
        }
        isRunning = true

        scope.launch {
            try {
                executeBootApply(prefs, targetHz)
            } finally {
                isRunning = false
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf(startId)
            }
        }

        return START_NOT_STICKY
    }

    private suspend fun executeBootApply(prefs: RefreshPreferences, targetHz: Int) {
        val controller = RefreshRateController(this)

        delay(3000L)

        if (!controller.isWifiConnected()) {
            updateNotification(getString(R.string.boot_notif_waiting_wifi, targetHz))
            waitForWifi(timeoutMs = 60_000L)
        }

        val maxAttempts = 6
        var lastError = getString(R.string.err_unknown)
        for (attempt in 1..maxAttempts) {
            updateNotification(getString(R.string.boot_notif_applying, targetHz, attempt, maxAttempts))
            val result = controller.applyRefreshRate(
                targetHz = targetHz,
                forceWakeCycle = prefs.forceWakeCycle
            )
            when (result) {
                is ApplyResult.Success -> {
                    val modeLabel = getString(result.connectionMode.labelRes)
                    val msg = getString(R.string.boot_status_success, targetHz, modeLabel)
                    Log.i(TAG, msg)
                    prefs.lastStatusMessage = msg
                    prefs.lastAppliedTimestamp = System.currentTimeMillis()
                    updateNotification(getString(R.string.boot_notif_success, targetHz))
                    return
                }
                is ApplyResult.Failure -> {
                    lastError = result.reason
                    Log.w(TAG, "Boot apply attempt $attempt failed: $lastError")
                    if (attempt < maxAttempts) {
                        delay(4000L)
                    }
                }
            }
        }

        prefs.lastStatusMessage = getString(R.string.boot_status_failed, lastError)
        updateNotification(getString(R.string.boot_notif_failed, targetHz))
    }

    private suspend fun waitForWifi(timeoutMs: Long): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val deferred = CompletableDeferred<Boolean>()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!deferred.isCompleted) {
                    deferred.complete(true)
                }
            }
        }

        return try {
            cm.registerNetworkCallback(request, callback)
            val active = cm.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                true
            } else {
                withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to observe Wi-Fi network", e)
            false
        } finally {
            try {
                cm.unregisterNetworkCallback(callback)
            } catch (_: Exception) {
            }
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, QuestRefreshApp.BOOT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_refresh_tile)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setContentIntent(pendingIntent)
            .setOngoing(false)
            .setSilent(true)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "BootApplyService"
        private const val NOTIFICATION_ID = 7290
        const val EXTRA_TARGET_HZ = "extra_target_hz"
        const val EXTRA_TRIGGER = "extra_trigger"
    }
}
