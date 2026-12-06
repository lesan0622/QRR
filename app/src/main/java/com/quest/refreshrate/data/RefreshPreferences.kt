package com.quest.refreshrate.data

import android.content.Context
import android.content.SharedPreferences

class RefreshPreferences(context: Context) {

    private val prefs: SharedPreferences = run {
        // Use device-protected storage so preferences remain readable right after reboot
        val storageContext = context.createDeviceProtectedStorageContext()
        storageContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** 0 = system default (auto), 72 / 90 / 120 = forced Hz */
    var targetHz: Int
        get() = prefs.getInt(KEY_TARGET_HZ, DEFAULT_HZ)
        set(value) = prefs.edit().putInt(KEY_TARGET_HZ, value).apply()

    var autoApplyOnBoot: Boolean
        get() = prefs.getBoolean(KEY_AUTO_APPLY_ON_BOOT, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_APPLY_ON_BOOT, value).apply()

    var forceWakeCycle: Boolean
        get() = prefs.getBoolean(KEY_FORCE_WAKE_CYCLE, false)
        set(value) = prefs.edit().putBoolean(KEY_FORCE_WAKE_CYCLE, value).apply()

    var lastStatusMessage: String
        get() = prefs.getString(KEY_LAST_STATUS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_STATUS, value).apply()

    var lastAppliedTimestamp: Long
        get() = prefs.getLong(KEY_LAST_APPLIED_TS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_APPLIED_TS, value).apply()

    companion object {
        private const val PREFS_NAME = "quest_refresh_rate_prefs"
        private const val KEY_TARGET_HZ = "target_hz"
        private const val KEY_AUTO_APPLY_ON_BOOT = "auto_apply_on_boot"
        private const val KEY_FORCE_WAKE_CYCLE = "force_wake_cycle"
        private const val KEY_LAST_STATUS = "last_status"
        private const val KEY_LAST_APPLIED_TS = "last_applied_ts"

        const val DEFAULT_HZ = 0
        val SUPPORTED_RATES = listOf(72, 90, 120)
    }
}
