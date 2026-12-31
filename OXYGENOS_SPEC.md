# OxygenOS 16 QS Panel — Build Spec (`oxygenos` branch)

Summary of the attached reference PDF (`OxygenOS_QS_Panel__build_spec_for_an_LSPosed_module-bt9bdn.pdf`), targeting the **OxygenOS 16 (Android 16)** look.

## Grid & Sizes (Start values for 360dp width)
| Element | Cells | Size | Corner Radius |
|---|---|---|---|
| Small tile | `1×1` | `72 × 72 dp` | `36 dp` (circle) |
| Large tile | `2×1` | `156 × 72 dp` | `36 dp` (pill) |
| Media player | `2×2` | `156 × 156 dp` | `28 dp` |
| Brightness slider | `1×2` | `72 × 156 dp` | `28 dp` |
| Volume slider | `1×2` | `72 × 156 dp` | `28 dp` |
| Cell gap | — | `12 dp` | — |
| Side margin | — | `18 dp` | — |

## Panel Structure
- Top `4 × 4` non-scrolling area holds `2×1` tiles, `2×2` Media player, and `1×2` Brightness/Volume sliders.
- Bottom section holds `1×1` tiles and scrolls.

## Tile Anatomy & States
- **Small tile:** `24 dp` centered icon, `12 sp` optional title below.
- **Large tile:** `24 dp` icon inside `48 dp` circle (`12 dp` inset), `14 sp` medium title, `12 sp` subtitle @ `70%`.
- **On (dark/light):** Theme accent 100%, White icon/text.
- **Off (dark):** White 12%, White icon/text.
- **Off (light):** White 55%, `#1C1C1E` icon/text.
- **Unavailable:** White 6%, White 38%.

## Media & Sliders
- **Media:** `16 dp` padding, `44 dp` art (`10 dp` radius), blurred art + `45%` black scrim.
- **Sliders:** Tall vertical `1×2` controls, fill rises from bottom in white 90% over white 12% track; tap icon for auto-brightness / mute; max `4%` end stretch.

## Motion & Haptics (Start)
- Press down: scale `0.92` in `100 ms`; release spring `1.0` (damping `0.65`, stiffness `400`).
- On/off cross-fade: `200 ms`; entering stagger `15 ms` per row, `12 dp` upward travel.
- Haptics (API 34+): `TOGGLE_ON`, `TOGGLE_OFF`, `LONG_PRESS`, `SEGMENT_FREQUENT_TICK`, `GESTURE_THRESHOLD_ACTIVATE`, `DRAG_START`.

## Oplus SystemUI Class Probe (`OplusHookCompat.kt`)
- `com.oplus.systemui.qs.OplusQSContainerImpl`
- `com.oplus.systemui.qs.widget.OplusQsToggleSliderLayout`
- `com.oplus.systemui.qs.base.tile.PressFeedbackHelper`
- `QsViewBackgroundProxy`
- `MixColorTileDrawable` / `GradientTileDrawable` (ColorOS 17)

## On-Device Measurement Checklist
- [ ] Cell size, gap, margins
- [ ] Radius of each component
- [ ] Icon sizes and font sizes
- [ ] On, off, unavailable colours in light and dark
- [ ] Blur radius and scrim
- [ ] Press, toggle, open and close timings
- [ ] Haptics for tap, long press, slider
- [ ] Media player with and without playback
- [ ] Edit mode
- [ ] Landscape and large font size
