package com.qsstudio.app.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.qsstudio.app.config.BentoItem
import com.qsstudio.app.config.OneUiSemanticColors
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.config.ThemePresets
import com.qsstudio.app.hook.MediaUiState
import com.qsstudio.app.hook.SystemUiBridge
import com.qsstudio.app.hook.TileUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pixel-accurate Samsung One UI 7 / 8.5 Modular Quick Panel (Phone 2 & Phone 3 in oneui_img.png):
 * - 390 dp base proportional scaling (24 dp outer side margins -> 342 dp active width, 12 dp card gutters)
 * - Header (342 x 48 dp): Live clock + date on left; 32 dp Power, Settings, Edit buttons on right
 * - Card 1 (342 x 64 dp): Wi-Fi & Bluetooth 165 x 64 dp pills (split-click badge toggle + body popup)
 * - Card 2 (342 x 230 dp, r=28 dp): Frosted 4x3 circular toggle grid (52 dp circles, 24 dp icons, 11 sp labels)
 *   with horizontal paging for >12 tiles & 3-way Sound/Vibrate/Mute cycling
 * - Card 3 (342 x 84 dp, r=24 dp): Compact horizontal Media Player (52 dp art + ambient tint, Media Output pill,
 *   inline Prev/Play/Next + draggable 3 dp timeline scrubber)
 * - Card 4 (342 x 124 dp, r=24 dp): Unified dual-slider card (44 dp Brightness + Auto toggle; 44 dp Volume + Mixer)
 * - Card 5 (342 x 48 dp): Device Control + Smart View horizontal pills
 * - Edit Mode (Phone 3): Reset | Edit Quick Panel | Done header, dashed #1A73E8 @ 40% card outlines,
 *   #FF3B30 '-' remove badges, up/down independent card reordering, and bottom AVAILABLE CONTROLS pool with #34C759 '+' badges
 */
