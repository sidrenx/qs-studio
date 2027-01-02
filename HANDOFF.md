# QS Studio — Project Handoff

Use this file to resume development seamlessly in a new conversation or under another Google Account.

> **Vision:** **QS Studio** is a multi-style, real native Quick Settings (QS) panel LSPosed module — **not** single-theme. It is actively in development with AI assistance, adding and refining multiple QS panel styles one by one (iOS Control, One UI, Classic/Bento, OxygenOS/Realme UI, and more) with full SystemUI functionality.

## 1. Quick Start Prompt
Paste this as the first message in the new session after connecting GitHub (`sidrenx`) and attaching `sidrenx/qs-studio`:

```text
Continue developing QS Studio from https://github.com/sidrenx/qs-studio (branch: main).
First read HANDOFF.md in the repo root for device specs, architecture, signing/release rules, and current state.

Next task:
<describe what to fix or add next>
```

## 2. Target Device & Environment
- **Device:** Motorola Moto G54 5G (`cancunf`, `mt6855`)
- **Display:** `1080×2400 @ 400dpi` (`432dp` reference width)
- **ROM:** PixelOS Android 17 (SDK 37, `CP2A.260605.016`)
- **Kernel:** `5.10.240-DragonHeart`
- **Root / Hook stack:** KernelSU `ksud 3.4.2`, Zygisk Next `1.5.2`, LSPosed `v2.2.2 (7954)`, AshReXcue BootLoop Protector `10.1`
- **SystemUI target:** `com.android.systemui` (`QSFragmentCompose`, `SceneContainerFlag = false`, root `FrameLayoutTouchPassthrough`)
- **Active custom tiles on device:**
  - `custom(com.siddharth.networkswitcher/.NetworkTileService)` (Network Mode)
  - `custom(com.dolby.daxservice/.VqeTileService)` (Message Enhancer)
  - `custom(com.motorola.dolby.dolbyui/.AudioEffectTileService)` (Dolby Atmos)
  - `custom(com.google.android.googlequicksearchbox/com.google.android.apps.search.soundsearch.quicksettings.SoundSearchTileService)` (Song search)
  - `custom(com.google.android.gms/.nearby.sharing.SharingTileService)` (Quick Share)

## 3. Current Release State
- **Latest release:** `v0.10.17` (`versionCode = 110`) — multi-style QS Studio (iOS Control, One UI, Classic/Bento presets; OxygenOS spec & Oplus compat layer in progress)
- **Repo:** `https://github.com/sidrenx/qs-studio` (public, branch `main`)
- **Public Releases Repo (APK-only, no source code):** `https://github.com/sidrenx/qs-studio-releases`
  - Connected directly to `AppUpdater.kt` for 100% zero-setup in-app updates (no token needed on device).
  - Automatic mirroring from `.github/workflows/build.yml` runs whenever `RELEASES_REPO_TOKEN` (fine-grained PAT with `Contents: Read and write` scoped only to `qs-studio-releases`) is saved in `sidrenx/qs-studio` GitHub Actions Secrets.
