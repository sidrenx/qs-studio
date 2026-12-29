# Axion QS Bento — Project Handoff

Use this file to resume development seamlessly in a new conversation or under another Google Account.

## 1. Quick Start Prompt
Paste this as the first message in the new session after connecting GitHub (`sidrenx`) and attaching `sidrenx/axion-qs-bento`:

```text
Continue developing Axion QS Bento from https://github.com/sidrenx/axion-qs-bento (branch: main).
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
- **Latest release:** `v0.3.5-alpha` (`versionCode = 12`, commit `5d25300`)
- **Repo:** `https://github.com/sidrenx/axion-qs-bento` (private, branch `main`)
- **What's already shipped:**
  - `v0.1.0`–`v0.1.1`: Core LSPosed module (`QSFragmentCompose` `onCreateView`/`setQsExpansion`/`setExpanded` hooks), `CrashGuard` circuit breaker, `ConfigProvider` + `XSharedPreferences` dual config bridge.
  - `v0.2.0`–`v0.2.3`: Permanent release keystore in GitHub Secrets, `SystemUiRegistry` capturing live `QSTileImpl` & SystemUI controllers, split pill clicks (badge = toggle, body = popup), `BentoQqsBarView` single-swipe QQS, empty-space collapse hook (`getQsMinExpansionHeight` / `calculateNotificationsTopPadding`), duplicate stock media hiding.
  - `v0.3.0`: Custom 2D `BentoGridPacker` (`BentoLayout.kt`), `CompactMediaView`, `TileEditorActivity` (`Full QS` / `Short QS`, `1×1`/`2×1`/`1×2`/`2×2`/`4×1`/`4×2`, `2×2` split helpers), adaptive horizontal/vertical sliders.
  - `v0.3.1`: Redesigned distinct Canvas icons (`BentoIcons.kt`), dedicated Wi-Fi handling, 4-way spatial move (`◀ ▲ ▼ ▶`) in `TileEditorActivity`, canonical alias deduplication (`BentoItem.canonicalKey`), full scrollable/expandable WYSIWYG `BentoPreviewView`, `MainActivity.onResume()` config reload, preset layout preservation.
  - `v0.3.2`: `MediaArtUtils` (auto-crops black letterbox bars from YouTube/YT Music thumbnails, generates soft blurred backdrop & dominant tint color), multiple media styles & live selector controls.
  - `v0.3.3`–`v0.3.4`: **Pixel Squiggly** default media player design (6 total styles), `BentoMotion` spring-bounce click animation & `VibrationEffect`-backed haptics, deterministic Torch ON/OFF toggle, edge-to-edge `WindowInsets` fix (placed **after `setContentView`** to avoid `DecorView` NPE).
  - `v0.3.5`: `SystemUiDialogs` (floating in-shade Torch intensity slider popup + dedicated floating Wi-Fi-only popup matching Bluetooth), reliable `openMediaApp()` shade collapse + BAL-allowed `PendingIntent` + package launch fallback, compact `40×34dp` Play/Pause pill, dynamic per-row `pillHeight` in Full QS, and touch-intercept-safe vertical scrolling in `BentoQsView`.

## 4. Key Files
| File | Responsibility |
| --- | --- |
| `app/src/main/java/com/axionqs/bento/config/QsConfig.kt` | All customization fields, JSON serialization, presets, `mediaStyleNames` |
| `app/src/main/java/com/axionqs/bento/config/BentoLayout.kt` | `BentoItem`, `canonicalKey()`, `friendlyName()`, `BentoGridPacker` |
| `app/src/main/java/com/axionqs/bento/hook/QsBentoHook.kt` | `QSFragmentCompose` hooks, expansion visibility, QQS collapse |
| `app/src/main/java/com/axionqs/bento/hook/SystemUiRegistry.kt` | Constructor/method hooks capturing live `QSTileImpl`, controllers, `MediaData` |
| `app/src/main/java/com/axionqs/bento/hook/SystemUiBridge.kt` | Hardware toggles, Torch live state, Wi-Fi/BT dialogs, media controls & launch |
| `app/src/main/java/com/axionqs/bento/ui/BentoQsView.kt` | Full expanded QS panel (scroll-safe `ScrollView`, dynamic row heights) |
| `app/src/main/java/com/axionqs/bento/ui/BentoQqsBarView.kt` | Single-swipe QQS strip |
| `app/src/main/java/com/axionqs/bento/ui/MediaCardView.kt` | 2×2 / 4×2 Media Player (6 styles incl. `Pixel Squiggly` wavy seek bar) |
| `app/src/main/java/com/axionqs/bento/ui/CompactMediaView.kt` | 1×1, 2×1, 1×2, 4×1 compact media player |
| `app/src/main/java/com/axionqs/bento/ui/MediaArtUtils.kt` | Auto-crop black letterbox bars, soft backdrop, dominant/vibrant color extraction |
| `app/src/main/java/com/axionqs/bento/ui/SystemUiDialogs.kt` | Floating in-shade Torch intensity slider & dedicated Wi-Fi-only dialogs |
| `app/src/main/java/com/axionqs/bento/ui/BentoIcons.kt` | Pure Canvas vector icon set |
| `app/src/main/java/com/axionqs/bento/ui/BentoMotion.kt` | Spring-bounce press animations & `VibrationEffect` haptics |
| `app/src/main/java/com/axionqs/bento/ui/VerticalSliderView.kt` | Adaptive vertical/horizontal capsule sliders |
| `app/src/main/java/com/axionqs/bento/ui/BentoPreviewView.kt` | Full unclipped WYSIWYG preview matching `BentoGridPacker` |
| `app/src/main/java/com/axionqs/bento/ui/MainActivity.kt` | Companion settings UI, live preview, presets, JSON backup, diagnostics |
| `app/src/main/java/com/axionqs/bento/ui/TileEditorActivity.kt` | Custom tile/widget editor with 4-way move, resize, `2×2` split helpers, catalog |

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
4. Create a GitHub Release **without** attaching a local APK file:
   ```bash
   gh release create vX.Y.Z-alpha -R sidrenx/axion-qs-bento --target main --title "Axion QS Bento vX.Y.Z-alpha" --notes "..."
   ```
   `.github/workflows/build.yml` triggers automatically on `release: [created]`, decodes the permanent keystore from GitHub Secrets, builds, and attaches `app-release.apk`.
5. Watch the run and verify the asset is attached:
   ```bash
   gh run watch <run-id> -R sidrenx/axion-qs-bento --exit-status
   gh release view vX.Y.Z-alpha -R sidrenx/axion-qs-bento --json url,assets
   ```
