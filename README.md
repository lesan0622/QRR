# Quest Refresh Rate

[한국어 문서 (Korean README)](README.ko.md)

A lightweight, standalone Meta Quest Android app to switch display refresh rates (**72Hz / 90Hz / 120Hz**) immediately with a single tap—and **automatically re-apply your chosen refresh rate after every Meta Quest reboot**, with no PC required after one-time setup.

Supports **English** and **Korean** (follows your headset locale automatically, plus an in-app **EN / 한국어** toggle button).

---

## Features

- **One-Tap Instant Switching (72Hz / 90Hz / 120Hz)**: Applies `setprop debug.oculus.refreshRate <hz>` on-device via local ADB (`libadb-android`) and verifies the applied property immediately.
- **Auto-Apply on Reboot (`BootReceiver` + `BootApplyService`)**: Horizon OS resets `debug.oculus.refreshRate` and Wireless Debugging on every reboot. After boot, this app waits for Wi-Fi, re-enables Wireless Debugging using `WRITE_SECURE_SETTINGS`, reconnects with its persisted TLS key, and re-applies your saved refresh rate automatically.
- **Live Display Telemetry**: Shows real-time active display refresh rate (`Display.refreshRate`), current `debug.oculus.refreshRate` system property, ADB connection state, and boot permission status.
- **Built-In One-Time Pairing Wizard**: Auto-discovers the Android Wireless Debugging pairing port via mDNS (`_adb-tls-pairing._tcp`), so you only enter the 6-digit pairing code once.
- **Quest 2 / Older Firmware Compatibility Mode**: Optional sleep/wake refresh toggle (`input keyevent 26` twice) for headsets where `debug.oculus.refreshRate` requires a compositor cycle (Quest 3 applies immediately without sleep/wake).
- **Reset to System Default**: One-tap button to clear the override (`debug.oculus.refreshRate ""`).

## Supported Devices

- Meta Quest 3 / Quest 3S (tested on Quest 3, Android 14 / Horizon OS)
- Meta Quest 2 / Quest Pro (Android 12+)

---

## Installation & One-Time Setup

### 1. Download & Sideload APK + Grant Boot Permission (PC, Once)

Download the latest APK from [GitHub Releases](https://github.com/lesan0622/QRR/releases/latest) (or build from source).

Enable **Developer Mode** on your Meta Quest, connect via USB, and run `install.bat` (Windows) or execute:

```bash
adb install -r QuestRefreshRate-v1.0.0.apk
adb shell pm grant com.quest.refreshrate android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant com.quest.refreshrate android.permission.POST_NOTIFICATIONS
```

> `WRITE_SECURE_SETTINGS` allows the app to automatically toggle `adb_wifi_enabled = 1` on boot without root.

### 2. One-Time Wireless Debugging Pairing (Standalone on Quest)

1. On your Quest, open **App Library → Unknown Sources → Quest Refresh Rate**.
2. Tap **Open Android Settings (Tap Open)** to open Android Settings' **App Info** page, then tap **Open** to enter full native Android Settings (works on Horizon OS v81+).
3. Go to **About headset / About phone** → tap **Build number** 7 times, then go to **System → Developer options → Wireless debugging** (tap the text row, not just the toggle) → turn ON (check **"Always allow on this network"**).
4. Tap **Pair device with pairing code** — the app auto-detects the pairing port via mDNS. Enter the **6-digit pairing code** and tap **Pair Now**.

That's it! From then on, you can switch between **72Hz / 90Hz / 120Hz** anytime without a PC, and your selected refresh rate will be automatically restored after every reboot once Wi-Fi connects.

---

## Building from Source

Requires **JDK 17 or 21** and **Android SDK (API 35)**.

```bash
# macOS / Linux
./gradlew assembleDebug

# Windows (PowerShell)
.\gradlew.bat assembleDebug
```

Run unit tests:

```bash
./gradlew testDebugUnitTest
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`

---

## Architecture Overview

| Component | Responsibility |
| --- | --- |
| `QuestAdbConnectionManager` | Extends `AbsAdbConnectionManager` (`libadb-android`) with a persistent RSA-2048 key & self-signed X.509 cert stored in device-protected storage. |
| `RefreshRateController` | Manages local ADB connections (TCP 5555 fast-path + Wireless Debugging TLS via mDNS) and runs/verifies `setprop debug.oculus.refreshRate`. |
| `PairingPortDiscoverer` | Uses Android `NsdManager` to auto-discover `_adb-tls-pairing._tcp`. |
| `BootReceiver` & `BootApplyService` | Handles `BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED`, waits for Wi-Fi via `ConnectivityManager.NetworkCallback`, re-applies the saved Hz with retry backoff, and exits cleanly. |
| `RefreshPreferences` | Stores target Hz, auto-boot toggle, and compatibility options in device-protected `SharedPreferences`. |

---

## License

Released under the [GNU General Public License v3.0 (GPL-3.0)](LICENSE).
