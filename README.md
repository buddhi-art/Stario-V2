# Stario V2

<p align="center">
  <img src="docs/representative.png" alt="Stario Banner" width="100%">
</p>

<p align="center">
  <a href="https://github.com/buddhi-art/Stario-V2/actions/workflows/build.yml">
    <img src="https://img.shields.io/github/actions/workflow/status/buddhi-art/Stario-V2/build.yml?label=Build&style=flat-square" alt="Build Status">
  </a>
  <a href="https://github.com/buddhi-art/Stario-V2/releases/latest">
    <img src="https://img.shields.io/github/v/release/buddhi-art/Stario-V2?label=Release&style=flat-square&color=blue" alt="Latest Release">
  </a>
  <a href="https://github.com/buddhi-art/Stario-V2/blob/main/LICENSE.md">
    <img src="https://img.shields.io/badge/License-GPLv3-green.svg?style=flat-square" alt="License">
  </a>
  <a href="https://android.com">
    <img src="https://img.shields.io/badge/Android-10.0%2B%20(API%2029%2B)-brightgreen.svg?style=flat-square&logo=android&logoColor=white" alt="Android Version">
  </a>
</p>

---

## About This Fork

**Stario V2** is a modernized, performance-focused fork of the minimalist Stario Android launcher (`v2.17`). Alongside the classic distraction-free home, Glance bar, drawer, Briefing reader, and Widgets sheets, Stario V2 introduces a pinned home workspace with folders and notification dots, `SpringAnimation` transition physics, optional root enhancements, and a custom Jetpack Compose **Control Panel** with true **Dual Shade** support.

---

## Features

### Control Panel & Dual Shade (Root-Enhanced)
* **Zero-Blur, Zero-Transparency Dual-Tone UI**: High-contrast, 100% opaque Light and Dark theme palettes (`OneUi9Themes`) paired with GPU-only `graphicsLayer` slide translation and zero per-frame WindowManager re-layouts—built to stay locked at 60/120Hz without stutter on mid-range GPUs.
* **True Dual Shade (`Separate` vs `Together`)**:
  * **Global Top-Edge Triggers**: Configurable left/right top-edge swipe zones (`ControlPanelOverlayService` via `AccessibilityService` or `SYSTEM_ALERT_WINDOW`) pull down either the **Notification Shade** or the **Control Panel** from any app.
  * **Home Screen Split Pull-Down**: Downward swipes on the home screen (`SheetsFocusController`) split cleanly between Notification Shade and Control Panel, with quick horizontal header swipe switching while the panel is open.
* **Full System Controls & Inline Detail Sheets**:
  * Split-action **Wi-Fi** and **Bluetooth** pills (tap icon well to toggle; tap body or long-press for inline network scan / paired device switcher sheets).
  * **Expandable Quick Toggle Grid** (`4×2` collapsed icon-only card expanding smoothly into a paginated `4×3+` labeled grid): Auto-rotate, Airplane mode, Flashlight (with API 33+ torch level slider), Mobile Data, Mobile Hotspot, Power Saving, Location, Screen Recorder, NFC, DND, Extra Dim, Auto-Sync, Invert Colors, Caffeine, Wireless ADB, USB Tethering, Lock Screen, and VPN.
  * **Pill-in-Pill Brightness & Volume Sliders**: Smooth touch-scrubbing with `0% / 50% / 100%` haptic detents, Dark Mode and Sound Mode (`Sound / Vibrate / Mute`) toggles, and stationary long-press on Volume to expand 5-channel **Volume Streams** (`Media`, `Ringtone`, `Notifications`, `Alarm`, `In-call`).
  * **Live Media & Audio Output**: `MediaSessionManager` + `NotificationService` integration for playback controls, seekbar expansion, and inline audio output routing (`MediaRouter2`).
  * **Utility Pills & Power Menu**: Privacy Display (Extra Dim + lockscreen sensitive notification redaction), Smart View (Cast), Nearby Devices, SmartThings (`ControlsProviderService`), and inline rooted Power Options (`Power off`, `Restart`, `Recovery`, `Bootloader`, `Restart SystemUI`, `Lock screen`).