class OneUiPanelView(
    context: Context,
    private val bridge: SystemUiBridge,
    private var config: QsConfig,
    private val onSaveConfig: (QsConfig, Boolean) -> Unit
) : FrameLayout(context) {

    companion object {
        const val CARD_CONNECTIVITY = "oneui:connectivity"
        const val CARD_TOGGLES = "oneui:toggles"
        const val CARD_MEDIA = "oneui:media"
        const val CARD_SLIDERS = "oneui:sliders"
        const val CARD_UTILITY = "oneui:utility"

        val ALL_CARDS = listOf(CARD_CONNECTIVITY, CARD_TOGGLES, CARD_MEDIA, CARD_SLIDERS, CARD_UTILITY)
        val DEFAULT_TOGGLES = listOf(
            "sound", "rotation", "flashlight", "location",
            "cell", "airplane", "battery", "night",
            "dark", "sync", "nfc", "screenrecord"
        )
    }

    private val density = context.resources.displayMetrics.density
    private var scaleFactor = 1f
    private fun sdp(v: Float): Int = (v * density * scaleFactor).roundToInt()
    private fun sdpF(v: Float): Float = v * density * scaleFactor

    var isEditing: Boolean = false
        private set
    var onEditModeChanged: ((Boolean) -> Unit)? = null

    private val editCardOrder = mutableListOf<String>()
    private val editToggles = mutableListOf<String>()

    private var clockTv: TextView? = null
    private var dateTv: TextView? = null
    private var togglesPager: QsHorizontalPager? = null
    private val toggleDotViews = mutableListOf<View>()

    private data class ConnPillHolder(
        val spec: String,
        val glass: IosGlassDrawable,
        val badgeBg: GradientDrawable,
        val iconDr: BentoIconDrawable,
        val titleTv: TextView,
        val subTv: TextView,
        val chevron: View
    )

    private data class ToggleHolder(
        val spec: String,
        val circleBg: GradientDrawable,
        val iconView: ImageView,
        val iconDr: BentoIconDrawable,
        val labelTv: TextView,
        val nativeIcon: android.graphics.drawable.Drawable?
    )

    private val connHolders = mutableListOf<ConnPillHolder>()
    private val toggleHolders = mutableListOf<ToggleHolder>()

    // Media card refs
    private var mediaCardGlass: IosGlassDrawable? = null
    private var mediaArtView: ImageView? = null
    private var mediaTitleTv: TextView? = null
    private var mediaArtistTv: TextView? = null
    private var mediaPlayIcon: ImageView? = null
    private var mediaScrubber: OneUiThinScrubber? = null
    private var mediaDurationMs: Long = 0L
    private var lastMediaArtGen: Int = 0
    private var lastMediaPlaying: Boolean = false

    // Sliders card refs
    private var brightSlider: VerticalSliderView? = null
    private var volSlider: VerticalSliderView? = null
    private var autoBtnBg: GradientDrawable? = null
    private var autoIconDr: BentoIconDrawable? = null

    private val scrollView = object : ScrollView(context) {
        private var startY = 0f
        private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = ev.y
                    if (isEditing || canScrollVertically(1) || canScrollVertically(-1) ||
                        brightSlider?.isUserDragging == true || volSlider?.isUserDragging == true
                    ) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isEditing || brightSlider?.isUserDragging == true || volSlider?.isUserDragging == true) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    } else {
                        val dy = ev.y - startY
                        if (abs(dy) > slop) {
                            val canMove = if (dy < 0) canScrollVertically(1) else canScrollVertically(-1)
                            parent?.requestDisallowInterceptTouchEvent(canMove)
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isEditing) parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            return super.dispatchTouchEvent(ev)
        }
    }.apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_ALWAYS
        isFillViewport = true
    }

    private val outerCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    private val headerSlot = FrameLayout(context)
    private val bodyCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    private var lastBuiltW = -1
    private var lastOrient = -1
    private var lastNight = -1
    private var externalTopClearancePx = -1

    fun setTopClearancePx(topPx: Int) {
        if (topPx <= 0 || topPx == externalTopClearancePx) return
        externalTopClearancePx = topPx
        if (outerCol.paddingTop != topPx) {
            outerCol.setPadding(0, topPx, 0, 0)
        }
    }

    init {
        clipChildren = false
        clipToPadding = false
        scrollView.addView(bodyCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerCol.addView(headerSlot, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerCol.addView(scrollView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(outerCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isEditing) {
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (isEditing) parent?.requestDisallowInterceptTouchEvent(true)
        return super.dispatchTouchEvent(ev)
    }

    fun updateConfig(newCfg: QsConfig, force: Boolean = false) {
        if (isEditing && !force) return
        config = newCfg
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) rebuild(w)
    }

    fun ensureBuilt() {
        val orient = resources.configuration.orientation
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (bodyCol.childCount == 0 || orient != lastOrient || night != lastNight) {
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            if (w > 0) rebuild(w)
        }
    }

    fun resetToMainPage() {
        if (isEditing) return
        togglesPager?.let { pg ->
            if (pg.childCount > 0 && pg.currentPage != 0) {
                pg.setCurrentPage(0, smooth = false)
                updateToggleDots(0)
            }
        }
        if (scrollView.scrollY != 0) scrollView.scrollTo(0, 0)
    }

    fun enterEditMode() {
        if (bridge.isDeviceLocked()) {
            bridge.runAfterUnlock("edit Quick Panel") { enterEditMode() }
            return
        }
        if (isEditing) return
        val (cards, toggles) = resolveCardsAndToggles()
        editCardOrder.clear()
        editCardOrder.addAll(cards)
        editToggles.clear()
        editToggles.addAll(toggles)
        isEditing = true
        onEditModeChanged?.invoke(true)
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) rebuild(w)
    }

    fun exitEditMode(save: Boolean) {
        if (!isEditing) return
        if (save) {
            val items = mutableListOf<BentoItem>()
            editCardOrder.forEach { cardId ->
                val rs = when (cardId) {
                    CARD_TOGGLES -> 3
                    CARD_SLIDERS -> 2
                    else -> 1
                }
                items.add(BentoItem(cardId, 4, rs))
            }
            editToggles.forEach { spec -> items.add(BentoItem(spec, 1, 1)) }
            val nextCfg = config.copy(qsLayoutJson = BentoItem.encodeList(items))
            config = nextCfg
            onSaveConfig(nextCfg, false)
        }
        isEditing = false
        onEditModeChanged?.invoke(false)
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) rebuild(w)
    }

    private fun resolveCardsAndToggles(): Pair<List<String>, List<String>> {
        val decoded = BentoItem.decodeList(config.qsLayoutJson)
        val explicitCards = decoded.map { it.id }.filter { it.startsWith("oneui:") }.distinct()
        val cards = if (explicitCards.isNotEmpty()) explicitCards else ALL_CARDS

        val explicitToggles = decoded
            .filter { !it.id.startsWith("oneui:") && !it.isWidget && it.id != "wifi" && it.id != "internet" && it.id != "bt" && it.id != "bluetooth" }
            .map { it.id }
            .distinctBy { BentoItem.canonicalKey(it) }
        val toggles = if (explicitToggles.isNotEmpty()) explicitToggles else DEFAULT_TOGGLES
        return cards to toggles
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != lastBuiltW) {
            rebuild(w)
        }
    }

    fun rebuild(totalWidthPx: Int) {
        if (totalWidthPx <= 0) return
        lastBuiltW = totalWidthPx
        lastOrient = resources.configuration.orientation
        lastNight = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK

        headerSlot.removeAllViews()
        bodyCol.removeAllViews()
        connHolders.clear()
        toggleHolders.clear()
        toggleDotViews.clear()
        togglesPager = null
        mediaCardGlass = null
        mediaArtView = null
        mediaTitleTv = null
        mediaArtistTv = null
        mediaPlayIcon = null
        mediaScrubber = null
        brightSlider = null
        volSlider = null
        lastMediaArtGen = 0

        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        val tokens = ThemePresets.OneUi85

        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val isSplitLand = isLand && config.landscapeSplitShade
        val dm = resources.displayMetrics
        val baseWidthDp = if (isLand && !isSplitLand) {
            (minOf(dm.widthPixels, dm.heightPixels) / density)
        } else {
            (totalWidthPx / density)
        }
        scaleFactor = (baseWidthDp / 390f).coerceIn(0.76f, 1.28f)

        val insetTop = runCatching {
            rootWindowInsets?.getInsets(
                android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()
            )?.top ?: 0
        }.getOrDefault(0)
        val insetBot = runCatching {
            rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
        }.getOrDefault(0)

        val fallbackTop = if (isSplitLand) sdp(10f) else maxOf(sdp(if (isLand) 18f else 104f), insetTop + sdp(56f))
        val padTop = if (externalTopClearancePx > 0) externalTopClearancePx else fallbackTop
        val padH = if (isSplitLand) sdp(12f) else sdp(if (isLand) 16f else 16f)
        val padBot = maxOf(sdp(if (isLand) 18f else 28f), insetBot + sdp(16f))
        val cardGap = sdp(12f)

        outerCol.setPadding(0, padTop, 0, 0)
        headerSlot.setPadding(padH, 0, padH, sdp(10f))
        bodyCol.setPadding(padH, 0, padH, padBot)

        // ---- 1) HEADER AREA (342 x 48 dp) ----
        if (isEditing) {
            headerSlot.addView(buildEditHeader(dark, accent), LayoutParams(LayoutParams.MATCH_PARENT, sdp(46f)))
        } else {
            headerSlot.addView(buildNormalHeader(dark), LayoutParams(LayoutParams.MATCH_PARENT, sdp(38f)))
        }

        // ---- 2) MODULAR CARDS ----
        val (cards, toggles) = if (isEditing) (editCardOrder.toList() to editToggles.toList()) else resolveCardsAndToggles()
        val cardViews = cards.mapIndexed { idx, cardId ->
            val raw = when (cardId) {
                CARD_CONNECTIVITY -> buildConnectivityCard(dark, accent, tokens)
                CARD_TOGGLES -> buildTogglesCard(toggles, dark, accent, tokens)
                CARD_MEDIA -> buildMediaCard(dark, accent, tokens)
                CARD_SLIDERS -> buildSlidersCard(dark, accent, tokens)
                CARD_UTILITY -> buildUtilityCard(dark, accent, tokens)
                else -> null
            }
            raw?.let { v ->
                if (isEditing) wrapEditableCard(cardId, idx, cards.size, v, dark, accent) else v
            }
        }.filterNotNull()

        if (isLand && !isSplitLand && !isEditing && cardViews.size >= 2) {
            // Dual-column landscape reflow (no stretched wide cards!)
            val splitRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val leftCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val rightCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            cardViews.forEachIndexed { i, v ->
                val target = if (i < 2) leftCol else rightCol
                target.addView(v, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    if (target.childCount > 0) topMargin = cardGap
                })
            }
            splitRow.addView(leftCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = cardGap / 2 })
            splitRow.addView(rightCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = cardGap / 2 })
            bodyCol.addView(splitRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            cardViews.forEachIndexed { i, v ->
                bodyCol.addView(v, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    if (i > 0) topMargin = cardGap
                })
            }
        }

        // ---- 3) EDIT MODE BOTTOM POOL ("AVAILABLE CONTROLS (Tap '+' to add)") ----
        if (isEditing) {
            bodyCol.addView(
                buildEditAvailablePool(dark, accent, tokens),
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(18f) }
            )
        }

        refreshAllStates()
    }

    // -------------------------------------------------------------------------
    // HEADER (Normal & Edit)
    // -------------------------------------------------------------------------
    private fun buildNormalHeader(dark: Boolean): View {
        val primary = OneUiSemanticColors.primaryText(dark)
        val secondary = OneUiSemanticColors.secondaryText(dark)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        if (config.showHeaderDate) {
            val clockCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val cTv = TextView(context).apply {
                text = formatTimeNow()
                setTextColor(primary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                includeFontPadding = false
            }
            val dTv = TextView(context).apply {
                text = formatDateNow()
                setTextColor(secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                includeFontPadding = false
                setPadding(0, sdp(2f), 0, 0)
            }
            clockTv = cTv
            dateTv = dTv
            clockCol.addView(cTv)
            clockCol.addView(dTv)
            row.addView(clockCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        } else {
            clockTv = null
            dateTv = null
            row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        }

        val btnSz = sdp(36f)
        val gap = sdp(6f)
        val iconCol = Color.argb(235, Color.red(primary), Color.green(primary), Color.blue(primary))
        // Real Samsung One UI 7 / 8.5 header order: Edit (Pencil) · Power · Settings (clean borderless icons)
        val edtBtn = makeHeaderIconBtn(2, iconCol, dark) { enterEditMode() }
        val pwrBtn = makeHeaderIconBtn(0, iconCol, dark) { bridge.openPowerMenu() }
        val setBtn = makeHeaderIconBtn(1, iconCol, dark) { bridge.openSettings() }.apply {
            setOnLongClickListener { bridge.openCustomizerApp(); true }
        }
        row.addView(edtBtn, LinearLayout.LayoutParams(btnSz, btnSz).apply { marginEnd = gap })
        row.addView(pwrBtn, LinearLayout.LayoutParams(btnSz, btnSz).apply { marginEnd = gap })
        row.addView(setBtn, LinearLayout.LayoutParams(btnSz, btnSz))
        return row
    }

    private fun buildEditHeader(dark: Boolean, accent: Int): View {
        val primary = OneUiSemanticColors.primaryText(dark)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val resetTv = TextView(context).apply {
            text = "Reset"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(sdp(6f), sdp(8f), sdp(10f), sdp(8f))
            setOnClickListener {
                editCardOrder.clear()
                editCardOrder.addAll(ALL_CARDS)
                editToggles.clear()
                editToggles.addAll(DEFAULT_TOGGLES)
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                val w = if (width > 0) width else resources.displayMetrics.widthPixels
                if (w > 0) rebuild(w)
            }
        }
        val titleTv = TextView(context).apply {
            text = "Edit Quick Panel"
            setTextColor(primary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val doneTv = TextView(context).apply {
            text = "Done"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(sdp(10f), sdp(8f), sdp(6f), sdp(8f))
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                exitEditMode(save = true)
            }
        }
        row.addView(resetTv)
        row.addView(titleTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(doneTv)
        return row
    }

    private fun makeHeaderIconBtn(kind: Int, color: Int, dark: Boolean, onClick: () -> Unit): View {
        val rippleCol = if (dark) Color.argb(46, 255, 255, 255) else Color.argb(32, 24, 28, 36)
        val mask = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
        val box = FrameLayout(context).apply {
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(rippleCol),
                null,
                mask
            )
            attachPress(this)
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                onClick()
            }
        }
        val glyph: View = if (kind == 0) {
            object : View(context) {
                private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    style = Paint.Style.STROKE
                    strokeWidth = 1.9f * density
                    strokeCap = Paint.Cap.ROUND
                }
                private val r = RectF()
                override fun onDraw(canvas: Canvas) {
                    val cx = width * 0.5f
                    val cy = height * 0.5f
                    val rad = minOf(width, height) * 0.35f
                    r.set(cx - rad, cy - rad + rad * 0.1f, cx + rad, cy + rad + rad * 0.1f)
                    canvas.drawArc(r, -55f, 290f, false, p)
                    canvas.drawLine(cx, cy - rad * 1.15f, cx, cy - rad * 0.08f, p)
                }
            }
        } else {
            ImageView(context).apply {
                val ic = if (kind == 1) BentoIcon.SETTINGS else BentoIcon.EDIT
                setImageDrawable(BentoIconDrawable.forContext(context, ic, color))
            }
        }
        box.addView(glyph, LayoutParams(sdp(19f), sdp(19f), Gravity.CENTER))
        return box
    }

    // -------------------------------------------------------------------------
    // CARD 1 — CONNECTIVITY CARD (342 x 64 dp: Wi-Fi & Bluetooth)
    // -------------------------------------------------------------------------
    private fun buildConnectivityCard(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val gap = sdp(10f)
        val h = sdp(68f)
        val r = h * 0.5f
        row.addView(makeConnPill("wifi", "Wi-Fi", BentoIcon.WIFI, r, dark, accent, tokens), LinearLayout.LayoutParams(0, h, 1f).apply { marginEnd = gap / 2 })
        row.addView(makeConnPill("bt", "Bluetooth", BentoIcon.BLUETOOTH, r, dark, accent, tokens), LinearLayout.LayoutParams(0, h, 1f).apply { marginStart = gap / 2 })
        return row
    }

    private fun makeConnPill(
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
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass
            setPadding(sdp(11f), 0, sdp(10f), 0)
            applyIosShadow(this, 8f, 34)
            if (!isEditing) {
                attachPress(this)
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
        }
        val badge = FrameLayout(context).apply {
            background = badgeBg
            addView(ImageView(context).apply { setImageDrawable(iconDr) }, LayoutParams(sdp(22f), sdp(22f), Gravity.CENTER))
            if (!isEditing) {
                attachPress(this)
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
        }
        pill.addView(badge, LinearLayout.LayoutParams(badgeSz, badgeSz))

        val txtCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sdp(10f), 0, sdp(2f), 0)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, sdp(2f), 0, 0)
        }
        txtCol.addView(titleTv)
        txtCol.addView(subTv)
        pill.addView(txtCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val chev = makeChevron(OneUiSemanticColors.secondaryText(dark))
        pill.addView(chev, LinearLayout.LayoutParams(sdp(12f), sdp(12f)))

        connHolders.add(ConnPillHolder(spec, glass, badgeBg, iconDr, titleTv, subTv, chev))
        return pill
    }

    // -------------------------------------------------------------------------
    // CARD 2 — MAIN QUICK TOGGLES CARD (342 x 230 dp, r=28 dp, 4x3 Circular Grid)
    // -------------------------------------------------------------------------
    private fun buildTogglesCard(
        specs: List<String>,
        dark: Boolean,
        accent: Int,
        tokens: com.qsstudio.app.config.ThemeTokens
    ): View {
        val cardGlass = IosGlassDrawable(
            fillColor = OneUiSemanticColors.cardFill(dark),
            radiusPx = sdpF(30f),
            smoothing = 0.6f,
            tokens = tokens,
            density = density
        )
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardGlass
            setPadding(sdp(10f), sdp(14f), sdp(10f), sdp(12f))
            applyIosShadow(this, 8f, 34)
        }

        val perPage = 12
        val chunks = if (specs.isEmpty()) listOf(emptyList()) else specs.chunked(perPage)
        val usePager = chunks.size > 1 && !isEditing

        fun buildGridChunk(chunk: List<String>): LinearLayout {
            val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val circleSz = sdp(52f)
            val iconSz = sdp(24f)
            val rows = if (isEditing) ((chunk.size + 3) / 4).coerceAtLeast(1) else 3
            for (r in 0 until rows) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    clipChildren = false
                    clipToPadding = false
                }
                for (c in 0 until 4) {
                    val idx = r * 4 + c
                    val spec = chunk.getOrNull(idx)
                    val cell = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        clipChildren = false
                        clipToPadding = false
                        setPadding(sdp(2f), sdp(2f), sdp(2f), sdp(2f))
                    }
                    if (spec != null) {
                        val iconWrap = FrameLayout(context).apply {
                            clipChildren = false
                            clipToPadding = false
                        }
                        val cBg = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(OneUiSemanticColors.inactiveTileFill(dark))
                        }
                        val iconDr = BentoIconDrawable.forContext(context, iconForSpec(spec), OneUiSemanticColors.primaryText(dark))
                        val nativeIcon = if (spec.startsWith("custom(", true)) bridge.readCustomTileIcon(spec) else null
                        val iv = ImageView(context).apply { setImageDrawable(nativeIcon ?: iconDr) }
                        val circle = FrameLayout(context).apply {
                            background = cBg
                            addView(iv, LayoutParams(iconSz, iconSz, Gravity.CENTER))
                        }
                        iconWrap.addView(circle, LayoutParams(circleSz, circleSz, Gravity.CENTER))

                        if (isEditing) {
                            val rm = TextView(context).apply {
                                text = "−"
                                setTextColor(Color.WHITE)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                typeface = Typeface.DEFAULT_BOLD
                                gravity = Gravity.CENTER
                                includeFontPadding = false
                                background = GradientDrawable().apply {
                                    shape = GradientDrawable.OVAL
                                    setColor(OneUiSemanticColors.REMOVE_RED)
                                }
                                setOnClickListener {
                                    editToggles.remove(spec)
                                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                                    val w = if (width > 0) width else resources.displayMetrics.widthPixels
                                    if (w > 0) rebuild(w)
                                }
                            }
                            iconWrap.addView(rm, LayoutParams(sdp(18f), sdp(18f), Gravity.TOP or Gravity.START))
                        } else {
                            attachPress(cell)
                            cell.setOnClickListener {
                                if (config.sliderHaptics) BentoMotion.performHaptic(cell, BentoMotion.HapticKind.TOGGLE_ON)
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
                            cell.setOnLongClickListener {
                                if (config.sliderHaptics) BentoMotion.performHaptic(cell, BentoMotion.HapticKind.LONG_PRESS)
                                bridge.openTileSettings(spec)
                                true
                            }
                        }

                        val lbl = TextView(context).apply {
                            text = if (spec.equals("sound", true)) "Sound" else BentoItem.friendlyName(spec)
                            setTextColor(OneUiSemanticColors.primaryText(dark))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            gravity = Gravity.CENTER
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            includeFontPadding = false
                            setPadding(sdp(2f), sdp(6f), sdp(2f), 0)
                        }
                        cell.addView(iconWrap, LinearLayout.LayoutParams(sdp(58f), sdp(54f)))
                        cell.addView(lbl, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                        toggleHolders.add(ToggleHolder(spec, cBg, iv, iconDr, lbl, nativeIcon))
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                }
                grid.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    if (r > 0) topMargin = sdp(10f)
                })
            }
            return grid
        }

        if (usePager) {
            val pager = QsHorizontalPager(context).apply {
                onPageChanged = { pg -> updateToggleDots(pg) }
            }
            val pageViews = chunks.map { buildGridChunk(it) }
            pager.setPages(pageViews, 0)
            togglesPager = pager
            card.addView(pager, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val dots = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, sdp(8f), 0, 0)
            }
            chunks.indices.forEach { i ->
                val d = View(context).apply {
                    setOnClickListener { pager.setCurrentPage(i, smooth = true) }
                }
                toggleDotViews.add(d)
                dots.addView(d, LinearLayout.LayoutParams(sdp(6f), sdp(6f)).apply { if (i > 0) marginStart = sdp(6f) })
            }
            card.addView(dots)
            updateToggleDots(0)
        } else {
            card.addView(buildGridChunk(specs), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        return card
    }

    private fun updateToggleDots(activeIdx: Int) {
        val pal = config.resolvePalette(context)
        val actCol = pal.accent
        val inactCol = if (pal.isDark) Color.argb(90, 255, 255, 255) else Color.argb(72, 24, 28, 36)
        toggleDotViews.forEachIndexed { idx, v ->
            val sel = idx == activeIdx
            val lp = v.layoutParams as? LinearLayout.LayoutParams ?: return@forEachIndexed
            lp.width = sdp(if (sel) 14f else 6f)
            lp.height = sdp(6f)
            v.layoutParams = lp
            v.background = GradientDrawable().apply {
                cornerRadius = 999f
                setColor(if (sel) actCol else inactCol)
            }
        }
    }

    // -------------------------------------------------------------------------
    // CARD 3 — COMPACT MEDIA PLAYER CARD (342 x 84 dp, r=24 dp)
    // -------------------------------------------------------------------------
    private fun buildMediaCard(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens): View {
        val baseFill = OneUiSemanticColors.cardFill(dark)
        val glass = IosGlassDrawable(baseFill, sdpF(30f), 0.6f, tokens, density)
        mediaCardGlass = glass

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass
            setPadding(sdp(14f), sdp(12f), sdp(14f), sdp(12f))
            applyIosShadow(this, 8f, 34)
            if (!isEditing) {
                attachPress(this)
                setOnClickListener {
                    if (config.mediaPopupOnLongPress) bridge.openMediaApp()
                    else openExpandedMedia(accent)
                }
                setOnLongClickListener {
                    if (config.mediaPopupOnLongPress) openExpandedMedia(accent)
                    else bridge.openMediaApp()
                    true
                }
            }
        }

        val artSz = sdp(56f)
        val artIv = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(if (dark) Color.argb(50, 255, 255, 255) else Color.argb(36, 24, 28, 36))
                cornerRadius = sdpF(12f)
            }
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, OneUiSemanticColors.primaryText(dark)))
            val p = sdp(12f)
            setPadding(p, p, p, p)
        }
        mediaArtView = artIv
        card.addView(artIv, LinearLayout.LayoutParams(artSz, artSz))

        val rightCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sdp(12f), 0, 0, 0)
        }

        // Top info row: Title + Artist on left, "Media Output" pill (72 x 24 dp) on right
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val metaCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val tTv = TextView(context).apply {
            text = "No media playing"
            setTextColor(OneUiSemanticColors.primaryText(dark))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val aTv = TextView(context).apply {
            text = "Tap to open player"
            setTextColor(if (dark) Color.argb(153, 255, 255, 255) else OneUiSemanticColors.secondaryText(false))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, sdp(1.5f), 0, 0)
        }
        mediaTitleTv = tTv
        mediaArtistTv = aTv
        metaCol.addView(tTv)
        metaCol.addView(aTv)
        topRow.addView(metaCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = sdp(8f) })

        val outPill = TextView(context).apply {
            text = "Media Output"
            setTextColor(OneUiSemanticColors.primaryText(dark))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(sdp(9f), 0, sdp(9f), 0)
            background = GradientDrawable().apply {
                setColor(if (dark) Color.argb(42, 255, 255, 255) else Color.argb(32, 24, 28, 36))
                cornerRadius = sdpF(12f)
            }
            if (!isEditing) {
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    bridge.openMediaOutput()
                }
            }
        }
        topRow.addView(outPill, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, sdp(24f)))
        rightCol.addView(topRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Bottom controls + 3dp scrubber bar
        val ctrlRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, sdp(6f), 0, 0)
        }
        val fg = OneUiSemanticColors.primaryText(dark)
        val prevBtn = makeMediaBtn(BentoIcon.PREV, sdp(18f), fg) {
            bridge.mediaPrev(); postDelayed({ refreshMedia() }, 180L)
        }
        val playBtn = makeMediaBtn(BentoIcon.PLAY, sdp(22f), fg) {
            bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 180L)
        }
        mediaPlayIcon = playBtn
        val nextBtn = makeMediaBtn(BentoIcon.NEXT, sdp(18f), fg) {
            bridge.mediaNext(); postDelayed({ refreshMedia() }, 180L)
        }
        ctrlRow.addView(prevBtn, LinearLayout.LayoutParams(sdp(28f), sdp(28f)).apply { marginEnd = sdp(6f) })
        ctrlRow.addView(playBtn, LinearLayout.LayoutParams(sdp(30f), sdp(28f)).apply { marginEnd = sdp(6f) })
        ctrlRow.addView(nextBtn, LinearLayout.LayoutParams(sdp(28f), sdp(28f)).apply { marginEnd = sdp(10f) })

        val scrub = OneUiThinScrubber(context, dark).apply {
            onSeek = { frac ->
                if (mediaDurationMs > 0L) {
                    bridge.seekMedia((mediaDurationMs * frac).toLong())
                    postDelayed({ refreshMedia() }, 180L)
                }
            }
        }
        mediaScrubber = scrub
        ctrlRow.addView(scrub, LinearLayout.LayoutParams(0, sdp(22f), 1f))
        rightCol.addView(ctrlRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        card.addView(rightCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        return card
    }

    private fun makeMediaBtn(icon: BentoIcon, iconPx: Int, color: Int, onClick: () -> Unit): ImageView =
        ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(BentoIconDrawable.forContext(context, icon, color))
            val pad = ((sdp(28f) - iconPx) / 2).coerceAtLeast(sdp(2f))
            setPadding(pad, pad, pad, pad)
            if (!isEditing) {
                attachPress(this)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                    onClick()
                }
            }
        }

    private fun openExpandedMedia(accent: Int) {
        SystemUiDialogs.showExpandedMediaDialog(
            context = context,
            readMedia = { bridge.readMediaState() },
            readVolume = { bridge.getVolumeProgress() },
            onVolumeChange = { bridge.setVolumeProgress(it) },
            onPrev = { bridge.mediaPrev(); postDelayed({ refreshMedia() }, 200L) },
            onPlayPause = { bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 200L) },
            onNext = { bridge.mediaNext(); postDelayed({ refreshMedia() }, 200L) },
            onSeekTo = { pos -> bridge.seekMedia(pos); postDelayed({ refreshMedia() }, 180L) },
            onOutput = { bridge.openMediaOutput() },
            onOpenApp = { bridge.openMediaApp() },
            accentColor = accent,
            activeIconColor = Color.WHITE,
            trimLetterbox = config.mediaTrimLetterbox,
            hapticsEnabled = config.sliderHaptics
        )
    }

    // -------------------------------------------------------------------------
    // CARD 4 — UNIFIED SLIDERS CARD (342 x 124 dp, r=24 dp)
    // -------------------------------------------------------------------------
    private fun buildSlidersCard(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens): View {
        val cardGlass = IosGlassDrawable(
            fillColor = OneUiSemanticColors.cardFill(dark),
            radiusPx = sdpF(30f),
            smoothing = 0.6f,
            tokens = tokens,
            density = density
        )
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardGlass
            setPadding(sdp(12f), sdp(12f), sdp(12f), sdp(12f))
            applyIosShadow(this, 8f, 34)
        }

        val slH = sdp(46f)
        val subSz = sdp(38f)

        // Row 1: Brightness Slider + Auto-Brightness circular sub-button
        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bSl = VerticalSliderView(context, BentoIcon.BRIGHTNESS).apply {
            oneUiStyle = true
            oneUiDark = dark
            oneUiAccentColor = accent
            showOneUiPercent = true
            cornerRadiusPx = sdpF(22f)
            iconSizePx = sdpF(21f)
            hapticsEnabled = config.sliderHaptics
            accidentalTouchGuard = config.accidentalTouchGuard
            progress = bridge.getBrightnessProgress()
            if (!isEditing) {
                onProgressChange = { p, fromUser -> if (fromUser) bridge.setBrightnessProgress(p, forceWrite = false) }
                onProgressCommit = { p -> bridge.setBrightnessProgress(p, forceWrite = true) }
                onOneUiLongPress = {
                    OneUiExpandedOverlay.showBrightnessMenu(context, bridge, this, dark, accent, config.sliderHaptics) {
                        refreshSliders()
                    }
                }
            }
        }
        brightSlider = bSl
        row1.addView(bSl, LinearLayout.LayoutParams(0, slH, 1f).apply { marginEnd = sdp(10f) })

        val aBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(OneUiSemanticColors.inactiveTileFill(dark))
        }
        val aIcon = BentoIconDrawable.forContext(context, BentoIcon.AUTO_BRIGHTNESS, OneUiSemanticColors.primaryText(dark))
        autoBtnBg = aBg
        autoIconDr = aIcon
        val autoBtn = FrameLayout(context).apply {
            background = aBg
            addView(ImageView(context).apply { setImageDrawable(aIcon) }, LayoutParams(sdp(18f), sdp(18f), Gravity.CENTER))
            if (!isEditing) {
                attachPress(this)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    bridge.toggleAutoBrightness()
                    post { refreshSliders() }
                    postDelayed({ refreshSliders() }, 180L)
                }
                setOnLongClickListener {
                    OneUiExpandedOverlay.showBrightnessMenu(context, bridge, this, dark, accent, config.sliderHaptics) { refreshSliders() }
                    true
                }
            }
        }
        row1.addView(autoBtn, LinearLayout.LayoutParams(subSz, subSz))
        card.addView(row1, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Row 2: Volume Slider + 4-Stream Volume Mixer / Output sub-button
        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val vSl = VerticalSliderView(context, BentoIcon.VOLUME).apply {
            oneUiStyle = true
            oneUiDark = dark
            oneUiAccentColor = accent
            showOneUiPercent = true
            cornerRadiusPx = sdpF(22f)
            iconSizePx = sdpF(21f)
            hapticsEnabled = config.sliderHaptics
            accidentalTouchGuard = config.accidentalTouchGuard
            progress = bridge.getVolumeProgress()
            if (!isEditing) {
                onProgressChange = { p, fromUser -> if (fromUser) bridge.setVolumeProgress(p) }
                onProgressCommit = { p -> bridge.setVolumeProgress(p) }
                onIconTap = {
                    bridge.toggleVolumeMute()
                    postDelayed({ refreshSliders() }, 60L)
                }
                onOneUiLongPress = {
                    OneUiExpandedOverlay.showVolumeMixer(context, bridge, this, dark, accent, config.sliderHaptics) {
                        refreshSliders()
                    }
                }
            }
        }
        volSlider = vSl
        row2.addView(vSl, LinearLayout.LayoutParams(0, slH, 1f).apply { marginEnd = sdp(10f) })

        val volMixBtn = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(OneUiSemanticColors.inactiveTileFill(dark))
            }
            addView(
                ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.VOLUME, OneUiSemanticColors.primaryText(dark)))
                },
                LayoutParams(sdp(18f), sdp(18f), Gravity.CENTER)
            )
            if (!isEditing) {
                attachPress(this)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    OneUiExpandedOverlay.showVolumeMixer(context, bridge, this, dark, accent, config.sliderHaptics) {
                        refreshSliders()
                    }
                }
                setOnLongClickListener {
                    bridge.openMediaOutput()
                    true
                }
            }
        }
        row2.addView(volMixBtn, LinearLayout.LayoutParams(subSz, subSz))
        card.addView(row2, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(12f) })

        return card
    }

    // -------------------------------------------------------------------------
    // CARD 5 — BOTTOM UTILITY PILLS (342 x 48 dp: Device Control & Smart View)
    // -------------------------------------------------------------------------
    private fun buildUtilityCard(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens): View {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val gap = sdp(10f)
        val h = sdp(52f)

        fun makeUtilPill(label: String, icon: BentoIcon, spec: String): View {
            val glass = IosGlassDrawable(
            fillColor = OneUiSemanticColors.cardFill(dark),
                radiusPx = h * 0.5f,
                smoothing = 0.6f,
                tokens = tokens,
                density = density
            )
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = glass
                setPadding(sdp(12f), 0, sdp(12f), 0)
                applyIosShadow(this, 8f, 34)
                addView(
                    ImageView(context).apply {
                        setImageDrawable(BentoIconDrawable.forContext(context, icon, OneUiSemanticColors.primaryText(dark)))
                    },
                    LinearLayout.LayoutParams(sdp(19f), sdp(19f)).apply { marginEnd = sdp(8f) }
                )
                addView(TextView(context).apply {
                    text = label
                    setTextColor(OneUiSemanticColors.primaryText(dark))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (!isEditing) {
                    attachPress(this)
                    setOnClickListener {
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                        bridge.clickTile(spec)
                    }
                    setOnLongClickListener {
                        bridge.openTileSettings(spec)
                        true
                    }
                }
            }
        }

        row.addView(makeUtilPill("Device Control", BentoIcon.HOME_CONTROLS, "controls"), LinearLayout.LayoutParams(0, h, 1f).apply { marginEnd = gap / 2 })
        row.addView(makeUtilPill("Smart View", BentoIcon.CAST, "cast"), LinearLayout.LayoutParams(0, h, 1f).apply { marginStart = gap / 2 })
        return row
    }

    // -------------------------------------------------------------------------
    // EDIT MODE — CARD WRAPPER (Dashed outline + Red '-' + Up/Down Reorder) + AVAILABLE POOL
    // -------------------------------------------------------------------------
    private fun wrapEditableCard(
        cardId: String,
        idx: Int,
        total: Int,
        inner: View,
        dark: Boolean,
        accent: Int
    ): View {
        val wrap = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }
        wrap.addView(inner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Dashed outline (#1A73E8 @ 40%)
        val dashR = sdpF(if (cardId == CARD_TOGGLES) 28f else 24f)
        val dash = View(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dashR
                setStroke(sdp(1.2f).coerceAtLeast(2), QsConfig.applyAlpha(accent, 115), sdpF(6f), sdpF(4f))
            }
            isClickable = false
            isFocusable = false
        }
        wrap.addView(dash, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Up / Down independent card reorder pill (top-center)
        val moveBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(sdp(4f), sdp(2f), sdp(4f), sdp(2f))
            background = GradientDrawable().apply {
                setColor(Color.argb(195, 22, 26, 34))
                cornerRadius = 999f
                setStroke(1, QsConfig.applyAlpha(accent, 140))
            }
            elevation = sdpF(6f)
        }
        fun moveBtn(lbl: String, enabled: Boolean, delta: Int): TextView = TextView(context).apply {
            text = lbl
            setTextColor(if (enabled) Color.WHITE else Color.argb(75, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(sdp(8f), sdp(2f), sdp(8f), sdp(2f))
            if (enabled) {
                setOnClickListener {
                    val target = (idx + delta).coerceIn(0, editCardOrder.lastIndex)
                    if (target != idx) {
                        val moved = editCardOrder.removeAt(idx)
                        editCardOrder.add(target, moved)
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                        val w = if (width > 0) width else resources.displayMetrics.widthPixels
                        if (w > 0) rebuild(w)
                    }
                }
            }
        }
        moveBar.addView(moveBtn("▲", idx > 0, -1))
        moveBar.addView(moveBtn("▼", idx < total - 1, +1))
        wrap.addView(moveBar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = -sdp(10f)
        })

        // Red circular remove badge (20 x 20 dp, #FF3B30) at top-right (matching Phone 3)
        if (editCardOrder.size > 1) {
            val rem = TextView(context).apply {
                text = "−"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(OneUiSemanticColors.REMOVE_RED)
                }
                elevation = sdpF(6f)
                setOnClickListener {
                    editCardOrder.remove(cardId)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                    val w = if (width > 0) width else resources.displayMetrics.widthPixels
                    if (w > 0) rebuild(w)
                }
            }
            wrap.addView(rem, LayoutParams(sdp(20f), sdp(20f), Gravity.TOP or Gravity.END).apply {
                rightMargin = -sdp(4f)
                topMargin = -sdp(4f)
            })
        }

        return wrap
    }

    private fun buildEditAvailablePool(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens): View {
        val poolGlass = IosGlassDrawable(
            fillColor = if (dark) Color.argb(66, 22, 26, 34) else OneUiSemanticColors.cardGlassTint(false),
            radiusPx = sdpF(24f),
            smoothing = 0.6f,
            tokens = tokens,
            density = density
        )
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = poolGlass
            setPadding(sdp(14f), sdp(14f), sdp(14f), sdp(14f))
        }
        box.addView(TextView(context).apply {
            text = "AVAILABLE CONTROLS (Tap '+' to add)"
            setTextColor(OneUiSemanticColors.secondaryText(dark))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(sdp(2f), 0, 0, sdp(10f))
        })

        // Hidden modular cards first (can be re-added with 1 tap)
        val hiddenCards = ALL_CARDS.filterNot { it in editCardOrder }
        if (hiddenCards.isNotEmpty()) {
            val cardChips = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, sdp(10f))
            }
            hiddenCards.forEach { cid ->
                val label = when (cid) {
                    CARD_CONNECTIVITY -> "+ Connectivity"
                    CARD_TOGGLES -> "+ Toggles"
                    CARD_MEDIA -> "+ Media"
                    CARD_SLIDERS -> "+ Sliders"
                    else -> "+ Utility"
                }
                val chip = TextView(context).apply {
                    text = label
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(sdp(10f), sdp(6f), sdp(10f), sdp(6f))
                    background = GradientDrawable().apply {
                        setColor(OneUiSemanticColors.ADD_GREEN)
                        cornerRadius = 999f
                    }
                    setOnClickListener {
                        editCardOrder.add(cid)
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                        val w = if (width > 0) width else resources.displayMetrics.widthPixels
                        if (w > 0) rebuild(w)
                    }
                }
                cardChips.addView(chip, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = sdp(6f)
                })
            }
            box.addView(cardChips)
        }

        // Available circular toggles (4-column grid with green '+' badges)
        val usedKeys = editToggles.map { BentoItem.canonicalKey(it) }.toSet()
        val sysSpecs = bridge.getTileOrderFromSystem(config.tileOrder)
        val allPool = (DEFAULT_TOGGLES + listOf(
            "hotspot", "dnd", "reduce_brightness", "saver", "alarm",
            "cameratoggle", "mictoggle", "qr_code_scanner", "wallet", "cast"
        ) + sysSpecs)
            .filter { it != "wifi" && it != "internet" && it != "bt" && it != "bluetooth" }
            .distinctBy { BentoItem.canonicalKey(it) }
            .filter { BentoItem.canonicalKey(it) !in usedKeys }

        if (allPool.isEmpty()) {
            box.addView(TextView(context).apply {
                text = "All available toggles are already on your Quick Panel."
                setTextColor(OneUiSemanticColors.secondaryText(dark))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
        } else {
            val circleSz = sdp(46f)
            val iconSz = sdp(21f)
            var idx = 0
            while (idx < allPool.size) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, sdp(10f))
                }
                for (c in 0 until 4) {
                    val spec = allPool.getOrNull(idx + c)
                    val cell = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                    if (spec != null) {
                        val iconWrap = FrameLayout(context)
                        val circle = FrameLayout(context).apply {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(OneUiSemanticColors.inactiveTileFill(dark))
                            }
                            addView(
                                ImageView(context).apply {
                                    setImageDrawable(BentoIconDrawable.forContext(context, iconForSpec(spec), OneUiSemanticColors.primaryText(dark)))
                                },
                                LayoutParams(iconSz, iconSz, Gravity.CENTER)
                            )
                        }
                        iconWrap.addView(circle, LayoutParams(circleSz, circleSz, Gravity.CENTER))
                        val plus = TextView(context).apply {
                            text = "+"
                            setTextColor(Color.WHITE)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            typeface = Typeface.DEFAULT_BOLD
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(OneUiSemanticColors.ADD_GREEN)
                            }
                        }
                        iconWrap.addView(plus, LayoutParams(sdp(18f), sdp(18f), Gravity.TOP or Gravity.END))
                        cell.addView(iconWrap, LinearLayout.LayoutParams(sdp(54f), sdp(50f)))
                        cell.addView(TextView(context).apply {
                            text = if (spec.equals("sound", true)) "Sound" else BentoItem.friendlyName(spec)
                            setTextColor(OneUiSemanticColors.primaryText(dark))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            gravity = Gravity.CENTER
                            setPadding(sdp(2f), sdp(4f), sdp(2f), 0)
                        })
                        cell.setOnClickListener {
                            editToggles.add(spec)
                            if (config.sliderHaptics) BentoMotion.performHaptic(cell, BentoMotion.HapticKind.TOGGLE_ON)
                            val w = if (width > 0) width else resources.displayMetrics.widthPixels
                            if (w > 0) rebuild(w)
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                }
                box.addView(row)
                idx += 4
            }
        }
        return box
    }

    // -------------------------------------------------------------------------
    // LIVE STATE REFRESH
    // -------------------------------------------------------------------------
    fun refreshAllStates() {
        ensureBuilt()
        clockTv?.text = formatTimeNow()
        dateTv?.text = formatDateNow()
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        connHolders.forEach { applyConnHolder(it, bridge.readTileState(it.spec), dark, accent) }
        toggleHolders.forEach { applyToggleHolder(it, dark, accent) }
        refreshSliders()
        refreshMedia()
    }

    fun refreshTile(spec: String) {
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        val key = BentoItem.canonicalKey(spec)
        connHolders.filter { it.spec.equals(spec, true) || BentoItem.canonicalKey(it.spec) == key }
            .forEach { applyConnHolder(it, bridge.readTileState(it.spec), dark, accent) }
        toggleHolders.filter { it.spec.equals(spec, true) || BentoItem.canonicalKey(it.spec) == key }
            .forEach { applyToggleHolder(it, dark, accent) }
        if (spec.equals("auto_brightness", true)) refreshSliders()
    }

    fun refreshSliders() {
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        brightSlider?.progress = bridge.getBrightnessProgress()
        volSlider?.progress = bridge.getVolumeProgress()
        val autoOn = bridge.isAutoBrightnessEnabled()
        autoBtnBg?.setColor(if (autoOn) accent else OneUiSemanticColors.inactiveTileFill(dark))
        autoIconDr?.iconTint = if (autoOn) Color.WHITE else OneUiSemanticColors.primaryText(dark)
        autoIconDr?.invalidateSelf()
    }

    fun refreshMedia() {
        if (!isShown) return
        applyMediaState(bridge.readMediaState())
    }

    fun applyMediaState(m: MediaUiState) {
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val hasTrack = !m.title.isNullOrBlank()
        mediaTitleTv?.text = if (hasTrack) m.title else "No media playing"
        mediaArtistTv?.text = m.artist?.takeIf { it.isNotBlank() } ?: if (hasTrack) "" else "Tap to open player"
        mediaDurationMs = m.durationMs

        if (m.playing != lastMediaPlaying || mediaPlayIcon?.drawable == null) {
            lastMediaPlaying = m.playing
            val ic = if (m.playing) BentoIcon.PAUSE else BentoIcon.PLAY
            mediaPlayIcon?.setImageDrawable(BentoIconDrawable.forContext(context, ic, OneUiSemanticColors.primaryText(dark)))
        }

        if (hasTrack && m.durationMs > 0L && mediaScrubber?.isDragging != true) {
            mediaScrubber?.progress = (m.positionMs.toFloat() / m.durationMs.toFloat()).coerceIn(0f, 1f)
        } else if (!hasTrack) {
            mediaScrubber?.progress = 0f
        }

        val art = m.art
        val gen = if (art != null && !art.isRecycled) runCatching { art.generationId }.getOrDefault(System.identityHashCode(art)) else 0
        if (gen != lastMediaArtGen) {
            lastMediaArtGen = gen
            val iv = mediaArtView
            if (art != null && !art.isRecycled && iv != null) {
                val proc = MediaArtUtils.process(art, config.mediaTrimLetterbox, OneUiSemanticColors.cardFill(dark))
                iv.setPadding(0, 0, 0, 0)
                iv.setImageBitmap(proc.croppedThumb)
                // Ambient color tint wash behind the frosted media card
                val dom = proc.dominantColor
                val base = OneUiSemanticColors.cardFill(dark)
                mediaCardGlass?.fillColor = if (dark) {
                    // Subtle 24% ambient art tint blended cleanly into the frosted slate base
                    val r = (Color.red(base) * 0.76f + Color.red(dom) * 0.24f).roundToInt()
                    val g = (Color.green(base) * 0.76f + Color.green(dom) * 0.24f).roundToInt()
                    val b = (Color.blue(base) * 0.76f + Color.blue(dom) * 0.24f).roundToInt()
                    Color.argb(160, r, g, b)
                } else base
                mediaCardGlass?.invalidateSelf()
            } else if (iv != null) {
                val p = sdp(12f)
                iv.setPadding(p, p, p, p)
                iv.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, OneUiSemanticColors.primaryText(dark)))
                mediaCardGlass?.fillColor = OneUiSemanticColors.cardFill(dark)
                mediaCardGlass?.invalidateSelf()
            }
        }
    }

    private fun applyConnHolder(h: ConnPillHolder, st: TileUiState, dark: Boolean, accent: Int) {
        val active = st.active
        h.glass.fillColor = OneUiSemanticColors.cardFill(dark)
        h.glass.invalidateSelf()
        h.badgeBg.setColor(if (active) accent else OneUiSemanticColors.inactiveBadge(dark))
        h.iconDr.iconTint = if (active) Color.WHITE else if (dark) Color.argb(150, 255, 255, 255) else Color.argb(165, 24, 28, 32)
        h.iconDr.invalidateSelf()
        h.titleTv.text = st.label
        h.subTv.text = st.subtitle.ifBlank { if (active) "On" else "Off" }
        h.chevron.visibility = if (active) View.VISIBLE else View.INVISIBLE
    }

    private fun applyToggleHolder(h: ToggleHolder, dark: Boolean, accent: Int) {
        if (h.spec.equals("sound", true)) {
            val rm = bridge.getRingerModeIndex()
            val active = rm != 0
            val (icon, lbl) = when (rm) {
                0 -> BentoIcon.SILENT to "Mute"
                1 -> BentoIcon.VIBRATE to "Vibrate"
                else -> BentoIcon.SOUND to "Sound"
            }
            h.circleBg.setColor(if (active) accent else OneUiSemanticColors.inactiveTileFill(dark))
            val ink = if (active) Color.WHITE else OneUiSemanticColors.primaryText(dark)
            h.iconView.setImageDrawable(BentoIconDrawable.forContext(context, icon, ink))
            h.labelTv.text = lbl
            return
        }
        val st = bridge.readTileState(h.spec)
        val active = st.active
        val onColor = OneUiSemanticColors.activeCircleColor(h.spec, accent)
        h.circleBg.setColor(
            when {
                !st.available -> Color.TRANSPARENT
                active -> onColor
                else -> OneUiSemanticColors.inactiveTileFill(dark)
            }
        )
        val ink = when {
            !st.available -> if (dark) OneUiSemanticColors.DISABLED_FG_DARK else OneUiSemanticColors.DISABLED_FG_LIGHT
            active -> Color.WHITE
            else -> OneUiSemanticColors.primaryText(dark)
        }
        if (h.nativeIcon != null) {
            h.nativeIcon.setTintMode(android.graphics.PorterDuff.Mode.SRC_IN)
            h.nativeIcon.setTint(ink)
            h.iconView.invalidate()
        } else {
            h.iconDr.iconTint = ink
            h.iconDr.invalidateSelf()
        }
        h.labelTv.text = st.label.ifBlank { BentoItem.friendlyName(h.spec) }
        h.labelTv.setTextColor(if (st.available) OneUiSemanticColors.primaryText(dark) else ink)
    }

    private fun makeChevron(color: Int): View = object : View(context) {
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

    private fun attachPress(v: View) {
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().cancel()
                    view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(110L).setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().cancel()
                    view.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(BentoMotion.emphasizedDecel).start()
                }
            }
            false
        }
    }

    private fun formatTimeNow(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    private fun formatDateNow(): String = SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).format(Date())

    /** Compact 3 dp draggable timeline scrubber for One UI Card 3 Media Player. */
    private class OneUiThinScrubber(context: Context, private val dark: Boolean) : View(context) {
        private val d = context.resources.displayMetrics.density
        var progress: Float = 0f
            set(value) {
                val c = value.coerceIn(0f, 1f)
                if (field != c) {
                    field = c
                    invalidate()
                }
            }
        var isDragging = false
            private set
        var onSeek: ((Float) -> Unit)? = null

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.argb(52, 255, 255, 255) else Color.argb(46, 24, 28, 36)
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 3f * d
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.argb(192, 255, 255, 255) else Color.parseColor("#1A73E8")
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 3f * d
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.WHITE else Color.parseColor("#1A73E8")
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val pad = 5f * d
            val usable = (w - pad * 2f).coerceAtLeast(1f)
            val cy = h * 0.5f
            val fx = pad + usable * progress
            canvas.drawLine(pad, cy, pad + usable, cy, trackPaint)
            if (fx > pad) canvas.drawLine(pad, cy, fx, cy, fillPaint)
            canvas.drawCircle(fx, cy, (if (isDragging) 5.2f else 3.8f) * d, thumbPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val pad = 5f * d
            val usable = (width - pad * 2f).coerceAtLeast(1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    progress = ((event.x - pad) / usable).coerceIn(0f, 1f)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    progress = ((event.x - pad) / usable).coerceIn(0f, 1f)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    progress = ((event.x - pad) / usable).coerceIn(0f, 1f)
                    isDragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onSeek?.invoke(progress)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
