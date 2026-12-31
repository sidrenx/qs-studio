# QS Studio

An interactive React web application for designing, previewing, and exporting modular Bento Quick Settings layouts.

## Features
- **Live Interactive Preview:** Toggle between `Full QS` and `Short QS`, `Portrait` and `Landscape` (with split-shade notifications), and click tiles, volume/brightness sliders, ringer mode controls, and pagination dots directly.
- **10 Built-in OS Presets:** `Pixel OS`, `One UI`, `OriginOS`, `MyUX`, `HyperOS`, `OxygenOS`, `iOS Control`, `Bento Classic`, `Frosted Light`, and `Solid Dark`.
- **Drag & Resize Tile Editor:** Add widgets and Quick Settings tiles from a searchable, categorized catalog, move items spatially, resize (`1×1`, `2×1`, `1×2`, `2×2`, `4×1`, `4×2`), split `2×2` blocks, undo changes, and customize per-tile colors, labels, radius, icon size, borders, and page pinning.
- **Style & Glass Tuning:** Switch between `Auto`, `Dark`, and `Light` themes and `Tonal`, `Outline`, or `Flat` surface treatments; tune frosted glass transparency, scrim tint depth, Monet/Axion tinting, custom colors, and slider styles (`Capsule` or `M3 Expressive`).
- **6 Media Card Styles:** `Pixel Squiggly` (with animated wave seek bar), `Showcase`, `Split Banner`, `Minimal Glass`, `Vinyl Disc`, and `Ambient Glow`, plus customizable Play/Pause button geometry and positioning.
- **Preset Studio & JSON Backup:** Save, rename, delete, import, copy, and download configurations and shareable preset JSON bundles using `localStorage`.

## Development
```bash
npm install
npm run dev
```

## Build
```bash
npm run build
```

## Notes on Android-Specific Features
Native Android LSPosed/SystemUI hooks (`QsBentoHook`, `SystemUiRegistry`, `SystemUiBridge`, `CrashGuard` daemon, root `killall com.android.systemui`, hardware flashlight Camera2 calls, and APK self-updater `AppUpdater`) are replaced with interactive browser previews and `localStorage` persistence.
