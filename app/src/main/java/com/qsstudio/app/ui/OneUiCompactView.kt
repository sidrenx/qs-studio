package com.qsstudio.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.qsstudio.app.config.BentoItem
import com.qsstudio.app.config.OneUiSemanticColors
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.config.ThemePresets
import com.qsstudio.app.hook.SystemUiBridge
import com.qsstudio.app.hook.TileUiState
import kotlin.math.roundToInt

/**
 * Samsung One UI 7 / 8.5 Compact Quick Panel (1-Swipe View — Phone 1 in oneui_img.png):
 * - Active width 342 dp (24 dp outer side margins on 390 dp base, proportionally scaled)
 * - Row 1: Two 165 x 64 dp Connectivity Pills (Wi-Fi & Bluetooth, r = 24 dp, 12 dp gap)
 * - Row 2: Unified frosted card (r = 26 dp) containing:
 *   * 4 x 52 dp circular quick toggles (Sound/Vibrate, Mobile Data, Flashlight, Location)
 *   * 44 dp tall horizontal Brightness slider + right-side 32 dp circular Auto-Brightness toggle
 */
class OneUiCompactView(
    context: Context,
    private val bridge: SystemUiBridge,
    private var config: QsConfig
) : LinearLayout(context) {

    private val density = context.resources.displayMetrics.density
    private var scaleFactor = 1f
    private fun sdp(v: Float): Int = (v * density * scaleFactor).roundToInt()
    private fun sdpF(v: Float): Float = v * density * scaleFactor

    private fun makeOneUiCardBg(fill: Int, radiusPx: Float, dark: Boolean): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx
            setStroke((0.85f * density).roundToInt().coerceAtLeast(1), OneUiSemanticColors.cardStroke(dark, config.oneUiSurfaceMode))
        }

    private fun blendColor(base: Int, tint: Int, ratio: Float): Int {
        val r = (Color.red(base) * (1f - ratio) + Color.red(tint) * ratio).roundToInt().coerceIn(0, 255)
        val g = (Color.green(base) * (1f - ratio) + Color.green(tint) * ratio).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(base) * (1f - ratio) + Color.blue(tint) * ratio).roundToInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(base), r, g, b)
    }

    private data class PillRef(
        val spec: String,
        val root: View,
        val cardBg: GradientDrawable,
        val badgeView: View,
        val badgeBg: GradientDrawable,
        val iconDr: BentoIconDrawable,
        val titleTv: TextView,
        val subTv: TextView,
        val chevron: View,
        var curBgColor: Int = Color.TRANSPARENT,
        var bgAnim: ValueAnimator? = null,
        var initialized: Boolean = false
    )

    private data class CircleRef(
        val spec: String,
        val circle: View,
        val circleBg: GradientDrawable,
        val iconView: ImageView,
        val iconDr: BentoIconDrawable,
        val nativeIcon: android.graphics.drawable.Drawable?,
        var curBgColor: Int = Color.TRANSPARENT,
        var bgAnim: ValueAnimator? = null,
        var initialized: Boolean = false,
        var lastRingerMode: Int = -1
    )

    private val pills = mutableListOf<PillRef>()
    private val circles = mutableListOf<CircleRef>()
    private var brightSlider: VerticalSliderView? = null
    private var autoBtnBg: GradientDrawable? = null
    private var autoIconDr: BentoIconDrawable? = null
    private var lastBuiltW = -1

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    fun updateConfig(newCfg: QsConfig) {
        config = newCfg
        lastBuiltW = -1
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) rebuild(w)
    }

    fun estimatedContentHeightPx(availableWidthPx: Int): Int {
        val dm = resources.displayMetrics
        val effW = if (availableWidthPx > 0) availableWidthPx else dm.widthPixels
        val s = (effW / density / 390f).coerceIn(0.80f, 1.32f)
        fun px(v: Float) = (v * density * s).roundToInt()
        if (config.oneUiCompactStyle == 1) {
            val circleH = px(48f)
            val brightH = if (config.oneUiCompactShowBrightness) px(12f) + px(42f) else 0
            val pillsH = px(12f) + px(42f)
            return px(8f) + circleH + brightH + pillsH + px(8f)
        }
        val connH = if (config.oneUiCompactShowConn) px(64f) + px(10f) else 0
        val circleH = if (config.oneUiCompactToggleCount >= 6) px(46f) else px(50f)
        val brightH = if (config.oneUiCompactShowBrightness) px(12f) + px(42f) else 0
        val mainCardH = px(14f) + circleH + brightH + px(14f)
        return connH + mainCardH
    }

    fun rebuild(availableWidthPx: Int) {
        if (availableWidthPx <= 0) return
        lastBuiltW = availableWidthPx
        pills.forEach { it.bgAnim?.cancel(); it.bgAnim = null }
        circles.forEach { it.bgAnim?.cancel(); it.bgAnim = null }
        removeAllViews()
        pills.clear()
        circles.clear()
        brightSlider = null

        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        val tokens = ThemePresets.OneUi85

        val screenDp = availableWidthPx / density
        scaleFactor = (screenDp / 390f).coerceIn(0.80f, 1.32f)

        val gap = sdp(10f)
        val cardR = sdpF(config.oneUiCardRadius.coerceIn(18, 36).toFloat())

        // ---- ONE UI 9 COMPACT STYLE (6 floating circles + white brightness bar + Device control / Media output pills) ----
        if (config.oneUiCompactStyle == 1) {
            val toggleCap = 6
            val qqsCustom = config.resolvedQqsLayout()
                .filter { !it.isWidget }
                .map { it.id }
            val specs = (listOf("wifi", "sound", "bt") + qqsCustom + listOf("rotation", "airplane", "flashlight"))
                .distinctBy { BentoItem.canonicalKey(it) }
                .take(toggleCap)

            val toggleRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
                setPadding(0, sdp(4f), 0, 0)
            }
            val circleSz = sdp(46f)
            val iconSz = sdp(21f)
            specs.forEach { spec ->
                val slot = FrameLayout(context).apply { clipChildren = false; clipToPadding = false }
                val cBg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(OneUiSemanticColors.standaloneCircleFill(dark, config.oneUiSurfaceMode))
                    setStroke((0.85f * density).roundToInt().coerceAtLeast(1), OneUiSemanticColors.cardStroke(dark, config.oneUiSurfaceMode))
                }
                val iconDr = BentoIconDrawable.forContext(context, iconForSpec(spec), OneUiSemanticColors.primaryText(dark))
                val nativeIcon = if (spec.startsWith("custom(", true)) bridge.readCustomTileIcon(spec) else null
                val iv = ImageView(context).apply { setImageDrawable(nativeIcon ?: iconDr) }
                val circle = FrameLayout(context).apply {
                    background = cBg
                    applyIosShadow(this, 5f, if (dark) 26 else 14)
                    addView(iv, FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER))
                    attachOneUiPress(this)
                    setOnClickListener {
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                        if (spec.equals("sound", true)) {
                            bridge.setRingerModeIndex((bridge.getRingerModeIndex() + 1) % 3)
                        } else {
                            bridge.toggleTileDirect(spec)
                        }
                        post { refreshTile(spec) }
                        postDelayed({ refreshTile(spec) }, 180L)
                        postDelayed({ refreshTile(spec) }, 500L)
                    }
                    setOnLongClickListener {
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                        if (spec.equals("flashlight", true) || spec.equals("torch", true)) {
                            bridge.openTorchDialog(this)
                        } else if (spec.equals("wifi", true) || spec.equals("bt", true)) {
                            bridge.openTileDialog(spec)
                        } else {
                            bridge.openTileSettings(spec)
                        }
                        true
                    }
                }
                slot.addView(circle, FrameLayout.LayoutParams(circleSz, circleSz, Gravity.CENTER))
                toggleRow.addView(slot, LayoutParams(0, circleSz, 1f))
                circles.add(CircleRef(spec, circle, cBg, iv, iconDr, nativeIcon))
            }
            addView(toggleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            if (config.oneUiCompactShowBrightness) {
                val slH = sdp(40f)
                val slRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val sl = VerticalSliderView(context, BentoIcon.BRIGHTNESS).apply {
                    oneUiStyle = true
                    oneUiDark = dark
                    oneUiAccentColor = accent
                    oneUiUseAccentFill = config.oneUiAccentSliders
                    showOneUiPercent = config.oneUiShowSliderPercent
                    cornerRadiusPx = slH * 0.5f
                    iconSizePx = sdpF(19f)
                    hapticsEnabled = config.sliderHaptics
                    accidentalTouchGuard = config.accidentalTouchGuard
                    progress = bridge.getBrightnessProgress()
                    onProgressChange = { p, fromUser ->
                        if (fromUser) bridge.setBrightnessProgress(p, forceWrite = false)
                    }
                    onProgressCommit = { p ->
                        bridge.setBrightnessProgress(p, forceWrite = true)
                    }
                    onOneUiLongPress = {
                        OneUiExpandedOverlay.showBrightnessMenu(context, bridge, this, dark, accent, config.sliderHaptics) { refreshAll() }
                    }
                }
                brightSlider = sl
                slRow.addView(sl, LayoutParams(0, slH, 1f).apply { marginEnd = sdp(8f) })

                val aBg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(OneUiSemanticColors.standaloneCircleFill(dark, config.oneUiSurfaceMode))
                    setStroke((0.85f * density).roundToInt().coerceAtLeast(1), OneUiSemanticColors.cardStroke(dark, config.oneUiSurfaceMode))
                }
                val aIcon = BentoIconDrawable.forContext(context, BentoIcon.AUTO_BRIGHTNESS, OneUiSemanticColors.primaryText(dark))
                autoBtnBg = aBg
                autoIconDr = aIcon
                val autoBtn = FrameLayout(context).apply {
                    background = aBg
                    addView(ImageView(context).apply { setImageDrawable(aIcon) }, FrameLayout.LayoutParams(sdp(18f), sdp(18f), Gravity.CENTER))
                    attachOneUiPress(this)
                    setOnClickListener {
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                        bridge.toggleAutoBrightness()
                        post { refreshAutoAndSlider() }
                        postDelayed({ refreshAutoAndSlider() }, 180L)
                    }
                    setOnLongClickListener {
                        OneUiExpandedOverlay.showBrightnessMenu(context, bridge, this, dark, accent, config.sliderHaptics) { refreshAll() }
                        true
                    }
                }
                slRow.addView(autoBtn, LayoutParams(sdp(38f), sdp(38f)))
                addView(slRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(12f) })
            }

            // Bottom row: Device control + Media output translucent pills (matching One UI 9 1-Swipe)
            val pillH = sdp(40f)
            val utilRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            fun makeCompactPill(label: String, onTap: () -> Unit): TextView = TextView(context).apply {
                text = label
                setTextColor(OneUiSemanticColors.primaryText(dark))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                background = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), pillH * 0.5f, dark)
                applyIosShadow(this, 5f, if (dark) 26 else 14)
                attachOneUiPress(this)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    onTap()
                }
            }
            utilRow.addView(
                makeCompactPill("Device control") { bridge.clickTile(config.oneUiUtilLeftSpec) },
                LayoutParams(0, pillH, 1f).apply { marginEnd = gap / 2 }
            )
            utilRow.addView(
                makeCompactPill("Media output") { bridge.openMediaOutput() },
                LayoutParams(0, pillH, 1f).apply { marginStart = gap / 2 }
            )
            addView(utilRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(10f) })

            refreshAll()
            return
        }

        // ---- CLASSIC ONE UI 7 / 8.5 COMPACT STYLE ----
        if (config.oneUiCompactShowConn) {
            val pillH = sdp(64f)
            val pillR = minOf(pillH * 0.5f, cardR)
            val connRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            val wifiPill = makeConnectivityPill("wifi", "Wi-Fi", BentoIcon.WIFI, pillR, dark, accent, tokens)
            val btPill = makeConnectivityPill("bt", "Bluetooth", BentoIcon.BLUETOOTH, pillR, dark, accent, tokens)
            connRow.addView(wifiPill, LayoutParams(0, pillH, 1f).apply { marginEnd = gap / 2 })
            connRow.addView(btPill, LayoutParams(0, pillH, 1f).apply { marginStart = gap / 2 })
            addView(connRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        val mainCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), cardR, dark)
            setPadding(sdp(12f), sdp(14f), sdp(12f), sdp(14f))
            applyIosShadow(this, 6f, if (dark) 30 else 16)
        }

        val toggleCap = config.oneUiCompactToggleCount.coerceIn(4, 6)
        val qqsCustom = config.resolvedQqsLayout()
            .filter { !it.isWidget && it.id != "wifi" && it.id != "internet" && it.id != "bt" && it.id != "bluetooth" }
            .map { it.id }
        val specs = (qqsCustom + listOf("sound", "cell", "flashlight", "location", "rotation", "dark"))
            .distinctBy { BentoItem.canonicalKey(it) }
            .take(toggleCap)

        val toggleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val circleSz = sdp(if (toggleCap >= 6) 44f else 50f)
        val iconSz = sdp(if (toggleCap >= 6) 20f else 22f)
        specs.forEach { spec ->
            val slot = FrameLayout(context)
            val cBg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(OneUiSemanticColors.inactiveTileFill(dark))
            }
            val iconDr = BentoIconDrawable.forContext(context, iconForSpec(spec), OneUiSemanticColors.primaryText(dark))
            val nativeIcon = if (spec.startsWith("custom(", true)) bridge.readCustomTileIcon(spec) else null
            val iv = ImageView(context).apply { setImageDrawable(nativeIcon ?: iconDr) }
            val circle = FrameLayout(context).apply {
                background = cBg
                addView(iv, FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER))
                attachOneUiPress(this)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    if (spec.equals("sound", true)) {
                        val next = (bridge.getRingerModeIndex() + 1) % 3
                        bridge.setRingerModeIndex(next)
                    } else {
                        bridge.toggleTileDirect(spec)
                    }
                    post { refreshTile(spec) }
                    postDelayed({ refreshTile(spec) }, 180L)
                    postDelayed({ refreshTile(spec) }, 500L)
                }
                setOnLongClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                    if (spec.equals("flashlight", true) || spec.equals("torch", true)) {
                        bridge.openTorchDialog(this)
                    } else {
                        bridge.openTileSettings(spec)
                    }
                    true
                }
            }
            slot.addView(circle, FrameLayout.LayoutParams(circleSz, circleSz, Gravity.CENTER))
            toggleRow.addView(slot, LayoutParams(0, circleSz, 1f))
            circles.add(CircleRef(spec, circle, cBg, iv, iconDr, nativeIcon))
        }
        mainCard.addView(toggleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        if (config.oneUiCompactShowBrightness) {
            val slH = sdp(42f)
            val slRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val sl = VerticalSliderView(context, BentoIcon.BRIGHTNESS).apply {
                oneUiStyle = true
                oneUiDark = dark
                oneUiAccentColor = accent
                oneUiUseAccentFill = config.oneUiAccentSliders
                showOneUiPercent = config.oneUiShowSliderPercent
                cornerRadiusPx = slH * 0.5f
                iconSizePx = sdpF(19f)
                hapticsEnabled = config.sliderHaptics
                accidentalTouchGuard = config.accidentalTouchGuard
                progress = bridge.getBrightnessProgress()
                onProgressChange = { p, fromUser ->
                    if (fromUser) bridge.setBrightnessProgress(p, forceWrite = false)
                }
                onProgressCommit = { p ->
                    bridge.setBrightnessProgress(p, forceWrite = true)
                }
                onOneUiLongPress = {
                    OneUiExpandedOverlay.showBrightnessMenu(
                        context = context,
                        bridge = bridge,
                        anchorView = this,
                        isDark = dark,
                        accentColor = accent,
                        hapticsEnabled = config.sliderHaptics,
                        onChanged = { refreshAll() }
                    )
                }
            }
            brightSlider = sl
            slRow.addView(sl, LayoutParams(0, slH, 1f).apply { marginEnd = sdp(10f) })

            val aBg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(OneUiSemanticColors.inactiveTileFill(dark))
            }
            val aIcon = BentoIconDrawable.forContext(context, BentoIcon.AUTO_BRIGHTNESS, OneUiSemanticColors.primaryText(dark))
            autoBtnBg = aBg
            autoIconDr = aIcon
            val autoBtn = FrameLayout(context).apply {
                background = aBg
                addView(ImageView(context).apply { setImageDrawable(aIcon) }, FrameLayout.LayoutParams(sdp(18f), sdp(18f), Gravity.CENTER))
                attachOneUiPress(this)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    bridge.toggleAutoBrightness()
                    post { refreshAutoAndSlider() }
                    postDelayed({ refreshAutoAndSlider() }, 180L)
                }
                setOnLongClickListener {
                    OneUiExpandedOverlay.showBrightnessMenu(context, bridge, this, dark, accent, config.sliderHaptics) { refreshAll() }
                    true
                }
            }
            slRow.addView(autoBtn, LayoutParams(sdp(38f), sdp(38f)))
            mainCard.addView(slRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(12f) })
        }

        addView(mainCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            if (config.oneUiCompactShowConn) topMargin = gap
        })
        refreshAll()
    }

    private fun makeConnectivityPill(
        spec: String,
        fallbackTitle: String,
        icon: BentoIcon,
        radiusPx: Float,
        dark: Boolean,
        accent: Int,
        tokens: com.qsstudio.app.config.ThemeTokens
    ): View {
        val cardBg = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), radiusPx, dark)
        val badgeSz = sdp(42f)
        val badgeBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(OneUiSemanticColors.inactiveBadge(dark))
        }
        val iconDr = BentoIconDrawable.forContext(context, icon, OneUiSemanticColors.primaryText(dark))

        val pill = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg
            setPadding(sdp(11f), 0, sdp(10f), 0)
            applyIosShadow(this, 6f, if (dark) 30 else 16)
            attachOneUiPress(this)
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                bridge.openTileDialog(spec)
                postDelayed({ refreshTile(spec) }, 260L)
            }
            setOnLongClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                bridge.openTileSettings(spec)
                true
            }
        }

        val badge = FrameLayout(context).apply {
            background = badgeBg
            addView(ImageView(context).apply { setImageDrawable(iconDr) }, FrameLayout.LayoutParams(sdp(20f), sdp(20f), Gravity.CENTER))
            attachOneUiPress(this)
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                bridge.toggleTileDirect(spec)
                post { refreshTile(spec) }
                postDelayed({ refreshTile(spec) }, 180L)
                postDelayed({ refreshTile(spec) }, 500L)
            }
            setOnLongClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                bridge.openTileSettings(spec)
                true
            }
        }
        pill.addView(badge, LayoutParams(badgeSz, badgeSz))

        val txtCol = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(sdp(9f), 0, sdp(2f), 0)
        }
        val titleTv = TextView(context).apply {
            text = fallbackTitle
            setTextColor(OneUiSemanticColors.primaryText(dark))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val subTv = TextView(context).apply {
            text = "Off"
            setTextColor(OneUiSemanticColors.secondaryText(dark))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, sdp(2f), 0, 0)
        }
        txtCol.addView(titleTv)
        txtCol.addView(subTv)
        pill.addView(txtCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val chev = makeMiniChevron(OneUiSemanticColors.secondaryText(dark))
        pill.addView(chev, LayoutParams(sdp(11f), sdp(11f)))

        pills.add(PillRef(spec, pill, cardBg, badge, badgeBg, iconDr, titleTv, subTv, chev))
        return pill
    }

    private fun makeMiniChevron(color: Int): View = object : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()
        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val s = minOf(width, height) * 0.28f
            path.reset()
            path.moveTo(cx - s, cy - s * 0.45f)
            path.lineTo(cx, cy + s * 0.55f)
            path.lineTo(cx + s, cy - s * 0.45f)
            canvas.drawPath(path, p)
        }
    }

    override fun onDetachedFromWindow() {
        pills.forEach { it.bgAnim?.cancel(); it.bgAnim = null }
        circles.forEach { it.bgAnim?.cancel(); it.bgAnim = null }
        super.onDetachedFromWindow()
    }

    private fun attachOneUiPress(v: View) {
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().cancel()
                    view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(100L).setInterpolator(DecelerateInterpolator(1.4f)).start()
                }
                MotionEvent.ACTION_UP -> {
                    view.animate().cancel()
                    view.animate().scaleX(1f).scaleY(1f).setDuration(250L).setInterpolator(OvershootInterpolator(1.25f)).start()
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.animate().cancel()
                    view.animate().scaleX(1f).scaleY(1f).setDuration(190L).setInterpolator(BentoMotion.emphasizedDecel).start()
                }
            }
            false
        }
    }

    fun refreshAll() {
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        pills.forEach { applyPill(it, bridge.readTileState(it.spec), dark, accent, animate = false) }
        circles.forEach { applyCircle(it, dark, accent, animate = false) }
        refreshAutoAndSlider()
    }

    fun refreshTile(spec: String) {
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        val key = BentoItem.canonicalKey(spec)
        pills.filter { it.spec.equals(spec, true) || BentoItem.canonicalKey(it.spec) == key }
            .forEach { applyPill(it, bridge.readTileState(it.spec), dark, accent, animate = true) }
        circles.filter { it.spec.equals(spec, true) || BentoItem.canonicalKey(it.spec) == key }
            .forEach { applyCircle(it, dark, accent, animate = true) }
        if (spec.equals("auto_brightness", true)) refreshAutoAndSlider()
    }

    private fun refreshAutoAndSlider() {
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        val autoOn = bridge.isAutoBrightnessEnabled()
        val actVis = OneUiSemanticColors.resolveActiveVisual("auto_brightness", accent, config.oneUiActiveStyle, dark)
        val offBg = if (config.oneUiCompactStyle == 1) OneUiSemanticColors.standaloneCircleFill(dark, config.oneUiSurfaceMode) else OneUiSemanticColors.inactiveTileFill(dark)
        autoBtnBg?.setColor(if (autoOn) actVis.fill else offBg)
        autoIconDr?.iconTint = if (autoOn) actVis.icon else OneUiSemanticColors.primaryText(dark)
        autoIconDr?.invalidateSelf()
        brightSlider?.progress = bridge.getBrightnessProgress()
    }

    private fun animateColor(
        bg: GradientDrawable,
        fromCol: Int,
        toCol: Int,
        initialized: Boolean,
        animate: Boolean,
        prevAnim: ValueAnimator?,
        onColor: (Int) -> Unit,
        onAnim: (ValueAnimator?) -> Unit,
        popTarget: View?
    ) {
        if (!animate || !initialized || fromCol == toCol) {
            prevAnim?.cancel()
            onAnim(null)
            onColor(toCol)
            bg.setColor(toCol)
            return
        }
        prevAnim?.cancel()
        val anim = ValueAnimator.ofArgb(fromCol, toCol).apply {
            duration = 190L
            interpolator = BentoMotion.emphasizedDecel
            addUpdateListener {
                val c = it.animatedValue as Int
                onColor(c)
                bg.setColor(c)
            }
            start()
        }
        onAnim(anim)
        popTarget?.let { v ->
            v.animate().cancel()
            v.scaleX = 0.90f
            v.scaleY = 0.90f
            v.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(OvershootInterpolator(1.35f)).start()
        }
    }

    private fun applyPill(ref: PillRef, st: TileUiState, dark: Boolean, accent: Int, animate: Boolean) {
        val active = st.active
        val baseCard = OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode)
        val actVis = OneUiSemanticColors.resolveActiveVisual(ref.spec, accent, config.oneUiActiveStyle, dark)
        ref.cardBg.setColor(
            if (active && config.oneUiActiveStyle == 1) blendColor(baseCard, accent, if (dark) 0.14f else 0.07f)
            else baseCard
        )
        val targetBadge = if (active) actVis.fill else OneUiSemanticColors.inactiveBadge(dark)
        val strokeW = if (active && actVis.stroke != Color.TRANSPARENT) sdp(1.6f).coerceAtLeast(2) else 0
        ref.badgeBg.setStroke(strokeW, if (active) actVis.stroke else Color.TRANSPARENT)
        animateColor(
            bg = ref.badgeBg,
            fromCol = ref.curBgColor,
            toCol = targetBadge,
            initialized = ref.initialized,
            animate = animate,
            prevAnim = ref.bgAnim,
            onColor = { ref.curBgColor = it },
            onAnim = { ref.bgAnim = it },
            popTarget = ref.badgeView
        )
        ref.initialized = true
        ref.iconDr.iconTint = if (active) actVis.icon else if (dark) Color.argb(195, 255, 255, 255) else Color.argb(185, 24, 28, 36)
        ref.iconDr.invalidateSelf()
        ref.titleTv.text = st.label
        ref.titleTv.setTextColor(
            if (active) OneUiSemanticColors.primaryText(dark)
            else if (dark) Color.argb(200, 255, 255, 255) else Color.argb(200, 24, 28, 36)
        )
        ref.subTv.text = st.subtitle.ifBlank { if (active) "Connected" else "Off" }
        ref.chevron.visibility = if (active) View.VISIBLE else View.INVISIBLE
    }

    private fun applyCircle(ref: CircleRef, dark: Boolean, accent: Int, animate: Boolean) {
        val standalone = config.oneUiCompactStyle == 1
        val offFill = if (standalone) OneUiSemanticColors.standaloneCircleFill(dark, config.oneUiSurfaceMode) else OneUiSemanticColors.inactiveTileFill(dark)
        val offStrokeCol = if (standalone) OneUiSemanticColors.cardStroke(dark, config.oneUiSurfaceMode) else Color.TRANSPARENT
        val offStrokeW = if (standalone) (0.85f * density).roundToInt().coerceAtLeast(1) else 0

        if (ref.spec.equals("sound", true)) {
            val rm = bridge.getRingerModeIndex()
            val active = rm != 0
            val icon = when (rm) {
                0 -> BentoIcon.SILENT
                1 -> BentoIcon.VIBRATE
                else -> BentoIcon.SOUND
            }
            val actVis = OneUiSemanticColors.resolveActiveVisual(ref.spec, accent, config.oneUiActiveStyle, dark)
            val targetBg = if (active) actVis.fill else offFill
            if (active && actVis.stroke != Color.TRANSPARENT) {
                ref.circleBg.setStroke(sdp(1.8f).coerceAtLeast(2), actVis.stroke)
            } else {
                ref.circleBg.setStroke(offStrokeW, offStrokeCol)
            }
            animateColor(
                bg = ref.circleBg,
                fromCol = ref.curBgColor,
                toCol = targetBg,
                initialized = ref.initialized,
                animate = animate,
                prevAnim = ref.bgAnim,
                onColor = { ref.curBgColor = it },
                onAnim = { ref.bgAnim = it },
                popTarget = ref.circle
            )
            ref.initialized = true
            ref.circle.alpha = 1f
            val ink = if (active) actVis.icon else OneUiSemanticColors.primaryText(dark)
            ref.lastRingerMode = rm
            ref.iconView.setImageDrawable(BentoIconDrawable.forContext(context, icon, ink))
            return
        }
        val st = bridge.readTileState(ref.spec)
        val active = st.active
        val actVis = OneUiSemanticColors.resolveActiveVisual(ref.spec, accent, config.oneUiActiveStyle, dark)
        val targetBg = when {
            !st.available -> OneUiSemanticColors.disabledTileFill(dark)
            active -> actVis.fill
            else -> offFill
        }
        if (active && st.available && actVis.stroke != Color.TRANSPARENT) {
            ref.circleBg.setStroke(sdp(1.8f).coerceAtLeast(2), actVis.stroke)
        } else {
            ref.circleBg.setStroke(offStrokeW, offStrokeCol)
        }
        animateColor(
            bg = ref.circleBg,
            fromCol = ref.curBgColor,
            toCol = targetBg,
            initialized = ref.initialized,
            animate = animate,
            prevAnim = ref.bgAnim,
            onColor = { ref.curBgColor = it },
            onAnim = { ref.bgAnim = it },
            popTarget = ref.circle
        )
        ref.initialized = true
        ref.circle.alpha = if (st.available) 1f else 0.62f
        val ink = when {
            !st.available -> if (dark) OneUiSemanticColors.DISABLED_FG_DARK else OneUiSemanticColors.DISABLED_FG_LIGHT
            active -> actVis.icon
            else -> OneUiSemanticColors.primaryText(dark)
        }
        if (ref.nativeIcon != null) {
            ref.nativeIcon.setTintMode(android.graphics.PorterDuff.Mode.SRC_IN)
            ref.nativeIcon.setTint(ink)
            ref.iconView.invalidate()
        } else {
            ref.iconDr.iconTint = ink
            ref.iconDr.invalidateSelf()
        }
    }

    fun hitsInteractivePoint(rawX: Float, rawY: Float): Boolean {
        if (!isAttachedToWindow || visibility != View.VISIBLE || width <= 0 || height <= 0) return false
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + width && rawY >= loc[1] && rawY <= loc[1] + height
    }

    fun hitsHorizontalControl(rawX: Float, rawY: Float): Boolean {
        val sl = brightSlider ?: return false
        if (sl.visibility != View.VISIBLE || sl.width <= 0 || sl.height <= 0) return false
        val loc = IntArray(2)
        sl.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + sl.width && rawY >= loc[1] && rawY <= loc[1] + sl.height
    }
}
