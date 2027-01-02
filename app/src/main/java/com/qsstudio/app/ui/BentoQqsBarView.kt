package com.qsstudio.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.qsstudio.app.config.BentoGridPacker
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.hook.SystemUiBridge
import com.qsstudio.app.hook.TileUiState
import kotlin.math.roundToInt

/**
 * Single-swipe Bento QQS view powered by BentoGridPacker (config.qqsLayoutJson).
 * Defaults to: Media Card (left 2x2) + Wi-Fi pill (top-right 2x1) + Bluetooth pill (bottom-right 2x1),
 * and can be customized freely inside Edit Tiles -> Short (1-Swipe) tab!
 */
class BentoQqsBarView(
    context: Context,
    private val bridge: SystemUiBridge,
    private var config: QsConfig
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpF(v: Int): Float = v * density

    private data class Holder(
        val spec: String,
        val isVertical: Boolean,
        val root: View,
        val badge: View?,
        val iconView: ImageView,
        val titleView: TextView?,
        val subtitleView: TextView?,
        val drawable: BentoIconDrawable,
        val badgeSizePx: Int,
        val cornerRadiusPx: Float,
        val style: com.qsstudio.app.config.TileStyle? = null,
        var rootBgDrawable: GradientDrawable? = null,
        var badgeBgDrawable: GradientDrawable? = null,
        var animInitialized: Boolean = false,
        var curRootColor: Int = Color.TRANSPARENT,
        var curBadgeColor: Int = Color.TRANSPARENT,
        var curIconColor: Int = Color.TRANSPARENT,
        var curTitleColor: Int = Color.TRANSPARENT,
        var curBorderColor: Int = Color.TRANSPARENT,
        var curBorderW: Int = -1,
        var curActive: Boolean = false,
        var stateAnim: android.animation.ValueAnimator? = null,
        val nativeIcon: android.graphics.drawable.Drawable? = null,
        var glassBg: IosGlassDrawable? = null
    )

    private val holders = mutableListOf<Holder>()
    private val mediaCards = mutableListOf<MediaCardView>()
    private val connectivityViews = mutableListOf<IosConnectivityView>()
    private var oneUiCompact: OneUiCompactView? = null
    private val compactMedias = mutableListOf<CompactMediaView>()
    private val volumeSliders = mutableListOf<VerticalSliderView>()
    private val brightnessSliders = mutableListOf<VerticalSliderView>()
    private val ringerSliders = mutableListOf<RingerSliderView>()
    private data class ControlHolder(
        val view: View,
        val drawable: BentoIconDrawable,
        val cornerRadiusPx: Float,
        val style: com.qsstudio.app.config.TileStyle?,
        var bgDrawable: GradientDrawable? = null,
        var animInitialized: Boolean = false,
        var curBgColor: Int = Color.TRANSPARENT,
        var curIconColor: Int = Color.TRANSPARENT,
        var curBorderColor: Int = Color.TRANSPARENT,
        var curBorderW: Int = -1,
        var stateAnim: android.animation.ValueAnimator? = null
    )

    private val autoBrightControls = mutableListOf<ControlHolder>()
    private val volMuteControls = mutableListOf<ControlHolder>()

    private var lastWidthPx = -1
    private var lastOrientation = -1
    private var lastUiNightMask = -1
    private var lastConfigJson = ""
    private var lastPackedHeightPx = 0
    private var cachedGridHeightPx = -1
    private var cachedGridConfigKey = ""

    private val tmpTouchLoc = IntArray(2)

    private fun isRawPointIn(v: View, rawX: Float, rawY: Float): Boolean {
        if (v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) return false
        v.getLocationOnScreen(tmpTouchLoc)
        return rawX >= tmpTouchLoc[0] && rawX <= tmpTouchLoc[0] + v.width &&
            rawY >= tmpTouchLoc[1] && rawY <= tmpTouchLoc[1] + v.height
    }

    @Volatile var yieldingToShade: Boolean = false

    fun hitsInteractiveChild(rawX: Float, rawY: Float): Boolean {
        if (!isAttachedToWindow || visibility != View.VISIBLE) return false
        if (config.isOneUiStyle) return oneUiCompact?.hitsInteractivePoint(rawX, rawY) == true
        if (connectivityViews.any { isRawPointIn(it, rawX, rawY) }) return true
        if (volumeSliders.any { isRawPointIn(it, rawX, rawY) }) return true
        if (brightnessSliders.any { isRawPointIn(it, rawX, rawY) }) return true
        if (ringerSliders.any { isRawPointIn(it, rawX, rawY) }) return true
        if (mediaCards.any { isRawPointIn(it, rawX, rawY) }) return true
        if (compactMedias.any { isRawPointIn(it, rawX, rawY) }) return true
        if (autoBrightControls.any { isRawPointIn(it.view, rawX, rawY) }) return true
        if (volMuteControls.any { isRawPointIn(it.view, rawX, rawY) }) return true
        if (holders.any { isRawPointIn(it.root, rawX, rawY) }) return true
        return false
    }

    fun hitsVerticalSlider(rawX: Float, rawY: Float): Boolean {
        if (!isAttachedToWindow || visibility != View.VISIBLE || config.isOneUiStyle) return false
        return volumeSliders.any { !it.isHorizontalSlider && isRawPointIn(it, rawX, rawY) } ||
            brightnessSliders.any { !it.isHorizontalSlider && isRawPointIn(it, rawX, rawY) }
    }

    fun hitsHorizontalControl(rawX: Float, rawY: Float): Boolean {
        if (!isAttachedToWindow || visibility != View.VISIBLE) return false
        if (config.isOneUiStyle) return oneUiCompact?.hitsHorizontalControl(rawX, rawY) == true
        return volumeSliders.any { it.isHorizontalSlider && isRawPointIn(it, rawX, rawY) } ||
            brightnessSliders.any { it.isHorizontalSlider && isRawPointIn(it, rawX, rawY) } ||
            ringerSliders.any { isRawPointIn(it, rawX, rawY) } ||
            mediaCards.any { it.isSeekBarAt(rawX, rawY) }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (yieldingToShade) return false
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                val hit = hitsInteractiveChild(ev.rawX, ev.rawY)
                com.qsstudio.app.config.MicroLogger.log(
                    "TOUCH",
                    "QQS DOWN raw=(${ev.rawX.toInt()},${ev.rawY.toInt()}) local=(${ev.x.toInt()},${ev.y.toInt()}) hit=$hit h=$height vis=$visibility"
                )
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                com.qsstudio.app.config.MicroLogger.log(
                    "TOUCH",
                    "QQS ${if (ev.actionMasked == android.view.MotionEvent.ACTION_UP) "UP" else "CANCEL"} raw=(${ev.rawX.toInt()},${ev.rawY.toInt()})"
                )
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun currentNightMask(): Int =
        resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK

    private fun isLandscapeView(): Boolean {
        val cfgOrient = resources.configuration.orientation
        if (cfgOrient == android.content.res.Configuration.ORIENTATION_LANDSCAPE) return true
        if (cfgOrient == android.content.res.Configuration.ORIENTATION_PORTRAIT) return false
        val dm = resources.displayMetrics
        return dm.widthPixels > dm.heightPixels
    }

    private fun horizontalInsets(): Pair<Int, Int> = runCatching {
        val wi = rootWindowInsets ?: return@runCatching 0 to 0
        val typeMask = if (isLandscapeView()) {
            android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
        } else {
            // Avoid stale landscape camera-cutout horizontal insets mid-rotation to portrait
            android.view.WindowInsets.Type.navigationBars()
        }
        val ins = wi.getInsets(typeMask)
        ins.left to ins.right
    }.getOrDefault(0 to 0)

    private fun currentPalette() = config.resolvePalette(context)

    init {
        setBackgroundColor(Color.TRANSPARENT)
        clipChildren = false
        clipToPadding = false
        lastOrientation = resources.configuration.orientation
        lastUiNightMask = currentNightMask()
        setOnApplyWindowInsetsListener { _, insets ->
            post { refreshAll() }
            insets
        }
    }

    fun updateConfig(newConfig: QsConfig, forceRebuild: Boolean = false) {
        val json = newConfig.toJson()
        if (!forceRebuild && json == lastConfigJson) return
        config = newConfig
        lastConfigJson = json
        lastOrientation = resources.configuration.orientation
        lastUiNightMask = currentNightMask()
        cachedGridHeightPx = -1
        com.qsstudio.app.config.MicroLogger.log("QQS", "updateConfig force=$forceRebuild w=$width h=$height orient=$lastOrientation cols=${config.effectiveColumns(isLandscapeView())} qqsLen=${config.qqsLayoutJson.length} pillH=${config.pillHeight} tileH=${config.qqsTileHeight} top=${config.qqsTopPadding} bot=${config.qqsBottomGap}")
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) rebuildSafe(w)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val curOrient = resources.configuration.orientation
        val curNight = currentNightMask()
        com.qsstudio.app.config.MicroLogger.logIfChanged(
            "qqs_size",
            "QQS",
            "onSizeChanged ${oldw}x${oldh}->${w}x${h} orient=$curOrient night=$curNight vis=$visibility alpha=${"%.2f".format(alpha)} pad=($paddingLeft,$paddingTop,$paddingRight,$paddingBottom)"
        )
        if (w > 0 && (w != lastWidthPx || curOrient != lastOrientation || curNight != lastUiNightMask)) {
            lastWidthPx = w
            lastOrientation = curOrient
            lastUiNightMask = curNight
            cachedGridHeightPx = -1
            rebuildSafe(w)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) {
        super.onConfigurationChanged(newConfig)
        val prevNight = lastUiNightMask
        lastWidthPx = -1
        cachedGridHeightPx = -1
        com.qsstudio.app.config.MicroLogger.log("QQS", "onConfigChanged orient=${newConfig?.orientation} uiMode=${newConfig?.uiMode} w=$width h=$height")
        post {
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            if (w > 0) {
                lastWidthPx = w
                lastOrientation = resources.configuration.orientation
                val nextNight = currentNightMask()
                lastUiNightMask = nextNight
                rebuildSafe(w)
                if (prevNight != -1 && prevNight != nextNight && config.themeMode == 0 && (!config.isIosStyle || config.iosFollowSystemLight) && isShown) {
                    alpha = 0.25f
                    animate().cancel()
                    animate().alpha(1f).setDuration(260L).setInterpolator(BentoMotion.emphasizedDecel).start()
                }
            }
        }
    }

    private fun rebuildSafe(totalW: Int) {
        runCatching { rebuild(totalW) }
            .onFailure { com.qsstudio.app.config.MicroLogger.logError("QQS", "rebuildSafe", it) }
    }

    private fun openExpandedMediaPopup(accent: Int, activeIcon: Int) {
        if (config.isIosStyle) {
            val pal = currentPalette()
            IosExpandedOverlay.showMedia(
                context = context,
                bridge = bridge,
                anchorView = mediaCards.firstOrNull() ?: compactMedias.firstOrNull(),
                isDark = pal.isDark,
                tinted = config.isGlassTinted,
                trimLetterbox = config.mediaTrimLetterbox,
                hapticsEnabled = config.sliderHaptics,
                onChanged = {
                    refreshMedia()
                    val vp = bridge.getVolumeProgress()
                    volumeSliders.forEach { it.progress = vp }
                }
            )
            return
        }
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

    private fun resolvedQqsItems(cols: Int): List<com.qsstudio.app.config.BentoItem> {
        val base = config.resolvedQqsLayout()
        if (!config.qqsShowIconRow) return base
        val usedKeys = base.map { com.qsstudio.app.config.BentoItem.canonicalKey(it.id) }.toMutableSet()
        val extras = bridge.getTileOrderFromSystem(config.tileOrder)
            .filter { usedKeys.add(com.qsstudio.app.config.BentoItem.canonicalKey(it)) }
            .take(cols)
            .map { com.qsstudio.app.config.BentoItem(it, 1, 1) }
        return if (extras.isNotEmpty()) base + extras else base
    }

    private fun rebuild(totalW: Int) {
        removeAllViews()
        oneUiCompact = null
        if (config.isOneUiStyle) {
            val isLand = isLandscapeView()
            val isSplitLand = isLand && config.landscapeSplitShade
            val (insetL, insetR) = horizontalInsets()
            val s = (totalW / density / 390f).coerceIn(0.80f, 1.32f)
            val padH = if (isLand) dp(14) else dp(16)
            val padL = padH + insetL
            val padR = if (isSplitLand) dp(10) else padH + insetR
            val padTop = resolveQqsTopPaddingPx(isLand)
            setPadding(padL, padTop, padR, dp(8))
            val usableW = (totalW - padL - padR).coerceAtLeast(dp(220))
            val compact = OneUiCompactView(context, bridge, config)
            compact.rebuild(usableW)
            oneUiCompact = compact
            addView(compact, LayoutParams(usableW, LayoutParams.WRAP_CONTENT))
            lastPackedHeightPx = compact.estimatedContentHeightPx(usableW)
            cachedGridHeightPx = lastPackedHeightPx
            cachedGridConfigKey = gridHeightCacheKey(4, isLand)
            return
        }
        holders.forEach { it.stateAnim?.cancel(); it.stateAnim = null }
        holders.clear()
        mediaCards.clear()
        connectivityViews.clear()
        compactMedias.clear()
        volumeSliders.clear()
        brightnessSliders.clear()
        ringerSliders.clear()
        autoBrightControls.forEach { it.stateAnim?.cancel(); it.stateAnim = null }
        autoBrightControls.clear()
        volMuteControls.forEach { it.stateAnim?.cancel(); it.stateAnim = null }
        volMuteControls.clear()

        val pal = currentPalette()
        val isLand = isLandscapeView()
        val isSplitLand = isLand && config.landscapeSplitShade
        val (insetL, insetR) = horizontalInsets()
        val padH = dp(if (isLand) config.outerPaddingH.coerceAtMost(16) else config.outerPaddingH)
        val padL = padH + insetL
        val padR = if (isSplitLand) dp(10) else padH + insetR
        val padTop = resolveQqsTopPaddingPx(isLand)
        setPadding(padL, padTop, padR, dp(8))

        val gapH = dp(if (isLand) config.gapH.coerceAtMost(12) else config.gapH)
        val gapV = dp(if (isLand) config.gapV.coerceAtMost(10) else config.gapV)
        val cols = config.effectiveColumns(isLand).coerceIn(4, 5)
        val isTrueConfigLand = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val effectiveTotalW = if (isSplitLand && isTrueConfigLand && totalW > resources.displayMetrics.widthPixels * 0.7f) {
            (totalW * 0.50f).roundToInt()
        } else totalW
        val usableW = (effectiveTotalW - padL - padR).coerceAtLeast(dp(220))
        val cellW = ((usableW - gapH * (cols - 1)) / cols.toFloat()).roundToInt()
        val rowUnitH = if (isLand) dp(config.pillHeight.coerceAtMost(if (isSplitLand) 64 else 58)) else dp(config.pillHeight)
        val extraIconRowH = if (isLand) dp(config.qqsTileHeight.coerceAtMost(56)) else dp(config.qqsTileHeight)

        val accent = pal.accent
        val activeIcon = pal.activeIcon
        val inactiveSurface = pal.inactiveSurface
        val mediaSurface = pal.mediaSurface
        val sliderTrack = pal.sliderTrack
        val primaryText = pal.primaryText
        val secondaryText = pal.secondaryText

        val rawPacked = BentoGridPacker.packPaged(resolvedQqsItems(cols), cols, maxRowsPerPage = 4)
            .firstOrNull() ?: BentoGridPacker.pack(emptyList(), cols)
        val packed = rawPacked
        val rowHeights = IntArray(packed.totalRows) { r ->
            val onlySingleIcons = packed.placements.any { !it.item.isWidget && it.colSpan == 1 && it.rowSpan == 1 && it.row == r } &&
                packed.placements.none { (it.item.isWidget || it.colSpan >= 2 || it.rowSpan >= 2) && it.row <= r && r < it.row + it.rowSpan }
            if (onlySingleIcons && config.qqsShowIconRow) extraIconRowH else rowUnitH
        }
        val rowTops = IntArray(packed.totalRows)
        var cursorY = 0
        for (r in 0 until packed.totalRows) {
            rowTops[r] = cursorY
            cursorY += rowHeights[r] + if (r < packed.totalRows - 1) gapV else 0
        }
        val minTwoRowH = rowUnitH * 2 + gapV
        val effectiveGridH = cursorY.coerceAtLeast(minTwoRowH)
        lastPackedHeightPx = effectiveGridH
        cachedGridHeightPx = effectiveGridH
        cachedGridConfigKey = gridHeightCacheKey(cols, isLand)
        val placementSummary = packed.placements.joinToString(",") { "${it.item.id}@(${it.col},${it.row},${it.colSpan}x${it.rowSpan})" }
        com.qsstudio.app.config.MicroLogger.log(
            "QQS",
            "rebuild totalW=$totalW effW=$effectiveTotalW usableW=$usableW cols=$cols rows=${packed.totalRows} pad=($padL,$padTop,$padR,${dp(8)}) ins=($insetL,$insetR) cellW=$cellW rowH=$rowUnitH iconRowH=$extraIconRowH gap=($gapH,$gapV) cursorY=$cursorY effH=$effectiveGridH land=$isLand split=$isSplitLand items=[$placementSummary]"
        )

        val gridBox = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }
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

            val view: View = when {
                item.isConnectivity && config.isIosStyle -> {
                    var connRef: IosConnectivityView? = null
                    IosConnectivityView(
                        context = context,
                        bridge = bridge,
                        isDark = pal.isDark,
                        tinted = config.isGlassTinted,
                        tokens = config.tokens(),
                        hapticsEnabled = { config.sliderHaptics },
                        onExpand = {
                            IosExpandedOverlay.showConnectivity(
                                context = context,
                                bridge = bridge,
                                anchorView = connRef,
                                isDark = pal.isDark,
                                tinted = config.isGlassTinted,
                                hapticsEnabled = config.sliderHaptics,
                                onChanged = { refreshAll() }
                            )
                        }
                    ).also {
                        connRef = it
                        connectivityViews.add(it)
                    }
                }
                item.isMedia -> {
                    val tapAction: () -> Unit = {
                        if (config.mediaPopupOnLongPress) bridge.openMediaApp()
                        else openExpandedMediaPopup(accent, activeIcon)
                    }
                    val longAction: () -> Unit = {
                        if (config.mediaPopupOnLongPress) openExpandedMediaPopup(accent, activeIcon)
                        else bridge.openMediaApp()
                    }
                    val effRadius = dpF(if (st != null && st.radiusDp >= 0) st.radiusDp else if (p.colSpan == 1 && p.rowSpan == 1) config.tileRadius else config.mediaRadius)
                    val baseMedia = if (st?.inactiveBgHex?.isNotEmpty() == true) {
                        QsConfig.parseColorSafe(st.inactiveBgHex, mediaSurface)
                    } else mediaSurface
                    val effSurface = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseMedia, st.bgAlpha) else baseMedia
                    val wBorder = makeBorderForeground(effRadius, st, pal)
                    if (p.colSpan >= 2 && p.rowSpan >= 2) {
                        MediaCardView(context).apply {
                            cornerRadiusPx = effRadius
                            surfaceColor = effSurface
                            cardPaddingPx = dp(config.mediaPadding)
                            accentColor = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent
                            activeIconColor = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, activeIcon) else activeIcon
                            iosDark = pal.isDark
                        iosTinted = config.isGlassTinted
                        mediaStyle = if (config.isIosStyle) 6 else config.mediaStyle
                            artDimPercent = config.mediaArtDim
                            showSeekBar = config.mediaShowSeekBar
                            trimLetterbox = config.mediaTrimLetterbox
                            hapticsEnabled = config.sliderHaptics
                            accidentalTouchGuard = config.accidentalTouchGuard
                            this.primaryTextColor = primaryText
                            this.secondaryTextColor = secondaryText
                            applyPlayBtnConfig(config)
                            if (wBorder != null) foreground = wBorder
                            onPrevClick = { bridge.mediaPrev(); postDelayed({ refreshMedia() }, 200) }
                            onPlayPauseClick = { bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 200) }
                            onNextClick = { bridge.mediaNext(); postDelayed({ refreshMedia() }, 200) }
                            onSeekTo = { pos -> bridge.seekMedia(pos); postDelayed({ refreshMedia() }, 180) }
                            onOutputClick = { bridge.openMediaOutput() }
                            onCardClick = tapAction
                            onCardLongClick = longAction
                        }.also { mediaCards.add(it) }
                    } else {
                        CompactMediaView(context, p.colSpan, p.rowSpan).apply {
                            cornerRadiusPx = effRadius
                            surfaceColor = effSurface
                            trimLetterbox = config.mediaTrimLetterbox
                            artDimPercent = config.mediaArtDim
                            hapticsEnabled = config.sliderHaptics
                            this.primaryTextColor = primaryText
                            if (wBorder != null) foreground = wBorder
                            onPrevClick = { bridge.mediaPrev(); postDelayed({ refreshMedia() }, 200) }
                            onPlayPauseClick = { bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 200) }
                            onNextClick = { bridge.mediaNext(); postDelayed({ refreshMedia() }, 200) }
                            onCardClick = tapAction
                            onCardLongClick = longAction
                        }.also { compactMedias.add(it) }
                    }
                }
                item.isSlider -> {
                    val isVol = item.isVolume
                    val slRadius = dpF(if (st != null && st.radiusDp >= 0) st.radiusDp else config.sliderRadius)
                    val baseTrack = if (st?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveBgHex, sliderTrack) else sliderTrack
                    val baseFill = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent
                    val effTrack = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseTrack, st.bgAlpha) else baseTrack
                    val effFill = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseFill, st.bgAlpha) else baseFill
                    val wBorder = makeBorderForeground(slRadius, st, pal)
                    VerticalSliderView(context, if (isVol) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS).apply {
                        cornerRadiusPx = slRadius
                        sliderStyle = config.sliderStyle
                        trackColor = effTrack
                        fillColor = effFill
                        iconColorOnFill = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, activeIcon) else activeIcon
                        iconColorOnTrack = if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, primaryText) else primaryText
                        iconSizePx = dpF(if (st != null && st.iconSizeDp > 0) st.iconSizeDp else config.sliderIconSize)
                        hapticsEnabled = config.sliderHaptics
                        accidentalTouchGuard = config.accidentalTouchGuard
                        showPercentOnLarge = p.colSpan >= 4 || (p.colSpan >= 2 && p.rowSpan >= 2)
                    iosStyle = config.isIosStyle
                    iosDark = pal.isDark
                    iosTinted = config.isGlassTinted
                    iosIsBrightness = !isVol
                    iosIsVolume = isVol
                    if (iosStyle) {
                        onIosLongPress = {
                            IosExpandedOverlay.showSlider(
                                context = context,
                                bridge = bridge,
                                isVolume = isVol,
                                anchorView = this,
                                isDark = pal.isDark,
                                tinted = config.isGlassTinted,
                                hapticsEnabled = config.sliderHaptics,
                                onChanged = { refreshAll() }
                            )
                        }
                    }
                    oneUiStyle = config.isOneUiStyle
                    oneUiDark = pal.isDark
                    oneUiAccentColor = accent
                    showOneUiPercent = true
                    if (oneUiStyle) {
                        onOneUiLongPress = {
                            if (isVol) {
                                OneUiExpandedOverlay.showVolumeMixer(context, bridge, this, pal.isDark, accent, config.sliderHaptics) { refreshAll() }
                            } else {
                                OneUiExpandedOverlay.showBrightnessMenu(context, bridge, this, pal.isDark, accent, config.sliderHaptics) { refreshAll() }
                            }
                        }
                    }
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
                            if (isVol) { bridge.toggleVolumeMute(); postDelayed({ refreshAll() }, 60) }
                            else { bridge.toggleAutoBrightness(); postDelayed({ refreshAll() }, 60) }
                        }
                    }.also { if (isVol) volumeSliders.add(it) else brightnessSliders.add(it) }
                }
                item.isRinger -> {
                    val rsRadius = dpF(if (st != null && st.radiusDp >= 0) st.radiusDp else config.pillRadius)
                    val baseRsSurf = if (st?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveBgHex, inactiveSurface) else inactiveSurface
                    val baseRsAct = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent
                    val wBorder = makeBorderForeground(rsRadius, st, pal)
                    RingerSliderView(context).apply {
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
                            bridge.setRingerModeIndex(idx)
                            postDelayed({ refreshAll() }, 120)
                        }
                    }.also { ringerSliders.add(it) }
                }
                item.isAutoBrightness || item.isVolumeMute -> {
                    val isAuto = item.isAutoBrightness
                    val r = dpF(if (st != null && st.radiusDp >= 0) st.radiusDp else config.tileRadius).coerceAtMost(minOf(boxW, boxH) / 2f)
                    val iconSize = dp(if (st != null && st.iconSizeDp > 0) st.iconSizeDp else config.tileIconSize).coerceAtMost(minOf(boxW, boxH) - dp(12))
                    val d = BentoIconDrawable.forContext(context, if (isAuto) BentoIcon.AUTO_BRIGHTNESS else BentoIcon.VOLUME_MUTE, primaryText)
                    FrameLayout(context).apply {
                        background = makeRipple(inactiveSurface, r)
                        BentoMotion.attachAxionPress(this, 0.90f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                        setOnClickListener {
                            BentoMotion.pulsePop(this)
                            if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                            if (isAuto) bridge.toggleAutoBrightness() else bridge.toggleVolumeMute()
                            postDelayed({ refreshAll() }, 90)
                        }
                        addView(ImageView(context).apply { setImageDrawable(d) }, LayoutParams(iconSize, iconSize, Gravity.CENTER))
                    }.also {
                        val ch = ControlHolder(it, d, r, st)
                        if (isAuto) autoBrightControls.add(ch) else volMuteControls.add(ch)
                    }
                }
                else -> buildTile(item.id, p.colSpan, p.rowSpan, boxW, boxH, accent, activeIcon, inactiveSurface, primaryText, secondaryText, st)
            }

            gridBox.addView(view, LayoutParams(boxW, boxH).apply {
                leftMargin = left
                topMargin = top
            })
        }

        addView(gridBox, LayoutParams(usableW, lastPackedHeightPx))
        refreshAll()
    }

    private fun buildTile(
        spec: String,
        colSpan: Int,
        rowSpan: Int,
        wPx: Int,
        hPx: Int,
        accent: Int,
        activeIcon: Int,
        inactiveSurface: Int,
        primaryText: Int,
        secondaryText: Int,
        style: com.qsstudio.app.config.TileStyle? = null
    ): View {
        val d = BentoIconDrawable.forContext(context, iconForSpec(spec), primaryText, iosStyle = config.isIosStyle)
        val nativeIcon = if (spec.startsWith("custom(", ignoreCase = true)) {
            bridge.readCustomTileIcon(spec)?.apply {
                setTintMode(android.graphics.PorterDuff.Mode.SRC_IN)
                setTint(primaryText)
            }
        } else null
        val displayIcon: android.graphics.drawable.Drawable = nativeIcon ?: d
        val effShowSingleLabel = (style?.showLabel ?: -1) == 1
        val effShowPillTitle = (style?.showLabel ?: -1) != 0
        val effShowSubtitle = when (style?.showSubtitle ?: -1) {
            1 -> true
            0 -> false
            else -> config.pillShowSubtitle
        }
        val effTitleSp = if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else config.pillTitleSize.toFloat()
        val effSubSp = if (style != null && style.subtitleSizeSp > 0) style.subtitleSizeSp.toFloat() else config.pillSubtitleSize.toFloat()

        if (colSpan == 1 && rowSpan == 1) {
            val r = dpF(if (style != null && style.radiusDp >= 0) style.radiusDp else config.tileRadius).coerceAtMost(minOf(wPx, hPx) / 2f)
            val iconSize = dp(if (style != null && style.iconSizeDp > 0) style.iconSizeDp else config.tileIconSize).coerceAtMost(minOf(wPx, hPx) - dp(12))
            val palNow = currentPalette()
            val tileGlass = if (config.isIosStyle || config.isOneUiStyle) {
                val t = config.tokens()
                IosGlassDrawable(inactiveSurface, r, t.cornerSmoothing, t, density, isDark = palNow.isDark)
            } else null
            val btn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = when {
                    config.isIosStyle && tileGlass != null -> tileGlass
                    tileGlass != null -> {
                        val mask = GradientDrawable().apply { cornerRadius = r; setColor(Color.WHITE) }
                        RippleDrawable(ColorStateList.valueOf(palNow.ripple), tileGlass, mask)
                    }
                    else -> makeRipple(inactiveSurface, r)
                }
                if (config.isIosStyle) {
                    applyIosShadow(this, com.qsstudio.app.config.IosControlSpec.SHADOW_IDLE_ELEV_DP, if (palNow.isDark) 46 else 22)
                    BentoMotion.attachIosPress(this, 1.05f, { config.sliderHaptics }, onDownHaptic = null) { pressed ->
                        tileGlass?.setPressedHighlight(pressed)
                    }
                } else {
                    BentoMotion.attachAxionPress(this, 0.90f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                }
                setOnClickListener {
                    BentoMotion.pulsePop(this)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    bridge.toggleTileDirect(spec)
                post { refreshTilePublic(spec) }
                postDelayed({ refreshAll() }, 180)
                postDelayed({ refreshAll() }, 500)
                }
                setOnLongClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                    bridge.longClickTile(spec)
                    true
                }
            }
            val iv = ImageView(context).apply { setImageDrawable(displayIcon) }
            btn.addView(iv, LinearLayout.LayoutParams(iconSize, iconSize))
            val labelTv = if (effShowSingleLabel) {
                TextView(context).apply {
                    setTextColor(primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else 8.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(2), dp(6), 0)
                }.also { btn.addView(it, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
            } else null
            holders.add(Holder(spec, false, btn, null, iv, labelTv, null, d, 0, r, style, nativeIcon = nativeIcon, glassBg = tileGlass))
            return btn
        }

        val radius = dpF(
            if (style != null && style.radiusDp >= 0) style.radiusDp
            else if (rowSpan >= 2 && colSpan >= 2) config.mediaRadius
            else config.pillRadius
        ).coerceAtMost(minOf(wPx, hPx) / 2f)
        val badgeSize = dp(if (style != null && style.badgeSizeDp > 0) style.badgeSizeDp else config.pillBadgeSize).coerceAtMost(minOf(wPx, hPx) - dp(12))
        val iconSize = dp(if (style != null && style.iconSizeDp > 0) style.iconSizeDp else config.pillIconSize).coerceAtMost(badgeSize - dp(8))
        val isVertical = rowSpan >= 2 && colSpan == 1
        val palNow = currentPalette()
        val pillGlass = if (config.isIosStyle) {
            val t = config.tokens()
            IosGlassDrawable(inactiveSurface, radius, t.cornerSmoothing, t, density, isDark = palNow.isDark)
        } else null

        val root = LinearLayout(context).apply {
            orientation = if (isVertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (isVertical) Gravity.CENTER else Gravity.CENTER_VERTICAL
            val padStart = ((minOf(wPx, hPx) - badgeSize) / 2).coerceAtLeast(dp(8))
            setPadding(padStart, if (isVertical) dp(10) else 0, dp(12), if (isVertical) dp(10) else 0)
            background = pillGlass ?: makeRipple(inactiveSurface, radius)
            if (config.isIosStyle) {
                applyIosShadow(this, com.qsstudio.app.config.IosControlSpec.SHADOW_IDLE_ELEV_DP, if (palNow.isDark) 46 else 22)
                BentoMotion.attachIosPress(this, 1.035f, { config.sliderHaptics }, onDownHaptic = null) { pressed ->
                    pillGlass?.setPressedHighlight(pressed)
                }
            } else {
                BentoMotion.attachAxionPress(this, 0.95f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
            }
            setOnClickListener {
                if (config.isIosStyle) {
                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    val sLow = spec.lowercase()
                    if (sLow == "dnd" || sLow == "modes" || sLow == "zen") {
                        IosExpandedOverlay.showFocus(context, bridge, this, palNow.isDark, config.isGlassTinted, config.sliderHaptics) { refreshAll() }
                    } else {
                        bridge.openTileDialog(spec)
                    }
                } else {
                    BentoMotion.pulsePop(this)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    bridge.openTileDialog(spec)
                }
                postDelayed({ refreshAll() }, 260)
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
                postDelayed({ refreshAll() }, 200)
                postDelayed({ refreshAll() }, 560)
            }
            setOnLongClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                bridge.longClickTile(spec)
                true
            }
        }
        val iv = ImageView(context).apply { setImageDrawable(displayIcon) }
        badge.addView(iv, LayoutParams(iconSize, iconSize, Gravity.CENTER))
        root.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))

        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(if (isVertical) 0 else dp(12), if (isVertical) dp(8) else 0, 0, 0)
        }
        val titleTv = TextView(context).apply {
            setTextColor(primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, effTitleSp)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = if (isVertical) Gravity.CENTER else Gravity.START
            visibility = if (effShowPillTitle) View.VISIBLE else View.GONE
        }
        val subTv = TextView(context).apply {
            setTextColor(secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, effSubSp)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = if (effShowSubtitle && !isVertical) View.VISIBLE else View.GONE
        }
        texts.addView(titleTv)
        texts.addView(subTv)
        root.addView(
            texts,
            if (isVertical) LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            else LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        holders.add(Holder(spec, isVertical, root, badge, iv, titleTv, subTv, d, badgeSize, radius, style, nativeIcon = nativeIcon, glassBg = pillGlass))
        return root
    }

    private fun resolveQqsTopPaddingPx(isLand: Boolean = isLandscapeView()): Int {
        val fallback = if (isLand) dp(24) else dp(config.qqsTopPadding)
        val insetTop = runCatching {
            rootWindowInsets?.getInsets(
                android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()
            )?.top ?: 0
        }.getOrDefault(0)
        return if (insetTop > 0) maxOf(fallback, insetTop + dp(6)) else fallback
    }

    private fun gridHeightCacheKey(cols: Int, isLand: Boolean): String =
        "${config.qqsLayoutJson}|$cols|${config.pillHeight}|${config.gapV}|${config.qqsShowIconRow}|${config.qqsTileHeight}|$isLand|${config.landscapeSplitShade}|${config.outerPaddingH}|${config.gapH}"

    fun getDesiredBottomPx(): Int {
        val isLand = isLandscapeView()
        if (config.isOneUiStyle) {
            val padTop = resolveQqsTopPaddingPx(isLand)
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            val padH = if (isLand) dp(14) else dp(16)
            val usableW = (w - padH * 2).coerceAtLeast(dp(220))
            val measured = oneUiCompact?.measuredHeight ?: 0
            val h = if (measured > dp(48)) {
                measured
            } else {
                oneUiCompact?.estimatedContentHeightPx(usableW)
                    ?: ((216f * density * (usableW / density / 390f).coerceIn(0.80f, 1.32f)).roundToInt())
            }
            return padTop + h + dp(config.qqsBottomGap)
        }
        val padTop = resolveQqsTopPaddingPx(isLand)
        val cols = config.effectiveColumns(isLand).coerceIn(4, 5)
        val key = gridHeightCacheKey(cols, isLand)
        val cacheHit = cachedGridHeightPx >= 0 && cachedGridConfigKey == key
        val gridH = if (cacheHit) {
            cachedGridHeightPx
        } else {
            val isSplitLand = isLand && config.landscapeSplitShade
            val gapV = dp(if (isLand) config.gapV.coerceAtMost(10) else config.gapV)
            val rowUnitH = if (isLand) dp(config.pillHeight.coerceAtMost(if (isSplitLand) 64 else 58)) else dp(config.pillHeight)
            val extraIconRowH = if (isLand) dp(config.qqsTileHeight.coerceAtMost(56)) else dp(config.qqsTileHeight)
            val packed = BentoGridPacker.packPaged(resolvedQqsItems(cols), cols, maxRowsPerPage = 4)
                .firstOrNull() ?: BentoGridPacker.pack(emptyList(), cols)
            var cursorY = 0
            for (r in 0 until packed.totalRows) {
                val onlySingleIcons = packed.placements.any { !it.item.isWidget && it.colSpan == 1 && it.rowSpan == 1 && it.row == r } &&
                    packed.placements.none { (it.item.isWidget || it.colSpan >= 2 || it.rowSpan >= 2) && it.row <= r && r < it.row + it.rowSpan }
                cursorY += (if (onlySingleIcons && config.qqsShowIconRow) extraIconRowH else rowUnitH) + if (r < packed.totalRows - 1) gapV else 0
            }
            val effectiveGridH = cursorY.coerceAtLeast(rowUnitH * 2 + gapV)
            cachedGridHeightPx = effectiveGridH
            cachedGridConfigKey = key
            effectiveGridH
        }
        val computed = padTop + gridH + dp(config.qqsBottomGap)
        val result = if (cacheHit && measuredHeight > dp(100) && visibility == View.VISIBLE) {
            maxOf(measuredHeight - dp(8) + dp(config.qqsBottomGap), computed)
        } else {
            computed
        }
        com.qsstudio.app.config.MicroLogger.logIfChanged(
            "qqs_desired",
            "QQS",
            "desiredBottom=$result (computed=$computed cacheHit=$cacheHit gridH=$gridH padTop=$padTop measH=$measuredHeight h=$height vis=$visibility botGap=${config.qqsBottomGap})"
        )
        return result
    }

    private fun lerpColor(from: Int, to: Int, t: Float): Int {
        val c = t.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + ((Color.alpha(to) - Color.alpha(from)) * c)).roundToInt()
        val r = (Color.red(from) + ((Color.red(to) - Color.red(from)) * c)).roundToInt()
        val g = (Color.green(from) + ((Color.green(to) - Color.green(from)) * c)).roundToInt()
        val b = (Color.blue(from) + ((Color.blue(to) - Color.blue(from)) * c)).roundToInt()
        return Color.argb(a, r, g, b)
    }

    fun refreshTilePublic(spec: String) {
        if (config.isOneUiStyle) {
            oneUiCompact?.refreshTile(spec)
            return
        }
        connectivityViews.forEach { it.refresh() }
        if (spec.equals("auto_brightness", ignoreCase = true) || spec.equals("volume_mute", ignoreCase = true)) {
            refreshAll()
            return
        }
        val targetKey = com.qsstudio.app.config.BentoItem.canonicalKey(spec)
        val matching = holders.filter {
            it.spec.equals(spec, ignoreCase = true) ||
                com.qsstudio.app.config.BentoItem.canonicalKey(it.spec) == targetKey
        }
        if (matching.isEmpty()) return
        val pal = currentPalette()
        matching.forEach { holder ->
            val state = bridge.readTileState(holder.spec)
            applyHolderState(holder, state, pal, animate = true)
        }
    }

    private fun applyHolderState(h: Holder, state: TileUiState, pal: com.qsstudio.app.config.QsPalette, animate: Boolean) {
        val st = h.style
        val effAccent = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, pal.accent) else pal.accent
        val effActiveIcon = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, pal.activeIcon) else pal.activeIcon
        val baseInactive = if (st?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveBgHex, pal.inactiveSurface) else pal.inactiveSurface
        val effInactive = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseInactive, st.bgAlpha) else baseInactive
        val effActiveBg = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(effAccent, st.bgAlpha) else effAccent
        val effPrimary = if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, pal.primaryText) else pal.primaryText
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

        val glassBgD = h.glassBg
        val rootBgD: GradientDrawable? = if (glassBgD != null) null else (h.rootBgDrawable ?: run {
            val content = GradientDrawable().apply { cornerRadius = h.cornerRadiusPx }
            val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = h.cornerRadiusPx }
            h.root.background = RippleDrawable(ColorStateList.valueOf(pal.ripple), content, mask)
            h.rootBgDrawable = content
            content
        })
        if (rootBgD != null && (h.curBorderW != borderW || h.curBorderColor != borderCol)) {
            h.curBorderW = borderW
            h.curBorderColor = borderCol
            if (borderW > 0 && borderCol != Color.TRANSPARENT) rootBgD.setStroke(borderW, borderCol)
            else rootBgD.setStroke(0, Color.TRANSPARENT)
        }

        val targetAlpha = if (state.available) 1f else 0.45f
        if (h.root.alpha != targetAlpha) {
            if (animate && h.animInitialized) h.root.animate().alpha(targetAlpha).setDuration(180L).start()
            else h.root.alpha = targetAlpha
        }

        val iosSem = if (config.isIosStyle) com.qsstudio.app.config.IosSemanticColors.activeFor(h.spec) else null
        val iosInactiveFill = if (config.isIosStyle) com.qsstudio.app.config.IosSemanticColors.inactiveTileFill(pal.isDark, config.isGlassTinted) else effInactive
        val iosInactiveIc = if (config.isIosStyle) com.qsstudio.app.config.IosSemanticColors.inactiveIcon(pal.isDark) else effPrimary
        val useIosActFill = config.isIosStyle && st?.activeBgHex.isNullOrEmpty() && iosSem != null
        val useIosActIc = config.isIosStyle && st?.activeIconHex.isNullOrEmpty() && iosSem != null
        val useIosInactFill = config.isIosStyle && st?.inactiveBgHex.isNullOrEmpty()
        val useIosInactIc = config.isIosStyle && st?.inactiveIconHex.isNullOrEmpty()

        val targetRootCol: Int
        val targetBadgeCol: Int
        val targetIconCol: Int
        val targetTitleCol: Int
        val badgeBgD: GradientDrawable?

        if (h.badge != null) {
            badgeBgD = h.badgeBgDrawable ?: run {
                val content = GradientDrawable().apply { cornerRadius = h.badgeSizePx / 2f }
                val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = h.badgeSizePx / 2f }
                h.badge.background = RippleDrawable(ColorStateList.valueOf(pal.ripple), content, mask)
                h.badgeBgDrawable = content
                content
            }
            targetRootCol = if (useIosInactFill) iosInactiveFill else effInactive
            targetBadgeCol = if (state.active) (if (useIosActFill) iosSem!!.fill else effActiveBg) else pal.inactiveBadge
            targetIconCol = if (state.active) (if (useIosActIc) iosSem!!.icon else effActiveIcon) else (if (useIosInactIc) iosInactiveIc else effPrimary)
            targetTitleCol = effPrimary
            h.titleView?.text = effLabel
            h.subtitleView?.setTextColor(pal.secondaryText)
            if (!h.isVertical && effShowSub && state.subtitle.isNotBlank()) {
                h.subtitleView?.text = state.subtitle
                h.subtitleView?.visibility = View.VISIBLE
            } else {
                h.subtitleView?.visibility = View.GONE
            }
        } else {
            badgeBgD = null
            targetRootCol = if (state.active) (if (useIosActFill) iosSem!!.fill else effActiveBg) else (if (useIosInactFill) iosInactiveFill else effInactive)
            targetBadgeCol = targetRootCol
            targetIconCol = if (state.active) (if (useIosActIc) iosSem!!.icon else effActiveIcon) else (if (useIosInactIc) iosInactiveIc else effPrimary)
            targetTitleCol = targetIconCol
            h.titleView?.text = effLabel
        }

        fun applyColors(rC: Int, bC: Int, iC: Int, tC: Int) {
            h.curRootColor = rC
            h.curBadgeColor = bC
            h.curIconColor = iC
            h.curTitleColor = tC
            if (glassBgD != null) {
                glassBgD.isDark = pal.isDark
                glassBgD.fillColor = rC
                glassBgD.invalidateSelf()
            } else {
                rootBgD?.setColor(rC)
            }
            if (badgeBgD != null) {
                badgeBgD.setColor(bC)
                if (h.nativeIcon == null) h.drawable.cutoutColor = bC
            } else {
                if (h.nativeIcon == null) h.drawable.cutoutColor = rC
            }
            if (h.nativeIcon != null) {
                h.nativeIcon.setTint(iC)
            } else {
                h.drawable.iconTint = iC
            }
            h.titleView?.setTextColor(tC)
            h.iconView.invalidate()
        }

        val changed = h.animInitialized && (
            h.curRootColor != targetRootCol ||
                h.curBadgeColor != targetBadgeCol ||
                h.curIconColor != targetIconCol ||
                h.curTitleColor != targetTitleCol
            )
        h.stateAnim?.cancel()
        h.stateAnim = null

        if (animate && changed) {
            val fR = h.curRootColor
            val fB = h.curBadgeColor
            val fI = h.curIconColor
            val fT = h.curTitleColor
            h.stateAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 190L
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    applyColors(
                        lerpColor(fR, targetRootCol, f),
                        lerpColor(fB, targetBadgeCol, f),
                        lerpColor(fI, targetIconCol, f),
                        lerpColor(fT, targetTitleCol, f)
                    )
                }
                start()
            }
        } else {
            h.animInitialized = true
            applyColors(targetRootCol, targetBadgeCol, targetIconCol, targetTitleCol)
        }
        h.curActive = state.active
    }

    fun refreshAll() {
        val curOrient = resources.configuration.orientation
        val curNight = currentNightMask()
        if (curOrient != lastOrientation || curNight != lastUiNightMask) {
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            if (w > 0) {
                lastWidthPx = w
                lastOrientation = curOrient
                lastUiNightMask = curNight
                cachedGridHeightPx = -1
                rebuildSafe(w)
                return
            }
        }
        val isLand = isLandscapeView()
        val isSplitLand = isLand && config.landscapeSplitShade
        val (insetL, insetR) = horizontalInsets()
        val padH = dp(if (isLand) config.outerPaddingH.coerceAtMost(16) else config.outerPaddingH)
        val padL = padH + insetL
        val padR = if (isSplitLand) dp(10) else padH + insetR
        val targetTop = resolveQqsTopPaddingPx(isLand)
        if (paddingLeft != padL || paddingRight != padR) {
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            com.qsstudio.app.config.MicroLogger.log("QQS", "refreshAll padChanged ($paddingLeft,$paddingRight)->($padL,$padR) rebuild w=$w")
            if (w > 0) {
                lastWidthPx = w
                cachedGridHeightPx = -1
                rebuildSafe(w)
                return
            }
        }
        if (paddingTop != targetTop || paddingLeft != padL || paddingRight != padR) {
            setPadding(padL, targetTop, padR, paddingBottom)
        }
        if (config.isOneUiStyle) {
            oneUiCompact?.refreshAll()
            return
        }
        val pal = currentPalette()
        val accent = pal.accent
        val activeIcon = pal.activeIcon
        val inactiveSurface = pal.inactiveSurface
        val primaryText = pal.primaryText

        holders.forEach { h ->
            applyHolderState(h, bridge.readTileState(h.spec), pal, animate = h.animInitialized)
        }
        connectivityViews.forEach { it.refresh() }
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
            } else Color.TRANSPARENT
            val targetBg = if (active) effAct else effInact
            val targetIc = if (active) effActiveIcon else effPrimary
            val bgD = ch.bgDrawable ?: run {
                val content = GradientDrawable().apply { cornerRadius = ch.cornerRadiusPx }
                val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = ch.cornerRadiusPx }
                ch.view.background = RippleDrawable(ColorStateList.valueOf(pal.ripple), content, mask)
                ch.bgDrawable = content
                content
            }
            if (ch.curBorderW != borderW || ch.curBorderColor != borderCol) {
                ch.curBorderW = borderW
                ch.curBorderColor = borderCol
                if (borderW > 0 && borderCol != Color.TRANSPARENT) bgD.setStroke(borderW, borderCol)
                else bgD.setStroke(0, Color.TRANSPARENT)
            }
            fun applyColors(bgC: Int, icC: Int) {
                ch.curBgColor = bgC
                ch.curIconColor = icC
                bgD.setColor(bgC)
                ch.drawable.iconTint = icC
                ch.drawable.cutoutColor = bgC
                ch.drawable.invalidateSelf()
            }
            ch.stateAnim?.cancel()
            ch.stateAnim = null
            if (ch.animInitialized && (ch.curBgColor != targetBg || ch.curIconColor != targetIc)) {
                val fBg = ch.curBgColor
                val fIc = ch.curIconColor
                ch.stateAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 190L
                    interpolator = android.view.animation.DecelerateInterpolator()
                    addUpdateListener { va ->
                        val f = va.animatedValue as Float
                        applyColors(lerpColor(fBg, targetBg, f), lerpColor(fIc, targetIc, f))
                    }
                    start()
                }
            } else {
                ch.animInitialized = true
                applyColors(targetBg, targetIc)
            }
        }
        val autoOn = bridge.isAutoBrightnessEnabled()
        autoBrightControls.forEach { applyControlState(it, autoOn) }
        val muted = bridge.isVolumeMuted()
        volMuteControls.forEach { applyControlState(it, muted) }
        val vp = bridge.getVolumeProgress()
        val bp = bridge.getBrightnessProgress()
        volumeSliders.forEach { it.progress = vp }
        brightnessSliders.forEach { it.progress = bp }
        refreshMedia()
    }

    fun refreshMedia() {
        if (!isShown) return
        applyMediaState(bridge.readMediaState())
    }

    fun applyMediaState(m: com.qsstudio.app.hook.MediaUiState) {
        mediaCards.forEach { it.updateMedia(m.title, m.artist, m.playing, m.art, m.positionMs, m.durationMs, m.packageName) }
        compactMedias.forEach { it.updateMedia(m.title, m.artist, m.playing, m.art) }
    }

    private fun makeBorderForeground(
        cornerRadius: Float,
        style: com.qsstudio.app.config.TileStyle?,
        pal: com.qsstudio.app.config.QsPalette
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
}
