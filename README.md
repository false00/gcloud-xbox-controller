# G Cloud Xbox Controller

**Turn your Logitech G Cloud into a native wireless Xbox controller for Windows 11 — over Bluetooth, with zero PC drivers or background software.**

[![Build & Release](https://github.com/false00/gcloud-xbox-controller/actions/workflows/build.yml/badge.svg)](https://github.com/false00/gcloud-xbox-controller/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/false00/gcloud-xbox-controller?label=download&color=3fb950)](https://github.com/false00/gcloud-xbox-controller/releases/latest)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](./LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%20%E2%86%92%20Windows%2011-lightgrey.svg)](#compatibility)

![G Cloud Controller running on a Logitech G Cloud](./docs/screenshot.png)

---

## Why this exists

The Logitech G Cloud has great ergonomics, full-size analog sticks, and long battery life — yet Logitech disables Classic Bluetooth HID (`HidDeviceService`) in its Android 11 firmware. Most workarounds force you to install third-party virtual controller drivers (ViGEmBus), run a Wi-Fi server on your PC, or stream video through Moonlight/Steam Link just to use the controls.

**G Cloud Controller** takes a cleaner route: it implements a **Bluetooth LE HID-over-GATT (HOGP)** server matching Microsoft's Xbox Wireless Controller (`045E:0B13`) descriptor. Windows 11 binds its built-in `xinputhid` driver automatically, so Steam, Xbox Game Pass, emulators, and native PC games see a real XInput controller out of the box.

## Features

- **Zero PC installs required** — works directly with Windows 11's built-in Bluetooth & XInput stack.
- **Full physical controls** — A/B/X/Y, LB/RB, View, Menu, Xbox Guide, LS/RS clicks, 8-way D-pad, dual 16-bit analog sticks (centered at exact `0`), and smooth 10-bit analog triggers with digital `L2`/`R2` switch spike suppression.
- **Bidirectional rumble** — receives Windows XInput vibration reports (`Report ID 3`) and drives the G Cloud's haptics.
- **Low latency** — unthrottled latest-wins BLE notification coalescing with `CONNECTION_PRIORITY_HIGH`.
- **Screen Off battery saver** — dims and blacks out the G Cloud screen while gaming (tap anywhere to wake).
- **Foreground service** — stays connected if you accidentally press Home or switch apps, zeroing all inputs while backgrounded.
- **Tiny, dependency-free APK** — pure Android SDK Java (<50 KB), built automatically in GitHub Actions.

---

## Quick Start (3 Steps)

### 1. Download & install the APK on your G Cloud
Download the latest **`gcloud-controller.apk`** from [**Releases**](https://github.com/false00/gcloud-xbox-controller/releases/latest):

- **Directly on your G Cloud (no PC needed):** Open the Releases page in Chrome on your G Cloud, download `gcloud-controller.apk`, and tap it to install (allow installing from Chrome when prompted).
- **Or via USB (ADB):**
  ```powershell
  adb install -r gcloud-controller.apk
  ```

### 2. Open the app
Launch **G Cloud Controller** from your G Cloud app drawer. Make sure Bluetooth is turned on — the status badge will show **Advertising**.

### 3. Pair in Windows 11
1. On Windows 11, open **Settings → Bluetooth & devices → Add device → Bluetooth**.
2. Select **`GR0006`** and accept the pairing prompt on both devices.
3. The badge turns green (**`Connected · <Your PC>`**) and Windows immediately registers a native **Xbox Wireless Controller** on XInput.

Launch any game and play!

---

## Daily Use & Reconnecting

- **Save battery while playing:** Tap **Screen Off** in the top bar to black out the screen; tap anywhere to wake it.
- **Switch apps without dropping:** Pressing Home or briefly switching apps zeroes the controls cleanly while keeping the Bluetooth link alive via the foreground service.
- **Shut down cleanly:** Tap **Stop** in the app (or in the notification shade) when you're done gaming.
- **1-second reconnect after Stop or G Cloud reboot:** Because Android removes an app's GATT services when a service stops, Windows may occasionally pause background scanning for `GR0006` after a full stop or reboot. Simply open **G Cloud Controller** on your G Cloud and run **`gcloud-reconnect.exe`** (included in [Releases](https://github.com/false00/gcloud-xbox-controller/releases/latest)) or `.\reconnect-gcloud.ps1` — it performs a brief WinRT BLE scan and restores XInput in under a second with no PC drivers needed.

---

## Compatibility

| Component | Tested / Supported |
|---|---|
| **Handheld** | Logitech G Cloud (`GR0006`, Android 11 / API 30) — also works on other Android 9+ (API 28+) handhelds with physical gamepad inputs and BLE peripheral advertising |
| **Host OS** | Windows 11 (native `xinputhid.inf` + `hidbthle.sys`) |
| **Games / Platforms** | Any XInput-compatible game — Steam, Xbox App / Game Pass, Epic Games, RetroArch, Dolphin, PCSX2, etc. |

---

## How It Works

1. **GATT Server ([`XboxBleHidServer.java`](./android/src/com/gcloud/xboxcontroller/XboxBleHidServer.java)):** Registers three primary BLE GATT services — Device Information (`0x180A` with PnP ID `045E:0B13`), Battery (`0x180F`), and HID (`0x1812`) — and advertises `0x1812`.
2. **Report Codec ([`XboxBleProtocol.java`](./android/src/com/gcloud/xboxcontroller/XboxBleProtocol.java)):** Encodes the 16-byte Xbox BLE input report (`Report ID 1`) and parses incoming 8-byte PID rumble output reports (`Report ID 3`).
3. **Zero-spike triggers & exact zero sticks:** On the G Cloud (`Vendor_046d_Product_0af9.kl`), pulling LT/RT emits both a digital `L2`/`R2` key event and analog `AXIS_LTRIGGER`/`AXIS_RTRIGGER` events; digital key events are suppressed when analog ranges exist. Y-axis neutral is centered at `32767` to match `xinputhid`'s `32767 - raw` inversion so resting sticks report exact `(0, 0)`.

---

## Building from Source

No Gradle or Android Studio required — just **JDK 17** and **Android SDK CLI tools** (`platforms;android-30` and `build-tools;34.0.0`).

### Windows (PowerShell)
```powershell
# Run unit tests and build build\gcloud-controller.apk
.\scripts\build-apk.ps1

# Build, install over ADB, and launch on a connected G Cloud
.\scripts\build-apk.ps1 -Install -Launch
```

### Linux / macOS
```bash
export ANDROID_HOME=/path/to/android-sdk
./scripts/build-apk.sh
```

### Optional Windows Verification Tools
```powershell
# Check connected XInput slots
.\build\xinput-tester.exe -seconds 0

# Live monitor for 30s and send a 400ms rumble pulse whenever A is pressed
.\build\xinput-tester.exe -seconds 30 -rumble-on-a
```

### GitHub Actions CI & Releases
Every push and pull request runs unit tests and builds `gcloud-controller.apk`, `gcloud-reconnect.exe`, and `xinput-tester.exe` as workflow artifacts via [`.github/workflows/build.yml`](./.github/workflows/build.yml). Pushing a tag such as `v1.0.0` automatically publishes a GitHub Release with all binaries and `SHA256SUMS.txt`.

To sign releases with a persistent keystore in forks, optionally set repository secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASS`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASS`.

---

## Troubleshooting

- **Pressing Start + Select takes a screenshot on the G Cloud:** Logitech's firmware binds `Select + Start` to take screenshots by default (`gamepad_screenshot_shortcut_key = 0`). If enabled, **G Cloud Controller** shows a **Disable Start+Select Shot** button in the bottom bar to turn it off with one tap — or run:
  ```powershell
  adb shell settings put system gamepad_screenshot_shortcut_key -1
  ```
- **`GR0006` doesn't reconnect after tapping Stop or rebooting the G Cloud:** Open **G Cloud Controller** on your G Cloud, then run `gcloud-reconnect.exe` (from Releases) or `.\reconnect-gcloud.ps1` on Windows.
- **Device paired before installing the app and doesn't show up as a controller:** Remove `GR0006` in Windows Bluetooth settings, open **G Cloud Controller** so it is actively advertising `0x1812`, and pair again.
- **USB ADB doesn't list the G Cloud on Windows:** Google's current Platform-Tools (`adb` 35+) can talk directly to Windows' generic WinUSB driver when `ADB_LIBUSB=1` is set (`scripts\build-apk.ps1` sets this automatically).

---

## License

[MIT](./LICENSE)