* **Edit Mode & Permission Setup Wizard**: Drag-and-drop tile reordering, `Separate (Dual)` / `Together` panel style selection persisted to Jetpack DataStore (`ControlPanelDataStore`), and an in-app verification checklist for persistent `libsu` (`6.0.0`) root shell, Accessibility, Notification Listener, Overlay, Write Settings, DND, and runtime permissions.

### Home Workspace & Notification Dots
* **Pinned Home Apps & Folders** (`HomeWorkspaceManager`): Place favorite apps and custom folders directly on the home screen with configurable icon sizes (`44dp–72dp`) and optional labels.
* **Live Notification Dots** (`NotificationDotManager`): Real-time per-package unread badge indicators across home icons, home folders, the app drawer, and search via `NotificationService`.

### Launcher Core, Physics & Root Transitions
* **Fluid Physics & App Transitions**: Continuous `SpringAnimation` sheet dynamics, hyperbolic overscroll resistance, cached icon rendering (`IconRenderCache`), and icon-anchored launch/return animations (`FloatingIconOverlay`, `AppTransitionManager`).
* **Root Systemize Mode (Optional, in Settings)**: Asynchronous root status check (`RootManager`), root screen-off lock, and 1-tap Magisk / KernelSU / APatch module zip export for `priv-app` remote app transition permissions.
* **Modular Minimalist Launcher**: Material You dynamic theming, Glance bar (clock/date, `met.no` weather, active media), alphabetical app drawer with fuzzy matching (`JaroWinklerDistance`), custom icon packs and shapes, RSS/Atom **Briefing** feed reader, and Android App **Widgets** sheet.

---

## Download & Installation

Builds are published on the **[GitHub Releases Page](https://github.com/buddhi-art/Stario-V2/releases/latest)**:

| Build Asset | Recommended For | Description |
|---|---|---|
| **`Stario-vX.XX.apk`** | **Most Users** | Signed release APK directly installable on Android 10+ (API 29+). |
| **`Stario-vX.XX-debug.apk`** | **Developers / Testers** | Debug build with `.debug` suffix and debugging symbols enabled. |
| **`Stario-vX.XX-unsigned.apk`** | **Packagers** | Unsigned release APK for custom signing or reproducible builds. |

### Requirements
* **Android 10.0+ (API 29 or higher)** (`compileSdk 36`, `targetSdk 36`)
* Root access (Magisk / KernelSU / APatch) is optional for core launcher usage and used for fast persistent-shell toggles, power menu, Wi-Fi scan/connection, privacy redaction, and privileged systemize transitions.

---

## Building & Testing from Source

### Prerequisites
* **JDK 17** or higher
* **Android SDK** with API 36 platform and build-tools

### Commands

```bash
git clone https://github.com/buddhi-art/Stario-V2.git
cd Stario-V2

chmod +x gradlew

# Run JVM unit tests
./gradlew testDebugUnitTest

# Run Android Lint checks
./gradlew lintDebug

# Build Debug APK
./gradlew assembleDebug

# Build Release APK (pass -PkeystorePath=... -PkeystorePassword=... -PkeyAlias=... -PkeyPassword=... to sign)
./gradlew assembleRelease
```

Outputs are generated at:
* `app/build/outputs/apk/debug/app-debug.apk`
* `app/build/outputs/apk/release/app-release-unsigned.apk` (or signed when keystore properties are supplied)

For containerized reproducible builds, see [`Dockerfile`](Dockerfile) and [`build.sh`](build.sh).

---

## Acknowledgements & License

* Originally created by [Răzvan Albu](https://github.com/albu-razvan) and Stario contributors.
* Maintained and extended by [@buddhi-art](https://github.com/buddhi-art).
* Licensed under the **GNU General Public License v3.0** — see [LICENSE.md](LICENSE.md).
