package com.quest.refreshrate

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import com.quest.refreshrate.adb.AdbConnectionMode
import com.quest.refreshrate.adb.ApplyResult
import com.quest.refreshrate.adb.PairingPortDiscoverer
import com.quest.refreshrate.adb.RefreshRateController
import com.quest.refreshrate.data.RefreshPreferences
import com.quest.refreshrate.databinding.ActivityMainBinding
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: RefreshPreferences
    private lateinit var controller: RefreshRateController
    private var pairingDiscoverer: PairingPortDiscoverer? = null
    private var discoveredPairHost: String = "127.0.0.1"
    private var isSetupExpanded = true
    private var isBusy = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional notification permission for boot status */ }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshLiveDisplayHz()
        override fun onDisplayRemoved(displayId: Int) = refreshLiveDisplayHz()
        override fun onDisplayChanged(displayId: Int) = refreshLiveDisplayHz()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = RefreshPreferences(this)
        controller = RefreshRateController(this)

        requestNotificationPermissionIfNeeded()
        setupUiListeners()
        restorePreferencesToUi()
        refreshStatusBadges()
        refreshLiveDisplayHz()

        lifecycleScope.launch {
            val conn = controller.ensureConnected(autoEnableWireless = true)
            refreshStatusBadges()
            if (conn.isSuccess) {
                if (controller.hasWriteSecureSettings()) {
                    setSetupExpanded(false)
                }
            } else {
                setSetupExpanded(true)
            }
        }

        lifecycleScope.launch {
            while (isActive) {
                refreshLiveDisplayHz()
                refreshPropBadge()
                delay(1500L)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val dm = getSystemService(DisplayManager::class.java)
        dm?.registerDisplayListener(displayListener, null)
        startPairingPortDiscovery()
    }

    override fun onStop() {
        super.onStop()
        val dm = getSystemService(DisplayManager::class.java)
        dm?.unregisterDisplayListener(displayListener)
        pairingDiscoverer?.stop()
    }

    override fun onResume() {
        super.onResume()
        refreshStatusBadges()
        refreshLiveDisplayHz()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun setupUiListeners() {
        binding.btnLanguageToggle.setOnClickListener { toggleLanguage() }

        binding.card72Hz.setOnClickListener { selectAndApply(72) }
        binding.card90Hz.setOnClickListener { selectAndApply(90) }
        binding.card120Hz.setOnClickListener { selectAndApply(120) }

        binding.btnResetDefault.setOnClickListener { selectAndApply(RefreshPreferences.DEFAULT_HZ) }
        binding.btnReapply.setOnClickListener { selectAndApply(prefs.targetHz) }

        binding.switchAutoBoot.setOnCheckedChangeListener { _, isChecked ->
            prefs.autoApplyOnBoot = isChecked
            updateBootSummary()
        }

        binding.switchWakeCycle.setOnCheckedChangeListener { _, isChecked ->
            prefs.forceWakeCycle = isChecked
        }

        binding.headerSetupToggle.setOnClickListener {
            setSetupExpanded(!isSetupExpanded)
        }

        binding.btnCopyCmd.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(
                ClipData.newPlainText("ADB Grant Command", binding.tvGrantCommand.text)
            )
            Toast.makeText(this, getString(R.string.toast_cmd_copied), Toast.LENGTH_SHORT).show()
        }

        binding.btnOpenDevSettings.setOnClickListener {
            openAndroidDeveloperSettings()
        }

        binding.btnConnectTest.setOnClickListener {
            testAdbConnection()
        }

        binding.btnPair.setOnClickListener {
            executeWirelessPairing()
        }
    }

    private fun toggleLanguage() {
        val currentLocale = resources.configuration.locales[0]
        val nextTag = if (currentLocale.language == "ko") "en" else "ko"
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(nextTag))
    }

    private fun restorePreferencesToUi() {
        binding.switchAutoBoot.isChecked = prefs.autoApplyOnBoot
        binding.switchWakeCycle.isChecked = prefs.forceWakeCycle
        updateSelectedCards(prefs.targetHz)
        updateBootSummary()

        if (prefs.lastStatusMessage.isNotBlank()) {
            binding.tvActionMessage.text = prefs.lastStatusMessage
        }
    }

    private fun selectAndApply(targetHz: Int) {
        if (isBusy) return
        prefs.targetHz = targetHz
        updateSelectedCards(targetHz)
        updateBootSummary()

        val label = if (targetHz == RefreshPreferences.DEFAULT_HZ) {
            getString(R.string.label_system_default)
        } else {
            getString(R.string.label_hz_short, targetHz)
        }
        setBusy(true, getString(R.string.action_applying, label))

        lifecycleScope.launch {
            val result = controller.applyRefreshRate(
                targetHz = targetHz,
                forceWakeCycle = prefs.forceWakeCycle
            )
            when (result) {
                is ApplyResult.Success -> {
                    delay(350L)
                    refreshLiveDisplayHz()
                    refreshStatusBadges()
                    val modeLabel = getString(result.connectionMode.labelRes)
                    val msg = getString(R.string.action_applied_success, label, modeLabel)
                    prefs.lastStatusMessage = msg
                    prefs.lastAppliedTimestamp = System.currentTimeMillis()
                    setBusy(false, msg, isError = false)
                }
                is ApplyResult.Failure -> {
                    refreshStatusBadges()
                    val msg = "⚠ ${result.reason}"
                    prefs.lastStatusMessage = msg
                    setBusy(false, msg, isError = true)
                    if (result.needsPairingOrPermission) {
                        setSetupExpanded(true)
                    }
                }
            }
        }
    }

    private fun testAdbConnection() {
        if (isBusy) return
        setBusy(true, getString(R.string.action_connecting_adb))

        lifecycleScope.launch {
            val conn = controller.ensureConnected(autoEnableWireless = true)
            refreshStatusBadges()
            if (conn.isSuccess) {
                val modeLabel = getString(conn.getOrThrow().labelRes)
                setBusy(
                    false,
                    getString(R.string.action_connected_success, modeLabel),
                    isError = false
                )
            } else {
                val reason = conn.exceptionOrNull()?.message
                    ?: getString(R.string.err_adb_connect_generic)
                setBusy(
                    false,
                    getString(R.string.action_connected_failed, reason),
                    isError = true
                )
            }
        }
    }

    private fun executeWirelessPairing() {
        if (isBusy) return
        val portText = binding.etPairPort.text?.toString()?.trim().orEmpty()
        val codeText = binding.etPairCode.text?.toString()?.trim().orEmpty()
        val port = portText.toIntOrNull()

        if (port == null || port !in 1..65535) {
            Toast.makeText(this, getString(R.string.toast_invalid_port), Toast.LENGTH_SHORT).show()
            return
        }
        if (codeText.length != 6) {
            Toast.makeText(this, getString(R.string.toast_invalid_code), Toast.LENGTH_SHORT).show()
            return
        }

        setBusy(true, getString(R.string.action_pairing_progress, discoveredPairHost, port))
        lifecycleScope.launch {
            val pairResult = controller.pairWirelessDebugging(discoveredPairHost, port, codeText)
            if (pairResult.isSuccess) {
                binding.etPairCode.setText("")
                setBusy(true, getString(R.string.action_pairing_connecting))
                delay(500L)
                val conn = controller.ensureConnected(autoEnableWireless = true)
                refreshStatusBadges()
                if (conn.isSuccess) {
                    setBusy(false, getString(R.string.action_pairing_connected), isError = false)
                    if (prefs.targetHz in RefreshPreferences.SUPPORTED_RATES) {
                        selectAndApply(prefs.targetHz)
                    }
                } else {
                    setBusy(false, getString(R.string.action_pairing_done_manual), isError = false)
                }
            } else {
                val err = pairResult.exceptionOrNull()?.message
                    ?: getString(R.string.err_pairing_rejected)
                setBusy(false, getString(R.string.action_pairing_failed, err), isError = true)
            }
        }
    }

    private fun isAndroidDevOptionsUnlocked(): Boolean {
        val devSettingOn = try {
            Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        } catch (_: Exception) {
            false
        }
        val intent = Intent().setComponent(
            ComponentName(
                "com.android.settings",
                "com.android.settings.Settings\$DevelopmentSettingsDashboardActivity"
            )
        )
        val resolvable = packageManager.resolveActivity(intent, 0) != null
        return devSettingOn || resolvable
    }

    private fun openAndroidDeveloperSettings() {
        val devIntent = Intent().setComponent(
            ComponentName(
                "com.android.settings",
                "com.android.settings.Settings\$DevelopmentSettingsDashboardActivity"
            )
        )
        // Horizon OS v81+ proven method: open Android Settings' App Info page,
        // where tapping "Open" launches the full native Android Settings UI.
        val settingsAppInfoExplicit = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:com.android.settings")
        ).setPackage("com.android.settings")
        val settingsAppInfoGeneric = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:com.android.settings")
        )
        val systemIntent = Intent().setComponent(
            ComponentName(
                "com.android.settings",
                "com.android.settings.Settings\$SystemDashboardActivity"
            )
        )

        val unlocked = isAndroidDevOptionsUnlocked()
        val candidates = if (unlocked) {
            listOf(devIntent, settingsAppInfoExplicit, settingsAppInfoGeneric, systemIntent)
        } else {
            listOf(settingsAppInfoExplicit, settingsAppInfoGeneric, systemIntent)
        }

        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                if (!unlocked) {
                    Toast.makeText(
                        this,
                        getString(R.string.toast_tap_build_number),
                        Toast.LENGTH_LONG
                    ).show()
                }
                return
            } catch (_: Exception) {
            }
        }
        Toast.makeText(this, getString(R.string.toast_settings_unavailable), Toast.LENGTH_SHORT).show()
    }

    private fun startPairingPortDiscovery() {
        pairingDiscoverer?.stop()
        pairingDiscoverer = PairingPortDiscoverer(
            context = this,
            onPortFound = { host, port ->
                runOnUiThread {
                    discoveredPairHost = host
                    binding.etPairPort.setText(port.toString())
                    binding.tvPairDiscoverStatus.text = getString(R.string.mdns_found, host, port)
                    binding.tvPairDiscoverStatus.setTextColor(
                        ContextCompat.getColor(this, R.color.accent_green)
                    )
                }
            },
            onPortLost = {
                runOnUiThread {
                    binding.tvPairDiscoverStatus.text = getString(R.string.mdns_waiting)
                    binding.tvPairDiscoverStatus.setTextColor(
                        ContextCompat.getColor(this, R.color.text_muted)
                    )
                }
            }
        ).also { it.start() }
    }

    private fun refreshLiveDisplayHz() {
        val display: Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            this.display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }
        val hz = display?.refreshRate ?: 0f
        binding.tvLiveDisplayHz.text = if (hz > 0f) {
            getString(R.string.label_hz_value, hz.roundToInt())
        } else {
            getString(R.string.label_hz_placeholder)
        }
    }

    private fun refreshPropBadge() {
        val prop = controller.readRefreshRateProperty()
        binding.tvPropStatus.text = if (prop.isEmpty()) {
            getString(R.string.status_prop_default)
        } else {
            getString(R.string.status_prop_value, prop)
        }
    }

    private fun refreshStatusBadges() {
        refreshPropBadge()

        val mode = controller.lastConnectionMode
        binding.tvAdbStatus.text = getString(R.string.status_adb_mode, getString(mode.labelRes))
        binding.tvAdbStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (mode == AdbConnectionMode.DISCONNECTED) R.color.accent_amber else R.color.accent_green
            )
        )

        val hasPerm = controller.hasWriteSecureSettings()
        binding.tvPermissionStatus.text = getString(
            if (hasPerm) R.string.status_perm_granted else R.string.status_perm_needed
        )
        binding.tvPermissionStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (hasPerm) R.color.accent_green else R.color.accent_amber
            )
        )

        binding.tvStep1Title.text = getString(
            if (hasPerm) R.string.setup_step1_done else R.string.setup_step1_todo
        )

        binding.btnOpenDevSettings.text = getString(
            if (isAndroidDevOptionsUnlocked()) {
                R.string.btn_open_dev_settings
            } else {
                R.string.btn_open_about_device
            }
        )
    }

    private fun updateSelectedCards(selectedHz: Int) {
        updateCardStyle(binding.card72Hz, binding.tvBadge72, selectedHz == 72)
        updateCardStyle(binding.card90Hz, binding.tvBadge90, selectedHz == 90)
        updateCardStyle(binding.card120Hz, binding.tvBadge120, selectedHz == 120)
    }

    private fun updateCardStyle(card: LinearLayout, badge: TextView, selected: Boolean) {
        card.setBackgroundResource(
            if (selected) R.drawable.bg_hz_card_selected else R.drawable.bg_hz_card_normal
        )
        badge.visibility = if (selected) View.VISIBLE else View.INVISIBLE
    }

    private fun updateBootSummary() {
        val target = prefs.targetHz
        binding.tvBootSummary.text = when {
            !prefs.autoApplyOnBoot -> getString(R.string.switch_boot_off)
            target in RefreshPreferences.SUPPORTED_RATES ->
                getString(R.string.switch_boot_on_rate, target)
            else -> getString(R.string.switch_boot_on_none)
        }
    }

    private fun setSetupExpanded(expanded: Boolean) {
        isSetupExpanded = expanded
        binding.layoutSetupContent.visibility = if (expanded) View.VISIBLE else View.GONE
        binding.tvSetupExpandLabel.text = getString(
            if (expanded) R.string.setup_collapse else R.string.setup_expand
        )
    }

    private fun setBusy(busy: Boolean, message: String, isError: Boolean = false) {
        isBusy = busy
        binding.progressApplying.visibility = if (busy) View.VISIBLE else View.GONE
        binding.tvActionMessage.text = message
        val colorRes = when {
            busy -> R.color.text_secondary
            isError -> R.color.accent_amber
            else -> R.color.accent_green
        }
        binding.tvActionMessage.setTextColor(ContextCompat.getColor(this, colorRes))
    }
}
