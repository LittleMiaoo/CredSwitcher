# CredSwitcher

[简体中文](README.md) | **English** · [Download on GitHub Releases](https://github.com/LittleMiaoo/CredSwitcher/releases)

A rootless credential manager switcher for **Android 14+** that lets you freely switch and manage your system **Passkey Provider (Credential Provider)** and **Autofill Service**.

---

## Why CredSwitcher?

On some customized Android ROMs (such as Chinese HyperOS / MIUI builds), system settings may hide or restrict options for changing the preferred passkey provider, toggling additional enabled providers, or keeping passkeys and password autofill aligned to the same app.

**CredSwitcher** uses local Wireless debugging or Shizuku to read and update Android’s underlying credential settings directly. Once saved, you can disconnect or turn off debugging immediately—your settings persist.

---

## Screenshots

<p align="center">
  <img src="assets/screenshots/en/01_connect.png" width="23%" alt="Wireless debugging guide" />
  <img src="assets/screenshots/en/02_switch.png" width="23%" alt="Switch screen" />
  <img src="assets/screenshots/en/03_sheet.png" width="23%" alt="Passkey provider sheet" />
  <img src="assets/screenshots/en/04_settings_dark.png" width="23%" alt="Dark mode settings" />
</p>

---

## Features

- **Passkey Provider Management**
  - Switch your preferred passkey provider (or clear the preferred provider while keeping other enabled providers intact).
  - Toggle additional providers individually under **Manage other providers**.
  - Inspect declared capabilities (`Supports passkeys`, `Doesn’t support passkeys`, `Unknown`, `System app`), including password managers with non-exported services such as 1Password.
- **Autofill Service & One-Tap Unify**
  - Switch your system autofill service independently (or set it to `None`).
  - Use **Use one app for both** to align both passkeys and autofill to a single password manager in one step.
- **Built-In Safeguards & Rollback**
  - **Automatic initial backup**: Preview a side-by-side diff against your original configuration at any time and restore settings from before using the app.
  - **Undo last change**: Revert the most recent verified change directly.
  - **Pre-write checks & readback verification**: Every write is read back to verify consistency; failed writes attempt automatic rollback, and mismatches let you choose whether to revert or accept the current configuration.
- **Rootless Dual Channels**
  - **Wireless debugging**: Built-in 6-step timeline guide with mDNS discovery and notification-based pairing code entry (plus manual port/code fallback)—no PC required.
  - **Shizuku**: Connect directly when Shizuku is running.
- **UI & Customization**
  - Light / Dark / Follow system themes with Material 3 dynamic color, English and Simplified Chinese localization (supports per-app language settings), and manual GitHub Releases update checks.

---

## Requirements & Notes

- **Android version**: Android 14 (API 34) or higher.
- **Wireless debugging**: Requires a Wi-Fi connection. Any network works.
- **Xiaomi / HyperOS devices**:
  - Modifying secure credential settings requires **“USB debugging (Security settings)”** to be enabled in Developer options. CredSwitcher checks this flag before writing and prompts you with a shortcut to Developer options when it is off.
  - To enter the pairing code directly from the notification, go to **Settings → Notification management → Notification display settings** and choose **Native style**; otherwise use the in-app manual entry form (keep the system pairing dialog open via split screen or a floating window).
- **Third-party association errors**: If a password manager reports an error such as an associated URL mismatch with the app, that is caused by the app’s own configuration and cannot be resolved by switching providers.

---

## Download & Feedback

- **Releases**: [GitHub Releases](https://github.com/LittleMiaoo/CredSwitcher/releases)
- **Bug Reports**: [GitHub Issues](https://github.com/LittleMiaoo/CredSwitcher/issues). Please paste the diagnostics copied from the top-right overflow menu. They include your device model, Android version, installed password managers, current and backed-up setting values, and recent operations, but no accounts or passwords.

---

## Security & Privacy

- **No background daemon**: Connections stay open only during active foreground use (automatically disconnecting after 30 seconds in the background or 5 minutes of foreground inactivity).
- **Strict command allowlist**: Both the Shizuku UserService and ADB shell executor restrict commands to an allowlist of `settings` credential operations and the read-only ADB security property check.
- **No silent network traffic**: Network requests happen only when you explicitly tap **About → Check for updates** (querying GitHub Releases). Diagnostics are copied strictly to your local clipboard when requested and never uploaded.

---

## Building from Source

- **Prerequisites**: JDK 17, Android SDK (`compileSdk 37.2`, `minSdk 34`, `targetSdk 36`)

```bash
# Build debug APK
./gradlew assembleDebug

# Run unit tests and lint checks
./gradlew testDebugUnitTest lintDebug

# Build release APK (unsigned, outputs CredSwitcher-<version>-unsigned.apk)
./gradlew assembleRelease
```

### Module Overview

```text
app/src/main/java/io/github/littlemiaoo/passkeyswitch/
├── core/      # Setting value models, shell protocol, backup/verification engine, session lifecycle
├── adb/       # Rootless wireless debugging discovery, pairing service, and Kadb channel
├── shizuku/   # Shizuku availability, UserService, and channel implementation
├── channel/   # Composite channel opener
├── system/    # Provider query repository, SharedPreferences stores, links, and update check
└── ui/        # Jetpack Compose UI, timeline guide, bottom sheets, and settings/about screens
```

---

## License & Acknowledgments

Licensed under the [GNU General Public License v3.0 (GPL-3.0)](LICENSE).

Acknowledgments:
- [Kadb](https://github.com/Flyfish233/kadb) for rootless ADB / mDNS pairing and shell communication
- [Shizuku](https://github.com/RikkaApps/Shizuku-API) for the privileged API channel
- Built under the author’s direction, review, and device testing in collaboration with **Claude, GPT, and Gemini**.
