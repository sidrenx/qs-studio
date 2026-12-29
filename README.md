# Axion QS Bento (LSPosed Module)

A **real, native** AxionOS 2.8-style Bento Quick Settings panel built as an **LSPosed module** for **PixelOS Android 17 (SDK 37, `QSFragmentCompose`)** on **Motorola Moto G54 5G (`cancunf`, `1080×2400 @ 400dpi`)**.

Zero fake overlay windows, zero Compose classloader conflicts, pure 120Hz native Android Views mounted inside `com.android.systemui`'s `FrameLayoutTouchPassthrough`.

## Features
- **AxionOS 2.8 Bento Grid Layout** (4-column default, supports 3–5 columns):
  - **Header Row:** Live date + circular Edit / Settings / More buttons (Edit switches to native PixelOS Compose Edit Mode; long-press Settings opens customizer).
  - **`2×2` Media Card:** Live album art, track/artist info, prev/play/pause/next controls, output switcher via `MediaSessionManager`.
  - **`2×1` Connectivity Pills:** Real Wi-Fi / Bluetooth / Mobile Data tiles with circular icon badge & live subtitle.
  - **`1×2` Vertical Capsule Sliders:** Real **Volume** (`AudioManager.STREAM_MUSIC`) + **Brightness** (`DisplayManager` / `Settings.System` gamma curve), haptic ticks, tap icon to mute / toggle auto-brightness.
  - **`1×1` Icon Tiles:** Driven from your `sysui_qs_tiles` order (tap & long-press).
- **Full Live Customization (No Reboot Needed):**
  - Width, height, length, corner/border radius (`0` = square, `24` = squircle, `999` = circle/pill), horizontal/vertical gaps, padding, icon size, badge size, surface alpha, colors, dynamic Monet accent toggle.
  - Pinned **Live Mini Preview** inside the companion app.
  - Built-in presets (`AxionOS 2.8`, `Compact`, `Squircle`, `Slim Sliders`, `Monet Rounded`) + JSON export/import.
- **Anti-Bootloop / Anti-Crash-Loop Safety:**
  - Every hook wrapped in `try/catch (Throwable)`.
  - **`CrashGuard` circuit breaker:** If `SystemUI` restarts ≥ 3 times within 30 seconds, the module **auto-enters Safe Mode** and leaves stock PixelOS QS untouched.
  - One-tap **Force Stock QS Bypass**, **Reset Safe Mode**, and **Diagnostics** dialog inside the app.

## Install & Activate
1. Download the APK from **GitHub Actions → Artifacts** (`AxionQsBento-release-apk`).
2. Install the APK on your rooted phone (`KernelSU` / `Zygisk Next` / `LSPosed v2.2.2`).
3. Open **LSPosed Manager → Modules → Axion QS Bento** → Enable module and confirm **Scope = `SystemUI` (`com.android.systemui`)**.
4. Open **Axion QS Bento** and tap **Restart UI** (or reboot).

## Emergency Recovery
If anything ever misbehaves:
- **In-app:** Toggle **Force Stock QS Bypass** ON, or open the **⋮ More** menu → **Switch to Stock QS**.
- **From ADB/Termux:**
  ```bash
  su -c "killall com.android.systemui"
  # or disable LSPosed module / boot KernelSU safe mode
  ```
- **AshReXcue BootLoop Protector** also protects you automatically if enabled.

## Building Locally
```bash
./gradlew assembleDebug assembleRelease
```
APKs are generated under `app/build/outputs/apk/`.
