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

    private val pager = QsHorizontalPager(context).apply {
        clipChildren = true
        clipToPadding = true
        onPageChanged = { page -> updatePageDots(page) }
    }
    private val dotsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        visibility = View.GONE
    }
    private val pageDotViews = mutableListOf<View>()
    private var lastPanelOpenMs = 0L
    private var usingPagedMode = false

    fun notifyPanelOpened() {
        lastPanelOpenMs = android.os.SystemClock.uptimeMillis()
    }

    private fun isTouchGuarded(): Boolean {
        if (!config.accidentalTouchGuard) return false
        val now = android.os.SystemClock.uptimeMillis()
        return (now - lastPanelOpenMs) < 160L || (usingPagedMode && pager.isRecentSwipe(160L))
    }

    private fun updatePageDots(activeIdx: Int) {
        if (pageDotViews.isEmpty()) return
        val pal = currentPalette()
        val inactiveColor = if (pal.isDark) Color.argb(95, 255, 255, 255) else Color.argb(72, 17, 28, 34)
        pageDotViews.forEachIndexed { idx, v ->
            val sel = idx == activeIdx
            val w = if (sel) dp(18) else dp(6)
            val lp = (v.layoutParams as? LinearLayout.LayoutParams) ?: LinearLayout.LayoutParams(w, dp(6))
            if (lp.width != w) {
                lp.width = w
                lp.height = dp(6)
                v.layoutParams = lp
            }
            v.background = GradientDrawable().apply {
                setColor(if (sel) pal.accent else inactiveColor)
                cornerRadius = 999f
            }
        }
        mediaCards.forEach { it.kickWaveAnimation() }
    }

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

    private data class ControlHolder(
        val view: View,
        val drawable: BentoIconDrawable,
        val cornerRadiusPx: Float,
        val style: com.axionqs.bento.config.TileStyle?
    )

    private val mediaCards = mutableListOf<MediaCardView>()
    private val compactMedias = mutableListOf<CompactMediaView>()
    private val volumeSliders = mutableListOf<VerticalSliderView>()
    private val brightnessSliders = mutableListOf<VerticalSliderView>()
    private val ringerSliders = mutableListOf<RingerSliderView>()
    private val autoBrightControls = mutableListOf<ControlHolder>()
    private val volMuteControls = mutableListOf<ControlHolder>()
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
        val cornerRadiusPx: Float,
        val style: com.axionqs.bento.config.TileStyle? = null
    )

    private var lastBuiltWidthPx = -1
    private var lastBuiltOrientation = -1
    private var lastUiNightMask = -1
    private var lastConfigJson = ""
    var lastBuildError: String? = null
        private set

    private fun currentNightMask(): Int =
        resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK

    private fun isLandscapeView(): Boolean {
        val cfgOrient = resources.configuration.orientation
        if (cfgOrient == Configuration.ORIENTATION_LANDSCAPE) return true
        if (cfgOrient == Configuration.ORIENTATION_PORTRAIT) return false
        val dm = resources.displayMetrics
        return dm.widthPixels > dm.heightPixels
    }

    private fun horizontalInsets(): Pair<Int, Int> = runCatching {
        val wi = rootWindowInsets ?: return@runCatching 0 to 0
        val ins = wi.getInsets(
            android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
        )
        ins.left to ins.right
    }.getOrDefault(0 to 0)

    private fun currentPalette() = config.resolvePalette(context)

    init {
        clipChildren = true
        clipToPadding = true
        scrollView.addView(rootColumn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerColumn.addView(headerSlot, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerColumn.addView(pager, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        outerColumn.addView(dotsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerColumn.addView(scrollView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(outerColumn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        setOnApplyWindowInsetsListener { _, insets ->
            post { updateTopClearance() }
            insets
        }
        applyPanelBackground()
        val initJson = config.toJson()
        lastConfigJson = initJson
        lastBuiltOrientation = resources.configuration.orientation
        lastUiNightMask = currentNightMask()
        val initW = resources.displayMetrics.widthPixels
        if (initW > 0) rebuildLayoutSafe(initW)
    }

    fun contentItemCount(): Int =
        tileHolders.size + mediaCards.size + compactMedias.size +
            volumeSliders.size + brightnessSliders.size + ringerSliders.size +
            autoBrightControls.size + volMuteControls.size

    fun isLayoutEmpty(): Boolean =
        (pager.childCount == 0 && rootColumn.childCount == 0) || contentItemCount() == 0

    fun ensureLayoutBuilt() {
        val curOrient = resources.configuration.orientation
        val curNight = currentNightMask()
        if (isLayoutEmpty() || curOrient != lastBuiltOrientation || curNight != lastUiNightMask) {
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            if (w > 0) {
                if (width > 0) lastBuiltWidthPx = w
                lastBuiltOrientation = curOrient
                lastUiNightMask = curNight
                applyPanelBackground()
                rebuildLayoutSafe(w)
            }
        }
    }

    fun updateConfig(newConfig: QsConfig, forceRebuild: Boolean = false) {
        val json = newConfig.toJson()
        if (!forceRebuild && json == lastConfigJson && !isLayoutEmpty()) return
        config = newConfig
        lastConfigJson = json
        lastBuiltOrientation = resources.configuration.orientation
        lastUiNightMask = currentNightMask()
        applyPanelBackground()
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) {
            if (width > 0) lastBuiltWidthPx = w
            rebuildLayoutSafe(w)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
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
        val curOrient = resources.configuration.orientation
        val curNight = currentNightMask()
        if (w > 0 && (w != lastBuiltWidthPx || curOrient != lastBuiltOrientation || curNight != lastUiNightMask || isLayoutEmpty())) {
            lastBuiltWidthPx = w
            lastBuiltOrientation = curOrient
            lastUiNightMask = curNight
            applyPanelBackground()
            rebuildLayoutSafe(w)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        lastBuiltWidthPx = -1
        post {
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            if (w > 0) {
                lastBuiltWidthPx = w
                lastBuiltOrientation = resources.configuration.orientation
                lastUiNightMask = currentNightMask()
                applyPanelBackground()
                rebuildLayoutSafe(w)
            }
        }
    }

    private fun applyPanelBackground() {
        val pal = currentPalette()
        val base = pal.panelBase
        val alpha = pal.panelAlpha
        if (alpha <= 0) {
            background = null
        } else if (config.panelTranslucentMode) {
            val topA = (alpha * 0.42f).roundToInt().coerceIn(0, 255)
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
        pager.removeAllViews()
        dotsRow.removeAllViews()
        pageDotViews.clear()
        tileHolders.clear()
        mediaCards.clear()
        compactMedias.clear()
        volumeSliders.clear()
        brightnessSliders.clear()
        ringerSliders.clear()
        autoBrightControls.clear()
        volMuteControls.clear()
        dateTextView = null

        val pal = currentPalette()
        val isLand = isLandscapeView()
        val isSplitLand = isLand && config.landscapeSplitShade
        val (insetL, insetR) = horizontalInsets()
        val padH = dp(if (isLand) config.outerPaddingH.coerceAtMost(16) else config.outerPaddingH)
        val padL = padH + insetL
        val padR = if (isSplitLand) dp(10) else padH + insetR
        val padTop = resolveTopPaddingPx(isLand)
        val padBot = dp(if (isLand) config.outerPaddingBottom.coerceAtMost(18) else config.outerPaddingBottom)
        outerColumn.setPadding(0, padTop, 0, 0)
        val contentTopPad = if (config.showHeader) dp((config.headerBottomGap - 8).coerceAtLeast(0)) else 0
        val navInsetBot = runCatching {
            rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
        }.getOrDefault(0)
        val safeBot = (padBot + navInsetBot).coerceAtLeast(dp(if (isLand) 18 else 24))

        val gapH = dp(if (isLand) config.gapH.coerceAtMost(12) else config.gapH)
        val baseGapV = dp(if (isLand) config.gapV.coerceAtMost(12) else config.gapV)
        val cols = config.effectiveColumns(isLand)
        val effectiveTotalW = if (isSplitLand && totalWidthPx > resources.displayMetrics.widthPixels * 0.7f) {
            (totalWidthPx * 0.50f).roundToInt()
        } else totalWidthPx
        val usableW = (effectiveTotalW - padL - padR).coerceAtLeast(dp(220))
        val cellW = ((usableW - gapH * (cols - 1)) / cols.toFloat()).roundToInt().coerceAtLeast(dp(44))
        val maxLandCell = dp(if (isSplitLand) 88 else 74)
        val effectiveCellSize = if (isLand) cellW.coerceAtMost(maxLandCell) else cellW
        val rawTileW = (effectiveCellSize * (config.tileWidthPercent / 100f)).roundToInt().coerceAtLeast(dp(40))
        val baseRowUnitH = if (isLand) {
            minOf(if (config.tileSquareLock) rawTileW else dp(config.tileHeight), dp(if (isSplitLand) 74 else 64))
        } else {
            if (config.tileSquareLock) rawTileW else dp(config.tileHeight)
        }
        val basePillH = if (isLand) dp(config.pillHeight.coerceAtMost(if (isSplitLand) 68 else 62)) else dp(config.pillHeight)
        val baseMediaH = if (isLand) dp(config.mediaHeight.coerceAtMost(if (isSplitLand) 148 else 136)) else dp(config.mediaHeight)
        val baseSliderH = if (isLand) dp(config.sliderHeight.coerceAtMost(if (isSplitLand) 148 else 136)) else dp(config.sliderHeight)

        val accent = pal.accent
        val activeIcon = pal.activeIcon
        val inactiveSurface = pal.inactiveSurface
        val mediaSurface = pal.mediaSurface
        val sliderTrack = pal.sliderTrack
        val primaryText = pal.primaryText
        val secondaryText = pal.secondaryText

        // ---- 1) Pinned Header Row (stays cleanly below ShadeHeader) ----
        var headerEstH = 0
        if (config.showHeader) {
            headerSlot.visibility = View.VISIBLE
            val headerBotPad = dp(if (isLand) 6 else config.headerBottomGap.coerceAtMost(8))
            headerSlot.setPadding(padL, 0, padR, headerBotPad)
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dateTv = TextView(context).apply {
                text = if (config.showHeaderDate || isLand) formatToday() else ""
                setTextColor(primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLand) 14f else config.headerDateSize.toFloat())
            }
            dateTextView = dateTv
            header.addView(dateTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val btnSize = dp(if (isLand) config.headerBtnSize.coerceAtMost(34) else config.headerBtnSize)
            val btnRadius = dpF(config.headerBtnRadius)
            val btnGap = dp(8)
            headerEstH = btnSize + headerBotPad + contentTopPad

            header.addView(
                makeHeaderButton(BentoIcon.EDIT, btnSize, btnRadius, inactiveSurface, primaryText) {
                    if (!isTouchGuarded()) onRequestEditMode()
                },
                LinearLayout.LayoutParams(btnSize, btnSize).apply { marginEnd = btnGap }
            )
            header.addView(
                makeHeaderButton(BentoIcon.SETTINGS, btnSize, btnRadius, inactiveSurface, primaryText) {
                    if (!isTouchGuarded()) bridge.openSettings()
                }.apply {
                    setOnLongClickListener { bridge.openCustomizerApp(); true }
                },
                LinearLayout.LayoutParams(btnSize, btnSize).apply { marginEnd = btnGap }
            )
            header.addView(
                makeHeaderButton(BentoIcon.MORE, btnSize, btnRadius, inactiveSurface, primaryText) { v ->
                    if (!isTouchGuarded()) showMoreMenu(v)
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
            headerEstH = contentTopPad
        }

        // ---- 2) Dynamic 2D Bento Grid (Horizontal Paged in Portrait vs Vertical Scroll in Landscape/Legacy) ----
        val availableSpecs = bridge.getTileOrderFromSystem(config.tileOrder)
        val filteredLayout = config.resolvedFullLayout(availableSpecs).filter { item ->
            when {
                item.isMedia -> config.showMediaCard
                item.isSlider -> config.showVerticalSliders
                else -> true
            }
        }
        val rawLayout = if (filteredLayout.isNotEmpty()) filteredLayout else BentoItem.defaultFullLayout(availableSpecs)

        usingPagedMode = !isLand && config.qsHorizontalPaging

        fun buildGridPage(
            packed: com.axionqs.bento.config.PackedBentoGrid,
            rowUnitH: Int,
            pillH: Int,
            mediaH: Int,
            sliderH: Int,
            gapV: Int,
            tileW: Int
        ): Pair<FrameLayout, Int> {
            val gridCanvas = FrameLayout(context)
            val rowHeights = IntArray(packed.totalRows) { r ->
                val overlapping = packed.placements.filter { it.row <= r && r < it.row + it.rowSpan }
                val hasCircle = overlapping.any { !it.item.isWidget && it.colSpan == 1 && it.rowSpan == 1 }
                val hasPill = overlapping.any { (!it.item.isWidget || it.item.isRinger) && it.colSpan >= 2 && it.rowSpan == 1 }
                val hasMedia2x2 = overlapping.any { it.item.isMedia && it.rowSpan >= 2 }
                val hasSlider1x2 = overlapping.any { it.item.isSlider && it.rowSpan >= 2 }
                when {
                    hasPill && !hasCircle -> pillH
                    hasMedia2x2 && !hasCircle && !hasPill -> ((mediaH - gapV) / 2).coerceAtLeast(dp(44))
                    hasSlider1x2 && !hasCircle && !hasPill && !hasMedia2x2 -> ((sliderH - gapV) / 2).coerceAtLeast(dp(44))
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
                val st = item.style
                val view: View
                val lp: LayoutParams

                when {
                    item.isMedia -> {
                        val tapAction: () -> Unit = {
                            if (!isTouchGuarded()) {
                                if (config.mediaPopupOnLongPress) bridge.openMediaApp()
                                else openExpandedMediaPopup(accent, activeIcon)
                            }
                        }
                        val longAction: () -> Unit = {
                            if (!isTouchGuarded()) {
                                if (config.mediaPopupOnLongPress) openExpandedMediaPopup(accent, activeIcon)
                                else bridge.openMediaApp()
                            }
                        }
                        val effRadius = dpF(if (st != null && st.radiusDp >= 0) st.radiusDp else if (p.colSpan == 1 && p.rowSpan == 1) config.tileRadius else config.mediaRadius)
                        val baseMedia = if (st?.inactiveBgHex?.isNotEmpty() == true) {
                            QsConfig.parseColorSafe(st.inactiveBgHex, mediaSurface)
                        } else mediaSurface
                        val effSurface = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseMedia, st.bgAlpha) else baseMedia
                        val wBorder = makeBorderForeground(effRadius, st, pal)
                        if (p.colSpan >= 2 && p.rowSpan >= 2) {
                            val mc = MediaCardView(context).apply {
                                cornerRadiusPx = effRadius
                                surfaceColor = effSurface
                                cardPaddingPx = dp(config.mediaPadding)
                                accentColor = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent
                                activeIconColor = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, activeIcon) else activeIcon
                                mediaStyle = config.mediaStyle
                                artDimPercent = config.mediaArtDim
                                showSeekBar = config.mediaShowSeekBar
                                trimLetterbox = config.mediaTrimLetterbox
                                hapticsEnabled = config.sliderHaptics
                                accidentalTouchGuard = config.accidentalTouchGuard
                                this.primaryTextColor = primaryText
                                this.secondaryTextColor = secondaryText
                                applyPlayBtnConfig(config)
                                if (wBorder != null) foreground = wBorder
                                onPrevClick = { if (!isTouchGuarded()) { bridge.mediaPrev(); postDelayed({ refreshMedia() }, 200) } }
                                onPlayPauseClick = { if (!isTouchGuarded()) { bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 200) } }
                                onNextClick = { if (!isTouchGuarded()) { bridge.mediaNext(); postDelayed({ refreshMedia() }, 200) } }
                                onSeekTo = { pos -> bridge.seekMedia(pos); postDelayed({ refreshMedia() }, 180) }
                                onOutputClick = { if (!isTouchGuarded()) bridge.openMediaOutput() }
                                onCardClick = tapAction
                                onCardLongClick = longAction
                            }
                            mediaCards.add(mc)
                            view = mc
                        } else {
                            val cm = CompactMediaView(context, p.colSpan, p.rowSpan).apply {
                                cornerRadiusPx = effRadius
                                surfaceColor = effSurface
                                trimLetterbox = config.mediaTrimLetterbox
                                artDimPercent = config.mediaArtDim
                                hapticsEnabled = config.sliderHaptics
                                this.primaryTextColor = primaryText
                                if (wBorder != null) foreground = wBorder
                                onPrevClick = { if (!isTouchGuarded()) { bridge.mediaPrev(); postDelayed({ refreshMedia() }, 200) } }
                                onPlayPauseClick = { if (!isTouchGuarded()) { bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 200) } }
                                onNextClick = { if (!isTouchGuarded()) { bridge.mediaNext(); postDelayed({ refreshMedia() }, 200) } }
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
                        val slRadius = dpF(if (st != null && st.radiusDp >= 0) st.radiusDp else config.sliderRadius)
                        val baseTrack = if (st?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveBgHex, sliderTrack) else sliderTrack
                        val baseFill = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent
                        val effTrack = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseTrack, st.bgAlpha) else baseTrack
                        val effFill = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseFill, st.bgAlpha) else baseFill
                        val wBorder = makeBorderForeground(slRadius, st, pal)
                        val sl = VerticalSliderView(context, if (isVol) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS).apply {
                            cornerRadiusPx = slRadius
                            sliderStyle = config.sliderStyle
                            trackColor = effTrack
                            fillColor = effFill
                            iconColorOnFill = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, activeIcon) else activeIcon
                            iconColorOnTrack = if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, primaryText) else primaryText
                            iconSizePx = dpF(if (st != null && st.iconSizeDp > 0) st.iconSizeDp else config.sliderIconSize)
                            hapticsEnabled = config.sliderHaptics
                            accidentalTouchGuard = config.accidentalTouchGuard
                            showPercentOnLarge = (p.colSpan >= 2 && p.rowSpan >= 2) || p.colSpan >= 4
                            if (wBorder != null) foreground = wBorder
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
                                if (!isTouchGuarded()) {
                                    if (isVol) {
                                        bridge.toggleVolumeMute()
                                        postDelayed({ refreshSliders() }, 60)
                                    } else {
                                        bridge.toggleAutoBrightness()
                                        postDelayed({ refreshControls() }, 60)
                                    }
                                }
                            }
                        }
                        if (isVol) volumeSliders.add(sl) else brightnessSliders.add(sl)
                        val isTallSingle = p.colSpan == 1 && p.rowSpan >= 2
                        val sliderBaseW = if (isLand) minOf(cellW, dp(88)) else cellW
                        val actualW = if (isTallSingle) (sliderBaseW * (config.sliderWidthPercent / 100f)).roundToInt().coerceAtLeast(dp(36)) else boxW
                        val offsetX = if (isTallSingle) (boxW - actualW) / 2 else 0
                        view = sl
                        lp = LayoutParams(actualW, boxH).apply {
                            leftMargin = left + offsetX
                            topMargin = top
                        }
                    }

                    item.isRinger -> {
                        val rsRadius = dpF(if (st != null && st.radiusDp >= 0) st.radiusDp else config.pillRadius)
                        val baseRsSurf = if (st?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveBgHex, inactiveSurface) else inactiveSurface
                        val baseRsAct = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent
                        val wBorder = makeBorderForeground(rsRadius, st, pal)
                        val rs = RingerSliderView(context).apply {
                            surfaceColor = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseRsSurf, st.bgAlpha) else baseRsSurf
                            activeColor = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseRsAct, st.bgAlpha) else baseRsAct
                            activeIconColor = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, activeIcon) else activeIcon
                            inactiveIconColor = if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, primaryText) else primaryText
                            cornerRadiusPx = rsRadius
                            hapticsEnabled = config.sliderHaptics
                            accidentalTouchGuard = config.accidentalTouchGuard
                            if (wBorder != null) foreground = wBorder
                            setModeImmediate(bridge.getRingerModeIndex())
                            zenMuted = bridge.isZenMuted()
                            onModeSelected = { idx ->
                                if (!isTouchGuarded()) {
                                    bridge.setRingerModeIndex(idx)
                                    postDelayed({ refreshControls() }, 120)
                                }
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
                        val radius = dpF(if (st != null && st.radiusDp >= 0) st.radiusDp else config.tileRadius).coerceAtMost(minOf(actualW, actualH) / 2f)
                        val iconSize = dp(if (st != null && st.iconSizeDp > 0) st.iconSizeDp else config.tileIconSize).coerceAtMost(minOf(actualW, actualH) - dp(12))
                        val drawable = BentoIconDrawable.forContext(
                            context,
                            if (isAuto) BentoIcon.AUTO_BRIGHTNESS else BentoIcon.VOLUME_MUTE,
                            primaryText
                        )
                        val btn = FrameLayout(context).apply {
                            background = makeRipple(inactiveSurface, radius)
                            BentoMotion.attachAxionPress(this, 0.90f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                            setOnClickListener {
                                if (isTouchGuarded()) return@setOnClickListener
                                BentoMotion.pulsePop(this)
                                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                                if (isAuto) bridge.toggleAutoBrightness() else bridge.toggleVolumeMute()
                                postDelayed({ refreshControls(); refreshSliders() }, 90)
                            }
                        }
                        btn.addView(ImageView(context).apply { setImageDrawable(drawable) }, LayoutParams(iconSize, iconSize, Gravity.CENTER))
                        val ch = ControlHolder(btn, drawable, radius, st)
                        if (isAuto) autoBrightControls.add(ch) else volMuteControls.add(ch)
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
                            secondaryText = secondaryText,
                            style = st
                        )
                        lp = LayoutParams(actualW, actualH).apply {
                            leftMargin = left + offX
                            topMargin = top + offY
                        }
                    }
                }

                gridCanvas.addView(view, lp)
            }
            return gridCanvas to gridHeightPx
        }

        if (usingPagedMode) {
            scrollView.visibility = View.GONE
            pager.visibility = View.VISIBLE
            val rowsPerPage = config.qsRowsPerPage.coerceIn(3, 7)
            val pages = BentoGridPacker.packPaged(rawLayout, cols, rowsPerPage)
            val showDots = pages.size > 1
            val dotsH = if (showDots) dp(24) else dp(6)
            val screenH = if (height > dp(320)) height else resources.displayMetrics.heightPixels
            val availH = (screenH - padTop - headerEstH - dotsH - safeBot).coerceAtLeast(dp(240))

            // Compute natural height of the tallest page; auto-scale proportionally so all rows fit cleanly
            fun pageNatH(pg: com.axionqs.bento.config.PackedBentoGrid): Int {
                var sum = 0
                for (r in 0 until pg.totalRows) {
                    val ov = pg.placements.filter { it.row <= r && r < it.row + it.rowSpan }
                    val hasC = ov.any { !it.item.isWidget && it.colSpan == 1 && it.rowSpan == 1 }
                    val hasP = ov.any { (!it.item.isWidget || it.item.isRinger) && it.colSpan >= 2 && it.rowSpan == 1 }
                    val hasM = ov.any { it.item.isMedia && it.rowSpan >= 2 }
                    val hasS = ov.any { it.item.isSlider && it.rowSpan >= 2 }
                    sum += when {
                        hasP && !hasC -> basePillH
                        hasM && !hasC && !hasP -> ((baseMediaH - baseGapV) / 2).coerceAtLeast(dp(44))
                        hasS && !hasC && !hasP && !hasM -> ((baseSliderH - baseGapV) / 2).coerceAtLeast(dp(44))
                        else -> baseRowUnitH
                    }
                    if (r < pg.totalRows - 1) sum += baseGapV
                }
                return sum
            }
            val maxNatH = pages.maxOfOrNull { pageNatH(it) } ?: 0
            val fitScale = if (maxNatH > availH && maxNatH > 0) (availH.toFloat() / maxNatH.toFloat()).coerceIn(0.68f, 1f) else 1f
            val rowUnitH = (baseRowUnitH * fitScale).roundToInt()
            val pillH = (basePillH * fitScale).roundToInt()
            val mediaH = (baseMediaH * fitScale).roundToInt()
            val sliderH = (baseSliderH * fitScale).roundToInt()
            val gapV = (baseGapV * fitScale).roundToInt()
            val tileW = if (config.tileSquareLock) minOf(rawTileW, rowUnitH) else rawTileW

            val pageViews = pages.map { pg ->
                val (grid, gridH) = buildGridPage(pg, rowUnitH, pillH, mediaH, sliderH, gapV, tileW)
                FrameLayout(context).apply {
                    setPadding(padL, contentTopPad, padR, 0)
                    addView(grid, LayoutParams(usableW, gridH))
                }
            }
            val prevPg = pager.currentPage.coerceIn(0, (pageViews.size - 1).coerceAtLeast(0))
            pager.setPages(pageViews, prevPg)

            if (showDots) {
                dotsRow.visibility = View.VISIBLE
                dotsRow.setPadding(0, dp(8), 0, safeBot)
                pages.indices.forEach { idx ->
                    val dot = View(context).apply {
                        setOnClickListener { pager.setCurrentPage(idx, smooth = true) }
                    }
                    pageDotViews.add(dot)
                    dotsRow.addView(dot, LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                        if (idx > 0) marginStart = dp(6)
                    })
                }
                updatePageDots(prevPg)
            } else {
                dotsRow.visibility = View.GONE
                dotsRow.setPadding(0, 0, 0, safeBot)
                pager.setPadding(0, 0, 0, safeBot)
            }
            if (showDots) pager.setPadding(0, 0, 0, 0)
        } else {
            pager.visibility = View.GONE
            dotsRow.visibility = View.GONE
            scrollView.visibility = View.VISIBLE
            rootColumn.setPadding(padL, contentTopPad, padR, safeBot)
            val isCustomLayout = config.qsLayoutJson.isNotBlank()
            val layoutItems = if (!isCustomLayout && !isLand) {
                val widgets = rawLayout.filter { it.isWidget }
                val tiles = rawLayout.filter { !it.isWidget }
                val maxExtra = (config.maxIconTileRows * cols + 4).coerceAtLeast(cols)
                widgets + tiles.take(maxExtra)
            } else rawLayout
            val packed = BentoGridPacker.pack(layoutItems, cols)
            val tileW = if (isLand && config.tileSquareLock) minOf(rawTileW, baseRowUnitH) else rawTileW
            val (grid, gridH) = buildGridPage(packed, baseRowUnitH, basePillH, baseMediaH, baseSliderH, baseGapV, tileW)
            rootColumn.addView(grid, LinearLayout.LayoutParams(usableW, gridH))
        }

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
        secondaryText: Int,
        style: com.axionqs.bento.config.TileStyle? = null
    ): View {
        val iconDrawable = BentoIconDrawable.forContext(context, iconForSpec(spec), primaryText)
        val effRadiusDp = if (style != null && style.radiusDp >= 0) style.radiusDp else config.tileRadius
        val effPillRadiusDp = if (style != null && style.radiusDp >= 0) style.radiusDp else config.pillRadius
        val effShowSingleLabel = when (style?.showLabel ?: -1) {
            1 -> true
            0 -> false
            else -> config.tileShowLabel
        }
        val effShowPillTitle = (style?.showLabel ?: -1) != 0
        val effShowSubtitle = when (style?.showSubtitle ?: -1) {
            1 -> true
            0 -> false
            else -> config.pillShowSubtitle
        }
        val effTitleSp = if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else config.pillTitleSize.toFloat()
        val effSubSp = if (style != null && style.subtitleSizeSp > 0) style.subtitleSizeSp.toFloat() else config.pillSubtitleSize.toFloat()

        // 1x1 circle / squircle icon tile
        if (colSpan == 1 && rowSpan == 1) {
            val radius = dpF(effRadiusDp).coerceAtMost(minOf(wPx, hPx) / 2f)
            val iconSize = dp(if (style != null && style.iconSizeDp > 0) style.iconSizeDp else config.tileIconSize).coerceAtMost(minOf(wPx, hPx) - dp(12))
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = makeRipple(inactiveSurface, radius)
                BentoMotion.attachAxionPress(this, 0.90f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                setOnClickListener {
                    if (isTouchGuarded()) return@setOnClickListener
                    BentoMotion.pulsePop(this)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    bridge.clickTile(spec)
                    postDelayed({ refreshTile(spec) }, 180)
                    postDelayed({ refreshTile(spec) }, 520)
                }
                setOnLongClickListener {
                    if (isTouchGuarded()) return@setOnLongClickListener true
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                    bridge.longClickTile(spec)
                    true
                }
            }
            val iv = ImageView(context).apply { setImageDrawable(iconDrawable) }
            root.addView(iv, LinearLayout.LayoutParams(iconSize, iconSize))
            val labelTv = if (effShowSingleLabel) {
                TextView(context).apply {
                    setTextColor(primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else 8.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(dp(9), dp(2), dp(9), 0)
                }.also { root.addView(it, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
            } else null
            tileHolders.add(TileHolder(spec, colSpan, rowSpan, root, null, iv, labelTv, null, iconDrawable, 0, radius, style))
            return root
        }

        // 2x1 / 4x1 horizontal pill tile with split-click icon badge
        if (rowSpan == 1 && colSpan >= 2) {
            val radius = dpF(effPillRadiusDp).coerceAtMost(minOf(wPx, hPx) / 2f)
            val badgeSize = dp(if (style != null && style.badgeSizeDp > 0) style.badgeSizeDp else config.pillBadgeSize).coerceAtMost(hPx - dp(12))
            val iconSize = dp(if (style != null && style.iconSizeDp > 0) style.iconSizeDp else config.pillIconSize).coerceAtMost(badgeSize - dp(8))
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val padStart = ((hPx - badgeSize) / 2).coerceAtLeast(dp(8))
                setPadding(padStart, 0, dp(14), 0)
                background = makeRipple(inactiveSurface, radius)
                BentoMotion.attachAxionPress(this, 0.95f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                setOnClickListener {
                    if (isTouchGuarded()) return@setOnClickListener
                    BentoMotion.pulsePop(this)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    bridge.openTileDialog(spec)
                    postDelayed({ refreshTile(spec) }, 260)
                }
                setOnLongClickListener {
                    if (isTouchGuarded()) return@setOnLongClickListener true
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                    bridge.longClickTile(spec)
                    true
                }
            }
            val badge = FrameLayout(context).apply {
                background = makeRipple(accent, badgeSize / 2f)
                BentoMotion.attachAxionPress(this, 0.86f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                setOnClickListener {
                    if (isTouchGuarded()) return@setOnClickListener
                    BentoMotion.pulsePop(this)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    bridge.toggleTileDirect(spec)
                    postDelayed({ refreshTile(spec) }, 200)
                    postDelayed({ refreshTile(spec) }, 560)
                }
                setOnLongClickListener {
                    if (isTouchGuarded()) return@setOnLongClickListener true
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, effTitleSp)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                visibility = if (effShowPillTitle) View.VISIBLE else View.GONE
            }
            val subTv = TextView(context).apply {
                setTextColor(secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, effSubSp)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                visibility = if (effShowSubtitle) View.VISIBLE else View.GONE
            }
            texts.addView(titleTv)
            texts.addView(subTv)
            root.addView(texts, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            tileHolders.add(TileHolder(spec, colSpan, rowSpan, root, badge, iv, titleTv, subTv, iconDrawable, badgeSize, radius, style))
            return root
        }

        // 1x2 vertical pill OR 2x2 large Bento control card
        val isBigCard = colSpan >= 2 && rowSpan >= 2
        val radius = dpF(if (style != null && style.radiusDp >= 0) style.radiusDp else if (isBigCard) config.mediaRadius else config.pillRadius).coerceAtMost(minOf(wPx, hPx) / 2f)
        val badgeSize = dp(if (style != null && style.badgeSizeDp > 0) style.badgeSizeDp else if (isBigCard) 50 else 44).coerceAtMost(minOf(wPx, hPx) - dp(16))
        val iconSize = if (style != null && style.iconSizeDp > 0) dp(style.iconSizeDp).coerceAtMost(badgeSize - dp(6)) else (badgeSize * 0.48f).roundToInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (isBigCard) Gravity.START else Gravity.CENTER_HORIZONTAL
            val pad = dp(if (isBigCard) 16 else 10)
            setPadding(pad, pad, pad, pad)
            background = makeRipple(inactiveSurface, radius)
            BentoMotion.attachAxionPress(this, 0.94f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
            setOnClickListener {
                if (isTouchGuarded()) return@setOnClickListener
                BentoMotion.pulsePop(this)
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                bridge.openTileDialog(spec)
                postDelayed({ refreshTile(spec) }, 220)
                postDelayed({ refreshTile(spec) }, 560)
            }
            setOnLongClickListener {
                if (isTouchGuarded()) return@setOnLongClickListener true
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                bridge.longClickTile(spec)
                true
            }
        }
        val badge = FrameLayout(context).apply {
            background = makeRipple(accent, badgeSize / 2f)
            BentoMotion.attachAxionPress(this, 0.86f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
            setOnClickListener {
                if (isTouchGuarded()) return@setOnClickListener
                BentoMotion.pulsePop(this)
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                bridge.toggleTileDirect(spec)
                postDelayed({ refreshTile(spec) }, 200)
                postDelayed({ refreshTile(spec) }, 560)
            }
            setOnLongClickListener {
                if (isTouchGuarded()) return@setOnLongClickListener true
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else if (isBigCard) 15f else 11f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            gravity = if (isBigCard) Gravity.START else Gravity.CENTER
            visibility = if (effShowPillTitle) View.VISIBLE else View.GONE
        }
        val subTv = TextView(context).apply {
            setTextColor(secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, effSubSp)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = if (isBigCard && effShowSubtitle) View.VISIBLE else View.GONE
        }
        root.addView(titleTv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        root.addView(subTv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        tileHolders.add(TileHolder(spec, colSpan, rowSpan, root, badge, iv, titleTv, subTv, iconDrawable, badgeSize, radius, style))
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
        val isLand = isLandscapeView()
        val isSplitLand = isLand && config.landscapeSplitShade
        val targetTop = resolveTopPaddingPx(isLand)
        if (outerColumn.paddingTop != targetTop) {
            outerColumn.setPadding(0, targetTop, 0, 0)
        }
        val (insetL, insetR) = horizontalInsets()
        val padH = dp(if (isLand) config.outerPaddingH.coerceAtMost(16) else config.outerPaddingH)
        val padL = padH + insetL
        val padR = if (isSplitLand) dp(10) else padH + insetR
        val navInsetBot = runCatching {
            rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
        }.getOrDefault(0)
        val padBot = dp(if (isLand) config.outerPaddingBottom.coerceAtMost(18) else config.outerPaddingBottom)
        val safeBot = (padBot + navInsetBot).coerceAtLeast(dp(if (isLand) 18 else 24))
        if (rootColumn.paddingLeft != padL || rootColumn.paddingRight != padR || rootColumn.paddingBottom != safeBot) {
            rootColumn.setPadding(padL, rootColumn.paddingTop, padR, safeBot)
        }
        if (config.showHeader && (headerSlot.paddingLeft != padL || headerSlot.paddingRight != padR)) {
            headerSlot.setPadding(padL, 0, padR, headerSlot.paddingBottom)
        }
        if (usingPagedMode) {
            for (i in 0 until pager.childCount) {
                val page = pager.getChildAt(i)
                if (page.paddingLeft != padL || page.paddingRight != padR) {
                    page.setPadding(padL, page.paddingTop, padR, page.paddingBottom)
                }
            }
            if (dotsRow.visibility == View.VISIBLE) {
                if (dotsRow.paddingBottom != safeBot) {
                    dotsRow.setPadding(dotsRow.paddingLeft, dotsRow.paddingTop, dotsRow.paddingRight, safeBot)
                }
                if (pager.paddingBottom != 0) pager.setPadding(0, 0, 0, 0)
            } else {
                if (pager.paddingBottom != safeBot) pager.setPadding(0, 0, 0, safeBot)
            }
        }
    }

    fun refreshAllStates() {
        ensureLayoutBuilt()
        updateTopClearance()
        val isLand = isLandscapeView()
        dateTextView?.text = if (config.showHeaderDate || isLand) formatToday() else ""
        tileHolders.forEach { applyTileState(it, bridge.readTileState(it.spec)) }
        refreshControls()
        refreshSliders()
        refreshMedia()
    }

    private fun refreshControls() {
        val pal = currentPalette()
        val accent = pal.accent
        val activeIcon = pal.activeIcon
        val inactiveSurface = pal.inactiveSurface
        val primaryText = pal.primaryText

        val rm = bridge.getRingerModeIndex()
        val zen = bridge.isZenMuted()
        ringerSliders.forEach { it.ringerModeIndex = rm; it.zenMuted = zen }

        fun applyControlState(ch: ControlHolder, active: Boolean) {
            val st = ch.style
            val effAccent = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent
            val effActiveIcon = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, activeIcon) else activeIcon
            val baseInact = if (st?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveBgHex, inactiveSurface) else inactiveSurface
            val effInact = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseInact, st.bgAlpha) else baseInact
            val effAct = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(effAccent, st.bgAlpha) else effAccent
            val effPrimary = if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, primaryText) else primaryText
            val borderW = if (st != null && st.borderWidthDp > 0) dp(st.borderWidthDp).coerceAtLeast(1) else 0
            val borderCol = if (borderW > 0) {
                if (st?.borderHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.borderHex, Color.argb(110, 255, 255, 255))
                else if (pal.isDark) Color.argb(95, 255, 255, 255) else Color.argb(72, 17, 28, 34)
            } else pal.glassStroke.takeIf { !active } ?: Color.TRANSPARENT
            val bg = if (active) effAct else effInact
            ch.view.background = makeRipple(bg, ch.cornerRadiusPx, borderCol, pal.ripple, borderW)
            ch.drawable.iconTint = if (active) effActiveIcon else effPrimary
            ch.drawable.cutoutColor = bg
            ch.drawable.invalidateSelf()
        }

        val autoOn = bridge.isAutoBrightnessEnabled()
        autoBrightControls.forEach { applyControlState(it, autoOn) }

        val muted = bridge.isVolumeMuted()
        volMuteControls.forEach { applyControlState(it, muted) }
    }

    private fun makeBorderForeground(
        cornerRadius: Float,
        style: com.axionqs.bento.config.TileStyle?,
        pal: com.axionqs.bento.config.QsPalette
    ): GradientDrawable? {
        if (style == null || style.borderWidthDp <= 0) return null
        val borderW = dp(style.borderWidthDp).coerceAtLeast(1)
        val borderCol = if (style.borderHex.isNotEmpty()) {
            QsConfig.parseColorSafe(style.borderHex, Color.argb(110, 255, 255, 255))
        } else if (pal.isDark) {
            Color.argb(95, 255, 255, 255)
        } else {
            Color.argb(72, 17, 28, 34)
        }
        return GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            this.cornerRadius = cornerRadius
            setStroke(borderW, borderCol)
        }
    }

    private val tmpLoc = IntArray(2)

    private fun resolveTopPaddingPx(isLand: Boolean = isLandscapeView()): Int {
        val fallback = if (isLand) dp(config.extraTopOffset.coerceAtLeast(8) + 22) else dp(config.outerPaddingTop)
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
        if (!isLand) {
            runCatching {
                val rv = rootView
                if (rv is ViewGroup) {
                    getLocationOnScreen(tmpLoc)
                    val selfY = tmpLoc[1]
                    val hb = findHeaderBottom(rv, 0, selfY)
                    if (hb > detectedBottom) detectedBottom = hb
                }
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
        val pal = currentPalette()
        val st = holder.style
        val accent = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, pal.accent) else pal.accent
        val activeIcon = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, pal.activeIcon) else pal.activeIcon
        val baseInactive = if (st?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveBgHex, pal.inactiveSurface) else pal.inactiveSurface
        val inactiveSurface = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseInactive, st.bgAlpha) else baseInactive
        val effActiveBg = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(accent, st.bgAlpha) else accent
        val primaryText = if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, pal.primaryText) else pal.primaryText
        val effLabel = if (st?.customLabel?.isNotEmpty() == true) st.customLabel else state.label
        val borderW = if (st != null && st.borderWidthDp > 0) dp(st.borderWidthDp).coerceAtLeast(1) else 0
        val borderCol = if (borderW > 0) {
            if (st?.borderHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.borderHex, Color.argb(110, 255, 255, 255))
            else if (pal.isDark) Color.argb(95, 255, 255, 255) else Color.argb(72, 17, 28, 34)
        } else Color.TRANSPARENT
        val effShowSub = when (st?.showSubtitle ?: -1) {
            1 -> true
            0 -> false
            else -> config.pillShowSubtitle
        }

        if (holder.badge != null) {
            holder.root.background = makeRipple(inactiveSurface, holder.cornerRadiusPx, borderCol, pal.ripple, borderW)
            val badgeBg = if (state.active) effActiveBg else pal.inactiveBadge
            holder.badge.background = makeRipple(badgeBg, holder.badgeSizePx / 2f, Color.TRANSPARENT, pal.ripple, 0)
            holder.drawable.iconTint = if (state.active) activeIcon else primaryText
            holder.drawable.cutoutColor = if (state.active) effActiveBg else pal.cutoutInactive
            holder.titleView?.text = effLabel
            holder.titleView?.setTextColor(primaryText)
            holder.subtitleView?.setTextColor(pal.secondaryText)
            if (effShowSub && state.subtitle.isNotBlank() && (holder.rowSpan == 1 || holder.colSpan >= 2)) {
                holder.subtitleView?.text = state.subtitle
                holder.subtitleView?.visibility = View.VISIBLE
            } else {
                holder.subtitleView?.visibility = View.GONE
            }
        } else {
            val bgColor = if (state.active) effActiveBg else inactiveSurface
            holder.root.background = makeRipple(bgColor, holder.cornerRadiusPx, borderCol, pal.ripple, borderW)
            holder.drawable.iconTint = if (state.active) activeIcon else primaryText
            holder.drawable.cutoutColor = bgColor
            holder.titleView?.text = effLabel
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

    private fun makeRipple(
        color: Int,
        cornerRadius: Float,
        strokeColor: Int = Color.TRANSPARENT,
        rippleColor: Int = Color.argb(65, 255, 255, 255),
        strokeWidthPx: Int = 0
    ): RippleDrawable {
        val content = GradientDrawable().apply {
            setColor(color)
            this.cornerRadius = cornerRadius
            if (strokeColor != Color.TRANSPARENT && strokeWidthPx > 0) {
                setStroke(strokeWidthPx, strokeColor)
            }
        }
        val mask = GradientDrawable().apply { setColor(Color.WHITE); this.cornerRadius = cornerRadius }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    private fun formatToday(): String =
        SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date())
}
