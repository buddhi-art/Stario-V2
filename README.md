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

**Stario V2** is a modernized, performance-focused fork of the minimalist Stario Android launcher (`v2.18`). Alongside the classic distraction-free home, Glance bar, drawer, Briefing reader, and Widgets sheets, Stario V2 introduces a pinned home workspace with folders and notification dots, `SpringAnimation` transition physics, optional root enhancements, and a custom Jetpack Compose **Control Panel** with true **Dual Shade** support.

---

## Features

### Control Panel & Dual Shade (Root-Enhanced)
* **Warm, pre-composed overlay**: The panel is composed once on the main thread's idle slot and kept alive; no window stays attached while idle. Opening the panel is a window add plus a translation animation instead of a 1,450-line Compose inflation, so gestures never carry composition work.
* **Zero-Blur, Zero-Transparency Dual-Tone UI**: High-contrast, 100% opaque Light and Dark theme palettes (`OneUi9Themes`) with GPU-only `graphicsLayer` translation, no per-frame WindowManager re-layouts, and no system-bar show/hide animations. The panel tracks the finger 1:1 and settles on a no-bounce spring.
* **True Dual Shade (`Separate` vs `Together`)**:
  * **Global Top-Edge Triggers**: Configurable left/right swipe zones (`ControlPanelOverlayService` via `AccessibilityService` or `SYSTEM_ALERT_WINDOW`) pull down either the **Notification Shade** or the **Control Panel** from any app. The strip is anchored directly below the system status bar because on AOSP/Pixel OS the status bar window always owns the very top edge (see *Platform notes* below).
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

### Performance & Stability Model
* **Main-thread-free system state**: All Settings / AudioManager / Connectivity / battery reads run on a single background executor; observers only ever schedule a coalesced snapshot (max one per 120 ms). The panel's own brightness/volume writes are excluded from the ContentObserver loop, so scrubbing a slider no longer re-reads the whole system state per frame.
* **Narrow observation**: Only the exact Settings keys the panel renders are observed (16 URIs), instead of the whole `System`/`Secure`/`Global` namespaces of every app on the device.
* **Battery and media off the critical path**: Battery is read from the cached sticky broadcast; playback position ticks on a dedicated flow so a playing song only invalidates the seek bar, not the panel.
* **Lifecycle safety**: The overlay closes on screen-off / home / "close system dialogs", survives configuration changes, and re-attaches when accessibility or overlay permissions change.

### Platform Notes (Pixel OS / AOSP)
* Android compositing order places app overlay windows (both `TYPE_APPLICATION_OVERLAY` and `TYPE_ACCESSIBILITY_OVERLAY`) **below** the status bar window. A third-party app therefore cannot own the swipe that starts inside the status bar strip — SystemUI receives that gesture first. Fully replacing the system shade is only possible by replacing/modifying SystemUI itself (ROM or privileged system app), not by an installable launcher.
* Stario's practical entry points are: the home-screen pull-down (fully in-process, fastest), the **Control Panel QS tile**, the accessibility shortcut, and the top-edge strip placed just below the status bar (default 28 dp tall, starting at the status bar's bottom edge). Configure the trigger width under *Control Panel → Setup* to match your hand.
* The system status bar stays visible and live over the panel (as with the stock Pixel shade); panel content is inset below it and the status bar icon appearance is kept in sync with the panel theme.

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
