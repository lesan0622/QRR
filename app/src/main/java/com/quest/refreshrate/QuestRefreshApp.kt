package com.quest.refreshrate

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import org.conscrypt.Conscrypt
import java.security.Security

class QuestRefreshApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // Register Conscrypt for TLSv1.3 ADB Wireless Debugging support
        if (Security.getProvider("Conscrypt") == null) {
            try {
                Security.insertProviderAt(Conscrypt.newProvider(), 1)
            } catch (_: Throwable) {
            }
        }
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                BOOT_CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val BOOT_CHANNEL_ID = "quest_refresh_boot_channel"
    }
}
