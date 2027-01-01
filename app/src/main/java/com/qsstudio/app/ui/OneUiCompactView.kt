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

    private data class PillRef(
        val spec: String,
        val root: View,
        val glass: IosGlassDrawable,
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
        // Row 1 (68dp stadium pills) + gap (10dp) + Row 2 card (14 pad + 52 circles + 12 gap + 46 slider + 14 pad = 138dp)
        return px(68f) + px(10f) + px(138f)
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
        val pillH = sdp(68f)
        val pillR = pillH * 0.5f // True One UI stadium pill curve

        // ---- Row 1: Wi-Fi & Bluetooth 165 x 64 dp pills ----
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

        // ---- Row 2: Unified Frosted Card (4 Circular Toggles + 44dp Brightness Slider) ----
        val cardGlass = IosGlassDrawable(
            fillColor = OneUiSemanticColors.cardFill(dark),
            radiusPx = sdpF(30f),
            smoothing = 0.6f,
            tokens = tokens,
            density = density
        )
        val mainCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = cardGlass
            setPadding(sdp(14f), sdp(14f), sdp(14f), sdp(14f))
            applyIosShadow(this, 8f, 34)
        }

        // Resolve 4 quick toggle specs from user's QQS config or One UI default
        val qqsCustom = config.resolvedQqsLayout()
            .filter { !it.isWidget && it.id != "wifi" && it.id != "internet" && it.id != "bt" && it.id != "bluetooth" }
            .map { it.id }
        val fourSpecs = (qqsCustom + listOf("sound", "cell", "flashlight", "location"))
            .distinctBy { BentoItem.canonicalKey(it) }
            .take(4)

        val toggleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val circleSz = sdp(52f)
        val iconSz = sdp(23f)
        fourSpecs.forEach { spec ->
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

        // Brightness row: 44dp horizontal capsule slider + 32dp Auto-Brightness circle
        val slRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sl = VerticalSliderView(context, BentoIcon.BRIGHTNESS).apply {
            oneUiStyle = true
            oneUiDark = dark
            oneUiAccentColor = accent
            showOneUiPercent = false
            cornerRadiusPx = sdpF(22f)
            iconSizePx = sdpF(20f)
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
        slRow.addView(sl, LayoutParams(0, sdp(46f), 1f).apply { marginEnd = sdp(10f) })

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

        addView(mainCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = gap })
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
        val glass = IosGlassDrawable(
            fillColor = OneUiSemanticColors.cardFill(dark),
            radiusPx = radiusPx,
            smoothing = 0.6f,
            tokens = tokens,
            density = density
        )
        val badgeSz = sdp(46f)
        val badgeBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(OneUiSemanticColors.inactiveBadge(dark))
        }
        val iconDr = BentoIconDrawable.forContext(context, icon, OneUiSemanticColors.primaryText(dark))

        val pill = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass
            setPadding(sdp(11f), 0, sdp(10f), 0)
            applyIosShadow(this, 8f, 34)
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
            addView(ImageView(context).apply { setImageDrawable(iconDr) }, FrameLayout.LayoutParams(sdp(21f), sdp(21f), Gravity.CENTER))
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
        pill.addView(chev, LayoutParams(sdp(12f), sdp(12f)))

        pills.add(PillRef(spec, pill, glass, badge, badgeBg, iconDr, titleTv, subTv, chev))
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
        autoBtnBg?.setColor(if (autoOn) accent else OneUiSemanticColors.inactiveTileFill(dark))
        autoIconDr?.iconTint = if (autoOn) Color.WHITE else OneUiSemanticColors.primaryText(dark)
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
        ref.glass.fillColor = OneUiSemanticColors.cardFill(dark)
        ref.glass.invalidateSelf()
        val targetBadge = if (active) accent else OneUiSemanticColors.inactiveBadge(dark)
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
        ref.iconDr.iconTint = if (active) Color.WHITE else if (dark) Color.argb(150, 255, 255, 255) else Color.argb(165, 24, 28, 32)
        ref.iconDr.invalidateSelf()
        ref.titleTv.text = st.label
        ref.titleTv.setTextColor(
            if (active) OneUiSemanticColors.primaryText(dark)
            else if (dark) Color.argb(195, 255, 255, 255) else Color.argb(195, 24, 28, 32)
        )
        ref.subTv.text = st.subtitle.ifBlank { if (active) "On" else "Off" }
        ref.chevron.visibility = if (active) View.VISIBLE else View.INVISIBLE
    }

    private fun applyCircle(ref: CircleRef, dark: Boolean, accent: Int, animate: Boolean) {
        if (ref.spec.equals("sound", true)) {
            val rm = bridge.getRingerModeIndex()
            val active = rm != 0
            val icon = when (rm) {
                0 -> BentoIcon.SILENT
                1 -> BentoIcon.VIBRATE
                else -> BentoIcon.SOUND
            }
            val targetBg = if (active) accent else OneUiSemanticColors.inactiveTileFill(dark)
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
            val ink = if (active) Color.WHITE else OneUiSemanticColors.primaryText(dark)
            if (ref.lastRingerMode != rm) {
                ref.lastRingerMode = rm
                ref.iconView.setImageDrawable(BentoIconDrawable.forContext(context, icon, ink))
            }
            return
        }
        val st = bridge.readTileState(ref.spec)
        val active = st.active
        val onColor = OneUiSemanticColors.activeCircleColor(ref.spec, accent)
        val targetBg = if (active) onColor else OneUiSemanticColors.inactiveTileFill(dark)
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
        val ink = if (active) Color.WHITE else OneUiSemanticColors.primaryText(dark)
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
