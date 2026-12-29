package com.axionqs.bento.ui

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
import com.axionqs.bento.config.BentoGridPacker
import com.axionqs.bento.config.QsConfig
import com.axionqs.bento.hook.SystemUiBridge
import com.axionqs.bento.hook.TileUiState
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
        val root: View,
        val badge: View?,
        val iconView: ImageView,
        val titleView: TextView?,
        val subtitleView: TextView?,
        val drawable: BentoIconDrawable,
        val badgeSizePx: Int,
        val cornerRadiusPx: Float
    )

    private val holders = mutableListOf<Holder>()
    private val mediaCards = mutableListOf<MediaCardView>()
    private val compactMedias = mutableListOf<CompactMediaView>()
    private val volumeSliders = mutableListOf<VerticalSliderView>()
    private val brightnessSliders = mutableListOf<VerticalSliderView>()

    private var lastWidthPx = -1
    private var lastConfigJson = ""
    private var lastPackedHeightPx = 0

    init {
        setBackgroundColor(Color.TRANSPARENT)
    }

    fun updateConfig(newConfig: QsConfig, forceRebuild: Boolean = false) {
        val json = newConfig.toJson()
        if (!forceRebuild && json == lastConfigJson) return
        config = newConfig
        lastConfigJson = json
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) rebuild(w)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != lastWidthPx) {
            lastWidthPx = w
            rebuild(w)
        }
    }

    private fun resolveAccent(): Int {
        if (config.useMonetAccent) {
            runCatching { return context.getColor(android.R.color.system_accent1_200) }
        }
        return QsConfig.parseColorSafe(config.accentColor, Color.parseColor("#B7DEFA"))
    }

    private fun rebuild(totalW: Int) {
        removeAllViews()
        holders.clear()
        mediaCards.clear()
        compactMedias.clear()
        volumeSliders.clear()
        brightnessSliders.clear()

        val padH = dp(config.outerPaddingH)
        val padTop = resolveQqsTopPaddingPx()
        setPadding(padH, padTop, padH, dp(10))

        val gapH = dp(config.gapH)
        val gapV = dp(config.gapV)
        val cols = config.columns.coerceIn(3, 5)
        val usableW = (totalW - padH * 2).coerceAtLeast(dp(220))
        val cellW = ((usableW - gapH * (cols - 1)) / cols.toFloat()).roundToInt()
        val rowUnitH = dp(config.pillHeight) // crisp compact unit height matching pills

        val accent = resolveAccent()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val surfaceBase = QsConfig.parseColorSafe(config.inactiveSurfaceColor, Color.parseColor("#1A2328"))
        val inactiveSurface = QsConfig.applyAlpha(surfaceBase, config.tileBgAlpha)
        val mediaSurface = QsConfig.applyAlpha(surfaceBase, config.mediaBgAlpha)
        val sliderTrack = QsConfig.applyAlpha(
            QsConfig.parseColorSafe(config.sliderTrackColor, Color.parseColor("#10171B")),
            config.sliderTrackAlpha
        )
        val primaryText = QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#F2F7FA"))
        val secondaryText = QsConfig.parseColorSafe(config.secondaryTextColor, Color.parseColor("#A9BBC4"))

        val packed = BentoGridPacker.pack(config.resolvedQqsLayout(), cols)
        lastPackedHeightPx = if (packed.totalRows > 0) {
            packed.totalRows * rowUnitH + (packed.totalRows - 1) * gapV
        } else 0

        val gridBox = FrameLayout(context)
        packed.placements.forEach { p ->
            val boxW = p.colSpan * cellW + (p.colSpan - 1) * gapH
            val boxH = p.rowSpan * rowUnitH + (p.rowSpan - 1) * gapV
            val left = p.col * (cellW + gapH)
            val top = p.row * (rowUnitH + gapV)
            val item = p.item

            val view: View = when {
                item.isMedia -> {
                    if (p.colSpan >= 2 && p.rowSpan >= 2) {
                        MediaCardView(context).apply {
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
                            onCardClick = { bridge.openMediaApp() }
                        }.also { mediaCards.add(it) }
                    } else {
                        CompactMediaView(context, p.colSpan, p.rowSpan).apply {
                            cornerRadiusPx = dpF(config.mediaRadius)
                            surfaceColor = mediaSurface
                            trimLetterbox = config.mediaTrimLetterbox
                            artDimPercent = config.mediaArtDim
                            this.primaryTextColor = primaryText
                            onPrevClick = { bridge.mediaPrev(); postDelayed({ refreshMedia() }, 200) }
                            onPlayPauseClick = { bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 200) }
                            onNextClick = { bridge.mediaNext(); postDelayed({ refreshMedia() }, 200) }
                            onCardClick = { bridge.openMediaApp() }
                        }.also { compactMedias.add(it) }
                    }
                }
                item.isSlider -> {
                    val isVol = item.isVolume
                    VerticalSliderView(context, if (isVol) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS).apply {
                        cornerRadiusPx = dpF(config.sliderRadius)
                        trackColor = sliderTrack
                        fillColor = accent
                        iconColorOnFill = activeIcon
                        iconColorOnTrack = primaryText
                        iconSizePx = dpF(config.sliderIconSize)
                        hapticsEnabled = config.sliderHaptics
                        showPercentOnLarge = p.colSpan >= 4 || (p.colSpan >= 2 && p.rowSpan >= 2)
                        progress = if (isVol) bridge.getVolumeProgress() else bridge.getBrightnessProgress()
                        onProgressChange = { prog, fromUser ->
                            if (fromUser) {
                                if (isVol) bridge.setVolumeProgress(prog) else bridge.setBrightnessProgress(prog)
                            }
                        }
                        onIconTap = {
                            if (isVol) { bridge.toggleVolumeMute(); postDelayed({ refreshAll() }, 60) }
                            else bridge.toggleAutoBrightness()
                        }
                    }.also { if (isVol) volumeSliders.add(it) else brightnessSliders.add(it) }
                }
                else -> buildTile(item.id, p.colSpan, p.rowSpan, boxW, boxH, accent, activeIcon, inactiveSurface, primaryText, secondaryText)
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
        secondaryText: Int
    ): View {
        val d = BentoIconDrawable.forContext(context, iconForSpec(spec), primaryText)
        if (colSpan == 1 && rowSpan == 1) {
            val r = dpF(config.tileRadius).coerceAtMost(minOf(wPx, hPx) / 2f)
            val iconSize = dp(config.tileIconSize).coerceAtMost(minOf(wPx, hPx) - dp(12))
            val btn = FrameLayout(context).apply {
                background = makeRipple(inactiveSurface, r)
                BentoMotion.attachSpringPress(this, 0.90f, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                setOnClickListener {
                    BentoMotion.pulsePop(this)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    bridge.clickTile(spec)
                    postDelayed({ refreshAll() }, 200)
                    postDelayed({ refreshAll() }, 560)
                }
                setOnLongClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                    bridge.longClickTile(spec)
                    true
                }
            }
            val iv = ImageView(context).apply { setImageDrawable(d) }
            btn.addView(iv, LayoutParams(iconSize, iconSize, Gravity.CENTER))
            holders.add(Holder(spec, btn, null, iv, null, null, d, 0, r))
            return btn
        }

        val radius = dpF(if (rowSpan >= 2 && colSpan >= 2) config.mediaRadius else config.pillRadius).coerceAtMost(minOf(wPx, hPx) / 2f)
        val badgeSize = dp(config.pillBadgeSize).coerceAtMost(minOf(wPx, hPx) - dp(12))
        val iconSize = dp(config.pillIconSize).coerceAtMost(badgeSize - dp(8))
        val isVertical = rowSpan >= 2 && colSpan == 1

        val root = LinearLayout(context).apply {
            orientation = if (isVertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (isVertical) Gravity.CENTER else Gravity.CENTER_VERTICAL
            val padStart = ((minOf(wPx, hPx) - badgeSize) / 2).coerceAtLeast(dp(8))
            setPadding(padStart, if (isVertical) dp(10) else 0, dp(12), if (isVertical) dp(10) else 0)
            background = makeRipple(inactiveSurface, radius)
            BentoMotion.attachSpringPress(this, 0.95f, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
            setOnClickListener {
                BentoMotion.pulsePop(this)
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                bridge.openTileDialog(spec)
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
            BentoMotion.attachSpringPress(this, 0.86f, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
            setOnClickListener {
                BentoMotion.pulsePop(this)
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                bridge.toggleTileDirect(spec)
                postDelayed({ refreshAll() }, 200)
                postDelayed({ refreshAll() }, 560)
            }
        }
        val iv = ImageView(context).apply { setImageDrawable(d) }
        badge.addView(iv, LayoutParams(iconSize, iconSize, Gravity.CENTER))
        root.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))

        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(if (isVertical) 0 else dp(12), if (isVertical) dp(8) else 0, 0, 0)
        }
        val titleTv = TextView(context).apply {
            setTextColor(primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, config.pillTitleSize.toFloat())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = if (isVertical) Gravity.CENTER else Gravity.START
        }
        val subTv = TextView(context).apply {
            setTextColor(secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, config.pillSubtitleSize.toFloat())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = if (config.pillShowSubtitle && !isVertical) View.VISIBLE else View.GONE
        }
        texts.addView(titleTv)
        texts.addView(subTv)
        root.addView(
            texts,
            if (isVertical) LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            else LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        holders.add(Holder(spec, root, badge, iv, titleTv, subTv, d, badgeSize, radius))
        return root
    }

    private fun resolveQqsTopPaddingPx(): Int {
        val fallback = dp(config.qqsTopPadding)
        val insetTop = runCatching {
            rootWindowInsets?.getInsets(
                android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()
            )?.top ?: 0
        }.getOrDefault(0)
        return if (insetTop > 0) maxOf(fallback, insetTop + dp(6)) else fallback
    }

    fun getDesiredBottomPx(): Int {
        val padTop = resolveQqsTopPaddingPx()
        val gapV = dp(config.gapV)
        val rowUnitH = dp(config.pillHeight)
        val packed = BentoGridPacker.pack(config.resolvedQqsLayout(), config.columns)
        val gridH = if (packed.totalRows > 0) packed.totalRows * rowUnitH + (packed.totalRows - 1) * gapV else 0
        val computed = padTop + gridH + dp(config.qqsBottomGap)
        return if (measuredHeight > dp(100)) maxOf(measuredHeight - dp(10) + dp(config.qqsBottomGap), computed) else computed
    }

    fun refreshAll() {
        val targetTop = resolveQqsTopPaddingPx()
        if (paddingTop != targetTop) setPadding(paddingLeft, targetTop, paddingRight, paddingBottom)
        val accent = resolveAccent()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val inactiveSurface = QsConfig.applyAlpha(
            QsConfig.parseColorSafe(config.inactiveSurfaceColor, Color.parseColor("#1A2328")),
            config.tileBgAlpha
        )
        val primaryText = QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#F2F7FA"))

        holders.forEach { h ->
            val state: TileUiState = bridge.readTileState(h.spec)
            if (h.badge != null) {
                val badgeBg = if (state.active) accent else QsConfig.applyAlpha(Color.WHITE, 38)
                h.badge.background = makeRipple(badgeBg, h.badgeSizePx / 2f)
                h.drawable.iconTint = if (state.active) activeIcon else primaryText
                h.titleView?.text = state.label
                if (config.pillShowSubtitle && state.subtitle.isNotBlank()) {
                    h.subtitleView?.text = state.subtitle
                    h.subtitleView?.visibility = View.VISIBLE
                } else {
                    h.subtitleView?.visibility = View.GONE
                }
            } else {
                h.root.background = makeRipple(if (state.active) accent else inactiveSurface, h.cornerRadiusPx)
                h.drawable.iconTint = if (state.active) activeIcon else primaryText
            }
            h.iconView.invalidate()
        }
        val vp = bridge.getVolumeProgress()
        val bp = bridge.getBrightnessProgress()
        volumeSliders.forEach { it.progress = vp }
        brightnessSliders.forEach { it.progress = bp }
        refreshMedia()
    }

    fun refreshMedia() {
        val m = bridge.readMediaState()
        mediaCards.forEach { it.updateMedia(m.title, m.artist, m.playing, m.art, m.positionMs, m.durationMs, m.packageName) }
        compactMedias.forEach { it.updateMedia(m.title, m.artist, m.playing, m.art) }
    }

    private fun makeRipple(color: Int, cornerRadius: Float): RippleDrawable {
        val content = GradientDrawable().apply { setColor(color); this.cornerRadius = cornerRadius }
        val mask = GradientDrawable().apply { setColor(Color.WHITE); this.cornerRadius = cornerRadius }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(65, 255, 255, 255)), content, mask)
    }
}
