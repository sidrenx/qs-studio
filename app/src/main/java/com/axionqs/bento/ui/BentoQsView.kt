package com.axionqs.bento.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import com.axionqs.bento.config.QsConfig
import com.axionqs.bento.hook.SystemUiBridge
import com.axionqs.bento.hook.TileUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Native 120Hz AxionOS 2.8-style Bento Quick Settings panel injected inside
 * SystemUI's FrameLayoutTouchPassthrough. Every dimension (size, width, height,
 * length, corner radius, gap, icon size, colors) updates live from QsConfig.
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

    private val scrollView = ScrollView(context).apply {
        isVerticalScrollBarEnabled = true
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        isFillViewport = false
    }

    private val rootColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    private var mediaCardView: MediaCardView? = null
    private var volumeSlider: VerticalSliderView? = null
    private var brightnessSlider: VerticalSliderView? = null
    private var dateTextView: TextView? = null
    private val tileHolders = mutableListOf<TileViewHolder>()

    private data class TileViewHolder(
        val spec: String,
        val isPill: Boolean,
        val root: View,
        val badge: View?,
        val iconView: ImageView,
        val titleView: TextView?,
        val subtitleView: TextView?,
        val drawable: BentoIconDrawable
    )

    private var lastBuiltWidthPx = -1
    private var lastConfigJson = ""

    init {
        scrollView.addView(
            rootColumn,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyPanelBackground()
    }

    fun updateConfig(newConfig: QsConfig, forceRebuild: Boolean = false) {
        val json = newConfig.toJson()
        if (!forceRebuild && json == lastConfigJson) return
        config = newConfig
        lastConfigJson = json
        applyPanelBackground()
        rebuildIfMeasured()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != lastBuiltWidthPx) {
            lastBuiltWidthPx = w
            rebuildLayout(w)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        post {
            if (width > 0) rebuildLayout(width)
        }
    }

    private fun rebuildIfMeasured() {
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) rebuildLayout(w)
    }

    private fun resolveAccentColor(): Int {
        if (config.useMonetAccent) {
            val monet = runCatching {
                context.getColor(android.R.color.system_accent1_200)
            }.getOrNull()
            if (monet != null) return monet
        }
        return QsConfig.parseColorSafe(config.accentColor, Color.parseColor("#B7DEFA"))
    }

    private fun applyPanelBackground() {
        val base = QsConfig.parseColorSafe(config.panelTintColor, Color.parseColor("#0E1B20"))
        setBackgroundColor(QsConfig.applyAlpha(base, config.panelTintAlpha))
    }

    private fun rebuildLayout(totalWidthPx: Int) {
        rootColumn.removeAllViews()
        tileHolders.clear()
        mediaCardView = null
        volumeSlider = null
        brightnessSlider = null
        dateTextView = null

        val padH = dp(config.outerPaddingH)
        val padTop = resolveTopPaddingPx()
        val padBot = dp(config.outerPaddingBottom)
        rootColumn.setPadding(padH, padTop, padH, padBot)

        val gapH = dp(config.gapH)
        val gapV = dp(config.gapV)
        val cols = config.columns.coerceIn(3, 5)
        val usableW = (totalWidthPx - padH * 2).coerceAtLeast(dp(220))
        val cellW = ((usableW - gapH * (cols - 1)) / cols.toFloat()).roundToInt().coerceAtLeast(dp(44))
        val twoColW = cellW * 2 + gapH

        val accent = resolveAccentColor()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val inactiveSurfaceBase = QsConfig.parseColorSafe(config.inactiveSurfaceColor, Color.parseColor("#1B2429"))
        val inactiveSurface = QsConfig.applyAlpha(inactiveSurfaceBase, config.tileBgAlpha)
        val mediaSurface = QsConfig.applyAlpha(inactiveSurfaceBase, config.mediaBgAlpha)
        val sliderTrackBase = QsConfig.parseColorSafe(config.sliderTrackColor, Color.parseColor("#151D22"))
        val sliderTrack = QsConfig.applyAlpha(sliderTrackBase, config.sliderTrackAlpha)
        val primaryText = QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#F2F7FA"))
        val secondaryText = QsConfig.parseColorSafe(config.secondaryTextColor, Color.parseColor("#A9BBC4"))

        // ---- 1) Header (Date + Edit / Settings / More) ----
        if (config.showHeader) {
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
                    setOnLongClickListener {
                        bridge.openCustomizerApp()
                        true
                    }
                },
                LinearLayout.LayoutParams(btnSize, btnSize).apply { marginEnd = btnGap }
            )
            header.addView(
                makeHeaderButton(BentoIcon.MORE, btnSize, btnRadius, inactiveSurface, primaryText) { v ->
                    showMoreMenu(v)
                },
                LinearLayout.LayoutParams(btnSize, btnSize)
            )

            rootColumn.addView(
                header,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(config.headerBottomGap)
                }
            )
        }

        // Gather user's active QS tile specs
        val allSpecs = bridge.getTileOrderFromSystem(config.tileOrder)
        val pillSpecs = mutableListOf<String>()
        listOf("wifi", "internet", "bt", "bluetooth", "cell").forEach { candidate ->
            if (pillSpecs.size < 2 && allSpecs.contains(candidate)) pillSpecs.add(candidate)
        }
        if (pillSpecs.isEmpty()) pillSpecs.addAll(listOf("wifi", "bt"))
        val remainingSpecs = allSpecs.filterNot { pillSpecs.contains(it) }

        // ---- 2) Top Bento Row: [2x2 Media Card] + [2x1 Pill Stack] ----
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }

        val pillH = dp(config.pillHeight)
        val pillStackH = pillH * 2 + gapV
        val mediaH = if (config.mediaHeight == 167) pillStackH else dp(config.mediaHeight)

        if (config.showMediaCard) {
            val media = MediaCardView(context).apply {
                cornerRadiusPx = dpF(config.mediaRadius)
                surfaceColor = mediaSurface
                cardPaddingPx = dp(config.mediaPadding)
                accentColor = accent
                this.primaryTextColor = primaryText
                this.secondaryTextColor = secondaryText
                onPrevClick = { bridge.mediaPrev(); postDelayed({ refreshMedia() }, 200) }
                onPlayPauseClick = { bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 200) }
                onNextClick = { bridge.mediaNext(); postDelayed({ refreshMedia() }, 200) }
                onSeekTo = { pos -> bridge.seekMedia(pos); postDelayed({ refreshMedia() }, 180) }
                onOutputClick = { bridge.openMediaOutput() }
                onCardClick = { bridge.openMediaApp() }
            }
            mediaCardView = media
            topRow.addView(
                media,
                LinearLayout.LayoutParams(twoColW, mediaH).apply {
                    marginEnd = gapH
                }
            )
        }

        val pillsCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val pillsWidth = if (config.showMediaCard) usableW - twoColW - gapH else usableW
        pillSpecs.forEachIndexed { idx, spec ->
            val pill = buildPillTile(
                spec = spec,
                widthPx = pillsWidth,
                heightPx = pillH,
                accent = accent,
                activeIconColor = activeIcon,
                inactiveSurface = inactiveSurface,
                primaryText = primaryText,
                secondaryText = secondaryText
            )
            pillsCol.addView(
                pill,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, pillH).apply {
                    if (idx == 0) bottomMargin = gapV
                }
            )
        }
        topRow.addView(pillsCol, LinearLayout.LayoutParams(pillsWidth, LayoutParams.WRAP_CONTENT))

        rootColumn.addView(
            topRow,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = gapV
            }
        )

        // ---- 3) Middle Bento Row: [2x2 Small Icon Tiles] + [Two 1x2 Vertical Sliders] ----
        var consumedSpecs = 0
        val tileH = if (config.tileSquareLock) cellW else dp(config.tileHeight)
        val tileW = if (config.tileSquareLock) {
            (cellW * (config.tileWidthPercent / 100f)).roundToInt().coerceAtLeast(dp(40))
        } else {
            (cellW * (config.tileWidthPercent / 100f)).roundToInt().coerceAtLeast(dp(40))
        }
        val tileFinalH = if (config.tileSquareLock) tileW else tileH
        val sliderW = (cellW * (config.sliderWidthPercent / 100f)).roundToInt().coerceAtLeast(dp(36))
        val sliderH = if (config.tileSquareLock && config.sliderHeight == 175) tileFinalH * 2 + gapV else dp(config.sliderHeight)

        if (config.showVerticalSliders) {
            val midRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            // Left 2x2 icon tiles
            val leftGrid = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            for (r in 0 until 2) {
                val miniRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                for (c in 0 until 2) {
                    val spec = remainingSpecs.getOrNull(consumedSpecs)
                    consumedSpecs++
                    val cellBox = FrameLayout(context)
                    if (spec != null) {
                        val tv = buildIconTile(
                            spec = spec,
                            widthPx = tileW,
                            heightPx = tileFinalH,
                            accent = accent,
                            activeIconColor = activeIcon,
                            inactiveSurface = inactiveSurface,
                            primaryText = primaryText
                        )
                        cellBox.addView(tv, LayoutParams(tileW, tileFinalH, Gravity.CENTER))
                    }
                    miniRow.addView(
                        cellBox,
                        LinearLayout.LayoutParams(cellW, tileFinalH).apply {
                            if (c == 0) marginEnd = gapH
                        }
                    )
                }
                leftGrid.addView(
                    miniRow,
                    LinearLayout.LayoutParams(twoColW, tileFinalH).apply {
                        if (r == 0) bottomMargin = gapV
                    }
                )
            }
            midRow.addView(
                leftGrid,
                LinearLayout.LayoutParams(twoColW, LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = gapH
                }
            )

            // Right two vertical capsule sliders (Volume & Brightness)
            val slidersRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val volBox = FrameLayout(context)
            val volSlider = VerticalSliderView(context, BentoIcon.VOLUME).apply {
                cornerRadiusPx = dpF(config.sliderRadius)
                trackColor = sliderTrack
                fillColor = accent
                iconColorOnFill = activeIcon
                iconColorOnTrack = primaryText
                iconSizePx = dpF(config.sliderIconSize)
                hapticsEnabled = config.sliderHaptics
                progress = bridge.getVolumeProgress()
                onProgressChange = { p, fromUser ->
                    if (fromUser) bridge.setVolumeProgress(p)
                }
                onIconTap = {
                    bridge.toggleVolumeMute()
                    postDelayed({ refreshSliders() }, 60)
                }
            }
            volumeSlider = volSlider
            volBox.addView(volSlider, LayoutParams(sliderW, sliderH, Gravity.CENTER))

            val briBox = FrameLayout(context)
            val briSlider = VerticalSliderView(context, BentoIcon.BRIGHTNESS).apply {
                cornerRadiusPx = dpF(config.sliderRadius)
                trackColor = sliderTrack
                fillColor = accent
                iconColorOnFill = activeIcon
                iconColorOnTrack = primaryText
                iconSizePx = dpF(config.sliderIconSize)
                hapticsEnabled = config.sliderHaptics
                progress = bridge.getBrightnessProgress()
                onProgressChange = { p, fromUser ->
                    if (fromUser) bridge.setBrightnessProgress(p)
                }
                onIconTap = {
                    bridge.toggleAutoBrightness()
                }
            }
            brightnessSlider = briSlider
            briBox.addView(briSlider, LayoutParams(sliderW, sliderH, Gravity.CENTER))

            val sliderColW = ((usableW - twoColW - gapH * 2) / 2f).roundToInt().coerceAtLeast(sliderW)
            slidersRow.addView(
                volBox,
                LinearLayout.LayoutParams(sliderColW, sliderH).apply { marginEnd = gapH }
            )
            slidersRow.addView(
                briBox,
                LinearLayout.LayoutParams(sliderColW, sliderH)
            )
            midRow.addView(slidersRow, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            rootColumn.addView(
                midRow,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = gapV
                }
            )
        }

        // ---- 4) Bottom Rows: Remaining 1x1 Icon Tiles ----
        val tailSpecs = remainingSpecs.drop(consumedSpecs).take(cols * config.maxIconTileRows)
        var i = 0
        while (i < tailSpecs.size) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (c in 0 until cols) {
                val spec = tailSpecs.getOrNull(i + c)
                val cellBox = FrameLayout(context)
                if (spec != null) {
                    val tv = buildIconTile(
                        spec = spec,
                        widthPx = tileW,
                        heightPx = tileFinalH,
                        accent = accent,
                        activeIconColor = activeIcon,
                        inactiveSurface = inactiveSurface,
                        primaryText = primaryText
                    )
                    cellBox.addView(tv, LayoutParams(tileW, tileFinalH, Gravity.CENTER))
                }
                row.addView(
                    cellBox,
                    LinearLayout.LayoutParams(cellW, tileFinalH).apply {
                        if (c < cols - 1) marginEnd = gapH
                    }
                )
            }
            rootColumn.addView(
                row,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = gapV
                }
            )
            i += cols
        }

        refreshAllStates()
    }

    private fun buildPillTile(
        spec: String,
        widthPx: Int,
        heightPx: Int,
        accent: Int,
        activeIconColor: Int,
        inactiveSurface: Int,
        primaryText: Int,
        secondaryText: Int
    ): View {
        val radius = dpF(config.pillRadius).coerceAtMost(minOf(widthPx, heightPx) / 2f)
        val badgeSize = dp(config.pillBadgeSize).coerceAtMost(heightPx - dp(12))
        val iconSize = dp(config.pillIconSize).coerceAtMost(badgeSize - dp(8))
        val iconDrawable = BentoIconDrawable.forContext(context, iconForSpec(spec), activeIconColor)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val padStart = ((heightPx - badgeSize) / 2).coerceAtLeast(dp(8))
            setPadding(padStart, 0, dp(14), 0)
            background = makeRipple(inactiveSurface, radius)
            // Remaining area -> open native popup dialog (Bluetooth / Internet sheet)
            setOnClickListener {
                bridge.openTileDialog(spec)
                postDelayed({ refreshTile(spec) }, 280)
            }
            setOnLongClickListener {
                bridge.longClickTile(spec)
                true
            }
        }

        // Circular icon badge -> direct ON/OFF toggle
        val badge = FrameLayout(context).apply {
            background = makeRipple(accent, badgeSize / 2f)
            setOnClickListener {
                bridge.toggleTileDirect(spec)
                postDelayed({ refreshTile(spec) }, 260)
            }
        }
        val iv = ImageView(context).apply {
            setImageDrawable(iconDrawable)
        }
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

        tileHolders.add(TileViewHolder(spec, true, root, badge, iv, titleTv, subTv, iconDrawable))
        return root
    }

    private fun buildIconTile(
        spec: String,
        widthPx: Int,
        heightPx: Int,
        accent: Int,
        activeIconColor: Int,
        inactiveSurface: Int,
        primaryText: Int
    ): View {
        val radius = dpF(config.tileRadius).coerceAtMost(minOf(widthPx, heightPx) / 2f)
        val iconSize = dp(config.tileIconSize).coerceAtMost(minOf(widthPx, heightPx) - dp(12))
        val iconDrawable = BentoIconDrawable.forContext(context, iconForSpec(spec), primaryText)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = makeRipple(inactiveSurface, radius)
            setOnClickListener {
                bridge.clickTile(spec)
                postDelayed({ refreshTile(spec) }, 220)
            }
            setOnLongClickListener {
                bridge.longClickTile(spec)
                true
            }
        }

        val iv = ImageView(context).apply {
            setImageDrawable(iconDrawable)
        }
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

        tileHolders.add(TileViewHolder(spec, false, root, null, iv, labelTv, null, iconDrawable))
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
            setOnClickListener { onClick(this) }
        }
        val iconSize = (sizePx * 0.46f).roundToInt()
        val iv = ImageView(context).apply {
            setImageDrawable(BentoIconDrawable.forContext(context, icon, iconColor))
        }
        container.addView(iv, LayoutParams(iconSize, iconSize, Gravity.CENTER))
        return container
    }

    private fun showMoreMenu(anchor: View) {
        runCatching {
            val menu = PopupMenu(context, anchor)
            menu.menu.add(0, 1, 0, "Customize Bento QS")
            menu.menu.add(0, 2, 1, "Switch to Stock QS")
            menu.menu.add(0, 3, 2, "Power Menu")
            menu.menu.add(0, 4, 3, "Refresh Tiles")
            menu.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> bridge.openCustomizerApp()
                    2 -> onRequestToggleStock()
                    3 -> bridge.openPowerMenu()
                    4 -> {
                        bridge.discoverSystemUiGraph()
                        refreshAllStates()
                    }
                }
                true
            }
            menu.show()
        }
    }

    fun refreshAllStates() {
        val targetTop = resolveTopPaddingPx()
        if (rootColumn.paddingTop != targetTop) {
            rootColumn.setPadding(
                rootColumn.paddingLeft,
                targetTop,
                rootColumn.paddingRight,
                rootColumn.paddingBottom
            )
        }
        dateTextView?.text = if (config.showHeaderDate) formatToday() else ""
        tileHolders.forEach { applyTileState(it, bridge.readTileState(it.spec)) }
        refreshSliders()
        refreshMedia()
    }

    private fun resolveTopPaddingPx(): Int {
        val fallback = dp(config.outerPaddingTop)
        if (!config.autoClearHeader) return fallback

        var detectedBottom = 0
        // 1) Check WindowInsets (status bar + display cutout)
        runCatching {
            val wi = rootWindowInsets
            if (wi != null) {
                val insetTop = wi.getInsets(
                    android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()
                ).top
                if (insetTop > 0) detectedBottom = maxOf(detectedBottom, insetTop)
            }
        }

        // 2) Scan SystemUI rootView for ShadeHeader / split_shade_status_bar bottom
        runCatching {
            val rv = rootView
            if (rv is android.view.ViewGroup) {
                val headerBottom = findHeaderBottom(rv, 0)
                if (headerBottom > detectedBottom) detectedBottom = headerBottom
            }
        }

        val withExtra = if (detectedBottom > 0) detectedBottom + dp(config.extraTopOffset) else 0
        return maxOf(fallback, withExtra)
    }

    private fun findHeaderBottom(group: android.view.ViewGroup, depth: Int): Int {
        if (depth > 6) return 0
        var maxBottom = 0
        val screenH = resources.displayMetrics.heightPixels
        val maxAllowedHeaderH = (screenH * 0.20f).roundToInt() // never mistake full shade for header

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
            if (isHeader && child.height in dp(28)..maxAllowedHeaderH) {
                val loc = IntArray(2)
                child.getLocationOnScreen(loc)
                val bottom = loc[1] + child.height
                if (bottom in dp(32)..maxAllowedHeaderH) {
                    maxBottom = maxOf(maxBottom, bottom)
                }
            } else if (child is android.view.ViewGroup) {
                maxBottom = maxOf(maxBottom, findHeaderBottom(child, depth + 1))
            }
        }
        return maxBottom
    }

    private fun refreshTile(spec: String) {
        val state = bridge.readTileState(spec)
        tileHolders.filter { it.spec == spec }.forEach { applyTileState(it, state) }
    }

    private fun applyTileState(holder: TileViewHolder, state: TileUiState) {
        val accent = resolveAccentColor()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val inactiveSurface = QsConfig.applyAlpha(
            QsConfig.parseColorSafe(config.inactiveSurfaceColor, Color.parseColor("#1B2429")),
            config.tileBgAlpha
        )
        val primaryText = QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#F2F7FA"))

        if (holder.isPill) {
            val badgeSize = dp(config.pillBadgeSize)
            val badgeBg = if (state.active) accent else QsConfig.applyAlpha(Color.WHITE, 36)
            holder.badge?.background = makeRipple(badgeBg, badgeSize / 2f)
            holder.drawable.iconTint = if (state.active) activeIcon else primaryText
            holder.titleView?.text = state.label
            if (config.pillShowSubtitle && state.subtitle.isNotBlank()) {
                holder.subtitleView?.text = state.subtitle
                holder.subtitleView?.visibility = View.VISIBLE
            } else {
                holder.subtitleView?.visibility = View.GONE
            }
        } else {
            val radius = dpF(config.tileRadius).coerceAtMost(minOf(holder.root.layoutParams.width, holder.root.layoutParams.height) / 2f)
            val bgColor = if (state.active) accent else inactiveSurface
            holder.root.background = makeRipple(bgColor, radius)
            holder.drawable.iconTint = if (state.active) activeIcon else primaryText
            holder.titleView?.text = state.label
            holder.titleView?.setTextColor(if (state.active) activeIcon else primaryText)
        }
        holder.iconView.invalidate()
    }

    fun refreshSliders() {
        volumeSlider?.progress = bridge.getVolumeProgress()
        brightnessSlider?.progress = bridge.getBrightnessProgress()
    }

    fun refreshMedia() {
        val m = bridge.readMediaState()
        mediaCardView?.updateMedia(m.title, m.artist, m.playing, m.art, m.positionMs, m.durationMs)
    }

    private fun makeRipple(color: Int, cornerRadius: Float): RippleDrawable {
        val content = GradientDrawable().apply {
            setColor(color)
            this.cornerRadius = cornerRadius
        }
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            this.cornerRadius = cornerRadius
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), content, mask)
    }

    private fun formatToday(): String =
        SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date())
}