- **What's already shipped:**
  - `v0.1.0`–`v0.1.1`: Core LSPosed module (`QSFragmentCompose` `onCreateView`/`setQsExpansion`/`setExpanded` hooks), `CrashGuard` circuit breaker, `ConfigProvider` + `XSharedPreferences` dual config bridge.
  - `v0.2.0`–`v0.2.3`: Permanent release keystore in GitHub Secrets, `SystemUiRegistry` capturing live `QSTileImpl` & SystemUI controllers, split pill clicks (badge = toggle, body = popup), `BentoQqsBarView` single-swipe QQS, empty-space collapse hook (`getQsMinExpansionHeight` / `calculateNotificationsTopPadding`), duplicate stock media hiding.
  - `v0.3.0`: Custom 2D `BentoGridPacker` (`BentoLayout.kt`), `CompactMediaView`, `TileEditorActivity` (`Full QS` / `Short QS`, `1×1`/`2×1`/`1×2`/`2×2`/`4×1`/`4×2`, `2×2` split helpers), adaptive horizontal/vertical sliders.
  - `v0.3.1`: Redesigned distinct Canvas icons (`BentoIcons.kt`), dedicated Wi-Fi handling, 4-way spatial move (`◀ ▲ ▼ ▶`) in `TileEditorActivity`, canonical alias deduplication (`BentoItem.canonicalKey`), full scrollable/expandable WYSIWYG `BentoPreviewView`, `MainActivity.onResume()` config reload, preset layout preservation.
  - `v0.3.2`: `MediaArtUtils` (auto-crops black letterbox bars from YouTube/YT Music thumbnails, generates soft blurred backdrop & dominant tint color), multiple media styles & live selector controls.
  - `v0.3.3`–`v0.3.4`: **Pixel Squiggly** default media player design (6 total styles), `BentoMotion` spring-bounce click animation & `VibrationEffect`-backed haptics, deterministic Torch ON/OFF toggle, edge-to-edge `WindowInsets` fix (placed **after `setContentView`** to avoid `DecorView` NPE).
  - `v0.3.5`: `SystemUiDialogs` (floating in-shade Torch intensity slider popup + dedicated floating Wi-Fi-only popup matching Bluetooth), reliable `openMediaApp()` shade collapse + BAL-allowed `PendingIntent` + package launch fallback, compact `40×34dp` Play/Pause pill, dynamic per-row `pillHeight` in Full QS, and touch-intercept-safe vertical scrolling in `BentoQsView`.
  - `v0.3.6` (`commit 7a19b50`): Full bug/UX/perf audit fixes across hooks, dialogs, media, sliders, preview, editor, `CrashGuard` atomic write, `RECEIVER_EXPORTED` API guards, `MediaController` caching, `WeakReference` pruning, and non-blocking saves.
  - `v0.4.0` (`commit 2a17444`): Phase 1 AxionOS 2.8/2.9 parity (glass tint, area-aware press physics, M3 Expressive sliders, `Ringer`/`Auto Brightness`/`Volume Mute`, expanded blurred media popup, `Running Services`, LRU art cache).
  - `v0.4.1` (`commit f51e3f3`): Pinned header slot fixing `ShadeHeader` scroll overlap, eager Full QS cold-mount + post-update sync, translucent backdrop mode, curve-aware expressive slider thumb inset, tightened Style 0 media header.
  - `v0.4.2` (`commit 29863a4`): Landscape column system, unified Dark/Light `QsPalette`, `transparencyIntensity` (0–100%), and tabbed `MainActivity` redesign with `Port`/`Land` preview.
  - `v0.4.3`: Hotfix from real-device screenshots (Short QS portrait width check, removed 1dp tile/pill borders, unlocked `BentoGridPacker` columns `3..10`, square landscape `1×1` circles).
  - `v0.4.4`: Landscape split-shade initial layout & native dialog pruning (`InternetDialogDelegate`, `FlashlightDialogDelegate`), `effectivePanelAlpha()` fix, overloaded `invokeTileClick()`.
  - `v0.5.0`: Native split-shade hooks, combined Internet dialog, `QsHorizontalPager` portrait paging (`7×5` max / `<7×4` min), accidental touch guard, customizable Media Play/Pause button, smooth QQS↔QS cross-fade, full per-tile `TileStyle` editor.
  - `v0.5.1`: Exact 1:1 live tile preview in `TileEditorActivity` + SystemUI-matched M3 Expressive Torch Intensity dialog (`SystemUiDialogs.showTorchIntensityDialog`, Camera2 `turnOnTorchWithStrengthLevel`, `customTorchDialog`, `torchIntensityPercent`, live preview button).
  - `v0.5.2`: Hotfix — replaced `MATCH_PARENT` `tintOverlay` child inside `WRAP_CONTENT` `FrameLayout` with a `LayerDrawable` backdrop and switched `showTileStyleDialog()` to an explicit-height `Dialog` with a `weight = 1f` `ScrollView` + pinned Reset/Cancel/Apply footer so customization controls are always visible.
  - `v0.5.3`: 15-item bug & glitch sweep — pager touch yielding for `RingerSliderView` & `WavySeekBar`, `ControlHolder` preserving `TileStyle` on `auto_brightness`/`volume_mute`, `bringToFrontIfNeeded()` avoiding 120Hz layout thrashing, animated `setExpanded(true)` + Safe Mode bridge sync, page-aware editor Up/Down move, `updateTopClearance()` syncing pager/dots padding, off-screen `WavySeekBar` pause + `kickWaveAnimation()`, Torch dialog fixes (live `TorchCallback` in preview, `sessionTorchPercent` persistence, single callback, `ACTION_CANCEL` split), targeted `buildInternetCreateArgs()`, widget `bgAlpha`+border parity across QQS/QS/Preview, `BentoQqsBarView.getDesiredBottomPx()` cache key/stale height fix, `SystemUiRegistry` dead ref pruning, `#C95035` preview pill parity, `QsHorizontalPager.setPages()` zero-width guard, and `P5` chip in editor.
  - `v0.6.0`: **In-shade Bento Edit Mode** with **long-press & drag to move/reorder** directly inside the QS panel (`Full QS` & `Short QS` toggle, floating lifted ghost snapshot, auto page-flip / edge auto-scroll, inline resize & remove bar, `−` remove badges, bottom Add tray for unused tiles & widgets, `"Style…"` jump to `TileEditorActivity`, persistent save via `ConfigProvider.call("saveConfig")` + `ConfigStore.saveFromSystemUi()`).
  - `v0.6.1`: **Real QS feel & 120Hz smoothness** — event-driven `QSTileImpl` hooks (`handleStateChanged` / `fireStateChanged`) with debounced single-tile flush & alias propagation, `tileStateCache`, zero-allocation reusable `GradientDrawable` + smooth `190ms` color/tint/cutout morph animations & `STATE_UNAVAILABLE` dimming on both `BentoQsView` and `BentoQqsBarView`, continuous `scrollX`-driven page dots (`QsHorizontalPager.onScrollProgress`), `lastContainerKey` cache in `applyContainerLayoutForOrientation()`, and smart `mediaTickRunnable` pausing automatically when media is paused.
  - `v0.6.2`: **Lockscreen Security Gating + Android 17 Drag-to-Resize Handles + Smooth Drag Reflow** — `ActivityStarter` capture & `KeyguardManager` gating on Edit Mode, Settings, Customizer, TileEditor, Running Services, More menu, and sensitive tiles/dialogs (with auto-exit if locked while editing); replaced `1×1`/`2×1`/`2×2` chip buttons with right/bottom pill drag-to-resize handles on the selected tile; added smooth `190ms` slide-out-of-the-way reflow animations (`captureEditPositions` / `rebuildWithReflow`) on reorder, resize, and remove.
  - `v0.6.3`: **Real 3rd-Party Tile Icons + Live Frosted Blur** — cached `QSTile.State.icon` loader (`SystemUiBridge.readCustomTileIcon`) rendering real icons for `custom(...)` tiles (Dolby Atmos, Quick Share, Network Mode, Song Search, etc.) with smooth animated tinting in both `BentoQsView` and `BentoQqsBarView`, plus Android 12+ `BackgroundBlurDrawable` frosted blur layered under translucent tint in `BentoQsView.applyPanelBackground()` (graceful fallback on unsupported ROMs).
  - `v0.6.4`: **PixelOS Edit Tiles Border, Chrome & M3 Expressive Motion** — rounded translucent outer grid container (`28dp` corner, `1.5dp` pale accent stroke), clean borderless unselected tiles (removed cluttered per-tile strokes, `−` and `2×1` badges), crisp `2dp` pill selection border with border-straddling capsule resize handles and live drag-only span pill, PixelOS `←` / `[Full | Short]` / `Remove` / `Done` header + `"Edit tiles"` headline + rounded-top `"Add tiles"` bottom card, M3 Expressive `emphasizedDecel` interpolator across Edit entry/exit, position+size resize morphing, magnetic ghost drag lift/settle (`settlingGhost` safe cleanup), pager snapping, and quintic smootherstep Short↔Full QS crossfade.
  - `v0.6.5`: **Zero-Server GitHub Releases In-App Updater** — `AppUpdater.kt` + zero-dep `ApkFileProvider.kt` checking GitHub Releases API (including `-alpha` prereleases) with SemVer comparator, 6-hour silent auto-check, Home update banner, Shade & Tools update card, live download `ProgressBar`, redirect-safe downloads (never leaks auth token to CDN/S3), SHA-256 verification against GitHub asset `digest`, native Android Package Installer handoff, and optional local-only PAT support for private repos.
  - `v0.6.6`: **Public APK-Only Update Channel** — pointed `AppUpdater` to `sidrenx/qs-studio-releases` (public, APK-only, no source code) and added optional GitHub Actions release mirroring via `RELEASES_REPO_TOKEN`.
