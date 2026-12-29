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
import com.axionqs.bento.config.QsConfig
import com.axionqs.bento.hook.SystemUiBridge
import com.axionqs.bento.hook.TileUiState
import kotlin.math.roundToInt

/**
 * Single-swipe Bento QQS view:
 * - Left (cols 1-2): 2x2 Media Card (live album art, seek bar, timing, prev/play/pause/next)
 * - Right (cols 3-4): Top Wi-Fi pill + Bottom Bluetooth pill (split click: icon toggles, body opens popup dialog)
 * Matches the full BentoQsView design language identically.
 */
class BentoQqsBarView(
    context: Context,
    private val bridge: SystemUiBridge,
    private var config: QsConfig
) : LinearLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpF(v: Int): Float = v * density

    private data class Holder(
        val spec: String,
        val isPill: Boolean,
        val root: View,
        val badge: View?,
        val iconView: ImageView,
        val titleView: TextView?,
        val subtitleView: TextView?,
        val drawable: BentoIconDrawable
    )

    private val holders = mutableListOf<Holder>()
    private var mediaCard: MediaCardView? = null
    private var lastWidthPx = -1
    private var lastConfigJson = ""

    init {
        orientation = LinearLayout.VERTICAL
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
        mediaCard = null

        val padH = dp(config.outerPaddingH)
        val padTop = resolveQqsTopPaddingPx()
        setPadding(padH, padTop, padH, dp(10))

        val gapH = dp(config.gapH)
        val gapV = dp(config.gapV)
        val usableW = (totalW - padH * 2).coerceAtLeast(dp(220))
        val cols = config.columns.coerceIn(3, 5)
        val cellW = ((usableW - gapH * (cols - 1)) / cols.toFloat()).roundToInt()
        val twoColW = cellW * 2 + gapH

        val pillH = dp(config.pillHeight)
        val pillStackH = pillH * 2 + gapV
        val mediaH = if (config.mediaHeight == 167) pillStackH else dp(config.mediaHeight)

        val accent = resolveAccent()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val surfaceBase = QsConfig.parseColorSafe(config.inactiveSurfaceColor, Color.parseColor("#1A2328"))
        val inactiveSurface = QsConfig.applyAlpha(surfaceBase, config.tileBgAlpha)
        val mediaSurface = QsConfig.applyAlpha(surfaceBase, config.mediaBgAlpha)
        val primaryText = QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#F2F7FA"))
        val secondaryText = QsConfig.parseColorSafe(config.secondaryTextColor, Color.parseColor("#A9BBC4"))

        val allSpecs = bridge.getTileOrderFromSystem(config.tileOrder)
        val pillSpecs = mutableListOf<String>()
        listOf("wifi", "internet", "bt", "bluetooth").forEach { c ->
            if (pillSpecs.size < 2 && allSpecs.contains(c)) pillSpecs.add(c)
        }
        if (pillSpecs.size < 2) {
            if (!pillSpecs.contains("wifi") && !pillSpecs.contains("internet")) pillSpecs.add("wifi")
            if (pillSpecs.size < 2 && !pillSpecs.contains("bt") && !pillSpecs.contains("bluetooth")) pillSpecs.add("bt")
        }

        // Exact top Bento row: Left = Media Card (2x2), Right = Wi-Fi (top) + Bluetooth (bottom)
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }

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
        mediaCard = media
        topRow.addView(media, LinearLayout.LayoutParams(twoColW, mediaH).apply {
            marginEnd = gapH
        })

        val pillsCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val pillsWidth = usableW - twoColW - gapH
        val badgeSize = dp(config.pillBadgeSize).coerceAtMost(pillH - dp(12))
        val iconSize = dp(config.pillIconSize).coerceAtMost(badgeSize - dp(8))

        pillSpecs.take(2).forEachIndexed { idx, spec ->
            val radius = dpF(config.pillRadius).coerceAtMost(minOf(pillsWidth, pillH) / 2f)
            val drawable = BentoIconDrawable.forContext(context, iconForSpec(spec), activeIcon)

            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val padStart = ((pillH - badgeSize) / 2).coerceAtLeast(dp(8))
                setPadding(padStart, 0, dp(14), 0)
                background = makeRipple(inactiveSurface, radius)
                // Body -> native popup dialog (Internet / Bluetooth)
                setOnClickListener {
                    bridge.openTileDialog(spec)
                    postDelayed({ refreshAll() }, 280)
                }
                setOnLongClickListener {
                    bridge.longClickTile(spec)
                    true
                }
            }

            // Icon circle -> direct ON/OFF toggle
            val badge = FrameLayout(context).apply {
                background = makeRipple(accent, badgeSize / 2f)
                setOnClickListener {
                    bridge.toggleTileDirect(spec)
                    postDelayed({ refreshAll() }, 260)
                }
            }
            val iv = ImageView(context).apply { setImageDrawable(drawable) }
            badge.addView(iv, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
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

            holders.add(Holder(spec, true, root, badge, iv, titleTv, subTv, drawable))
            pillsCol.addView(root, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, pillH).apply {
                if (idx == 0) bottomMargin = gapV
            })
        }
        topRow.addView(pillsCol, LinearLayout.LayoutParams(pillsWidth, LayoutParams.WRAP_CONTENT))
        addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Optional Row 2: 4 circular quick icon tiles (off by default to keep QQS compact)
        if (config.qqsShowIconRow) {
            val remaining = allSpecs.filterNot { pillSpecs.contains(it) }.take(4)
            if (remaining.isNotEmpty()) {
                val iconRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val tileSize = dp(config.qqsTileHeight)
                val tW = if (config.tileSquareLock) tileSize else (cellW * (config.tileWidthPercent / 100f)).roundToInt()
                val tRadius = dpF(config.tileRadius).coerceAtMost(minOf(tW, tileSize) / 2f)
                val tIconSize = dp(config.tileIconSize).coerceAtMost(minOf(tW, tileSize) - dp(12))

                for (c in 0 until 4) {
                    val spec = remaining.getOrNull(c)
                    val box = FrameLayout(context)
                    if (spec != null) {
                        val d = BentoIconDrawable.forContext(context, iconForSpec(spec), primaryText)
                        val btn = FrameLayout(context).apply {
                            background = makeRipple(inactiveSurface, tRadius)
                            setOnClickListener {
                                bridge.clickTile(spec)
                                postDelayed({ refreshAll() }, 250)
                            }
                            setOnLongClickListener {
                                bridge.longClickTile(spec)
                                true
                            }
                        }
                        val iv = ImageView(context).apply { setImageDrawable(d) }
                        btn.addView(iv, FrameLayout.LayoutParams(tIconSize, tIconSize, Gravity.CENTER))
                        holders.add(Holder(spec, false, btn, null, iv, null, null, d))
                        box.addView(btn, FrameLayout.LayoutParams(tW, tileSize, Gravity.CENTER))
                    }
                    iconRow.addView(box, LinearLayout.LayoutParams(cellW, tileSize).apply {
                        if (c < 3) marginEnd = gapH
                    })
                }
                addView(iconRow, LayoutParams(LayoutParams.MATCH_PARENT, tileSize).apply {
                    topMargin = gapV
                })
            }
        }

        refreshAll()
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

    /** Exact bottom Y coordinate (in px) where notifications should start right beneath this QQS bar. */
    fun getDesiredBottomPx(): Int {
        val padTop = resolveQqsTopPaddingPx()
        val gapV = dp(config.gapV)
        val pillH = dp(config.pillHeight)
        val pillStackH = pillH * 2 + gapV
        val mediaH = if (config.mediaHeight == 167) pillStackH else dp(config.mediaHeight)
        val topBlockH = maxOf(mediaH, pillStackH)
        val extraRowH = if (config.qqsShowIconRow) dp(config.qqsTileHeight) + gapV else 0
        val computed = padTop + topBlockH + extraRowH + dp(config.qqsBottomGap)
        return if (measuredHeight > dp(120)) {
            maxOf(measuredHeight - dp(10) + dp(config.qqsBottomGap), computed)
        } else {
            computed
        }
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
        val pillH = dp(config.pillHeight)
        val tileSize = dp(config.qqsTileHeight)
        val badgeSize = dp(config.pillBadgeSize).coerceAtMost(pillH - dp(12))

        holders.forEach { h ->
            val state: TileUiState = bridge.readTileState(h.spec)
            if (h.isPill) {
                val badgeBg = if (state.active) accent else QsConfig.applyAlpha(Color.WHITE, 38)
                h.badge?.background = makeRipple(badgeBg, badgeSize / 2f)
                h.drawable.iconTint = if (state.active) activeIcon else primaryText
                h.titleView?.text = state.label
                if (config.pillShowSubtitle && state.subtitle.isNotBlank()) {
                    h.subtitleView?.text = state.subtitle
                    h.subtitleView?.visibility = View.VISIBLE
                } else {
                    h.subtitleView?.visibility = View.GONE
                }
            } else {
                val r = dpF(config.tileRadius).coerceAtMost(tileSize / 2f)
                h.root.background = makeRipple(if (state.active) accent else inactiveSurface, r)
                h.drawable.iconTint = if (state.active) activeIcon else primaryText
            }
            h.iconView.invalidate()
        }
        refreshMedia()
    }

    fun refreshMedia() {
        val m = bridge.readMediaState()
        mediaCard?.updateMedia(m.title, m.artist, m.playing, m.art, m.positionMs, m.durationMs)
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
        return RippleDrawable(ColorStateList.valueOf(Color.argb(65, 255, 255, 255)), content, mask)
    }
}
