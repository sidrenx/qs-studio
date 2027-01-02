# QS Studio

> **Status: Actively in Development** — Built iteratively with AI assistance. Multiple real, native Quick Settings (QS) panel styles are being developed and polished **one by one** with complete SystemUI functionality (no fake overlays).

**QS Studio** is a modular **LSPosed module** that brings **multiple real, native Quick Settings (QS) panel styles** directly inside `com.android.systemui` on rooted Android (**PixelOS Android 17 / `QSFragmentCompose`**).

Instead of drawing a separate overlay window, QS Studio mounts pure Android Framework + Canvas views directly inside SystemUI's `FrameLayoutTouchPassthrough` — with zero AndroidX or Compose dependencies to avoid classloader conflicts and keep scrolling fluid at 120Hz.

---

## Vision & Development Approach

QS Studio is **not** locked to a single ROM look. The goal is one unified engine where you can switch between completely different, **real** Quick Settings panel designs and customize them live:

- **One panel at a time, built properly:** Each style is built and refined individually with full native tile, slider, media, dialog, gesture, and theme behavior before moving on to the next.
- **Built iteratively with AI:** Architecture, optics, motion, diagnostics, and new QS panel styles are developed rapidly with AI assistance and verified on real hardware.
- **Portable presets:** Beyond built-in styles, users can save, share, export, and import custom JSON presets (`qs_studio_preset`).

## QS Panel Styles & Roadmap

| Style | Status | Highlights |
| --- | --- | --- |
| **iOS Control** | Active & evolving | Multi-page Control Center layout, smoked dark & contrast-boosted light glass, tilt-reactive liquid glass optics, spring sliders, Focus picker, Controls Gallery, Torch intensity overlay, and live privacy pill |
| **One UI** | Active & evolving | One UI-inspired layout (`OneUiPanelView`, `OneUiCompactView`, `OneUiExpandedOverlay`) with connectivity bar, grouped toggle grid, media card, sliders, and utility row |
| **Classic / Bento** (Axion-inspired) | Implemented | Modular Bento grid (3–5+ columns), connectivity pills, vertical capsule sliders, 3-way Ringer slider, multiple media card styles, and frosted glass blur |
| **OxygenOS / Realme UI** | Planned / in progress | Build spec (`OXYGENOS_SPEC.md`), Realme semantic color tokens, and Oplus hook compatibility layer (`OplusHookCompat.kt`) in place |
| **More styles** | Planned | Additional real native QS panel styles will be added one by one as each style reaches full functional parity |

---

## Core Features

### Real Native SystemUI Integration
- **Direct `QSTileImpl` & controller hooks** — Real Wi-Fi, Bluetooth, Mobile Data, Flashlight/Torch, Rotation, DND, Dark Theme, Battery Saver, and 3rd-party `custom(...)` tiles with live icons, states, click, and long-press actions.
- **Native dialogs & hardware controls** — Combined/dedicated Internet, Bluetooth, and Torch intensity popups, live **Volume** (`AudioManager`) & **Brightness** (`DisplayManager`) sliders with haptic ticks, tap-to-mute / auto-brightness, and 3-way Ringer Mode slider.
- **Live Media Controls** — Album art with automatic letterbox cropping & soft backdrop tinting, playback controls, output switcher via `MediaSessionManager`, compact and expanded media players.
- **QQS & Full QS parity** — Smooth cross-fade between the single-swipe Quick QS strip and expanded QS panel, plus orientation-aware portrait/landscape layouts.

### Live Customization & Editing (No Reboot Needed)
- **Built-in & Custom Presets** — Switch between panel styles or save/export/import portable JSON preset bundles (`PresetStore`).
- **Companion Studio App (`QS Studio`)** — Pinned live WYSIWYG preview (`Port`/`Land`) with live tuning for columns, sizing, padding, spacing, corner radius, transparency, glass tint, colors, Dynamic/Monet accent, and Dark/Light/Auto theme modes.
- **In-Shade Edit Mode & Tile Editor** — Long-press to drag, reorder, resize, add, and remove tiles/widgets directly inside the shade (with lockscreen security gating via `KeyguardManager`), plus a dedicated `TileEditorActivity` for per-tile styling and layout control.

### Safety, Diagnostics & Updates
- **`CrashGuard` circuit breaker** — If `SystemUI` restarts ≥ 3 times within 30 seconds, QS Studio automatically enters Safe Mode and falls back to stock QS.
- **One-tap bypass & recovery** — Force Stock QS Bypass, Reset Safe Mode, and Restart SystemUI directly from the companion app.
- **Micro-Telemetry Diagnostics** — Live hook performance metrics and 100% uncut `.txt` log export to Downloads (plus file-attachment sharing).
- **Zero-server In-App Updater** — Automatically checks the public APK-only channel [`sidrenx/qs-studio-releases`](https://github.com/sidrenx/qs-studio-releases) every 6 hours, verifies the release asset SHA-256 digest, and launches Android's package installer.

---

## Target & Compatibility

Currently developed and tested primarily on:
- **ROM / Framework:** PixelOS Android 17 (SDK 37, `QSFragmentCompose`, `SceneContainerFlag = false`)
- **Device:** Motorola Moto G54 5G (`cancunf`, `1080×2400 @ 400dpi`)
- **Root / Hook Stack:** KernelSU, Zygisk Next, LSPosed

*Cross-ROM compatibility is part of the longer-term roadmap.*

---

## Install & Activate

1. Download the latest `app-release.apk` from **[`sidrenx/qs-studio-releases`](https://github.com/sidrenx/qs-studio-releases/releases/latest)** (or from this repo's **Releases** / **GitHub Actions → Artifacts**).
2. Install the APK on your rooted device with **LSPosed** enabled.
3. Open **LSPosed Manager → Modules → QS Studio** → enable the module and confirm **Scope = `SystemUI` (`com.android.systemui`)**.
4. Open **QS Studio**, choose a QS panel preset, and tap **Restart UI** (or reboot).

### Emergency Recovery
If anything ever misbehaves:
- **In-app:** Toggle **Force Stock QS Bypass** ON, or open the **⋮ More** menu → **Switch to Stock QS**.
- **From ADB / Termux:**
  ```bash
  su -c "killall com.android.systemui"
  # or disable QS Studio in LSPosed Manager / boot root safe mode
  ```

---

## Release Channel

Public APK-only builds (no source code) are mirrored automatically to:
- **[`sidrenx/qs-studio-releases`](https://github.com/sidrenx/qs-studio-releases)** — used directly by the in-app updater.

## Building Locally

```bash
./gradlew assembleDebug assembleRelease
```

APKs are generated under `app/build/outputs/apk/`.

## Project Layout

- `app/src/main/java/com/qsstudio/app/config/` — Config, theme tokens, panel presets, layout packer, telemetry, logger
- `app/src/main/java/com/qsstudio/app/hook/` — LSPosed entry point, `CrashGuard`, `SystemUiRegistry`, `SystemUiBridge`, `OplusHookCompat`
- `app/src/main/java/com/qsstudio/app/ui/` — Native Canvas UI renderers for each QS panel style, sliders, media cards, dialogs, companion app, and tile editor
- `app/src/main/java/com/qsstudio/app/update/` — GitHub Releases in-app updater & APK provider
- `.github/workflows/build.yml` — Automated APK build, release tagging, and mirroring to `sidrenx/qs-studio-releases`
