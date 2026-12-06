package com.quest.refreshrate.adb

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import com.quest.refreshrate.R
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

sealed class ApplyResult {
    data class Success(
        val appliedHz: Int,
        val verifiedProp: String,
        val connectionMode: AdbConnectionMode
    ) : ApplyResult()

    data class Failure(
        val reason: String,
        val needsPairingOrPermission: Boolean = false
    ) : ApplyResult()
}

enum class AdbConnectionMode(@StringRes val labelRes: Int) {
    DISCONNECTED(R.string.adb_mode_disconnected),
    TLS_WIRELESS(R.string.adb_mode_tls),
    TCP_5555(R.string.adb_mode_tcp)
}

/**
 * Controls Meta Quest's `debug.oculus.refreshRate` property via local ADB
 * (Wireless Debugging TLS with auto-enable via WRITE_SECURE_SETTINGS, or TCP 5555 fallback).
 */
class RefreshRateController(private val context: Context) {

    private val appContext = context.applicationContext
    private val mutex = Mutex()

    @Volatile
    var lastConnectionMode: AdbConnectionMode = AdbConnectionMode.DISCONNECTED
        private set

    fun hasWriteSecureSettings(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isWifiConnected(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    fun isWirelessAdbEnabled(): Boolean {
        return try {
            Settings.Global.getInt(appContext.contentResolver, "adb_wifi_enabled", 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    fun tryEnableWirelessAdb(): Boolean {
        if (!hasWriteSecureSettings()) return false
        return try {
            Settings.Global.putInt(appContext.contentResolver, "adb_wifi_enabled", 1)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to set adb_wifi_enabled=1", e)
            false
        }
    }

    /**
     * Reads `debug.oculus.refreshRate` directly (readable without root or ADB).
     */
    fun readRefreshRateProperty(): String {
        return try {
            val process = ProcessBuilder("getprop", PROP_REFRESH_RATE)
                .redirectErrorStream(true)
                .start()
            val value = BufferedReader(InputStreamReader(process.inputStream)).use {
                it.readLine()?.trim().orEmpty()
            }
            process.waitFor()
            value
        } catch (_: Exception) {
            ""
        }
    }

    suspend fun pairWirelessDebugging(host: String, port: Int, pairingCode: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val manager = QuestAdbConnectionManager.getInstance(appContext)
                    val trimmedHost = host.trim().ifEmpty { "127.0.0.1" }
                    val trimmedCode = pairingCode.trim()
                    val paired = manager.pair(trimmedHost, port, trimmedCode)
                    if (paired) {
                        Result.success(Unit)
                    } else {
                        Result.failure(
                            IllegalStateException(context.getString(R.string.err_pairing_rejected))
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Wireless pairing failed", e)
                    Result.failure(e)
                }
            }
        }

    suspend fun ensureConnected(autoEnableWireless: Boolean = true): Result<AdbConnectionMode> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                ensureConnectedLocked(autoEnableWireless)
            }
        }

    private suspend fun ensureConnectedLocked(autoEnableWireless: Boolean): Result<AdbConnectionMode> {
        val manager = try {
            QuestAdbConnectionManager.getInstance(appContext)
        } catch (e: Exception) {
            return Result.failure(e)
        }

        if (manager.isConnected) {
            val mode = if (lastConnectionMode == AdbConnectionMode.DISCONNECTED) {
                AdbConnectionMode.TLS_WIRELESS
            } else {
                lastConnectionMode
            }
            return Result.success(mode)
        }

        val errors = mutableListOf<String>()

        // 1. Fast check if local TCP 5555 is listening (works even without Wi-Fi)
        if (isPortOpen("127.0.0.1", 5555, timeoutMs = 300)) {
            try {
                if (manager.connect("127.0.0.1", 5555)) {
                    lastConnectionMode = AdbConnectionMode.TCP_5555
                    return Result.success(AdbConnectionMode.TCP_5555)
                }
            } catch (e: Exception) {
                Log.w(TAG, "TCP 5555 connect failed", e)
                errors.add("TCP 5555: ${e.message}")
            }
        }

        // 2. Try Android 11+ Wireless Debugging TLS (mDNS _adb-tls-connect._tcp)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (autoEnableWireless && !isWirelessAdbEnabled() && hasWriteSecureSettings() && isWifiConnected()) {
                tryEnableWirelessAdb()
                delay(1500L)
            }

            if (isWirelessAdbEnabled() || isWifiConnected()) {
                try {
                    if (manager.connectTls(appContext, 5000)) {
                        lastConnectionMode = AdbConnectionMode.TLS_WIRELESS
                        return Result.success(AdbConnectionMode.TLS_WIRELESS)
                    }
                } catch (e: AdbPairingRequiredException) {
                    Log.w(TAG, "TLS requires wireless pairing first", e)
                    errors.add(context.getString(R.string.err_pairing_required_short))
                } catch (e: Exception) {
                    Log.w(TAG, "TLS connect failed", e)
                    errors.add("TLS: ${e.message}")
                }
            }
        }

        lastConnectionMode = AdbConnectionMode.DISCONNECTED
        val detail = errors.lastOrNull() ?: context.getString(R.string.err_adb_connect_generic)
        return Result.failure(IllegalStateException(detail))
    }

    private fun isPortOpen(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Applies 72 / 90 / 120 Hz immediately (or 0 to reset to system default).
     */
    suspend fun applyRefreshRate(targetHz: Int, forceWakeCycle: Boolean = false): ApplyResult =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val connResult = ensureConnectedLocked(autoEnableWireless = true)
                if (connResult.isFailure) {
                    return@withContext ApplyResult.Failure(
                        reason = buildConnectionFailureHint(),
                        needsPairingOrPermission = true
                    )
                }

                var mode = connResult.getOrThrow()
                val propValue = if (targetHz in listOf(72, 90, 120)) targetHz.toString() else ""
                val command = buildString {
                    if (propValue.isEmpty()) {
                        append("setprop $PROP_REFRESH_RATE \"\"")
                    } else {
                        append("setprop $PROP_REFRESH_RATE $propValue")
                    }
                    if (forceWakeCycle) {
                        append(" && input keyevent 26 && sleep 1 && input keyevent 26")
                    }
                }

                var execResult = runShellCommandLocked(command)
                if (execResult.isFailure) {
                    disconnectQuietly()
                    val retryConn = ensureConnectedLocked(autoEnableWireless = true)
                    if (retryConn.isFailure) {
                        return@withContext ApplyResult.Failure(
                            reason = buildConnectionFailureHint(),
                            needsPairingOrPermission = true
                        )
                    }
                    mode = retryConn.getOrThrow()
                    execResult = runShellCommandLocked(command)
                }

                if (execResult.isFailure) {
                    val errDetail = execResult.exceptionOrNull()?.message
                        ?: context.getString(R.string.err_unknown)
                    return@withContext ApplyResult.Failure(
                        reason = context.getString(R.string.err_cmd_exec_failed, errDetail)
                    )
                }

                delay(250L)
                val verified = readRefreshRateProperty()
                val matches = if (propValue.isEmpty()) {
                    verified.isEmpty()
                } else {
                    verified == propValue
                }

                if (matches) {
                    ApplyResult.Success(
                        appliedHz = targetHz,
                        verifiedProp = verified,
                        connectionMode = mode
                    )
                } else {
                    val displayVal = verified.ifEmpty { context.getString(R.string.err_empty_value) }
                    ApplyResult.Failure(
                        reason = context.getString(R.string.err_verify_failed, displayVal)
                    )
                }
            }
        }