- **Planned next phases:**
  - Phase 2 (`v0.6.0-alpha`): Bluetooth Fast Pair `productImage` + L/R/Case battery + `2×2` multi-device pager, multi-session media carousel, `2×2` Stacked Tiles.
  - Phase 3 (`v0.7.0-alpha`): Cross-ROM `QsHostAdapter` (`ComposeQsHostAdapter`, `LegacyQsHostAdapter`, `SceneContainerHostAdapter`, optional overlay fallback).

## 4. Key Files
| File | Responsibility |
| --- | --- |
| `app/src/main/java/com/qsstudio/app/config/QsConfig.kt` | All customization fields, glass tint resolver, JSON serialization, built-in presets (`One UI`, `iOS Control`, `Axion OS`) |
| `app/src/main/java/com/qsstudio/app/config/ThemeTokens.kt` | `ThemePresets` (`Classic`, `Ios26`, `Realme7`, `OneUi85`) & semantic color palettes |
| `app/src/main/java/com/qsstudio/app/config/PresetStore.kt` | Portable user preset store & JSON import/export (`qs_studio_preset`) |
| `app/src/main/java/com/qsstudio/app/config/BentoLayout.kt` | `TileStyle`, `BentoItem`, built-in controls, `canonicalKey()`, `friendlyName()`, `BentoGridPacker` (`pack` + `packPaged`) |
| `app/src/main/java/com/qsstudio/app/config/IosControlSpec.kt` | iOS Control Center layout & control spec |
| `app/src/main/java/com/qsstudio/app/config/MicroLogger.kt` / `MicroTelemetry.kt` | Uncut `.txt` log export & hook performance micro-telemetry |
| `app/src/main/java/com/qsstudio/app/hook/QsBentoHook.kt` | `QSFragmentCompose` hooks, native split-shade hooks, smooth QQS↔QS cross-fade, QQS collapse |
| `app/src/main/java/com/qsstudio/app/hook/SystemUiRegistry.kt` | Constructor/method hooks capturing live `QSTileImpl`, controllers, dialog delegates, `SplitShadeStateControllerImpl`, `MediaData` |
| `app/src/main/java/com/qsstudio/app/hook/SystemUiBridge.kt` | Hardware toggles, Ringer/Mute/Auto-Brightness, native Internet/Torch/BT dialogs, `torchMaxLevel`, `lastDialogDebug`, media |
| `app/src/main/java/com/qsstudio/app/hook/OplusHookCompat.kt` | Oplus / OxygenOS / ColorOS compatibility hooks |
| `app/src/main/java/com/qsstudio/app/ui/QsHorizontalPager.kt` | Pure-framework snapping horizontal pager with axis lock & swipe guard |
| `app/src/main/java/com/qsstudio/app/ui/BentoQsView.kt` | Full expanded QS panel host (paged portrait / scrolling landscape, `TileStyle`, touch guard) |
| `app/src/main/java/com/qsstudio/app/ui/BentoQqsBarView.kt` | Single-swipe QQS strip (`TileStyle`, Play/Pause customization) |
| `app/src/main/java/com/qsstudio/app/ui/Ios*.kt` | iOS Control Center views, liquid glass optics, Controls Gallery, page rail, torch overlay & expanded overlays |
| `app/src/main/java/com/qsstudio/app/ui/OneUi*.kt` | One UI panel view, compact view & expanded overlay |
| `app/src/main/java/com/qsstudio/app/ui/RingerSliderView.kt` | Pure-Canvas 3-way Ringer Mode pill slider (Silent/Vibrate/Ring, axis-locked) |
| `app/src/main/java/com/qsstudio/app/ui/MediaCardView.kt` | 2×2 / 4×2 Media Player (6 styles incl. `Pixel Squiggly`, customizable Play/Pause button) |
| `app/src/main/java/com/qsstudio/app/ui/CompactMediaView.kt` | 1×1, 2×1, 1×2, 4×1 compact media player |
| `app/src/main/java/com/qsstudio/app/ui/MediaArtUtils.kt` | Auto-crop black letterbox bars, soft backdrop, `generationId`-keyed LRU cache |
| `app/src/main/java/com/qsstudio/app/ui/SystemUiDialogs.kt` | Blurred Expanded Media Popup & custom Torch Intensity dialog |
| `app/src/main/java/com/qsstudio/app/ui/BentoIcons.kt` | Pure Canvas vector icon set |
| `app/src/main/java/com/qsstudio/app/ui/BentoMotion.kt` | Area-aware press animations & `VibrationEffect` haptics |
| `app/src/main/java/com/qsstudio/app/ui/VerticalSliderView.kt` | Adaptive Capsule & M3 Expressive sliders (axis-locked, no stray tap-to-jump) |
| `app/src/main/java/com/qsstudio/app/ui/BentoPreviewView.kt` | Full unclipped WYSIWYG preview matching `BentoGridPacker` (`packPaged`, `TileStyle`, Play/Pause) |
| `app/src/main/java/com/qsstudio/app/ui/MainActivity.kt` | Companion settings UI, live preview, presets, JSON backup, diagnostics, Restart SystemUI |
| `app/src/main/java/com/qsstudio/app/ui/TileEditorActivity.kt` | Custom tile/widget editor with `Cols`/`Rows` bar, page dividers, `TileStyle` dialog, 4-way move, resize, `2×2` split helpers |

