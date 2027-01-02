package com.qsstudio.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.qsstudio.app.config.BentoItem
import com.qsstudio.app.config.OneUiSemanticColors
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.config.ThemePresets
import com.qsstudio.app.hook.MediaUiState
import com.qsstudio.app.hook.SystemUiBridge
import com.qsstudio.app.hook.TileUiState
import kotlin.math.roundToInt

/**
 * Samsung One UI 9.0 / 9.5 & Classic Compact Quick Panel (1-Swipe Together Mode):
 * - User-customizable 6-circle quick strip (Floating 9.0 circles or 9.5 Glass Pill Tray)
 * - Slim 46dp spring Brightness capsule + configurable companion (Auto-Brightness, Dark Mode, or Hidden)
 * - Optional Device control & live-aware Media output glass pills
 * - Signature centered 36x3.5dp pull-down grabber pill above notifications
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

    private fun oneUiOpticalMode(): Int =
        OneUiSemanticColors.opticalMode(config.oneUiLayoutStyle, config.oneUiSurfaceMode)

    private fun makeOneUiCardBg(fill: Int, radiusPx: Float, dark: Boolean): OneUiGlassDrawable =
        OneUiGlassDrawable(
            fillColor = fill,
            radiusPx = radiusPx,
            density = density,
            isDark = dark,
            opticalMode = oneUiOpticalMode(),
            isCircle = false
        )

    private fun makeOneUiCircleBg(fill: Int, dark: Boolean): OneUiGlassDrawable =
        OneUiGlassDrawable(
            fillColor = fill,
            radiusPx = 999f,
            density = density,
            isDark = dark,
            opticalMode = oneUiOpticalMode(),
            isCircle = true
        )

    private fun applyOneUiShadow(view: View, dark: Boolean) {
        applyIosShadow(
            view,
            OneUiSemanticColors.shadowElevationDp(config.oneUiLayoutStyle, config.oneUiSurfaceMode, isCompact = true),
            OneUiSemanticColors.shadowAlpha(dark, config.oneUiLayoutStyle, config.oneUiSurfaceMode)
        )
    }

    private fun setSurfaceFill(bg: Drawable, color: Int) {
        when (bg) {
            is OneUiGlassDrawable -> bg.setFillColor(color)
            is GradientDrawable -> bg.setColor(color)
        }
    }

    private fun setSurfaceStroke(bg: Drawable, widthPx: Int, color: Int) {
        when (bg) {
            is OneUiGlassDrawable -> bg.setAccentRing(widthPx.toFloat(), color)
            is GradientDrawable -> bg.setStroke(widthPx, color)
        }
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
        val cardBg: OneUiGlassDrawable,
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
        val standalone: Boolean,
        val circle: View,
        val circleBg: Drawable,
        val iconView: ImageView,
        val iconDr: BentoIconDrawable,
        val nativeIcon: Drawable?,
        var curBgColor: Int = Color.TRANSPARENT,
        var bgAnim: ValueAnimator? = null,
        var initialized: Boolean = false,
        var lastRingerMode: Int = -1
    )

    private val pills = mutableListOf<PillRef>()
    private val circles = mutableListOf<CircleRef>()
    private var brightSlider: VerticalSliderView? = null
    private var autoBtnBg: Drawable? = null
    private var autoIconDr: BentoIconDrawable? = null
    private var autoBtnStandalone: Boolean = false

    // Live Media output pill refs (One UI 9 / 9.5 Compact)
    private var mediaPillBg: OneUiGlassDrawable? = null
    private var mediaPillDot: View? = null
    private var mediaPillDotBg: GradientDrawable? = null
    private var mediaPillIconDr: BentoIconDrawable? = null
    private var mediaPillTitleTv: TextView? = null
    private var lastMediaArtGen: Int = 0
    private var cachedMediaVibrant: Int = Color.TRANSPARENT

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
        val s = (effW / density / 390f).coerceIn(0.80f, 1.24f)
        fun px(v: Float) = (v * density * s).roundToInt()
        val handleH = px(9f) + px(3.5f) + px(2f)
        if (config.oneUiCompactStyle == 1) {
            val circleH = if (config.oneUiCompactGlassTray) px(56f) else px(48f)
            val brightH = if (config.oneUiCompactShowBrightness) px(11f) + px(46f) else 0
            val pillsH = if (config.oneUiCompactShowUtility) px(10f) + px(44f) else 0
            return px(4f) + circleH + brightH + pillsH + handleH
        }
        val connH = if (config.oneUiCompactShowConn) px(64f) + px(10f) else 0
        val circleH = if (config.oneUiCompactToggleCount >= 6) px(46f) else px(50f)
        val brightH = if (config.oneUiCompactShowBrightness) px(12f) + px(46f) else 0
        val mainCardH = px(14f) + circleH + brightH + px(14f)
        return connH + mainCardH + handleH
    }

    private fun resolveOneUi9TopSpecs(): List<String> {
        val decoded = config.resolvedQqsLayout()
        val isExplicitOneUi9 = decoded.any { it.style?.customLabel == "oneui9" }
        val raw = decoded
            .filter { !it.isWidget }
            .map { it.id }
            .distinctBy { BentoItem.canonicalKey(it) }
        return if (isExplicitOneUi9 && raw.isNotEmpty()) {
            raw.take(6)
        } else {
            (raw + listOf("wifi", "bt", "sound", "cell", "flashlight", "location"))
                .distinctBy { BentoItem.canonicalKey(it) }
                .take(6)
        }
    }

    private fun addBottomGrabberHandle(dark: Boolean) {
        val handle = View(context).apply {
            background = GradientDrawable().apply {
                setColor(if (dark) Color.argb(96, 255, 255, 255) else Color.argb(72, 24, 28, 36))
                cornerRadius = 999f
            }
        }
        addView(handle, LayoutParams(sdp(36f), sdp(3.5f).coerceAtLeast(3)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = sdp(9f)
            bottomMargin = sdp(2f)
        })
    }

    private fun buildCompactCircleTile(
        spec: String,
        circleSz: Int,
        iconSz: Int,
        standalone: Boolean,
        dark: Boolean,
        accent: Int
    ): View {
        val cBg: Drawable = if (standalone) {
            makeOneUiCircleBg(
                OneUiSemanticColors.standaloneCircleFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle),
                dark
            )
        } else {
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(OneUiSemanticColors.inactiveTileFill(dark))
            }
        }
        val iconDr = BentoIconDrawable.forContext(context, iconForSpec(spec), OneUiSemanticColors.primaryText(dark))
        val nativeIcon = if (spec.startsWith("custom(", true)) bridge.readCustomTileIcon(spec) else null
        val iv = ImageView(context).apply { setImageDrawable(nativeIcon ?: iconDr) }
        val circle = FrameLayout(context).apply {
            background = cBg
            if (standalone) applyOneUiShadow(this, dark)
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
                when {
                    spec.equals("sound", true) -> {
                        OneUiExpandedOverlay.showVolumeMixer(
                            context, bridge, this, dark, accent,
                            config.sliderHaptics, config.oneUiLayoutStyle,
                            config.oneUiSurfaceMode, config.oneUiActiveStyle
                        ) { refreshAll() }
                    }
                    spec.equals("flashlight", true) || spec.equals("torch", true) -> {
                        bridge.openTorchDialog(this)
                    }
                    spec.equals("wifi", true) || spec.equals("bt", true) || spec.equals("cell", true) -> {
                        bridge.openTileDialog(spec)
                    }
                    else -> bridge.openTileSettings(spec)
                }
                true
            }
        }
        circles.add(CircleRef(spec, standalone, circle, cBg, iv, iconDr, nativeIcon))
        return circle
    }

    private fun buildBrightnessCompanionButton(
        sizePx: Int,
        standalone: Boolean,
        dark: Boolean,
        accent: Int
    ): View? = when (config.oneUiCompactBrightCompanion) {
        2 -> null // Hidden -> full-width Brightness bar
        1 -> buildCompactCircleTile(
            spec = "dark",
            circleSz = sizePx,
            iconSz = sdp(if (standalone) 20f else 18f),
            standalone = standalone,
            dark = dark,
            accent = accent
        )
        else -> {
            val aBg: Drawable = if (standalone) {
                makeOneUiCircleBg(
                    OneUiSemanticColors.standaloneCircleFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle),
                    dark
                )
            } else {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(OneUiSemanticColors.inactiveTileFill(dark))
                }
            }
            val aIcon = BentoIconDrawable.forContext(context, BentoIcon.AUTO_BRIGHTNESS, OneUiSemanticColors.primaryText(dark))
            autoBtnBg = aBg
            autoIconDr = aIcon
            autoBtnStandalone = standalone
            FrameLayout(context).apply {
                background = aBg
                if (standalone) applyOneUiShadow(this, dark)
                val icSz = sdp(if (standalone) 20f else 18f)
                addView(ImageView(context).apply { setImageDrawable(aIcon) }, FrameLayout.LayoutParams(icSz, icSz, Gravity.CENTER))
                attachOneUiPress(this)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    bridge.toggleAutoBrightness()
                    post { refreshAutoAndSlider() }
                    postDelayed({ refreshAutoAndSlider() }, 180L)
                }
                setOnLongClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                    OneUiExpandedOverlay.showBrightnessMenu(
                        context, bridge, this, dark, accent,
                        config.sliderHaptics, config.oneUiLayoutStyle,
                        config.oneUiSurfaceMode, config.oneUiActiveStyle
                    ) { refreshAll() }
                    true
                }
            }
        }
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
        autoBtnBg = null
        autoIconDr = null
        autoBtnStandalone = false
        mediaPillBg = null
        mediaPillDot = null
        mediaPillDotBg = null
        mediaPillIconDr = null
        mediaPillTitleTv = null
        lastMediaArtGen = 0
        cachedMediaVibrant = Color.TRANSPARENT

        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        val tokens = ThemePresets.OneUi85

        val screenDp = availableWidthPx / density
        scaleFactor = (screenDp / 390f).coerceIn(0.80f, 1.24f)

        val gap = sdp(10f)
        val cardR = sdpF(config.oneUiCardRadius.coerceIn(18, 36).toFloat())

        // ---- ONE UI 9 / 9.5 COMPACT STYLE ----
        if (config.oneUiCompactStyle == 1) {
            val specs = resolveOneUi9TopSpecs()
            val useTray = config.oneUiCompactGlassTray
            val trayPadH = if (useTray) sdp(7f) else 0
            val trayPadV = if (useTray) sdp(6f) else 0
            val usableToggleW = (availableWidthPx - trayPadH * 2).coerceAtLeast(sdp(180f))
            val minGapPx = sdp(if (useTray) 5f else 6f)
            val baseCircle = sdp(if (useTray) 44f else 48f)
            val maxFitCircle = if (specs.size > 1) {
                ((usableToggleW - minGapPx * (specs.size - 1)) / specs.size).coerceAtLeast(sdp(34f))
            } else baseCircle
            val circleSz = minOf(baseCircle, maxFitCircle)
            val iconSz = (circleSz * 0.44f).roundToInt().coerceIn(sdp(18f), sdp(23f))

            val toggleRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
                if (useTray) {
                    val trayH = circleSz + trayPadV * 2
                    background = makeOneUiCardBg(
                        OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle),
                        trayH * 0.5f,
                        dark
                    )
                    applyOneUiShadow(this, dark)
                    setPadding(trayPadH, trayPadV, trayPadH, trayPadV)
                } else {
                    setPadding(0, sdp(4f), 0, 0)
                }
            }

            specs.forEachIndexed { idx, spec ->
                val circle = buildCompactCircleTile(
                    spec = spec,
                    circleSz = circleSz,
                    iconSz = iconSz,
                    standalone = !useTray,
                    dark = dark,
                    accent = accent
                )
                toggleRow.addView(circle, LayoutParams(circleSz, circleSz))
                if (idx < specs.lastIndex) {
                    toggleRow.addView(View(context), LayoutParams(0, 1, 1f))
                }
            }
            addView(toggleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                if (useTray) topMargin = sdp(4f)
            })

            if (config.oneUiCompactShowBrightness) {
                val slH = sdp(46f)
                val slRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    clipChildren = false
                    clipToPadding = false
                }
                val companionBtn = buildBrightnessCompanionButton(slH, standalone = true, dark = dark, accent = accent)
                val sl = VerticalSliderView(context, BentoIcon.BRIGHTNESS).apply {
                    oneUiStyle = true
                    oneUiOpticalMode = oneUiOpticalMode()
                    oneUiDark = dark
                    oneUiAccentColor = accent
                    oneUiUseAccentFill = config.oneUiAccentSliders
                    showOneUiPercent = config.oneUiShowSliderPercent
                    cornerRadiusPx = slH * 0.5f
                    iconSizePx = sdpF(20f)
                    hapticsEnabled = config.sliderHaptics
                    accidentalTouchGuard = config.accidentalTouchGuard
                    applyOneUiShadow(this, dark)
                    progress = bridge.getBrightnessProgress()
                    onProgressChange = { p, fromUser ->
                        if (fromUser) bridge.setBrightnessProgress(p, forceWrite = false)
                    }
                    onProgressCommit = { p ->
                        bridge.setBrightnessProgress(p, forceWrite = true)
                    }
                    onIconTap = {
                        bridge.toggleAutoBrightness()
                        post { refreshAutoAndSlider() }
                        postDelayed({ refreshAutoAndSlider() }, 180L)
                    }
                    onOneUiLongPress = {
                        OneUiExpandedOverlay.showBrightnessMenu(
                            context, bridge, this, dark, accent,
                            config.sliderHaptics, config.oneUiLayoutStyle,
                            config.oneUiSurfaceMode, config.oneUiActiveStyle
                        ) { refreshAll() }
                    }
                }
                brightSlider = sl
                slRow.addView(sl, LayoutParams(0, slH, 1f).apply {
                    if (companionBtn != null) marginEnd = gap
                })
                if (companionBtn != null) {
                    slRow.addView(companionBtn, LayoutParams(slH, slH))
                }
                addView(slRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(11f) })
            }

            if (config.oneUiCompactShowUtility) {
                val pillH = sdp(44f)
                val utilRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    clipChildren = false
                    clipToPadding = false
                }
                val leftSpec = config.oneUiUtilLeftSpec
                val leftLabel = when (leftSpec.lowercase()) {
                    "controls" -> "Device control"
                    "cast" -> "Smart View"
                    "dnd" -> "Modes"
                    "quickshare" -> "Quick Share"
                    "wallet" -> "Wallet"
                    "qr_code_scanner" -> "QR Scanner"
                    "screenrecord" -> "Screen Record"
                    "settings" -> "Settings"
                    else -> BentoItem.friendlyName(leftSpec)
                }
                val leftIcon = if (leftSpec.equals("settings", true)) BentoIcon.SETTINGS else iconForSpec(leftSpec)

                val leftPill = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(sdp(12f), 0, sdp(12f), 0)
                    background = makeOneUiCardBg(
                        OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle),
                        pillH * 0.5f,
                        dark
                    )
                    applyOneUiShadow(this, dark)
                    addView(
                        ImageView(context).apply {
                            setImageDrawable(BentoIconDrawable.forContext(context, leftIcon, OneUiSemanticColors.primaryText(dark)))
                        },
                        LayoutParams(sdp(17f), sdp(17f)).apply { marginEnd = sdp(7f) }
                    )
                    addView(TextView(context).apply {
                        text = leftLabel
                        setTextColor(OneUiSemanticColors.primaryText(dark))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        gravity = Gravity.CENTER_VERTICAL
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                    })
                    attachOneUiPress(this)
                    setOnClickListener {
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                        when (leftSpec.lowercase()) {
                            "settings" -> bridge.openSettings()
                            "quickshare" -> bridge.openQuickShare()
                            "dnd" -> bridge.openTileDialog("dnd")
                            else -> bridge.clickTile(leftSpec)
                        }
                    }
                    setOnLongClickListener {
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                        if (leftSpec.equals("settings", true)) bridge.openCustomizerApp()
                        else bridge.openTileSettings(leftSpec)
                        true
                    }
                }

                val mBg = makeOneUiCardBg(
                    OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle),
                    pillH * 0.5f,
                    dark
                )
                val mIconDr = BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, OneUiSemanticColors.primaryText(dark))
                val mDotBg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accent)
                }
                val mDot = View(context).apply {
                    background = mDotBg
                    visibility = View.GONE
                }
                val mTitleTv = TextView(context).apply {
                    text = "Media output"
                    setTextColor(OneUiSemanticColors.primaryText(dark))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    gravity = Gravity.CENTER_VERTICAL
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                }
                mediaPillBg = mBg
                mediaPillDot = mDot
                mediaPillDotBg = mDotBg
                mediaPillIconDr = mIconDr
                mediaPillTitleTv = mTitleTv

                val rightPill = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(sdp(12f), 0, sdp(12f), 0)
                    background = mBg
                    applyOneUiShadow(this, dark)
                    addView(
                        ImageView(context).apply { setImageDrawable(mIconDr) },
                        LayoutParams(sdp(17f), sdp(17f)).apply { marginEnd = sdp(7f) }
                    )
                    addView(mTitleTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        weight = 0f
                    })
                    addView(mDot, LayoutParams(sdp(6.5f), sdp(6.5f)).apply { marginStart = sdp(6f) })
                    attachOneUiPress(this)
                    setOnClickListener {
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                        bridge.openMediaOutput()
                    }
                    setOnLongClickListener {
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                        OneUiExpandedOverlay.showMedia(
                            context = context,
                            bridge = bridge,
                            anchorView = this,
                            isDark = dark,
                            accentColor = accent,
                            useAccentSliders = config.oneUiAccentSliders,
                            trimLetterbox = config.mediaTrimLetterbox,
                            hapticsEnabled = config.sliderHaptics,
                            layoutStyle = config.oneUiLayoutStyle,
                            surfaceMode = config.oneUiSurfaceMode,
                            activeStyle = config.oneUiActiveStyle,
                            onChanged = { refreshAll() }
                        )
                        true
                    }
                }

                utilRow.addView(leftPill, LayoutParams(0, pillH, 1f).apply { marginEnd = gap / 2 })
                utilRow.addView(rightPill, LayoutParams(0, pillH, 1f).apply { marginStart = gap / 2 })
                addView(utilRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(10f) })
            }

            addBottomGrabberHandle(dark)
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
            background = makeOneUiCardBg(
                OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle),
                cardR,
                dark
            )
            setPadding(sdp(12f), sdp(14f), sdp(12f), sdp(14f))
            applyOneUiShadow(this, dark)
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
            val circle = buildCompactCircleTile(spec, circleSz, iconSz, standalone = false, dark = dark, accent = accent)
            slot.addView(circle, FrameLayout.LayoutParams(circleSz, circleSz, Gravity.CENTER))
            toggleRow.addView(slot, LayoutParams(0, circleSz, 1f))
        }
        mainCard.addView(toggleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        if (config.oneUiCompactShowBrightness) {
            val slH = sdp(46f)
            val slRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val compSz = sdp(44f)
            val companionBtn = buildBrightnessCompanionButton(compSz, standalone = false, dark = dark, accent = accent)
            val sl = VerticalSliderView(context, BentoIcon.BRIGHTNESS).apply {
                oneUiStyle = true
                oneUiOpticalMode = oneUiOpticalMode()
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
                onIconTap = {
                    bridge.toggleAutoBrightness()
                    post { refreshAutoAndSlider() }
                    postDelayed({ refreshAutoAndSlider() }, 180L)
                }
                onOneUiLongPress = {
                    OneUiExpandedOverlay.showBrightnessMenu(
                        context = context,
                        bridge = bridge,
                        anchorView = this,
                        isDark = dark,
                        accentColor = accent,
                        hapticsEnabled = config.sliderHaptics,
                        layoutStyle = config.oneUiLayoutStyle,
                        surfaceMode = config.oneUiSurfaceMode,
                        activeStyle = config.oneUiActiveStyle,
                        onChanged = { refreshAll() }
                    )
                }
            }
            brightSlider = sl
            slRow.addView(sl, LayoutParams(0, slH, 1f).apply {
                if (companionBtn != null) marginEnd = sdp(10f)
            })
            if (companionBtn != null) {
                slRow.addView(companionBtn, LayoutParams(compSz, compSz))
            }
            mainCard.addView(slRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(12f) })
        }

        addView(mainCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            if (config.oneUiCompactShowConn) topMargin = gap
        })
        addBottomGrabberHandle(dark)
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
        val cardBg = makeOneUiCardBg(
            OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle),
            radiusPx,
            dark
        )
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
            applyOneUiShadow(this, dark)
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
        BentoMotion.attachOneUiSpringPress(v)
    }

    fun refreshAll() {
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        pills.forEach { applyPill(it, bridge.readTileState(it.spec), dark, accent, animate = false) }
        circles.forEach { applyCircle(it, dark, accent, animate = false) }
        refreshAutoAndSlider()
        applyMediaState(bridge.readMediaState())
    }

    fun applyMediaState(m: MediaUiState) {
        val tv = mediaPillTitleTv ?: return
        val bg = mediaPillBg ?: return
        val dot = mediaPillDot ?: return
        val dotBg = mediaPillDotBg ?: return
        val ic = mediaPillIconDr ?: return

        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val baseFill = OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle)
        val hasTrack = !m.title.isNullOrBlank()
        val playing = hasTrack && m.playing

        val art = m.art
        val gen = if (art != null && !art.isRecycled) runCatching { art.generationId }.getOrDefault(System.identityHashCode(art)) else 0
        if (gen != lastMediaArtGen) {
            lastMediaArtGen = gen
            cachedMediaVibrant = if (art != null && !art.isRecycled) {
                MediaArtUtils.process(art, config.mediaTrimLetterbox, baseFill).vibrantColor
            } else {
                Color.TRANSPARENT
            }
        }
        val liveAccent = if (cachedMediaVibrant != Color.TRANSPARENT) cachedMediaVibrant else pal.accent

        when {
            playing -> {
                bg.setFillColor(blendColor(baseFill, liveAccent, if (dark) 0.16f else 0.08f))
                dotBg.setColor(liveAccent)
                dot.alpha = 1f
                dot.visibility = View.VISIBLE
                ic.iconTint = liveAccent
                ic.invalidateSelf()
                tv.text = m.title
                tv.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            hasTrack -> {
                bg.setFillColor(baseFill)
                dotBg.setColor(liveAccent)
                dot.alpha = 0.50f
                dot.visibility = View.VISIBLE
                ic.iconTint = OneUiSemanticColors.primaryText(dark)
                ic.invalidateSelf()
                tv.text = "Media output"
                tv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            else -> {
                bg.setFillColor(baseFill)
                dot.visibility = View.GONE
                ic.iconTint = OneUiSemanticColors.primaryText(dark)
                ic.invalidateSelf()
                tv.text = "Media output"
                tv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        }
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
        val offBg = if (autoBtnStandalone) {
            OneUiSemanticColors.standaloneCircleFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle)
        } else {
            OneUiSemanticColors.inactiveTileFill(dark)
        }
        autoBtnBg?.let { bg ->
            setSurfaceFill(bg, if (autoOn) actVis.fill else offBg)
            val sw = if (autoOn && actVis.stroke != Color.TRANSPARENT) sdp(1.6f).coerceAtLeast(2) else 0
            setSurfaceStroke(bg, sw, if (autoOn) actVis.stroke else Color.TRANSPARENT)
        }
        autoIconDr?.iconTint = if (autoOn) actVis.icon else OneUiSemanticColors.primaryText(dark)
        autoIconDr?.invalidateSelf()
        brightSlider?.progress = bridge.getBrightnessProgress()
    }

    private fun animateColor(
        bg: Drawable,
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
            setSurfaceFill(bg, toCol)
            return
        }
        prevAnim?.cancel()
        val anim = ValueAnimator.ofArgb(fromCol, toCol).apply {
            duration = 190L
            interpolator = BentoMotion.emphasizedDecel
            addUpdateListener {
                val c = it.animatedValue as Int
                onColor(c)
                setSurfaceFill(bg, c)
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
        val baseCard = OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle)
        val actVis = OneUiSemanticColors.resolveActiveVisual(ref.spec, accent, config.oneUiActiveStyle, dark)
        ref.cardBg.setFillColor(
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
        val offFill = if (ref.standalone) {
            OneUiSemanticColors.standaloneCircleFill(dark, config.oneUiSurfaceMode, config.oneUiLayoutStyle)
        } else {
            OneUiSemanticColors.inactiveTileFill(dark)
        }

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
                setSurfaceStroke(ref.circleBg, sdp(1.8f).coerceAtLeast(2), actVis.stroke)
            } else {
                setSurfaceStroke(ref.circleBg, 0, Color.TRANSPARENT)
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
            setSurfaceStroke(ref.circleBg, sdp(1.8f).coerceAtLeast(2), actVis.stroke)
        } else {
            setSurfaceStroke(ref.circleBg, 0, Color.TRANSPARENT)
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
