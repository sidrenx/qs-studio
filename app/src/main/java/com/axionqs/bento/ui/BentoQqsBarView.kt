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
 * Compact Bento Quick-QS bar shown on single swipe down (notification shade).
 * Replaces PixelOS's old square QQS tiles while leaving notifications untouched below.
 * Split pill clicks: icon badge toggles ON/OFF directly, pill body opens native popup dialog.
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

        val padH = dp(config.outerPaddingH)
        val padTop = dp(config.qqsTopPadding)
        setPadding(padH, padTop, padH, dp(10))

        val gapH = dp(config.gapH)
        val gapV = dp(10)
        val usableW = (totalW - padH * 2).coerceAtLeast(dp(220))
        val cols = 4
        val cellW = ((usableW - gapH * (cols - 1)) / cols.toFloat()).roundToInt()
        val rowH = dp(config.qqsTileHeight)

        val accent = resolveAccent()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val inactiveSurface = QsConfig.applyAlpha(
            QsConfig.parseColorSafe(config.inactiveSurfaceColor, Color.parseColor("#1A2328")),
            config.tileBgAlpha
        )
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

        // Row 1: Two 2x1 split-click connectivity pills (Wi-Fi & Bluetooth)
        val pillRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val pillW = (usableW - gapH) / 2
        val badgeSize = (rowH - dp(16)).coerceIn(dp(34), dp(52))
        val iconSize = (badgeSize * 0.48f).roundToInt()

        pillSpecs.take(2).forEachIndexed { idx, spec ->
            val radius = dpF(config.pillRadius).coerceAtMost(rowH / 2f)
            val drawable = BentoIconDrawable.forContext(context, iconForSpec(spec), activeIcon)

            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val padStart = ((rowH - badgeSize) / 2).coerceAtLeast(dp(6))
                setPadding(padStart, 0, dp(12), 0)
                background = makeRipple(inactiveSurface, radius)
                // Remaining area -> native popup dialog!
                setOnClickListener {
                    bridge.openTileDialog(spec)
                    postDelayed({ refreshAll() }, 250)
                }
                setOnLongClickListener {
                    bridge.longClickTile(spec)
                    true
                }
            }

            // Icon badge -> direct ON/OFF toggle!
            val badge = FrameLayout(context).apply {
                background = makeRipple(accent, badgeSize / 2f)
                setOnClickListener {
                    bridge.toggleTileDirect(spec)
                    postDelayed({ refreshAll() }, 250)
                }
            }
            val iv = ImageView(context).apply { setImageDrawable(drawable) }
            badge.addView(iv, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
            root.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))

            val texts = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
            }
            val titleTv = TextView(context).apply {
                setTextColor(primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val subTv = TextView(context).apply {
                setTextColor(secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            texts.addView(titleTv)
            texts.addView(subTv)
            root.addView(texts, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            holders.add(Holder(spec, true, root, badge, iv, titleTv, subTv, drawable))
            pillRow.addView(root, LinearLayout.LayoutParams(pillW, rowH).apply {
                if (idx == 0) marginEnd = gapH
            })
        }
        addView(pillRow, LayoutParams(LayoutParams.MATCH_PARENT, rowH))

        // Row 2: 4 circular icon tiles (if qqsRowCount >= 2)
        if (config.qqsRowCount >= 2) {
            val remaining = allSpecs.filterNot { pillSpecs.contains(it) }.take(4)
            if (remaining.isNotEmpty()) {
                val iconRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val tileSize = rowH
                val tRadius = dpF(config.tileRadius).coerceAtMost(minOf(cellW, tileSize) / 2f)
                val tIconSize = dp(config.tileIconSize).coerceAtMost(tileSize - dp(16))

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
                        box.addView(btn, FrameLayout.LayoutParams(
                            if (config.tileSquareLock) tileSize else cellW,
                            tileSize,
                            Gravity.CENTER
                        ))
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

    fun refreshAll() {
        val accent = resolveAccent()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val inactiveSurface = QsConfig.applyAlpha(
            QsConfig.parseColorSafe(config.inactiveSurfaceColor, Color.parseColor("#1A2328")),
            config.tileBgAlpha
        )
        val primaryText = QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#F2F7FA"))
        val rowH = dp(config.qqsTileHeight)
        val badgeSize = (rowH - dp(16)).coerceIn(dp(34), dp(52))

        holders.forEach { h ->
            val state: TileUiState = bridge.readTileState(h.spec)
            if (h.isPill) {
                val badgeBg = if (state.active) accent else QsConfig.applyAlpha(Color.WHITE, 38)
                h.badge?.background = makeRipple(badgeBg, badgeSize / 2f)
                h.drawable.iconTint = if (state.active) activeIcon else primaryText
                h.titleView?.text = state.label
                if (state.subtitle.isNotBlank()) {
                    h.subtitleView?.text = state.subtitle
                    h.subtitleView?.visibility = View.VISIBLE
                } else {
                    h.subtitleView?.visibility = View.GONE
                }
            } else {
                val r = dpF(config.tileRadius).coerceAtMost(rowH / 2f)
                h.root.background = makeRipple(if (state.active) accent else inactiveSurface, r)
                h.drawable.iconTint = if (state.active) activeIcon else primaryText
            }
            h.iconView.invalidate()
        }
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