    private fun runShellCommandLocked(command: String): Result<String> {
        var stream: AdbStream? = null
        return try {
            val manager = QuestAdbConnectionManager.getInstance(appContext)
            stream = manager.openStream("shell:$command")
            val output = StringBuilder()
            BufferedReader(InputStreamReader(stream.openInputStream(), StandardCharsets.UTF_8)).use { reader ->
                val buffer = CharArray(1024)
                var read: Int
                while (reader.read(buffer).also { read = it } != -1) {
                    output.append(buffer, 0, read)
                }
            }
            Result.success(output.toString().trim())
        } catch (e: Exception) {
            Log.e(TAG, "Shell command failed: $command", e)
            Result.failure(e)
        } finally {
            try {
                stream?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun disconnectQuietly() {
        try {
            QuestAdbConnectionManager.getInstance(appContext).disconnect()
        } catch (_: Exception) {
        }
        lastConnectionMode = AdbConnectionMode.DISCONNECTED
    }

    private fun buildConnectionFailureHint(): String {
        return when {
            !isWifiConnected() -> context.getString(R.string.err_no_wifi)
            !hasWriteSecureSettings() && !isWirelessAdbEnabled() ->
                context.getString(R.string.err_wireless_disabled)
            else -> context.getString(R.string.err_needs_pairing)
        }
    }

    companion object {
        private const val TAG = "RefreshRateController"
        const val PROP_REFRESH_RATE = "debug.oculus.refreshRate"
    }
}
