package com.qsstudio.app.ui

import android.content.Context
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
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.qsstudio.app.config.IosControlSpec
import com.qsstudio.app.config.IosSemanticColors
import com.qsstudio.app.config.ThemePresets
import com.qsstudio.app.hook.MediaUiState
import com.qsstudio.app.hook.SystemUiBridge
import java.util.Locale
import kotlin.math.roundToInt

/**
 * iOS 26 Dedicated Control Center Sub-Pages (driven by the right-edge IosPageIndicatorRail)
 * using real iOS Liquid Glass design/behavior with native Android tile names:
 * - Sub-page 0 (Rail index 1): Full-screen Liquid Glass Media Player (interactive scrubber + volume bar)
 * - Sub-page 1 (Rail index 2): Full-screen Live Connectivity Grid (8 real hardware toggles)
 */
class IosControlPagesView(
    context: Context,
    private val bridge: SystemUiBridge,
    private val isDark: Boolean,
    private val tinted: Boolean,
    private val hapticsEnabled: () -> Boolean,
    private val onRequestExitToFavorites: () -> Unit
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density).roundToInt()
    private fun dpF(v: Float): Float = v * density
    private val tokens = ThemePresets.Ios26

    private val primaryCol = if (isDark) Color.WHITE else IosSemanticColors.darkInk()
    private val secondaryCol = if (isDark) Color.argb(170, 235, 235, 245) else Color.argb(166, 28, 28, 30)
    private val cardFill = IosSemanticColors.inactiveTileFill(isDark, tinted)
    private val badgeFill = IosSemanticColors.inactiveBadge(isDark, tinted)

    private val pages = ArrayList<View>(2)
    private var activeSubIndex = 0

    // Media page refs
    private val mediaArt = ImageView(context)
    private val mediaTitle = TextView(context)
    private val mediaArtist = TextView(context)
    private val mediaPlayBtn = ImageView(context)
    private val mediaElapsed = TextView(context)
    private val mediaRemaining = TextView(context)
    private lateinit var mediaScrubber: SubPageGlassBar
    private lateinit var mediaVolumeBar: SubPageGlassBar
    private var mediaDurationMs = 0L
    private var lastArtId = -1
    private var lastArtGen = -1

    private data class ConnCardRef(
        val spec: String,
        val fallbackTitle: String,
        val cardGlass: IosGlassDrawable,
        val badgeGlass: IosGlassDrawable,
        val iconDr: BentoIconDrawable,
        val titleTv: TextView,
        val subTv: TextView
    )
    private val connRefs = mutableListOf<ConnCardRef>()

    init {
        setBackgroundColor(Color.TRANSPARENT)
        val mediaPage = buildMediaPage()
        val connPage = buildConnectivityPage()
        pages.add(mediaPage)
        pages.add(connPage)
        pages.forEachIndexed { idx, v ->
            v.visibility = if (idx == 0) View.VISIBLE else View.GONE
            addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }

    fun showSubPage(subIndex: Int, animate: Boolean = true) {
        val clamped = subIndex.coerceIn(0, pages.lastIndex)
        val prev = activeSubIndex
        activeSubIndex = clamped
        pages.forEachIndexed { idx, v ->
            if (idx == clamped) {
                v.visibility = View.VISIBLE
                if (animate && prev != clamped) {
                    val dir = if (clamped > prev) 1f else -1f
                    v.animate().cancel()
                    v.alpha = 0f
                    v.translationY = dir * dpF(28f)
                    v.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(240L)
                        .setInterpolator(BentoMotion.emphasizedDecel)
                        .start()
                } else {
                    v.alpha = 1f
                    v.translationY = 0f
                }
            } else {
                v.visibility = View.GONE
            }
        }
        refreshLive()
    }

    fun refreshLive() {
        applyMediaState(bridge.readMediaState())
        if (::mediaVolumeBar.isInitialized && !mediaVolumeBar.isDragging) {
            mediaVolumeBar.setExternalProgress(bridge.getVolumeProgress())
        }
        refreshConnectivity()
    }

    fun refreshConnectivity() {
        connRefs.forEach { ref ->
            val st = runCatching { bridge.readTileState(ref.spec) }.getOrNull()
            val active = st?.active == true
            val sem = IosSemanticColors.activeFor(ref.spec)
            ref.badgeGlass.fillColor = if (active) sem.fill else badgeFill
            ref.badgeGlass.invalidateSelf()
            ref.iconDr.iconTint = if (active) sem.icon else IosSemanticColors.inactiveIcon(isDark)
            ref.iconDr.invalidateSelf()
            ref.titleTv.text = st?.label?.takeIf { it.isNotBlank() } ?: ref.fallbackTitle
            ref.subTv.text = st?.subtitle?.takeIf { it.isNotBlank() } ?: if (active) "On" else "Off"
        }
    }

    fun applyMediaState(state: MediaUiState) {
        val hasTrack = !state.title.isNullOrBlank()
        mediaTitle.text = if (hasTrack) state.title else "Not Playing"
        mediaArtist.text = state.artist?.takeIf { it.isNotBlank() } ?: if (hasTrack) "" else "Tap to open music"
        mediaPlayBtn.setImageDrawable(
            BentoIconDrawable.forContext(
                context,
                if (state.playing) BentoIcon.PAUSE else BentoIcon.PLAY,
                primaryCol,
                iosStyle = true
            )
        )
        mediaDurationMs = state.durationMs
        if (::mediaScrubber.isInitialized && !mediaScrubber.isDragging) {
            mediaElapsed.text = formatTime(state.positionMs)
            val rem = (state.durationMs - state.positionMs).coerceAtLeast(0L)
            mediaRemaining.text = "-${formatTime(rem)}"
            val ratio = if (state.durationMs > 0L) {
                (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
            } else 0f
            mediaScrubber.setExternalProgress(ratio)
        }
        if (::mediaVolumeBar.isInitialized && !mediaVolumeBar.isDragging) {
            mediaVolumeBar.setExternalProgress(bridge.getVolumeProgress())
        }
        val aId = if (state.art != null) System.identityHashCode(state.art) else 0
        val aGen = if (state.art != null && !state.art.isRecycled) runCatching { state.art.generationId }.getOrDefault(aId) else 0
        if (aId != lastArtId || aGen != lastArtGen) {
            lastArtId = aId
            lastArtGen = aGen
            val bmp = state.art?.takeIf { !it.isRecycled }
            if (bmp != null) {
                mediaArt.setPadding(0, 0, 0, 0)
                mediaArt.setImageBitmap(bmp)
            } else {
                val p = dp(38f)
                mediaArt.setPadding(p, p, p, p)
                mediaArt.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, primaryCol, iosStyle = true))
            }
        }
    }

    private fun makePageHeader(title: String): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = title
                setTextColor(primaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val backPill = TextView(context).apply {
                text = "Controls"
                setTextColor(primaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                val g = IosGlassDrawable(cardFill, dpF(16f), 0.6f, tokens, density, isDark = isDark)
                background = g
                BentoMotion.attachIosPress(this, 1.05f, hapticsEnabled, onDownHaptic = null) { p ->
                    g.setPressedHighlight(p)
                }
                setOnClickListener {
                    if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    onRequestExitToFavorites()
                }
            }
            addView(backPill)
        }

    private fun buildMediaPage(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(26f), dp(10f), dp(34f), dp(28f))
        }
        root.addView(makePageHeader("Media"), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(16f)
        })

        val cardGlass = IosGlassDrawable(cardFill, dpF(36f), 0.6f, tokens, density, isDark = isDark)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = cardGlass
            setPadding(dp(20f), dp(22f), dp(20f), dp(20f))
            applyIosShadow(this, IosControlSpec.SHADOW_IDLE_ELEV_DP)
        }

        mediaArt.apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(badgeFill)
                cornerRadius = dpF(20f)
            }
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            setOnClickListener {
                if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                bridge.openMediaApp()
            }
        }
        card.addView(mediaArt, LinearLayout.LayoutParams(dp(168f), dp(168f)))

        mediaTitle.apply {
            text = "Not Playing"
            setTextColor(primaryCol)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            gravity = Gravity.CENTER
            setPadding(0, dp(15f), 0, 0)
        }
        card.addView(mediaTitle, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        mediaArtist.apply {
            text = ""
            setTextColor(secondaryCol)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(0, dp(2f), 0, 0)
        }
        card.addView(mediaArtist, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Interactive Liquid Glass scrubber (thickens on drag + seeks media)
        mediaScrubber = SubPageGlassBar(
            context = context,
            isDark = isDark,
            thinScrubber = true,
            hapticsEnabled = hapticsEnabled,
            onScrub = { frac, commit ->
                if (mediaDurationMs > 0L) {
                    val target = (mediaDurationMs * frac).toLong()
                    mediaElapsed.text = formatTime(target)
                    mediaRemaining.text = "-${formatTime((mediaDurationMs - target).coerceAtLeast(0L))}"
                    if (commit) {
                        bridge.seekMedia(target)
                        postDelayed({ applyMediaState(bridge.readMediaState()) }, 160L)
                    }
                }
            }
        )
        card.addView(mediaScrubber, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(22f)).apply {
            topMargin = dp(12f)
        })

        val timesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2f), 0, dp(8f))
        }
        mediaElapsed.apply {
            text = "0:00"
            setTextColor(secondaryCol)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
        }
        mediaRemaining.apply {
            text = "-0:00"
            setTextColor(secondaryCol)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            gravity = Gravity.END
        }
        timesRow.addView(mediaElapsed, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        timesRow.addView(mediaRemaining, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        card.addView(timesRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val transport = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun makeCtrl(icon: BentoIcon, onClick: () -> Unit): ImageView =
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageDrawable(BentoIconDrawable.forContext(context, icon, primaryCol, iosStyle = true))
                val p = dp(10f)
                setPadding(p, p, p, p)
                BentoMotion.attachIosPress(this, 1.15f, hapticsEnabled, onDownHaptic = null)
                setOnClickListener {
                    if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    onClick()
                }
            }
        val prevBtn = makeCtrl(BentoIcon.PREV) {
            bridge.mediaPrev()
            postDelayed({ applyMediaState(bridge.readMediaState()) }, 180L)
        }
        mediaPlayBtn.apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PLAY, primaryCol, iosStyle = true))
            val p = dp(8f)
            setPadding(p, p, p, p)
            BentoMotion.attachIosPress(this, 1.16f, hapticsEnabled, onDownHaptic = null)
            setOnClickListener {
                if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                bridge.mediaPlayPause()
                postDelayed({ applyMediaState(bridge.readMediaState()) }, 160L)
            }
        }
        val nextBtn = makeCtrl(BentoIcon.NEXT) {
            bridge.mediaNext()
            postDelayed({ applyMediaState(bridge.readMediaState()) }, 180L)
        }
        transport.addView(prevBtn, LinearLayout.LayoutParams(dp(50f), dp(50f)))
        transport.addView(mediaPlayBtn, LinearLayout.LayoutParams(dp(60f), dp(54f)).apply {
            marginStart = dp(18f); marginEnd = dp(18f)
        })
        transport.addView(nextBtn, LinearLayout.LayoutParams(dp(50f), dp(50f)))
        card.addView(transport)

        // Inline Liquid Glass Volume Slider
        val volRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        volRow.addView(
            ImageView(context).apply {
                setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.VOLUME_MUTE, secondaryCol, iosStyle = true))
            },
            LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(10f) }
        )
        mediaVolumeBar = SubPageGlassBar(
            context = context,
            isDark = isDark,
            thinScrubber = false,
            hapticsEnabled = hapticsEnabled,
            onScrub = { frac, _ -> bridge.setVolumeProgress(frac) }
        ).apply { setExternalProgress(bridge.getVolumeProgress()) }
        volRow.addView(mediaVolumeBar, LinearLayout.LayoutParams(0, dp(24f), 1f))
        volRow.addView(
            ImageView(context).apply {
                setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.VOLUME, secondaryCol, iosStyle = true))
            },
            LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginStart = dp(10f) }
        )
        card.addView(volRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12f)
        })

        root.addView(card, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val outGlass = IosGlassDrawable(cardFill, dpF(28f), 0.6f, tokens, density, isDark = isDark)
        val outRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = outGlass
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            applyIosShadow(this, IosControlSpec.SHADOW_IDLE_ELEV_DP)
            BentoMotion.attachIosPress(this, 1.035f, hapticsEnabled, onDownHaptic = null) { p ->
                outGlass.setPressedHighlight(p)
            }
            setOnClickListener {
                if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                bridge.openMediaOutput()
            }
            addView(
                ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, primaryCol, iosStyle = true))
                },
                LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(12f) }
            )
            addView(TextView(context).apply {
                text = "Media output"
                setTextColor(primaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
        }
        root.addView(outRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(56f)).apply { topMargin = dp(14f) })

        return ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(root)
        }
    }

    private fun buildConnectivityPage(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(26f), dp(10f), dp(34f), dp(28f))
        }
        root.addView(makePageHeader("Connectivity"), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14f)
        })

        val defs = listOf(
            Triple("airplane", "Airplane mode", BentoIcon.AIRPLANE),
            Triple("quickshare", "Quick Share", BentoIcon.QUICK_SHARE),
            Triple("wifi", "Wi-Fi", BentoIcon.WIFI),
            Triple("cell", "Mobile data", BentoIcon.CELL),
            Triple("bt", "Bluetooth", BentoIcon.BLUETOOTH),
            Triple("hotspot", "Hotspot", BentoIcon.HOTSPOT),
            Triple("saver", "Data saver", BentoIcon.DATA_SAVER),
            Triple("location", "Location", BentoIcon.LOCATION)
        )

        var idx = 0
        while (idx < defs.size) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until 2) {
                val item = defs.getOrNull(idx + c) ?: continue
                val cardGlass = IosGlassDrawable(cardFill, dpF(32f), 0.6f, tokens, density, isDark = isDark)
                val badgeGlass = IosGlassDrawable(badgeFill, dpF(21f), 0f, tokens, density, isDark = isDark)
                val iconDr = BentoIconDrawable.forContext(context, item.third, IosSemanticColors.inactiveIcon(isDark), iosStyle = true)
                val titleTv = TextView(context).apply {
                    text = item.second
                    setTextColor(primaryCol)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val subTv = TextView(context).apply {
                    text = "Off"
                    setTextColor(secondaryCol)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val badge = FrameLayout(context).apply {
                    background = badgeGlass
                    addView(ImageView(context).apply { setImageDrawable(iconDr) }, LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
                }
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = cardGlass
                    setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                    applyIosShadow(this, IosControlSpec.SHADOW_IDLE_ELEV_DP)
                    addView(badge, LinearLayout.LayoutParams(dp(42f), dp(42f)))
                    val txt = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(10f), 0, 0, 0)
                        addView(titleTv)
                        addView(subTv)
                    }
                    addView(txt, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    BentoMotion.attachIosPress(this, 1.04f, hapticsEnabled, onDownHaptic = null) { p ->
                        cardGlass.setPressedHighlight(p)
                    }
                    setOnClickListener {
                        if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                        bridge.toggleTileDirect(item.first)
                        post { refreshConnectivity() }
                        postDelayed({ refreshConnectivity() }, 200L)
                        postDelayed({ refreshConnectivity() }, 520L)
                    }
                    setOnLongClickListener {
                        if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                        bridge.openTileDialog(item.first)
                        true
                    }
                }
                connRefs.add(ConnCardRef(item.first, item.second, cardGlass, badgeGlass, iconDr, titleTv, subTv))
                row.addView(cell, LinearLayout.LayoutParams(0, dp(68f), 1f).apply {
                    if (c == 0) marginEnd = dp(6f) else marginStart = dp(6f)
                })
            }
            root.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) topMargin = dp(12f)
            })
            idx += 2
        }

        return ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(root)
        }
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%d:%02d", totalSec / 60L, totalSec % 60L)
    }

    private class SubPageGlassBar(
        context: Context,
        private val isDark: Boolean,
        private val thinScrubber: Boolean,
        private val hapticsEnabled: () -> Boolean,
        private val onScrub: (Float, Boolean) -> Unit
    ) : View(context) {
        private val d = context.resources.displayMetrics.density
        private var progress = 0f
        var isDragging = false
            private set
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val clipPath = Path()
        private var lastStep = -1

        fun setExternalProgress(p: Float) {
            progress = p.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val barH = ((if (thinScrubber) 5.5f else 7.5f) + (if (isDragging) 3.5f else 0f)) * d
            val top = (h - barH) * 0.5f
            val r = barH * 0.5f
            rect.set(0f, top, w, top + barH)
            clipPath.reset()
            clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            trackPaint.color = if (isDark) Color.argb(56, 255, 255, 255) else Color.argb(42, 28, 28, 30)
            fillPaint.color = if (isDark) Color.argb(238, 255, 255, 255) else IosSemanticColors.darkInk()
            canvas.drawRect(rect, trackPaint)
            val fillR = w * progress
            if (fillR > 0f) canvas.drawRect(0f, top, fillR, top + barH, fillPaint)
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val next = (event.x / width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    progress = next
                    onScrub(next, false)
                    if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val next = (event.x / width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    progress = next
                    onScrub(next, false)
                    val step = (next * 14f).roundToInt()
                    if (hapticsEnabled() && step != lastStep) {
                        lastStep = step
                        if (step == 0 || step == 14) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.rigid)
                        else BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    lastStep = -1
                    onScrub(progress, true)
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