## 5. Architecture & Constraints
- **Zero AndroidX / Compose / AppCompat dependencies** — pure Android Framework + Canvas UI so `SystemUI` never hits classloader conflicts.
- **Keep `CrashGuard` and `try/catch` (`runCatching`)** around every hook and reflection call.
- **Never call `window.insetsController` before `setContentView(root)`** (throws NPE on `DecorView`).
- **Keep `app/build.gradle.kts` signing config intact** — in-place APK updates depend on the permanent release keystore stored in GitHub Actions Secrets:
  - `KEYSTORE_BASE64`
  - `KEYSTORE_PASSWORD`
  - `KEY_ALIAS`
  - `KEY_PASSWORD`
- **Never commit keystores or secrets** to git.

## 6. Build & Release Workflow
1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Run local verification build (if Gradle is available):
   ```bash
   ./gradlew --no-daemon compileReleaseKotlin
   ```
3. Commit and push to `main`.
4. Create a GitHub Release **without** attaching a local APK file (or let `build.yml` auto-release on version bump):
   ```bash
   gh release create vX.Y.Z -R sidrenx/qs-studio --target main --title "QS Studio vX.Y.Z" --notes "..."
   ```
   `.github/workflows/build.yml` triggers automatically on `release: [created]`, decodes the permanent keystore from GitHub Secrets, builds, attaches `app-release.apk`, and mirrors it to `sidrenx/qs-studio-releases` when `RELEASES_REPO_TOKEN` is configured.
5. Watch the run and verify the asset is attached:
   ```bash
   gh run watch <run-id> -R sidrenx/qs-studio --exit-status
   gh release view vX.Y.Z -R sidrenx/qs-studio --json url,assets
   ```
