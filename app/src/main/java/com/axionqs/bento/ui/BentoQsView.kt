package com.axionqs.bento.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import com.axionqs.bento.config.BentoGridPacker
import com.axionqs.bento.config.BentoItem
import com.axionqs.bento.config.QsConfig
import com.axionqs.bento.hook.SystemUiBridge
import com.axionqs.bento.hook.TileUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Native 120Hz 2D Bento Quick Settings panel powered by BentoGridPacker.
 * Supports arbitrary per-tile sizes: 1x1, 2x1, 1x2, 2x2 (plus 4x1 & 4x2 for Media/Sliders)
 * with live customizable dimensions, border radius, gaps, colors, and split-click pills.
 */
class BentoQsView(
    context: Context,
    private val bridge: SystemUiBridge,
    private var config: QsConfig,
    private val onRequestEditMode: () -> Unit,
    private val onRequestToggleStock: () -> Unit
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpF(v: Int): Float = v * density

    private val scrollView = object : ScrollView(context) {
        private var startY = 0f
        private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop

        private fun isChildControlDragging(): Boolean =
            volumeSliders.any { it.isUserDragging } ||
                brightnessSliders.any { it.isUserDragging } ||
                ringerSliders.any { it.isUserDragging } ||
                mediaCards.any { it.isSeekDragging }

        override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startY = ev.y
                    if (canScrollVertically(1) || canScrollVertically(-1) || isChildControlDragging()) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (isChildControlDragging()) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    } else {
                        val dy = ev.y - startY
                        if (kotlin.math.abs(dy) > touchSlop) {
                            val canMove = if (dy < 0) canScrollVertically(1) else canScrollVertically(-1)
                            parent?.requestDisallowInterceptTouchEvent(canMove)
                        }
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            return super.dispatchTouchEvent(ev)
        }
    }.apply {
        isVerticalScrollBarEnabled = true
        overScrollMode = View.OVER_SCROLL_ALWAYS
        isNestedScrollingEnabled = true
        isFillViewport = false
        clipChildren = true
        clipToPadding = true
    }
    private val outerColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = true
        clipToPadding = true
    }
    private val headerSlot = FrameLayout(context).apply {
        clipChildren = true
        clipToPadding = true
    }
    private val rootColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    private val mediaCards = mutableListOf<MediaCardView>()
    private val compactMedias = mutableListOf<CompactMediaView>()
    private val volumeSliders = mutableListOf<VerticalSliderView>()
    private val brightnessSliders = mutableListOf<VerticalSliderView>()
    private val ringerSliders = mutableListOf<RingerSliderView>()
    private val autoBrightControls = mutableListOf<Pair<View, BentoIconDrawable>>()
    private val volMuteControls = mutableListOf<Pair<View, BentoIconDrawable>>()
    private var dateTextView: TextView? = null
    private val tileHolders = mutableListOf<TileHolder>()

    private data class TileHolder(
        val spec: String,
        val colSpan: Int,
        val rowSpan: Int,
        val root: View,
        val badge: View?,
        val iconView: ImageView,
        val titleView: TextView?,
        val subtitleView: TextView?,
        val drawable: BentoIconDrawable,
        val badgeSizePx: Int,
        val cornerRadiusPx: Float
    )

    private var lastBuiltWidthPx = -1
    private var lastConfigJson = ""
    var lastBuildError: String? = null
        private set

    init {
        clipChildren = true
        clipToPadding = true
        scrollView.addView(rootColumn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerColumn.addView(headerSlot, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerColumn.addView(scrollView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(outerColumn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyPanelBackground()
        val initJson = config.toJson()
        lastConfigJson = initJson
        val initW = resources.displayMetrics.widthPixels
        if (initW > 0) rebuildLayoutSafe(initW)
    }

    fun contentItemCount(): Int =
        tileHolders.size + mediaCards.size + compactMedias.size +
            volumeSliders.size + brightnessSliders.size + ringerSliders.size +
            autoBrightControls.size + volMuteControls.size

    fun isLayoutEmpty(): Boolean =
        rootColumn.childCount == 0 || contentItemCount() == 0

    fun ensureLayoutBuilt() {
        if (isLayoutEmpty()) {
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            if (w > 0) {
                if (width > 0) lastBuiltWidthPx = w
                rebuildLayoutSafe(w)
            }
        }
    }

    fun updateConfig(newConfig: QsConfig, forceRebuild: Boolean = false) {
        val json = newConfig.toJson()
        if (!forceRebuild && json == lastConfigJson && !isLayoutEmpty()) return
        config = newConfig
        lastConfigJson = json
        applyPanelBackground()
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) {
            if (width > 0) lastBuiltWidthPx = w
            rebuildLayoutSafe(w)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureLayoutBuilt()
        post {
            updateTopClearance()
            refreshAllStates()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility == View.VISIBLE) {
            ensureLayoutBuilt()
            requestLayout()
            post { updateTopClearance() }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && (w != lastBuiltWidthPx || isLayoutEmpty())) {
            lastBuiltWidthPx = w
            rebuildLayoutSafe(w)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        post {
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            if (w > 0) {
                if (width > 0) lastBuiltWidthPx = w
                rebuildLayoutSafe(w)
            }
        }
    }

    private fun resolveAccentColor(): Int {
        if (config.useMonetAccent) {
            runCatching { return context.getColor(android.R.color.system_accent1_200) }
        }
        return QsConfig.parseColorSafe(config.accentColor, Color.parseColor("#B7DEFA"))
    }

    private fun resolveInactiveSurface(): Int =
        QsConfig.resolveGlassSurface(context, config.inactiveSurfaceColor, config.tileBgAlpha, config.useAxionGlassTint)

    private fun applyPanelBackground() {
        val base = QsConfig.parseColorSafe(config.panelTintColor, Color.parseColor("#0C181D"))
        val alpha = config.effectivePanelAlpha()
        if (alpha <= 0) {
            background = null
        } else if (config.panelTranslucentMode) {
            // Subtle translucent scrim so PixelOS 17 live blurred wallpaper/app shines through clearly
            val topA = (alpha * 0.45f).roundToInt().coerceIn(0, 255)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(QsConfig.applyAlpha(base, topA), QsConfig.applyAlpha(base, alpha))
            )
        } else {
            setBackgroundColor(QsConfig.applyAlpha(base, alpha))
        }
    }

    private fun openExpandedMediaPopup(accent: Int, activeIcon: Int) {
        SystemUiDialogs.showExpandedMediaDialog(
            context = context,
            readMedia = { bridge.readMediaState() },
            readVolume = { bridge.getVolumeProgress() },
            onVolumeChange = { bridge.setVolumeProgress(it) },
            onPrev = { bridge.mediaPrev(); postDelayed({ refreshMedia() }, 200) },
            onPlayPause = { bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 200) },
            onNext = { bridge.mediaNext(); postDelayed({ refreshMedia() }, 200) },
            onSeekTo = { pos -> bridge.seekMedia(pos); postDelayed({ refreshMedia() }, 180) },
            onOutput = { bridge.openMediaOutput() },
            onOpenApp = { bridge.openMediaApp() },
            accentColor = accent,
            activeIconColor = activeIcon,
            trimLetterbox = config.mediaTrimLetterbox,
            hapticsEnabled = config.sliderHaptics
        )
    }

    private fun rebuildLayoutSafe(totalWidthPx: Int) {
        try {
            rebuildLayout(totalWidthPx)
            lastBuildError = null
        } catch (t: Throwable) {
            lastBuildError = "${t.javaClass.simpleName}: ${t.message}"
            android.util.Log.e("AxionQsBento", "rebuildLayout failed", t)
        }
    }

    private fun rebuildLayout(totalWidthPx: Int) {
        headerSlot.removeAllViews()
        rootColumn.removeAllViews()
        tileHolders.clear()
        mediaCards.clear()
        compactMedias.clear()
        volumeSliders.clear()
        brightnessSliders.clear()
        ringerSliders.clear()
        autoBrightControls.clear()
        volMuteControls.clear()
        dateTextView = null

        val padH = dp(config.outerPaddingH)
        val padTop = resolveTopPaddingPx()
        val padBot = dp(config.outerPaddingBottom)
        outerColumn.setPadding(0, padTop, 0, 0)
        val contentTopPad = if (config.showHeader) dp((config.headerBottomGap - 8).coerceAtLeast(0)) else 0
        val navInsetBot = runCatching {
            rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
        }.getOrDefault(0)
        val safeBot = (padBot + navInsetBot).coerceAtLeast(dp(24))
        rootColumn.setPadding(padH, contentTopPad, padH, safeBot)

        val gapH = dp(config.gapH)
        val gapV = dp(config.gapV)
        val cols = config.columns.coerceIn(3, 5)
        val usableW = (totalWidthPx - padH * 2).coerceAtLeast(dp(220))
        val cellW = ((usableW - gapH * (cols - 1)) / cols.toFloat()).roundToInt().coerceAtLeast(dp(44))
        val tileW = (cellW * (config.tileWidthPercent / 100f)).roundToInt().coerceAtLeast(dp(40))
        val rowUnitH = if (config.tileSquareLock) tileW else dp(config.tileHeight)

        val accent = resolveAccentColor()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val surfaceBase = QsConfig.parseColorSafe(config.inactiveSurfaceColor, Color.parseColor("#1A2328"))
        val inactiveSurface = resolveInactiveSurface()
        val mediaSurface = if (config.useAxionGlassTint) inactiveSurface else QsConfig.applyAlpha(surfaceBase, config.mediaBgAlpha)
        val sliderTrack = if (config.useAxionGlassTint && config.sliderStyle == 1) inactiveSurface else QsConfig.applyAlpha(
            QsConfig.parseColorSafe(config.sliderTrackColor, Color.parseColor("#10171B")),
            config.sliderTrackAlpha
        )
        val primaryText = QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#F2F7FA"))
        val secondaryText = QsConfig.parseColorSafe(config.secondaryTextColor, Color.parseColor("#A9BBC4"))

        // ---- 1) Pinned Header Row (stays cleanly below ShadeHeader while grid scrolls underneath) ----
        if (config.showHeader) {
            headerSlot.visibility = View.VISIBLE
            headerSlot.setPadding(padH, 0, padH, dp(config.headerBottomGap.coerceAtMost(8)))
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dateTv = TextView(context).apply {
                text = if (config.showHeaderDate) formatToday() else ""
                setTextColor(primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, config.headerDateSize.toFloat())
            }
            dateTextView = dateTv
            header.addView(dateTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val btnSize = dp(config.headerBtnSize)
            val btnRadius = dpF(config.headerBtnRadius)
            val btnGap = dp(8)

            header.addView(
                makeHeaderButton(BentoIcon.EDIT, btnSize, btnRadius, inactiveSurface, primaryText) {
                    onRequestEditMode()
                },
                LinearLayout.LayoutParams(btnSize, btnSize).apply { marginEnd = btnGap }
            )
            header.addView(
                makeHeaderButton(BentoIcon.SETTINGS, btnSize, btnRadius, inactiveSurface, primaryText) {
                    bridge.openSettings()
                }.apply {
                    setOnLongClickListener { bridge.openCustomizerApp(); true }
                },
                LinearLayout.LayoutParams(btnSize, btnSize).apply { marginEnd = btnGap }
            )
            header.addView(
                makeHeaderButton(BentoIcon.MORE, btnSize, btnRadius, inactiveSurface, primaryText) { v ->
                    showMoreMenu(v)
                },
                LinearLayout.LayoutParams(btnSize, btnSize)
            )
            headerSlot.addView(
                header,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
        } else {
            headerSlot.visibility = View.GONE
            headerSlot.setPadding(0, 0, 0, 0)
        }

        // ---- 2) Dynamic 2D Bento Grid ----
        val availableSpecs = bridge.getTileOrderFromSystem(config.tileOrder)
        val isCustomLayout = config.qsLayoutJson.isNotBlank()
        val filteredLayout = config.resolvedFullLayout(availableSpecs).filter { item ->
            when {
                item.isMedia -> config.showMediaCard
                item.isSlider -> config.showVerticalSliders
                else -> true
            }
        }
        val rawLayout = if (filteredLayout.isNotEmpty()) filteredLayout else BentoItem.defaultFullLayout(availableSpecs)
        val packedRaw = BentoGridPacker.pack(rawLayout, cols)
        val layoutItems = if (!isCustomLayout) {
            // Respect maxIconTileRows for the default layout without truncating custom TileEditor layouts
            val widgets = rawLayout.filter { it.isWidget }
            val tiles = rawLayout.filter { !it.isWidget }
            val maxExtra = (config.maxIconTileRows * cols + 4).coerceAtLeast(cols)
            widgets + tiles.take(maxExtra)
        } else {
            rawLayout
        }
        val packed = if (!isCustomLayout && layoutItems.size != rawLayout.size) {
            BentoGridPacker.pack(layoutItems, cols)
        } else {
            packedRaw
        }

        val gridCanvas = FrameLayout(context)
        val rowHeights = IntArray(packed.totalRows) { r ->
            val overlapping = packed.placements.filter { it.row <= r && r < it.row + it.rowSpan }
            val hasCircle = overlapping.any { !it.item.isWidget && it.colSpan == 1 && it.rowSpan == 1 }
            val hasPill = overlapping.any { (!it.item.isWidget || it.item.isRinger) && it.colSpan >= 2 && it.rowSpan == 1 }
            val hasMedia2x2 = overlapping.any { it.item.isMedia && it.rowSpan >= 2 }
            val hasSlider1x2 = overlapping.any { it.item.isSlider && it.rowSpan >= 2 }
            when {
                hasPill && !hasCircle -> dp(config.pillHeight)
                hasMedia2x2 && !hasCircle && !hasPill -> ((dp(config.mediaHeight) - gapV) / 2).coerceAtLeast(dp(56))
                hasSlider1x2 && !hasCircle && !hasPill && !hasMedia2x2 -> ((dp(config.sliderHeight) - gapV) / 2).coerceAtLeast(dp(56))
                else -> rowUnitH
            }
        }
        val rowTops = IntArray(packed.totalRows)
        var cursorY = 0
        for (r in 0 until packed.totalRows) {
            rowTops[r] = cursorY
            cursorY += rowHeights[r] + if (r < packed.totalRows - 1) gapV else 0
        }
        val gridHeightPx = cursorY

        packed.placements.forEach { p ->
            val boxW = p.colSpan * cellW + (p.colSpan - 1) * gapH
            var boxH = (p.rowSpan - 1) * gapV
            for (rr in p.row until (p.row + p.rowSpan).coerceAtMost(packed.totalRows)) {
                boxH += rowHeights[rr]
            }
            val left = p.col * (cellW + gapH)
            val top = if (p.row < packed.totalRows) rowTops[p.row] else 0

            val item = p.item
            val view: View
            val lp: LayoutParams

            when {
                item.isMedia -> {
                    val tapAction: () -> Unit = {
                        if (config.mediaPopupOnLongPress) bridge.openMediaApp()
                        else openExpandedMediaPopup(accent, activeIcon)
                    }
                    val longAction: () -> Unit = {
                        if (config.mediaPopupOnLongPress) openExpandedMediaPopup(accent, activeIcon)
                        else bridge.openMediaApp()
                    }
                    if (p.colSpan >= 2 && p.rowSpan >= 2) {
                        val mc = MediaCardView(context).apply {
                            cornerRadiusPx = dpF(config.mediaRadius)
                            surfaceColor = mediaSurface
                            cardPaddingPx = dp(config.mediaPadding)
                            accentColor = accent
                            activeIconColor = activeIcon
                            mediaStyle = config.mediaStyle
                            artDimPercent = config.mediaArtDim
                            showSeekBar = config.mediaShowSeekBar
                            trimLetterbox = config.mediaTrimLetterbox
                            hapticsEnabled = config.sliderHaptics
                            this.primaryTextColor = primaryText
                            this.secondaryTextColor = secondaryText
                            onPrevClick = { bridge.mediaPrev(); postDelayed({ refreshMedia() }, 200) }
                            onPlayPauseClick = { bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 200) }
                            onNextClick = { bridge.mediaNext(); postDelayed({ refreshMedia() }, 200) }
                            onSeekTo = { pos -> bridge.seekMedia(pos); postDelayed({ refreshMedia() }, 180) }
                            onOutputClick = { bridge.openMediaOutput() }
                            onCardClick = tapAction
                            onCardLongClick = longAction
                        }
                        mediaCards.add(mc)
                        view = mc
                    } else {
                        val cm = CompactMediaView(context, p.colSpan, p.rowSpan).apply {
                            cornerRadiusPx = dpF(if (p.colSpan == 1 && p.rowSpan == 1) config.tileRadius else config.mediaRadius)
                            surfaceColor = mediaSurface
                            trimLetterbox = config.mediaTrimLetterbox
                            artDimPercent = config.mediaArtDim
                            hapticsEnabled = config.sliderHaptics
                            this.primaryTextColor = primaryText
                            onPrevClick = { bridge.mediaPrev(); postDelayed({ refreshMedia() }, 200) }
                            onPlayPauseClick = { bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 200) }
                            onNextClick = { bridge.mediaNext(); postDelayed({ refreshMedia() }, 200) }
                            onCardClick = tapAction
                            onCardLongClick = longAction
                        }
                        compactMedias.add(cm)
                        view = cm
                    }
                    lp = LayoutParams(boxW, boxH).apply { leftMargin = left; topMargin = top }
                }

                item.isSlider -> {
                    val isVol = item.isVolume
                    val sl = VerticalSliderView(context, if (isVol) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS).apply {
                        cornerRadiusPx = dpF(config.sliderRadius)
                        sliderStyle = config.sliderStyle
                        trackColor = sliderTrack
                        fillColor = accent
                        iconColorOnFill = activeIcon
                        iconColorOnTrack = primaryText
                        iconSizePx = dpF(config.sliderIconSize)
                        hapticsEnabled = config.sliderHaptics
                        showPercentOnLarge = (p.colSpan >= 2 && p.rowSpan >= 2) || p.colSpan >= 4
                        progress = if (isVol) bridge.getVolumeProgress() else bridge.getBrightnessProgress()
                        onProgressChange = { prog, fromUser ->
                            if (fromUser) {
                                if (isVol) bridge.setVolumeProgress(prog) else bridge.setBrightnessProgress(prog)
                            }
                        }
                        onProgressCommit = { prog ->
                            if (!isVol) bridge.setBrightnessProgress(prog, forceWrite = true)
                        }
                        onIconTap = {
                            if (isVol) {
                                bridge.toggleVolumeMute()
                                postDelayed({ refreshSliders() }, 60)
                            } else {
                                bridge.toggleAutoBrightness()
                                postDelayed({ refreshControls() }, 60)
                            }
                        }
                    }
                    if (isVol) volumeSliders.add(sl) else brightnessSliders.add(sl)
                    val isTallSingle = p.colSpan == 1 && p.rowSpan >= 2
                    val actualW = if (isTallSingle) (cellW * (config.sliderWidthPercent / 100f)).roundToInt().coerceAtLeast(dp(36)) else boxW
                    val offsetX = if (isTallSingle) (boxW - actualW) / 2 else 0
                    view = sl
                    lp = LayoutParams(actualW, boxH).apply {
                        leftMargin = left + offsetX
                        topMargin = top
                    }
                }

                item.isRinger -> {
                    val rs = RingerSliderView(context).apply {
                        surfaceColor = inactiveSurface
                        activeColor = accent
                        activeIconColor = activeIcon
                        inactiveIconColor = primaryText
                        cornerRadiusPx = dpF(config.pillRadius)
                        hapticsEnabled = config.sliderHaptics
                        setModeImmediate(bridge.getRingerModeIndex())
                        zenMuted = bridge.isZenMuted()
                        onModeSelected = { idx ->
                            bridge.setRingerModeIndex(idx)
                            postDelayed({ refreshControls() }, 120)
                        }
                    }
                    ringerSliders.add(rs)
                    view = rs
                    lp = LayoutParams(boxW, boxH).apply { leftMargin = left; topMargin = top }
                }

                item.isAutoBrightness || item.isVolumeMute -> {
                    val isAuto = item.isAutoBrightness
                    val isSingleCircle = p.colSpan == 1 && p.rowSpan == 1
                    val actualW = if (isSingleCircle) tileW else boxW
                    val actualH = if (isSingleCircle && config.tileSquareLock) tileW else boxH
                    val offX = (boxW - actualW) / 2
                    val offY = (boxH - actualH) / 2
                    val radius = dpF(config.tileRadius).coerceAtMost(minOf(actualW, actualH) / 2f)
                    val iconSize = dp(config.tileIconSize).coerceAtMost(minOf(actualW, actualH) - dp(12))
                    val drawable = BentoIconDrawable.forContext(
                        context,
                        if (isAuto) BentoIcon.AUTO_BRIGHTNESS else BentoIcon.VOLUME_MUTE,
                        primaryText
                    )
                    val btn = FrameLayout(context).apply {
                        background = makeRipple(inactiveSurface, radius)
                        BentoMotion.attachAxionPress(this, 0.90f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                        setOnClickListener {
                            BentoMotion.pulsePop(this)
                            if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                            if (isAuto) bridge.toggleAutoBrightness() else bridge.toggleVolumeMute()
                            postDelayed({ refreshControls(); refreshSliders() }, 90)
                        }
                    }
                    btn.addView(ImageView(context).apply { setImageDrawable(drawable) }, LayoutParams(iconSize, iconSize, Gravity.CENTER))
                    if (isAuto) autoBrightControls.add(btn to drawable) else volMuteControls.add(btn to drawable)
                    view = btn
                    lp = LayoutParams(actualW, actualH).apply { leftMargin = left + offX; topMargin = top + offY }
                }

                else -> {
                    val isSingleCircle = p.colSpan == 1 && p.rowSpan == 1
                    val actualW = if (isSingleCircle) tileW else boxW
                    val actualH = if (isSingleCircle && config.tileSquareLock) tileW else boxH
                    val offX = (boxW - actualW) / 2
                    val offY = (boxH - actualH) / 2
                    view = buildTileView(
                        spec = item.id,
                        colSpan = p.colSpan,
                        rowSpan = p.rowSpan,
                        wPx = actualW,
                        hPx = actualH,
                        accent = accent,
                        activeIconColor = activeIcon,
                        inactiveSurface = inactiveSurface,
                        primaryText = primaryText,
                        secondaryText = secondaryText
                    )
                    lp = LayoutParams(actualW, actualH).apply {
                        leftMargin = left + offX
                        topMargin = top + offY
                    }
                }
            }

            gridCanvas.addView(view, lp)
        }

        rootColumn.addView(gridCanvas, LinearLayout.LayoutParams(usableW, gridHeightPx))
        refreshAllStates()
    }

    private fun buildTileView(
        spec: String,
        colSpan: Int,
        rowSpan: Int,
        wPx: Int,
        hPx: Int,
        accent: Int,
        activeIconColor: Int,
        inactiveSurface: Int,
        primaryText: Int,
        secondaryText: Int
    ): View {
        val iconDrawable = BentoIconDrawable.forContext(context, iconForSpec(spec), primaryText)

        // 1x1 circle / squircle icon tile
        if (colSpan == 1 && rowSpan == 1) {
            val radius = dpF(config.tileRadius).coerceAtMost(minOf(wPx, hPx) / 2f)
            val iconSize = dp(config.tileIconSize).coerceAtMost(minOf(wPx, hPx) - dp(12))
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = makeRipple(inactiveSurface, radius)
                BentoMotion.attachAxionPress(this, 0.90f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                setOnClickListener {
                    BentoMotion.pulsePop(this)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    bridge.clickTile(spec)
                    postDelayed({ refreshTile(spec) }, 180)
                    postDelayed({ refreshTile(spec) }, 520)
                }
                setOnLongClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                    bridge.longClickTile(spec)
                    true
                }
            }
            val iv = ImageView(context).apply { setImageDrawable(iconDrawable) }
            root.addView(iv, LinearLayout.LayoutParams(iconSize, iconSize))
            val labelTv = if (config.tileShowLabel) {
                TextView(context).apply {
                    setTextColor(primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(dp(9), dp(2), dp(9), 0)
                }.also { root.addView(it, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
            } else null
            tileHolders.add(TileHolder(spec, colSpan, rowSpan, root, null, iv, labelTv, null, iconDrawable, 0, radius))
            return root
        }

        // 2x1 / 4x1 horizontal pill tile with split-click icon badge
        if (rowSpan == 1 && colSpan >= 2) {
            val radius = dpF(config.pillRadius).coerceAtMost(minOf(wPx, hPx) / 2f)
            val badgeSize = dp(config.pillBadgeSize).coerceAtMost(hPx - dp(12))
            val iconSize = dp(config.pillIconSize).coerceAtMost(badgeSize - dp(8))
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val padStart = ((hPx - badgeSize) / 2).coerceAtLeast(dp(8))
                setPadding(padStart, 0, dp(14), 0)
                background = makeRipple(inactiveSurface, radius)
                BentoMotion.attachAxionPress(this, 0.95f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                setOnClickListener {
                    BentoMotion.pulsePop(this)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    bridge.openTileDialog(spec)
                    postDelayed({ refreshTile(spec) }, 260)
                }
                setOnLongClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                    bridge.longClickTile(spec)
                    true
                }
            }
            val badge = FrameLayout(context).apply {
                background = makeRipple(accent, badgeSize / 2f)
                BentoMotion.attachAxionPress(this, 0.86f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                setOnClickListener {
                    BentoMotion.pulsePop(this)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    bridge.toggleTileDirect(spec)
                    postDelayed({ refreshTile(spec) }, 200)
                    postDelayed({ refreshTile(spec) }, 560)
                }
                setOnLongClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                    bridge.longClickTile(spec)
                    true
                }
            }
            val iv = ImageView(context).apply { setImageDrawable(iconDrawable) }
            badge.addView(iv, LayoutParams(iconSize, iconSize, Gravity.CENTER))
            root.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))

            val texts = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
            }
            val titleTv = TextView(context).apply {
                setTextColor(primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, config.pillTitleSize.toFloat())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val subTv = TextView(context).apply {
                setTextColor(secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, config.pillSubtitleSize.toFloat())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                visibility = if (config.pillShowSubtitle) View.VISIBLE else View.GONE
            }
            texts.addView(titleTv)
            texts.addView(subTv)
            root.addView(texts, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            tileHolders.add(TileHolder(spec, colSpan, rowSpan, root, badge, iv, titleTv, subTv, iconDrawable, badgeSize, radius))
            return root
        }

        // 1x2 vertical pill OR 2x2 large Bento control card
        val isBigCard = colSpan >= 2 && rowSpan >= 2
        val radius = dpF(if (isBigCard) config.mediaRadius else config.pillRadius).coerceAtMost(minOf(wPx, hPx) / 2f)
        val badgeSize = dp(if (isBigCard) 50 else 44).coerceAtMost(minOf(wPx, hPx) - dp(16))
        val iconSize = (badgeSize * 0.48f).roundToInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (isBigCard) Gravity.START else Gravity.CENTER_HORIZONTAL
            val pad = dp(if (isBigCard) 16 else 10)
            setPadding(pad, pad, pad, pad)
            background = makeRipple(inactiveSurface, radius)
            BentoMotion.attachAxionPress(this, 0.94f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
            setOnClickListener {
                BentoMotion.pulsePop(this)
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                bridge.openTileDialog(spec)
                postDelayed({ refreshTile(spec) }, 220)
                postDelayed({ refreshTile(spec) }, 560)
            }
            setOnLongClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                bridge.longClickTile(spec)
                true
            }
        }
        val badge = FrameLayout(context).apply {
            background = makeRipple(accent, badgeSize / 2f)
            BentoMotion.attachAxionPress(this, 0.86f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
            setOnClickListener {
                BentoMotion.pulsePop(this)
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                bridge.toggleTileDirect(spec)
                postDelayed({ refreshTile(spec) }, 200)
                postDelayed({ refreshTile(spec) }, 560)
            }
            setOnLongClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                bridge.longClickTile(spec)
                true
            }
        }
        val iv = ImageView(context).apply { setImageDrawable(iconDrawable) }
        badge.addView(iv, LayoutParams(iconSize, iconSize, Gravity.CENTER))
        root.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))
        root.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))

        val titleTv = TextView(context).apply {
            setTextColor(primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isBigCard) 15f else 11f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            gravity = if (isBigCard) Gravity.START else Gravity.CENTER
        }
        val subTv = TextView(context).apply {
            setTextColor(secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = if (isBigCard && config.pillShowSubtitle) View.VISIBLE else View.GONE
        }
        root.addView(titleTv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        root.addView(subTv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        tileHolders.add(TileHolder(spec, colSpan, rowSpan, root, badge, iv, titleTv, subTv, iconDrawable, badgeSize, radius))
        return root
    }

    private fun makeHeaderButton(
        icon: BentoIcon,
        sizePx: Int,
        radiusPx: Float,
        bgColor: Int,
        iconColor: Int,
        onClick: (View) -> Unit
    ): View {
        val container = FrameLayout(context).apply {
            background = makeRipple(bgColor, radiusPx.coerceAtMost(sizePx / 2f))
            BentoMotion.attachAxionPress(this, 0.88f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
            setOnClickListener {
                BentoMotion.pulsePop(this)
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                onClick(this)
            }
        }
        val iconSize = (sizePx * 0.46f).roundToInt()
        val iv = ImageView(context).apply {
            setImageDrawable(BentoIconDrawable.forContext(context, icon, iconColor).apply { cutoutColor = bgColor })
        }
        container.addView(iv, LayoutParams(iconSize, iconSize, Gravity.CENTER))
        return container
    }

    private fun showMoreMenu(anchor: View) {
        runCatching {
            val menu = PopupMenu(context, anchor)
            menu.menu.add(0, 1, 0, "Edit Tiles & Layout")
            menu.menu.add(0, 2, 1, "Customize Sizes & Colors")
            menu.menu.add(0, 6, 2, "Running Services")
            menu.menu.add(0, 3, 3, "Switch to Stock QS")
            menu.menu.add(0, 4, 4, "Power Menu")
            menu.menu.add(0, 5, 5, "Refresh Tiles")
            menu.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> onRequestEditMode()
                    2 -> bridge.openCustomizerApp()
                    6 -> bridge.openForegroundServicesDialog()
                    3 -> onRequestToggleStock()
                    4 -> bridge.openPowerMenu()
                    5 -> { bridge.discoverSystemUiGraph(force = true); refreshAllStates() }
                }
                true
            }
            menu.show()
        }
    }

    private fun updateTopClearance() {
        val targetTop = resolveTopPaddingPx()
        if (outerColumn.paddingTop != targetTop) {
            outerColumn.setPadding(0, targetTop, 0, 0)
        }
        val navInsetBot = runCatching {
            rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
        }.getOrDefault(0)
        val safeBot = (dp(config.outerPaddingBottom) + navInsetBot).coerceAtLeast(dp(24))
        if (rootColumn.paddingBottom != safeBot) {
            rootColumn.setPadding(rootColumn.paddingLeft, rootColumn.paddingTop, rootColumn.paddingRight, safeBot)
        }
    }

    fun refreshAllStates() {
        ensureLayoutBuilt()
        updateTopClearance()
        dateTextView?.text = if (config.showHeaderDate) formatToday() else ""
        tileHolders.forEach { applyTileState(it, bridge.readTileState(it.spec)) }
        refreshControls()
        refreshSliders()
        refreshMedia()
    }

    private fun refreshControls() {
        val accent = resolveAccentColor()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val inactiveSurface = resolveInactiveSurface()
        val primaryText = QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#F2F7FA"))

        val rm = bridge.getRingerModeIndex()
        val zen = bridge.isZenMuted()
        ringerSliders.forEach { it.ringerModeIndex = rm; it.zenMuted = zen }

        val autoOn = bridge.isAutoBrightnessEnabled()
        autoBrightControls.forEach { (v, dr) ->
            val r = dpF(config.tileRadius).coerceAtMost(minOf(v.width.takeIf { it > 0 } ?: dp(68), v.height.takeIf { it > 0 } ?: dp(68)) / 2f)
            val bg = if (autoOn) accent else inactiveSurface
            v.background = makeRipple(bg, r)
            dr.iconTint = if (autoOn) activeIcon else primaryText
            dr.cutoutColor = bg
            dr.invalidateSelf()
        }

        val muted = bridge.isVolumeMuted()
        volMuteControls.forEach { (v, dr) ->
            val r = dpF(config.tileRadius).coerceAtMost(minOf(v.width.takeIf { it > 0 } ?: dp(68), v.height.takeIf { it > 0 } ?: dp(68)) / 2f)
            val bg = if (muted) accent else inactiveSurface
            v.background = makeRipple(bg, r)
            dr.iconTint = if (muted) activeIcon else primaryText
            dr.cutoutColor = bg
            dr.invalidateSelf()
        }
    }

    private val tmpLoc = IntArray(2)

    private fun resolveTopPaddingPx(): Int {
        val fallback = dp(config.outerPaddingTop)
        if (!config.autoClearHeader) return fallback
        var detectedBottom = 0
        runCatching {
            rootWindowInsets?.let { wi ->
                val insetTop = wi.getInsets(
                    android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()
                ).top
                if (insetTop > 0) detectedBottom = maxOf(detectedBottom, insetTop)
            }
        }
        runCatching {
            val rv = rootView
            if (rv is ViewGroup) {
                getLocationOnScreen(tmpLoc)
                val selfY = tmpLoc[1]
                val hb = findHeaderBottom(rv, 0, selfY)
                if (hb > detectedBottom) detectedBottom = hb
            }
        }
        val withExtra = if (detectedBottom > 0) detectedBottom + dp(config.extraTopOffset) else 0
        return maxOf(fallback, withExtra)
    }

    private fun findHeaderBottom(group: ViewGroup, depth: Int, selfY: Int): Int {
        if (depth > 6) return 0
        var maxBottom = 0
        val maxAllowedH = (resources.displayMetrics.heightPixels * 0.20f).roundToInt()
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child.visibility != View.VISIBLE || child.tag == "axion_bento_qs_root" || child.tag == "axion_bento_qqs_bar") continue
            val name = child.javaClass.name
            val resName = runCatching {
                if (child.id != View.NO_ID) resources.getResourceEntryName(child.id) else ""
            }.getOrDefault("")
            val isHeader = name.contains("ShadeHeader", true) ||
                resName.contains("split_shade_status_bar", true) ||
                resName.contains("combined_qs_headers", true) ||
                resName.contains("shade_header", true) ||
                resName.contains("qs_header", true)
            if (isHeader && child.height in dp(28)..maxAllowedH) {
                child.getLocationOnScreen(tmpLoc)
                val bottom = (tmpLoc[1] - selfY) + child.height
                if (bottom in dp(32)..maxAllowedH) maxBottom = maxOf(maxBottom, bottom)
            } else if (child is ViewGroup) {
                maxBottom = maxOf(maxBottom, findHeaderBottom(child, depth + 1, selfY))
            }
        }
        return maxBottom
    }

    fun refreshTilePublic(spec: String) = refreshTile(spec)

    private fun refreshTile(spec: String) {
        val state = bridge.readTileState(spec)
        tileHolders.filter { it.spec == spec }.forEach { applyTileState(it, state) }
    }

    private fun applyTileState(holder: TileHolder, state: TileUiState) {
        val accent = resolveAccentColor()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val inactiveSurface = resolveInactiveSurface()
        val primaryText = QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#F2F7FA"))

        if (holder.badge != null) {
            val badgeBg = if (state.active) accent else QsConfig.applyAlpha(Color.WHITE, 38)
            holder.badge.background = makeRipple(badgeBg, holder.badgeSizePx / 2f)
            holder.drawable.iconTint = if (state.active) activeIcon else primaryText
            holder.drawable.cutoutColor = if (state.active) accent else Color.parseColor("#2A353B")
            holder.titleView?.text = state.label
            if (config.pillShowSubtitle && state.subtitle.isNotBlank() && (holder.rowSpan == 1 || holder.colSpan >= 2)) {
                holder.subtitleView?.text = state.subtitle
                holder.subtitleView?.visibility = View.VISIBLE
            } else {
                holder.subtitleView?.visibility = View.GONE
            }
        } else {
            val bgColor = if (state.active) accent else inactiveSurface
            holder.root.background = makeRipple(bgColor, holder.cornerRadiusPx)
            holder.drawable.iconTint = if (state.active) activeIcon else primaryText
            holder.drawable.cutoutColor = bgColor
            holder.titleView?.text = state.label
            holder.titleView?.setTextColor(if (state.active) activeIcon else primaryText)
        }
        holder.iconView.invalidate()
    }

    fun refreshSliders() {
        val vp = bridge.getVolumeProgress()
        val bp = bridge.getBrightnessProgress()
        volumeSliders.forEach { it.progress = vp }
        brightnessSliders.forEach { it.progress = bp }
    }

    fun refreshMedia() {
        if (!isShown) return
        applyMediaState(bridge.readMediaState())
    }

    fun applyMediaState(m: com.axionqs.bento.hook.MediaUiState) {
        mediaCards.forEach { it.updateMedia(m.title, m.artist, m.playing, m.art, m.positionMs, m.durationMs, m.packageName) }
        compactMedias.forEach { it.updateMedia(m.title, m.artist, m.playing, m.art) }
    }

    private fun makeRipple(color: Int, cornerRadius: Float): RippleDrawable {
        val content = GradientDrawable().apply { setColor(color); this.cornerRadius = cornerRadius }
        val mask = GradientDrawable().apply { setColor(Color.WHITE); this.cornerRadius = cornerRadius }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(65, 255, 255, 255)), content, mask)
    }

    private fun formatToday(): String =
        SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date())
}
