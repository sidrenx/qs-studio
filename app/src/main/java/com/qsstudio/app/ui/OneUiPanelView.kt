package com.qsstudio.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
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
 * Samsung One UI 7 / 8.5 Modular Quick Panel:
 * - Borderless velvety frosted cards, full stadium pills, dynamic ShadeHeader clearance
 * - 5-card architecture: Connectivity, 4x3 Quick Toggles (paged), Media Player, Dual Sliders, Utility Pills
 * - Flicker-free 3-tab Edit Mode (Cards | Toggles | 1-Swipe) with pinned Action Bar,
 *   pre-draw scroll lock, smooth drag-and-drop reflow, 4-way movement, and 2-tap safe Reset.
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
        val DEFAULT_COMPACT_TOGGLES = listOf("sound", "cell", "flashlight", "location")
    }

    private val density = context.resources.displayMetrics.density
    private var scaleFactor = 1f
    private fun sdp(v: Float): Int = (v * density * scaleFactor).roundToInt()
    private fun sdpF(v: Float): Float = v * density * scaleFactor

    var isEditing: Boolean = false
        private set
    var onEditModeChanged: ((Boolean) -> Unit)? = null

    // ---- Edit State ----
    private var editTab = 0 // 0 = Cards, 1 = Toggles, 2 = 1-Swipe Compact
    private var editFilter = 0 // 0 = All, 1 = System, 2 = Custom
    private val editCardOrder = mutableListOf<String>()
    private val editHiddenCards = mutableSetOf<String>()
    private val editToggles = mutableListOf<String>()
    private val editCompactToggles = mutableListOf<String>()
    private var selectedToggleIdx = -1
    private var selectedCompactIdx = -1
    private var resetConfirmArmed = false
    private var editStatusToast: String? = null

    private val clearResetConfirmRunnable = Runnable {
        if (resetConfirmArmed) {
            resetConfirmArmed = false
            refreshEditChrome()
        }
    }
    private val clearStatusToastRunnable = Runnable {
        if (editStatusToast != null) {
            editStatusToast = null
            refreshEditActionSlot()
        }
    }

    // ---- Drag-to-Reorder State (for Toggles & Compact tabs) ----
    private data class DragTarget(val index: Int, val spec: String, val key: String, val view: View)
    private val dragTargets = mutableListOf<DragTarget>()
    private val editTouchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var dragCandidate: DragTarget? = null
    private var dragActive = false
    private var dragIndex = -1
    private var dragDownRawX = 0f
    private var dragDownRawY = 0f
    private var dragLastRawX = 0f
    private var dragLastRawY = 0f
    private var dragGrabOffX = 0f
    private var dragGrabOffY = 0f
    private var lastSwapMs = 0L
    private var lastAutoScrollMs = 0L
    private var ghostView: ImageView? = null
    private var ghostBmp: Bitmap? = null
    private var settlingGhostView: ImageView? = null
    private var settlingGhostBmp: Bitmap? = null
    private val tmpLoc = IntArray(2)
    private val selfLoc = IntArray(2)

    private val dragLongRunnable = Runnable {
        val cand = dragCandidate ?: return@Runnable
        if (!isEditing || dragActive || editTab == 0) return@Runnable
        startTileDrag(cand)
    }

    private var clockTv: TextView? = null
    private var dateTv: TextView? = null
    private var togglesPager: QsHorizontalPager? = null
    private val toggleDotViews = mutableListOf<View>()

    private fun makeOneUiCardBg(fill: Int, radiusPx: Float, dark: Boolean): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx
            setStroke((0.85f * density).roundToInt().coerceAtLeast(1), OneUiSemanticColors.cardStroke(dark, config.oneUiSurfaceMode))
        }

    private fun oneUiCardRadiusPx(): Float = sdpF(config.oneUiCardRadius.coerceIn(18, 36).toFloat())

    private fun blendColor(base: Int, tint: Int, ratio: Float): Int {
        val r = (Color.red(base) * (1f - ratio) + Color.red(tint) * ratio).roundToInt().coerceIn(0, 255)
        val g = (Color.green(base) * (1f - ratio) + Color.green(tint) * ratio).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(base) * (1f - ratio) + Color.blue(tint) * ratio).roundToInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(base), r, g, b)
    }

    private data class ConnPillHolder(
        val spec: String,
        val cardBg: GradientDrawable,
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

    private data class ToggleHolder(
        val spec: String,
        val standalone: Boolean = false,
        val circleView: View,
        val circleBg: GradientDrawable,
        val iconView: ImageView,
        val iconDr: BentoIconDrawable,
        val labelTv: TextView,
        val nativeIcon: android.graphics.drawable.Drawable?,
        var curBgColor: Int = Color.TRANSPARENT,
        var bgAnim: ValueAnimator? = null,
        var initialized: Boolean = false,
        var lastRingerMode: Int = -1
    )

    private data class ActionPillHolder(
        val spec: String,
        val fallbackTitle: String,
        val defaultSubtitle: String,
        val cardBg: GradientDrawable?,
        val badgeView: View,
        val badgeBg: GradientDrawable,
        val iconView: ImageView,
        val iconDr: BentoIconDrawable,
        val titleTv: TextView,
        val subTv: TextView?,
        var curBgColor: Int = Color.TRANSPARENT,
        var bgAnim: ValueAnimator? = null,
        var initialized: Boolean = false,
        var lastRingerMode: Int = -1
    )

    private val connHolders = mutableListOf<ConnPillHolder>()
    private val toggleHolders = mutableListOf<ToggleHolder>()
    private val actionPillHolders = mutableListOf<ActionPillHolder>()

    // Media card refs
    private var mediaCardBg: GradientDrawable? = null
    private var mediaArtView: ImageView? = null
    private var mediaTitleTv: TextView? = null
    private var mediaArtistTv: TextView? = null
    private var mediaPlayIcon: ImageView? = null
    private var mediaScrubber: OneUiThinScrubber? = null
    private var mediaWaveformBar: OneUiWaveformBar? = null
    private var mediaSquareArtView: ImageView? = null
    private var mediaElapsedTv: TextView? = null
    private var mediaTotalTv: TextView? = null
    private var mediaDurationMs: Long = 0L
    private var lastMediaArtGen: Int = 0
    private var lastMediaPlaying: Boolean? = null
    private val normalCardViews = mutableListOf<View>()
    private val cardRowTargets = mutableMapOf<String, View>()
    private var lastExpansionProgress = 1f

    // Sliders card refs
    private var brightSlider: VerticalSliderView? = null
    private var volSlider: VerticalSliderView? = null
    private var autoBtnBg: GradientDrawable? = null
    private var autoIconDr: BentoIconDrawable? = null

    private val scrollView = object : ScrollView(context) {
        private var startY = 0f
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = ev.y
                    if (isEditing || brightSlider?.isUserDragging == true || volSlider?.isUserDragging == true || (mediaScrubber?.isDragging == true || mediaWaveformBar?.isDragging == true)) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isEditing || brightSlider?.isUserDragging == true || volSlider?.isUserDragging == true || (mediaScrubber?.isDragging == true || mediaWaveformBar?.isDragging == true)) {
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
        clipChildren = false
        clipToPadding = false
    }

    private val outerCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    private val headerSlot = FrameLayout(context)
    private val editActionSlot = FrameLayout(context).apply {
        visibility = View.GONE
    }
    private val bodyCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    private var lastBuiltW = -1
    private var lastOrient = -1
    private var lastNight = -1
    private var externalTopClearancePx = -1

    init {
        clipChildren = false
        clipToPadding = false
        scrollView.addView(bodyCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerCol.addView(headerSlot, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerCol.addView(editActionSlot, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerCol.addView(scrollView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(outerCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun horizontalInsets(): Pair<Int, Int> = runCatching {
        val wi = rootWindowInsets ?: return@runCatching 0 to 0
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val typeMask = if (isLand) {
            android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
        } else {
            android.view.WindowInsets.Type.navigationBars()
        }
        val ins = wi.getInsets(typeMask)
        ins.left to ins.right
    }.getOrDefault(0 to 0)

    private fun computeSafeHorizontalPads(totalWidthPx: Int, isLand: Boolean, isSplitLand: Boolean): Pair<Int, Int> {
        val (iL, iR) = horizontalInsets()
        val selfLeft = if (isAttachedToWindow) {
            getLocationOnScreen(selfLoc)
            selfLoc[0].coerceAtLeast(0)
        } else 0
        if (isSplitLand) {
            val dmW = resources.displayMetrics.widthPixels
            val realScreenHalf = (dmW + iL + iR) / 2
            val padL = maxOf((12f * density).roundToInt(), (iL - selfLeft).coerceAtLeast(0) + (8f * density).roundToInt())
            // Keep Column 4 tiles (Location, Night light, Screen record) strictly left of PixelOS NSSL touch zone!
            val rightOverflow = (selfLeft + totalWidthPx) - (realScreenHalf - (18f * density).roundToInt())
            val padR = maxOf((28f * density).roundToInt(), rightOverflow.coerceAtLeast(0))
            return padL to padR
        }
        if (isLand) {
            val padL = maxOf((16f * density).roundToInt(), (iL - selfLeft).coerceAtLeast(0) + (10f * density).roundToInt())
            val padR = maxOf((16f * density).roundToInt(), iR + (10f * density).roundToInt())
            return padL to padR
        }
        val base = (16f * density).roundToInt()
        return (base + iL) to (base + iR)
    }

    fun setTopClearancePx(topPx: Int) {
        if (topPx <= 0 || topPx == externalTopClearancePx) return
        externalTopClearancePx = topPx
        if (outerCol.paddingTop != topPx) {
            outerCol.setPadding(0, topPx, 0, 0)
        }
    }

    fun syncLandscapeBounds(topPx: Int) {
        if (topPx > 0) setTopClearancePx(topPx)
        val w = if (width > 0) width else lastBuiltW
        if (w <= 0) return
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val isSplitLand = isLand && config.landscapeSplitShade
        val (padL, padR) = computeSafeHorizontalPads(w, isLand, isSplitLand)
        if (headerSlot.paddingLeft != padL || headerSlot.paddingRight != padR ||
            bodyCol.paddingLeft != padL || bodyCol.paddingRight != padR
        ) {
            headerSlot.setPadding(padL, headerSlot.paddingTop, padR, headerSlot.paddingBottom)
            editActionSlot.setPadding(padL, editActionSlot.paddingTop, padR, editActionSlot.paddingBottom)
            bodyCol.setPadding(padL, bodyCol.paddingTop, padR, bodyCol.paddingBottom)
        }
    }

    /** Finger-locked staggered depth cascade across the 5 modular One UI cards. */
    fun setExpansionProgress(progress: Float) {
        setElasticExpansion(progress, velocityPerSec = 0f, elasticOvershoot = 0f, isClosing = false)
    }

    /**
     * Weighted One UI 8.5 card-by-card elastic accordion:
     * - Opening: cards unfold smoothly from top with feathered alpha + micro-scale + velocity breathing
     * - Closing: lower cards compress upward slightly faster for a crisp, weightless dismiss
     * - Rubber-band settle: stretches inter-card vertical spacing softly and springs back to rest
     */
    fun setElasticExpansion(
        progress: Float,
        velocityPerSec: Float,
        elasticOvershoot: Float,
        isClosing: Boolean
    ) {
        val p = progress.coerceIn(0f, 1f)
        lastExpansionProgress = p
        if (isEditing || normalCardViews.isEmpty()) return

        val oversh = elasticOvershoot.coerceIn(-0.18f, 0.25f)
        if (p >= 0.999f && abs(oversh) < 0.0015f) {
            if (headerSlot.translationY != 0f) headerSlot.translationY = 0f
            if (headerSlot.alpha != 1f) headerSlot.alpha = 1f
            normalCardViews.forEach { card ->
                if (card.translationY != 0f) card.translationY = 0f
                if (card.scaleX != 1f) card.scaleX = 1f
                if (card.scaleY != 1f) card.scaleY = 1f
                if (card.alpha != 1f) card.alpha = 1f
            }
            return
        }

        val inv = 1f - p
        val velBoost = (abs(velocityPerSec) / 3.5f).coerceIn(0f, 1f)
        val count = normalCardViews.size
        val maxIdx = (count - 1).coerceAtLeast(1).toFloat()

        // Header glides lightly with zero overshoot
        headerSlot.translationY = -inv * sdpF(if (isClosing) 14f else 10f)
        headerSlot.alpha = ((p - 0.02f) / 0.36f).coerceIn(0f, 1f)

        normalCardViews.forEachIndexed { idx, card ->
            val depth = idx / maxIdx // 0.0 (top card) -> 1.0 (bottom card)
            val stagger = if (isClosing) (1f - depth) * 0.07f else depth * 0.14f
            val local = ((p - stagger) / (1f - stagger).coerceAtLeast(0.25f)).coerceIn(0f, 1f)
            val localInv = 1f - local

            // Calm weighted One UI accordion lag + gentle velocity breathing + rubber-band stretch
            val lagDp = if (isClosing) {
                10f + depth * 22f
            } else {
                8f + depth * (20f + 10f * velBoost)
            }
            val stretchDp = oversh * (6f + depth * 26f)
            card.translationY = (-localInv * sdpF(lagDp)) + sdpF(stretchDp)

            val scaleDrop = (0.018f + depth * 0.026f) * localInv
            val sc = (1f - scaleDrop).coerceIn(0.92f, 1.0f)
            if (card.width > 0) card.pivotX = card.width * 0.5f
            card.pivotY = 0f
            card.scaleX = sc
            card.scaleY = sc

            val cardAlpha = if (isClosing) {
                (local * 1.15f).coerceIn(0f, 1f)
            } else {
                ((local - 0.02f) / 0.62f).coerceIn(0f, 1f)
            }
            card.alpha = cardAlpha
        }
    }

    private fun showEditStatus(msg: String) {
        removeCallbacks(clearStatusToastRunnable)
        editStatusToast = msg
        refreshEditActionSlot()
        postDelayed(clearStatusToastRunnable, 1600L)
    }

    // -------------------------------------------------------------------------
    // DRAG-TO-REORDER ENGINE WITH ZERO-FLASH REFLOW & MAGNETIC DROP SETTLE
    // -------------------------------------------------------------------------
    private fun activeDragList(): MutableList<String> =
        if (editTab == 2) editCompactToggles else editToggles

    private fun isRawInView(v: View, rawX: Float, rawY: Float): Boolean {
        if (v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) return false
        v.getLocationOnScreen(tmpLoc)
        return rawX >= tmpLoc[0] && rawX <= tmpLoc[0] + v.width &&
            rawY >= tmpLoc[1] && rawY <= tmpLoc[1] + v.height
    }

    private fun captureDragPositions(): Map<String, IntArray> {
        val out = HashMap<String, IntArray>(dragTargets.size)
        dragTargets.forEach { t ->
            if (t.view.width > 0 && t.view.height > 0) {
                t.view.getLocationOnScreen(tmpLoc)
                out[t.key] = intArrayOf(tmpLoc[0], tmpLoc[1])
            }
        }
        return out
    }

    private fun clearGhost() {
        ghostView?.let { gv ->
            gv.animate().cancel()
            gv.setImageDrawable(null)
            removeView(gv)
        }
        ghostView = null
        ghostBmp?.let { if (!it.isRecycled) it.recycle() }
        ghostBmp = null
        settlingGhostView?.let { sv ->
            sv.animate().cancel()
            sv.setImageDrawable(null)
            removeView(sv)
        }
        settlingGhostView = null
        settlingGhostBmp?.let { if (!it.isRecycled) it.recycle() }
        settlingGhostBmp = null
    }

    private fun positionGhost(rawX: Float, rawY: Float) {
        val g = ghostView ?: return
        getLocationOnScreen(selfLoc)
        g.translationX = rawX - selfLoc[0] - dragGrabOffX
        g.translationY = rawY - selfLoc[1] - dragGrabOffY
    }

    private fun startTileDrag(target: DragTarget) {
        val list = activeDragList()
        if (target.index !in list.indices) return
        dragActive = true
        dragIndex = target.index
        if (editTab == 2) selectedCompactIdx = target.index else selectedToggleIdx = target.index
        lastSwapMs = 0L

        if (config.sliderHaptics) {
            val h = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.LONG_PRESS
            runCatching { performHapticFeedback(h) }
        }
        parent?.requestDisallowInterceptTouchEvent(true)

        val now = SystemClock.uptimeMillis()
        val cancelEv = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        runCatching { super.dispatchTouchEvent(cancelEv) }
        cancelEv.recycle()

        target.view.getLocationOnScreen(tmpLoc)
        getLocationOnScreen(selfLoc)
        dragGrabOffX = (dragDownRawX - tmpLoc[0]).coerceIn(0f, target.view.width.toFloat().coerceAtLeast(1f))
        dragGrabOffY = (dragDownRawY - tmpLoc[1]).coerceIn(0f, target.view.height.toFloat().coerceAtLeast(1f))

        clearGhost()
        val bmp = runCatching {
            val vw = target.view.width.coerceAtLeast(1)
            val vh = target.view.height.coerceAtLeast(1)
            Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888).also { b ->
                target.view.draw(Canvas(b))
            }
        }.getOrNull()
        ghostBmp = bmp
        if (bmp != null) {
            val iv = ImageView(context).apply {
                setImageBitmap(bmp)
                alpha = 0.96f
                elevation = sdpF(16f)
                isClickable = false
                isFocusable = false
            }
            addView(iv, LayoutParams(bmp.width, bmp.height, Gravity.TOP or Gravity.START))
            ghostView = iv
            positionGhost(dragLastRawX, dragLastRawY)
            iv.animate().scaleX(1.08f).scaleY(1.08f).setDuration(140L).setInterpolator(BentoMotion.emphasizedDecel).start()
        }
        target.view.alpha = 0.20f
        refreshEditActionSlot()
    }

    private fun handleDragMove(rawX: Float, rawY: Float) {
        positionGhost(rawX, rawY)
        val now = SystemClock.uptimeMillis()
        if (now - lastAutoScrollMs > 36L) {
            scrollView.getLocationOnScreen(tmpLoc)
            val edge = sdpF(52f)
            if (rawY < tmpLoc[1] + edge && scrollView.canScrollVertically(-1)) {
                scrollView.smoothScrollBy(0, -sdp(14f))
                lastAutoScrollMs = now
            } else if (rawY > tmpLoc[1] + scrollView.height - edge && scrollView.canScrollVertically(1)) {
                scrollView.smoothScrollBy(0, sdp(14f))
                lastAutoScrollMs = now
            }
        }
        if (now - lastSwapMs < 130L) return
        val hit = dragTargets.firstOrNull { it.index != dragIndex && isRawInView(it.view, rawX, rawY) } ?: return
        val list = activeDragList()
        if (dragIndex !in list.indices || hit.index !in list.indices) return
        val oldPositions = captureDragPositions()
        val moved = list.removeAt(dragIndex)
        list.add(hit.index, moved)
        dragIndex = hit.index
        if (editTab == 2) selectedCompactIdx = hit.index else selectedToggleIdx = hit.index
        lastSwapMs = now
        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
        refreshEditBodyOnly(oldPositions = oldPositions, skipDragIdx = dragIndex)
        refreshEditActionSlot()
    }

    private fun endTileDrag(cancelled: Boolean) {
        removeCallbacks(dragLongRunnable)
        dragCandidate = null
        if (!dragActive) return
        dragActive = false
        val droppedIdx = dragIndex
        dragIndex = -1
        if (!cancelled && config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)

        val settleView = if (!cancelled) dragTargets.firstOrNull { it.index == droppedIdx }?.view else null
        val curGhost = ghostView
        val curBmp = ghostBmp
        if (!cancelled) {
            if (editTab == 2 && droppedIdx in editCompactToggles.indices) selectedCompactIdx = droppedIdx
            else if (editTab == 1 && droppedIdx in editToggles.indices) selectedToggleIdx = droppedIdx
        }

        if (curGhost != null && settleView != null && !cancelled && settleView.width > 0) {
            settleView.getLocationOnScreen(tmpLoc)
            getLocationOnScreen(selfLoc)
            val destX = (tmpLoc[0] - selfLoc[0]).toFloat()
            val destY = (tmpLoc[1] - selfLoc[1]).toFloat()
            ghostView = null
            ghostBmp = null
            settlingGhostView = curGhost
            settlingGhostBmp = curBmp
            curGhost.animate().cancel()
            curGhost.animate()
                .translationX(destX)
                .translationY(destY)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(190L)
                .setInterpolator(BentoMotion.emphasizedDecel)
                .withEndAction {
                    if (settlingGhostView === curGhost) {
                        settlingGhostView = null
                        settlingGhostBmp = null
                    }
                    curGhost.setImageDrawable(null)
                    removeView(curGhost)
                    curBmp?.let { if (!it.isRecycled) it.recycle() }
                    dragTargets.forEach { if (it.view.alpha < 1f) it.view.alpha = 1f }
                    if (isEditing && !dragActive) {
                        refreshEditBodyOnly()
                        refreshEditActionSlot()
                    }
                }
                .start()
        } else {
            clearGhost()
            dragTargets.forEach { if (it.view.alpha < 1f) it.view.alpha = 1f }
            refreshEditBodyOnly()
            refreshEditActionSlot()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isEditing) {
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!isEditing) return super.dispatchTouchEvent(ev)
        parent?.requestDisallowInterceptTouchEvent(true)
        if (editTab == 1 || editTab == 2) {
            val rawX = ev.rawX
            val rawY = ev.rawY
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragDownRawX = rawX
                    dragDownRawY = rawY
                    dragLastRawX = rawX
                    dragLastRawY = rawY
                    removeCallbacks(dragLongRunnable)
                    dragCandidate = null
                    // Ignore chrome taps so header/action buttons stay 100% crisp
                    if (!isRawInView(headerSlot, rawX, rawY) && !isRawInView(editActionSlot, rawX, rawY)) {
                        val hit = dragTargets.firstOrNull { isRawInView(it.view, rawX, rawY) }
                        if (hit != null) {
                            dragCandidate = hit
                            postDelayed(dragLongRunnable, 290L)
                        }
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    dragLastRawX = rawX
                    dragLastRawY = rawY
                    if (dragActive) {
                        handleDragMove(rawX, rawY)
                        return true
                    }
                    if (dragCandidate != null) {
                        if (abs(rawX - dragDownRawX) > editTouchSlop * 0.9f ||
                            abs(rawY - dragDownRawY) > editTouchSlop * 0.9f
                        ) {
                            removeCallbacks(dragLongRunnable)
                            dragCandidate = null
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(dragLongRunnable)
                    if (dragActive) {
                        endTileDrag(cancelled = false)
                        return true
                    }
                    dragCandidate = null
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(dragLongRunnable)
                    if (dragActive) {
                        endTileDrag(cancelled = true)
                        return true
                    }
                    dragCandidate = null
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun cancelTileAnimators() {
        connHolders.forEach { it.bgAnim?.cancel(); it.bgAnim = null }
        toggleHolders.forEach { it.bgAnim?.cancel(); it.bgAnim = null }
        actionPillHolders.forEach { it.bgAnim?.cancel(); it.bgAnim = null }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(dragLongRunnable)
        removeCallbacks(clearResetConfirmRunnable)
        removeCallbacks(clearStatusToastRunnable)
        cancelTileAnimators()
        clearGhost()
        super.onDetachedFromWindow()
    }

    fun updateConfig(newCfg: QsConfig, force: Boolean = false, skipRebuild: Boolean = false) {
        if (isEditing && !force) return
        config = newCfg
        if (skipRebuild) return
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

    fun enterEditMode(initialTab: Int = 0) {
        if (bridge.isDeviceLocked()) {
            bridge.runAfterUnlock("edit Quick Panel") { enterEditMode(initialTab) }
            return
        }
        if (isEditing) return
        val (visibleCards, toggles) = resolveCardsAndToggles()
        editCardOrder.clear()
        editCardOrder.addAll(visibleCards)
        ALL_CARDS.forEach { if (it !in editCardOrder) editCardOrder.add(it) }
        editHiddenCards.clear()
        ALL_CARDS.forEach { if (it !in visibleCards) editHiddenCards.add(it) }

        editToggles.clear()
        editToggles.addAll(toggles)

        editCompactToggles.clear()
        editCompactToggles.addAll(resolveCompactToggles())

        editTab = initialTab.coerceIn(0, 2)
        editFilter = 0
        selectedToggleIdx = -1
        selectedCompactIdx = -1
        resetConfirmArmed = false
        editStatusToast = null
        isEditing = true
        onEditModeChanged?.invoke(true)
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) {
            rebuild(w)
            scrollView.scrollTo(0, 0)
            bodyCol.animate().cancel()
            bodyCol.alpha = 0f
            bodyCol.translationY = sdpF(14f)
            bodyCol.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(BentoMotion.emphasizedDecel)
                .start()
            editActionSlot.animate().cancel()
            editActionSlot.alpha = 0f
            editActionSlot.animate().alpha(1f).setDuration(180L).start()
        }
    }

    fun exitEditMode(save: Boolean) {
        if (!isEditing) return
        removeCallbacks(dragLongRunnable)
        removeCallbacks(clearResetConfirmRunnable)
        removeCallbacks(clearStatusToastRunnable)
        dragCandidate = null
        dragActive = false
        dragIndex = -1
        resetConfirmArmed = false
        editStatusToast = null
        clearGhost()
        if (save) {
            val activeCards = editCardOrder.filterNot { it in editHiddenCards }
                .ifEmpty { listOf(CARD_TOGGLES) }
            val fullItems = mutableListOf<BentoItem>()
            activeCards.forEach { cardId ->
                val rs = when (cardId) {
                    CARD_TOGGLES -> 3
                    CARD_SLIDERS -> 2
                    else -> 1
                }
                fullItems.add(BentoItem(cardId, 4, rs))
            }
            val finalToggles = editToggles.ifEmpty { DEFAULT_TOGGLES }
            finalToggles.forEach { spec -> fullItems.add(BentoItem(spec, 1, 1)) }

            val compactCap = config.oneUiCompactToggleCount.coerceIn(4, 6)
            val finalCompact = editCompactToggles.take(compactCap).ifEmpty { DEFAULT_COMPACT_TOGGLES }
            val qqsItems = listOf(BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1)) +
                finalCompact.map { BentoItem(it, 1, 1) } +
                listOf(BentoItem(BentoItem.ID_BRIGHTNESS, 4, 1))

            val nextCfg = config.copy(
                qsLayoutJson = BentoItem.encodeList(fullItems),
                qqsLayoutJson = BentoItem.encodeList(qqsItems)
            )
            config = nextCfg
            onSaveConfig(nextCfg, false)
        }
        isEditing = false
        selectedToggleIdx = -1
        selectedCompactIdx = -1
        editActionSlot.visibility = View.GONE
        editActionSlot.removeAllViews()
        onEditModeChanged?.invoke(false)
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) {
            rebuild(w)
            setExpansionProgress(1f)
            refreshMedia()
            bodyCol.animate().cancel()
            bodyCol.alpha = 0.25f
            bodyCol.scaleX = 0.97f
            bodyCol.scaleY = 0.97f
            bodyCol.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(230L)
                .setInterpolator(BentoMotion.emphasizedDecel)
                .start()
        }
    }

    private fun resolveCardsAndToggles(): Pair<List<String>, List<String>> {
        val decoded = BentoItem.decodeList(config.qsLayoutJson)
        val explicitCards = decoded.map { it.id }.filter { it.startsWith("oneui:") }.distinct()
        val cards = if (explicitCards.isNotEmpty()) explicitCards else ALL_CARDS

        val explicitToggles = decoded
            .filter { item ->
                val k = BentoItem.canonicalKey(item.id)
                !item.id.startsWith("oneui:") && !item.isWidget && k != "wifi" && k != "bt"
            }
            .map { it.id }
            .distinctBy { BentoItem.canonicalKey(it) }
        val toggles = if (explicitToggles.isNotEmpty()) explicitToggles else DEFAULT_TOGGLES
        return cards to toggles
    }

    private fun resolveCompactToggles(): List<String> {
        val qqsCustom = config.resolvedQqsLayout()
            .filter { item ->
                val k = BentoItem.canonicalKey(item.id)
                !item.isWidget && k != "wifi" && k != "bt"
            }
            .map { it.id }
        val cap = config.oneUiCompactToggleCount.coerceIn(4, 6)
        return (qqsCustom + listOf("sound", "cell", "flashlight", "location", "rotation", "dark"))
            .distinctBy { BentoItem.canonicalKey(it) }
            .take(cap)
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

        cancelTileAnimators()
        headerSlot.removeAllViews()
        editActionSlot.removeAllViews()
        bodyCol.removeAllViews()
        connHolders.clear()
        toggleHolders.clear()
        actionPillHolders.clear()
        toggleDotViews.clear()
        dragTargets.clear()
        normalCardViews.clear()
        cardRowTargets.clear()
        togglesPager = null
        mediaCardBg = null
        mediaArtView = null
        mediaTitleTv = null
        mediaArtistTv = null
        mediaPlayIcon = null
        mediaScrubber = null
        mediaWaveformBar = null
        mediaSquareArtView = null
        mediaElapsedTv = null
        mediaTotalTv = null
        brightSlider = null
        volSlider = null
        lastMediaArtGen = 0
        lastMediaPlaying = null
        clearGhost()

        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        val tokens = ThemePresets.OneUi85

        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val isSplitLand = isLand && config.landscapeSplitShade
        val dm = resources.displayMetrics
        val (padL, padR) = computeSafeHorizontalPads(totalWidthPx, isLand, isSplitLand)
        val usableWidthDp = ((totalWidthPx - padL - padR).coerceAtLeast((220f * density).roundToInt())) / density
        scaleFactor = when {
            isSplitLand -> (usableWidthDp / 390f).coerceIn(0.76f, 0.94f)
            isLand -> (minOf(dm.widthPixels, dm.heightPixels) / density / 390f).coerceIn(0.78f, 0.96f)
            else -> (totalWidthPx / density / 390f).coerceIn(0.80f, 1.24f)
        }

        val insetTop = runCatching {
            rootWindowInsets?.getInsets(
                android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()
            )?.top ?: 0
        }.getOrDefault(0)
        val insetBot = runCatching {
            rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
        }.getOrDefault(0)

        val fallbackTop = if (isSplitLand) sdp(8f) else maxOf(sdp(if (isLand) 12f else 104f), insetTop + sdp(56f))
        val padTop = if (externalTopClearancePx > 0) externalTopClearancePx else fallbackTop
        val padBot = maxOf(sdp(if (isLand) 16f else 28f), insetBot + sdp(16f))
        val cardGap = sdp(if (isLand) 10f else 12f)

        outerCol.setPadding(0, padTop, 0, 0)
        headerSlot.setPadding(padL, 0, padR, sdp(if (isEditing) 8f else if (isLand) 6f else 10f))
        editActionSlot.setPadding(padL, 0, padR, sdp(8f))
        bodyCol.setPadding(padL, 0, padR, padBot)

        if (isEditing) {
            editActionSlot.visibility = View.VISIBLE
            refreshEditChrome()
            refreshEditActionSlot()
            refreshEditBodyOnly()
            return
        }

        editActionSlot.visibility = View.GONE

        // ---- NORMAL VIEW ----
        headerSlot.addView(buildNormalHeader(dark), LayoutParams(LayoutParams.MATCH_PARENT, sdp(38f)))

        val (cards, toggles) = resolveCardsAndToggles()
        val cardViews: List<View> = when (config.oneUiLayoutStyle) {
            1 -> buildOneUi90Cards(toggles, dark, accent, tokens)
            2 -> buildOneUi95Cards(toggles, dark, accent, tokens)
            else -> cards.mapNotNull { cardId ->
                when (cardId) {
                    CARD_CONNECTIVITY -> buildConnectivityCard(dark, accent, tokens)
                    CARD_TOGGLES -> buildTogglesCard(toggles, dark, accent, tokens)
                    CARD_MEDIA -> buildMediaCard(dark, accent, tokens)
                    CARD_SLIDERS -> buildSlidersCard(dark, accent, tokens)
                    CARD_UTILITY -> buildUtilityCard(dark, accent, tokens)
                    else -> null
                }
            }
        }

        normalCardViews.addAll(cardViews)
        if (isLand && !isSplitLand && cardViews.size >= 2) {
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

        setExpansionProgress(1f)
        refreshAllStates()
    }

    // =========================================================================
    // FLICKER-FREE EDIT MODE (PINNED CHROME + PINNED ACTION BAR + PRE-DRAW SCROLL LOCK)
    // =========================================================================
    private fun refreshEditChrome() {
        if (!isEditing) return
        val pal = config.resolvePalette(context)
        headerSlot.removeAllViews()
        headerSlot.addView(buildEditHeaderAndTabs(pal.isDark, pal.accent), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun refreshEditActionSlot() {
        if (!isEditing) return
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        val primary = OneUiSemanticColors.primaryText(dark)
        val secondary = OneUiSemanticColors.secondaryText(dark)

        editActionSlot.removeAllViews()
        val barH = sdp(46f)

        // 1) Transient toast confirmation (e.g., "Added Hotspot · 13 toggles")
        val toastMsg = editStatusToast
        if (toastMsg != null) {
            val pill = TextView(context).apply {
                text = toastMsg
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                background = GradientDrawable().apply {
                    setColor(QsConfig.applyAlpha(accent, 220))
                    cornerRadius = sdpF(18f)
                }
            }
            editActionSlot.addView(pill, LayoutParams(LayoutParams.MATCH_PARENT, barH))
            return
        }

        // 2) Selected toggle / compact slot 4-way or 2-way pinned control bar
        if (editTab == 1 && selectedToggleIdx in editToggles.indices) {
            val spec = editToggles[selectedToggleIdx]
            val bar = buildPinnedMoveBar(
                label = "${friendlyToggleName(spec)} · #${selectedToggleIdx + 1}",
                canLeft = selectedToggleIdx > 0,
                canRight = selectedToggleIdx < editToggles.lastIndex,
                canUp = selectedToggleIdx >= 4,
                canDown = selectedToggleIdx + 4 < editToggles.size,
                showVertical = true,
                canRemove = editToggles.size > 1,
                dark = dark,
                accent = accent,
                onMove = { delta ->
                    val target = (selectedToggleIdx + delta).coerceIn(0, editToggles.lastIndex)
                    if (target != selectedToggleIdx) {
                        val oldPos = captureDragPositions()
                        val moved = editToggles.removeAt(selectedToggleIdx)
                        editToggles.add(target, moved)
                        selectedToggleIdx = target
                        refreshEditBodyOnly(oldPositions = oldPos)
                        refreshEditActionSlot()
                    }
                },
                onRemove = {
                    val oldPos = captureDragPositions()
                    val removedName = friendlyToggleName(editToggles.removeAt(selectedToggleIdx))
                    selectedToggleIdx = -1
                    refreshEditChrome()
                    refreshEditBodyOnly(oldPositions = oldPos)
                    showEditStatus("Removed $removedName")
                }
            )
            editActionSlot.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, barH))
            return
        }

        if (editTab == 2 && selectedCompactIdx in editCompactToggles.indices) {
            val spec = editCompactToggles[selectedCompactIdx]
            val bar = buildPinnedMoveBar(
                label = "Slot #${selectedCompactIdx + 1}: ${friendlyToggleName(spec)}",
                canLeft = selectedCompactIdx > 0,
                canRight = selectedCompactIdx < editCompactToggles.lastIndex,
                canUp = false,
                canDown = false,
                showVertical = false,
                canRemove = editCompactToggles.size > 1,
                dark = dark,
                accent = accent,
                onMove = { delta ->
                    val target = (selectedCompactIdx + delta).coerceIn(0, editCompactToggles.lastIndex)
                    if (target != selectedCompactIdx) {
                        val oldPos = captureDragPositions()
                        val moved = editCompactToggles.removeAt(selectedCompactIdx)
                        editCompactToggles.add(target, moved)
                        selectedCompactIdx = target
                        refreshEditBodyOnly(oldPositions = oldPos)
                        refreshEditActionSlot()
                    }
                },
                onRemove = {
                    val oldPos = captureDragPositions()
                    val removedName = friendlyToggleName(editCompactToggles.removeAt(selectedCompactIdx))
                    selectedCompactIdx = -1
                    refreshEditChrome()
                    refreshEditBodyOnly(oldPositions = oldPos)
                    showEditStatus("Removed $removedName")
                }
            )
            editActionSlot.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, barH))
            return
        }

        // 3) Default fixed-height contextual guidance bar (same height = ZERO grid jumping!)
        val hintText = when (editTab) {
            0 -> "Use ↑ ↓ to reorder cards, or toggle switches to show/hide"
            1 -> "Tap a toggle to move/remove · Hold & drag to reorder"
            else -> "Tap a 1-Swipe slot to replace or move · Hold & drag to reorder"
        }
        val hintBar = TextView(context).apply {
            text = hintText
            setTextColor(secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(sdp(12f), 0, sdp(12f), 0)
            background = GradientDrawable().apply {
                setColor(if (dark) Color.argb(66, 34, 38, 46) else Color.argb(120, 245, 247, 251))
                cornerRadius = sdpF(18f)
            }
        }
        editActionSlot.addView(hintBar, LayoutParams(LayoutParams.MATCH_PARENT, barH))
    }

    private fun refreshEditBodyOnly(
        oldPositions: Map<String, IntArray>? = null,
        skipDragIdx: Int = -1,
        oldCardYs: Map<String, Int>? = null,
        tabSlideDir: Int = 0
    ) {
        if (!isEditing) return
        val savedY = scrollView.scrollY
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        val tokens = ThemePresets.OneUi85

        bodyCol.removeAllViews()
        dragTargets.clear()
        cardRowTargets.clear()

        when (editTab) {
            0 -> buildEditCardsTab(dark, accent, tokens)
            1 -> buildEditTogglesTab(dark, accent, tokens)
            else -> buildEditCompactTab(dark, accent, tokens)
        }

        if (skipDragIdx >= 0) {
            dragTargets.firstOrNull { it.index == skipDragIdx }?.view?.alpha = 0.20f
            ghostView?.bringToFront()
        }

        // Pre-draw listener restores scroll BEFORE the frame renders (zero jump flash!)
        // and runs smooth spatial glide reflow on swapped tiles.
        val vto = viewTreeObserver
        if (vto != null && vto.isAlive) {
            vto.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    val curVto = viewTreeObserver
                    if (curVto != null && curVto.isAlive) curVto.removeOnPreDrawListener(this)
                    if (savedY > 0 && scrollView.scrollY != savedY) {
                        scrollView.scrollTo(0, savedY)
                    }
                    if (!oldPositions.isNullOrEmpty()) {
                        dragTargets.forEach { t ->
                            if (t.index == skipDragIdx) return@forEach
                            val prev = oldPositions[t.key] ?: return@forEach
                            t.view.getLocationOnScreen(tmpLoc)
                            val dx = (prev[0] - tmpLoc[0]).toFloat()
                            val dy = (prev[1] - tmpLoc[1]).toFloat()
                            if (abs(dx) > 1.5f || abs(dy) > 1.5f) {
                                t.view.animate().cancel()
                                t.view.translationX = dx
                                t.view.translationY = dy
                                t.view.animate()
                                    .translationX(0f)
                                    .translationY(0f)
                                    .setDuration(210L)
                                    .setInterpolator(BentoMotion.emphasizedDecel)
                                    .start()
                            }
                        }
                    }
                    if (!oldCardYs.isNullOrEmpty()) {
                        cardRowTargets.forEach { (id, v) ->
                            val prevTop = oldCardYs[id] ?: return@forEach
                            val dy = (prevTop - v.top).toFloat()
                            if (abs(dy) > 1.5f) {
                                v.animate().cancel()
                                v.translationY = dy
                                v.animate()
                                    .translationY(0f)
                                    .setDuration(220L)
                                    .setInterpolator(BentoMotion.emphasizedDecel)
                                    .start()
                            }
                        }
                    }
                    if (tabSlideDir != 0) {
                        bodyCol.animate().cancel()
                        bodyCol.alpha = 0.35f
                        bodyCol.translationX = tabSlideDir * sdpF(18f)
                        bodyCol.animate()
                            .alpha(1f)
                            .translationX(0f)
                            .setDuration(190L)
                            .setInterpolator(BentoMotion.emphasizedDecel)
                            .start()
                    }
                    return true
                }
            })
        }
    }

    private fun buildEditHeaderAndTabs(dark: Boolean, accent: Int): View {
        val primary = OneUiSemanticColors.primaryText(dark)
        val secondary = OneUiSemanticColors.secondaryText(dark)
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // Row 1: Cancel | Edit Quick Panel | Reset (2-tap safe) | Done pill
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cancelBtn = TextView(context).apply {
            text = "Cancel"
            setTextColor(secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            setPadding(sdp(4f), sdp(6f), sdp(8f), sdp(6f))
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                exitEditMode(save = false)
            }
        }
        val titleTv = TextView(context).apply {
            text = "Edit Panel"
            setTextColor(primary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val resetBtn = TextView(context).apply {
            text = if (resetConfirmArmed) "Confirm?" else "Reset"
            setTextColor(if (resetConfirmArmed) Color.WHITE else secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.create("sans-serif-medium", if (resetConfirmArmed) Typeface.BOLD else Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            setPadding(sdp(10f), sdp(6f), sdp(10f), sdp(6f))
            background = GradientDrawable().apply {
                setColor(if (resetConfirmArmed) OneUiSemanticColors.REMOVE_RED else OneUiSemanticColors.inactiveTileFill(dark))
                cornerRadius = 999f
            }
            setOnClickListener {
                if (!resetConfirmArmed) {
                    resetConfirmArmed = true
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                    removeCallbacks(clearResetConfirmRunnable)
                    postDelayed(clearResetConfirmRunnable, 2800L)
                    refreshEditChrome()
                } else {
                    removeCallbacks(clearResetConfirmRunnable)
                    resetConfirmArmed = false
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    when (editTab) {
                        0 -> {
                            editCardOrder.clear(); editCardOrder.addAll(ALL_CARDS); editHiddenCards.clear()
                            showEditStatus("Cards reset to default")
                        }
                        1 -> {
                            editToggles.clear(); editToggles.addAll(DEFAULT_TOGGLES); selectedToggleIdx = -1
                            showEditStatus("Toggles reset to default")
                        }
                        else -> {
                            editCompactToggles.clear(); editCompactToggles.addAll(DEFAULT_COMPACT_TOGGLES); selectedCompactIdx = -1
                            showEditStatus("1-Swipe strip reset to default")
                        }
                    }
                    refreshEditChrome()
                    refreshEditBodyOnly()
                }
            }
        }
        val doneBtn = TextView(context).apply {
            text = "Done"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            setPadding(sdp(14f), sdp(7f), sdp(14f), sdp(7f))
            background = GradientDrawable().apply {
                setColor(accent)
                cornerRadius = 999f
            }
            attachPress(this)
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                exitEditMode(save = true)
            }
        }
        topBar.addView(cancelBtn)
        topBar.addView(titleTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(resetBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = sdp(6f) })
        topBar.addView(doneBtn)
        col.addView(topBar, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, sdp(if (isLand) 36f else 40f)))

        // Row 2: Crisp single-line 3-Tab Switcher (Cards · Toggles · 1-Swipe)
        val segRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(OneUiSemanticColors.cardFill(dark))
                cornerRadius = 999f
            }
            setPadding(sdp(3f), sdp(3f), sdp(3f), sdp(3f))
        }
        val tabDefs = listOf(
            "Cards · ${editCardOrder.count { it !in editHiddenCards }}",
            "Toggles · ${editToggles.size}",
            "1-Swipe · ${editCompactToggles.size}"
        )
        tabDefs.forEachIndexed { idx, lbl ->
            val sel = idx == editTab
            val tabBtn = TextView(context).apply {
                text = lbl
                setTextColor(if (sel) Color.WHITE else secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", if (sel) Typeface.BOLD else Typeface.NORMAL)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                setPadding(sdp(4f), sdp(if (isLand) 6f else 8f), sdp(4f), sdp(if (isLand) 6f else 8f))
                if (sel) {
                    background = GradientDrawable().apply {
                        setColor(accent)
                        cornerRadius = 999f
                    }
                }
                setOnClickListener {
                    if (editTab != idx) {
                        val slideDir = if (idx > editTab) 1 else -1
                        editTab = idx
                        selectedToggleIdx = -1
                        selectedCompactIdx = -1
                        resetConfirmArmed = false
                        editStatusToast = null
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                        refreshEditChrome()
                        refreshEditActionSlot()
                        refreshEditBodyOnly(tabSlideDir = slideDir)
                        scrollView.scrollTo(0, 0)
                    }
                }
            }
            segRow.addView(tabBtn, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        col.addView(segRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = sdp(if (isLand) 6f else 8f)
        })

        return col
    }

    // ---- TAB 0: CARDS (In-place animated switches, thumb-sized arrows, explicit "Tiles ›" shortcut) ----
    private fun buildEditCardsTab(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens) {
        val primary = OneUiSemanticColors.primaryText(dark)
        val secondary = OneUiSemanticColors.secondaryText(dark)

        data class CardMeta(val title: String, val subtitle: String, val icon: BentoIcon)
        fun metaFor(id: String): CardMeta = when (id) {
            CARD_CONNECTIVITY -> CardMeta("Connectivity", "Wi-Fi & Bluetooth pills", BentoIcon.WIFI)
            CARD_TOGGLES -> CardMeta("Quick Toggles", "${editToggles.size} buttons · 4×3 grid", BentoIcon.GRID)
            CARD_MEDIA -> CardMeta("Media Player", "Now playing & Media output", BentoIcon.MUSIC)
            CARD_SLIDERS -> CardMeta("Brightness & Volume", "Dual sliders with auto & mixer", BentoIcon.BRIGHTNESS)
            else -> CardMeta("Bottom Shortcuts", "Device Control & Smart View", BentoIcon.HOME_CONTROLS)
        }

        editCardOrder.forEachIndexed { idx, cardId ->
            val meta = metaFor(cardId)
            var isVisible = cardId !in editHiddenCards
            val rowCard = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), sdpF(24f), dark)
                setPadding(sdp(14f), sdp(11f), sdp(14f), sdp(11f))
                alpha = if (isVisible) 1f else 0.54f
            }

            val badgeBg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (isVisible) accent else OneUiSemanticColors.inactiveTileFill(dark))
            }
            val badgeDr = BentoIconDrawable.forContext(context, meta.icon, if (isVisible) Color.WHITE else primary)
            val badge = FrameLayout(context).apply {
                background = badgeBg
                addView(ImageView(context).apply { setImageDrawable(badgeDr) }, LayoutParams(sdp(20f), sdp(20f), Gravity.CENTER))
            }
            rowCard.addView(badge, LinearLayout.LayoutParams(sdp(40f), sdp(40f)))

            val txtCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(sdp(12f), 0, sdp(6f), 0)
            }
            txtCol.addView(TextView(context).apply {
                text = meta.title
                setTextColor(primary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.2f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val subTv = TextView(context).apply {
                text = if (isVisible) meta.subtitle else "Hidden"
                setTextColor(secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, sdp(2f), 0, 0)
            }
            txtCol.addView(subTv)
            rowCard.addView(txtCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            if (cardId == CARD_TOGGLES) {
                val jumpChip = TextView(context).apply {
                    text = "Tiles ›"
                    setTextColor(accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(sdp(9f), sdp(5f), sdp(9f), sdp(5f))
                    background = GradientDrawable().apply {
                        setColor(QsConfig.applyAlpha(accent, 34))
                        cornerRadius = 999f
                    }
                    setOnClickListener {
                        editTab = 1
                        refreshEditChrome()
                        refreshEditActionSlot()
                        refreshEditBodyOnly()
                        scrollView.scrollTo(0, 0)
                    }
                }
                rowCard.addView(jumpChip, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = sdp(6f)
                })
            }

            fun arrowBtn(sym: String, enabled: Boolean, delta: Int): TextView = TextView(context).apply {
                text = sym
                setTextColor(if (enabled) primary else Color.argb(60, Color.red(primary), Color.green(primary), Color.blue(primary)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(OneUiSemanticColors.inactiveTileFill(dark))
                }
                if (enabled) {
                    attachPress(this)
                    setOnClickListener {
                        val dest = (idx + delta).coerceIn(0, editCardOrder.lastIndex)
                        if (dest != idx) {
                            val oldYs = cardRowTargets.mapValues { (_, v) -> v.top }
                            val moved = editCardOrder.removeAt(idx)
                            editCardOrder.add(dest, moved)
                            if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                            refreshEditBodyOnly(oldCardYs = oldYs)
                        }
                    }
                }
            }
            val arrowSz = sdp(32f)
            rowCard.addView(arrowBtn("↑", idx > 0, -1), LinearLayout.LayoutParams(arrowSz, arrowSz).apply { marginEnd = sdp(5f) })
            rowCard.addView(arrowBtn("↓", idx < editCardOrder.lastIndex, +1), LinearLayout.LayoutParams(arrowSz, arrowSz).apply { marginEnd = sdp(8f) })

            val sw = EditSwitchView(context, accent, dark).apply {
                setChecked(isVisible, animate = false)
                setOnClickListener {
                    val visibleCount = editCardOrder.count { it !in editHiddenCards }
                    if (isVisible && visibleCount <= 1) {
                        showEditStatus("Keep at least 1 card visible")
                        return@setOnClickListener
                    }
                    isVisible = !isVisible
                    if (isVisible) editHiddenCards.remove(cardId) else editHiddenCards.add(cardId)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    setChecked(isVisible, animate = true)
                    rowCard.animate().alpha(if (isVisible) 1f else 0.54f).setDuration(180L).start()
                    badgeBg.setColor(if (isVisible) accent else OneUiSemanticColors.inactiveTileFill(dark))
                    badgeDr.iconTint = if (isVisible) Color.WHITE else primary
                    badgeDr.invalidateSelf()
                    subTv.text = if (isVisible) meta.subtitle else "Hidden"
                    refreshEditChrome()
                }
            }
            rowCard.addView(sw, LinearLayout.LayoutParams(sdp(46f), sdp(26f)))

            cardRowTargets[cardId] = rowCard
            bodyCol.addView(rowCard, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) topMargin = sdp(10f)
            })
        }
    }

    // ---- TAB 1: TOGGLES (4x3 Active Grid + Filterable Available Pool) ----
    private fun buildEditTogglesTab(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens) {
        val primary = OneUiSemanticColors.primaryText(dark)
        val secondary = OneUiSemanticColors.secondaryText(dark)

        val activeCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), oneUiCardRadiusPx(), dark)
            setPadding(sdp(10f), sdp(12f), sdp(10f), sdp(12f))
        }
        val activeHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(sdp(6f), 0, sdp(6f), sdp(8f))
        }
        activeHeader.addView(TextView(context).apply {
            text = "Active toggles"
            setTextColor(primary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val pagesCount = ((editToggles.size + 11) / 12).coerceAtLeast(1)
        activeHeader.addView(TextView(context).apply {
            text = "${editToggles.size} tiles · $pagesCount ${if (pagesCount == 1) "page" else "pages"}"
            setTextColor(secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })
        activeCard.addView(activeHeader)

        val circleSz = sdp(50f)
        val iconSz = sdp(23f)
        val rows = ((editToggles.size + 3) / 4).coerceAtLeast(1)
        for (r in 0 until rows) {
            if (r > 0 && r % 3 == 0) {
                activeCard.addView(TextView(context).apply {
                    text = "Page ${(r / 3) + 1}"
                    setTextColor(accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(sdp(6f), sdp(10f), 0, sdp(4f))
                })
            }
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until 4) {
                val idx = r * 4 + c
                val spec = editToggles.getOrNull(idx)
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(sdp(2f), sdp(4f), sdp(2f), sdp(4f))
                }
                if (spec != null) {
                    val isSel = idx == selectedToggleIdx
                    val cBg = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (isSel) accent else OneUiSemanticColors.inactiveTileFill(dark))
                        if (isSel) setStroke(sdp(2.2f).coerceAtLeast(3), Color.WHITE)
                    }
                    val ink = if (isSel) Color.WHITE else primary
                    val dr = BentoIconDrawable.forContext(context, iconForSpec(spec), ink)
                    val nativeIc = if (spec.startsWith("custom(", true)) bridge.readCustomTileIcon(spec)?.apply {
                        setTintMode(android.graphics.PorterDuff.Mode.SRC_IN); setTint(ink)
                    } else null
                    val circle = FrameLayout(context).apply {
                        background = cBg
                        addView(ImageView(context).apply { setImageDrawable(nativeIc ?: dr) }, LayoutParams(iconSz, iconSz, Gravity.CENTER))
                    }
                    cell.addView(circle, LinearLayout.LayoutParams(circleSz, circleSz))
                    cell.addView(TextView(context).apply {
                        text = friendlyToggleName(spec)
                        setTextColor(if (isSel) accent else primary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.create("sans-serif-medium", if (isSel) Typeface.BOLD else Typeface.NORMAL)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        setPadding(sdp(2f), sdp(5f), sdp(2f), 0)
                    })
                    cell.setOnClickListener {
                        if (!dragActive) {
                            selectedToggleIdx = if (selectedToggleIdx == idx) -1 else idx
                            if (config.sliderHaptics) BentoMotion.performHaptic(cell, BentoMotion.HapticKind.TICK)
                            refreshEditBodyOnly()
                            refreshEditActionSlot()
                        }
                    }
                    dragTargets.add(DragTarget(idx, spec, BentoItem.canonicalKey(spec), cell))
                }
                row.addView(cell, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            }
            activeCard.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                if (r > 0 && r % 3 != 0) topMargin = sdp(6f)
            })
        }
        bodyCol.addView(activeCard, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val usedKeys = editToggles.map { BentoItem.canonicalKey(it) }.toSet()
        val pool = collectAvailableTogglePool(usedKeys)
        bodyCol.addView(
            buildAvailablePoolCard(
                title = "Available toggles (Tap '+' to add)",
                pool = pool,
                dark = dark,
                accent = accent,
                tokens = tokens,
                onPick = { spec ->
                    editToggles.add(spec)
                    selectedToggleIdx = -1
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    refreshEditChrome()
                    refreshEditBodyOnly()
                    showEditStatus("Added ${friendlyToggleName(spec)} · ${editToggles.size} toggles")
                }
            ),
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(12f) }
        )
    }

    // ---- TAB 2: 1-SWIPE COMPACT STRIP EDITOR ----
    private fun buildEditCompactTab(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens) {
        val primary = OneUiSemanticColors.primaryText(dark)
        val secondary = OneUiSemanticColors.secondaryText(dark)

        val previewCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), oneUiCardRadiusPx(), dark)
            setPadding(sdp(12f), sdp(14f), sdp(12f), sdp(14f))
        }
        previewCard.addView(TextView(context).apply {
            val compactCap = config.oneUiCompactToggleCount.coerceIn(4, 6)
            text = "1-Swipe Quick Strip (${editCompactToggles.size}/$compactCap)"
            setTextColor(primary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(sdp(4f), 0, 0, sdp(12f))
        })

        val slotRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val compactCap = config.oneUiCompactToggleCount.coerceIn(4, 6)
        val circleSz = sdp(if (compactCap >= 6) 44f else 54f)
        val iconSz = sdp(if (compactCap >= 6) 20f else 24f)
        for (i in 0 until compactCap) {
            val spec = editCompactToggles.getOrNull(i)
            val isSel = i == selectedCompactIdx
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(sdp(2f), sdp(2f), sdp(2f), sdp(2f))
            }
            if (spec != null) {
                val cBg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (isSel) accent else OneUiSemanticColors.inactiveTileFill(dark))
                    if (isSel) setStroke(sdp(2.2f).coerceAtLeast(3), Color.WHITE)
                }
                val ink = if (isSel) Color.WHITE else primary
                val dr = BentoIconDrawable.forContext(context, iconForSpec(spec), ink)
                val nativeIc = if (spec.startsWith("custom(", true)) bridge.readCustomTileIcon(spec)?.apply {
                    setTintMode(android.graphics.PorterDuff.Mode.SRC_IN); setTint(ink)
                } else null
                val circle = FrameLayout(context).apply {
                    background = cBg
                    addView(ImageView(context).apply { setImageDrawable(nativeIc ?: dr) }, LayoutParams(iconSz, iconSz, Gravity.CENTER))
                }
                cell.addView(circle, LinearLayout.LayoutParams(circleSz, circleSz))
                cell.addView(TextView(context).apply {
                    text = friendlyToggleName(spec)
                    setTextColor(if (isSel) accent else primary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    typeface = Typeface.create("sans-serif-medium", if (isSel) Typeface.BOLD else Typeface.NORMAL)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(sdp(2f), sdp(6f), sdp(2f), 0)
                })
                cell.setOnClickListener {
                    if (!dragActive) {
                        selectedCompactIdx = if (selectedCompactIdx == i) -1 else i
                        if (config.sliderHaptics) BentoMotion.performHaptic(cell, BentoMotion.HapticKind.TICK)
                        refreshEditBodyOnly()
                        refreshEditActionSlot()
                    }
                }
                dragTargets.add(DragTarget(i, spec, BentoItem.canonicalKey(spec), cell))
            } else {
                val empty = FrameLayout(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.TRANSPARENT)
                        setStroke(sdp(1.2f).coerceAtLeast(2), QsConfig.applyAlpha(accent, 140), sdpF(5f), sdpF(4f))
                    }
                    addView(TextView(context).apply {
                        text = "+"
                        setTextColor(accent)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                        gravity = Gravity.CENTER
                    }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                }
                cell.addView(empty, LinearLayout.LayoutParams(circleSz, circleSz))
                cell.addView(TextView(context).apply {
                    text = "Empty"
                    setTextColor(secondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    gravity = Gravity.CENTER
                    setPadding(0, sdp(6f), 0, 0)
                })
            }
            slotRow.addView(cell, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        previewCard.addView(slotRow)
        bodyCol.addView(previewCard, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val usedKeys = editCompactToggles.map { BentoItem.canonicalKey(it) }.toSet()
        val pool = collectAvailableTogglePool(usedKeys)
        val poolTitle = when {
            editCompactToggles.size < compactCap -> "Tap a toggle to add to 1-Swipe"
            selectedCompactIdx in editCompactToggles.indices -> "Replace Slot #${selectedCompactIdx + 1} (${friendlyToggleName(editCompactToggles[selectedCompactIdx])})"
            else -> "Tap a slot above, or tap below to replace Slot #$compactCap"
        }
        bodyCol.addView(
            buildAvailablePoolCard(
                title = poolTitle,
                pool = pool,
                dark = dark,
                accent = accent,
                tokens = tokens,
                onPick = { spec ->
                    val status: String
                    if (editCompactToggles.size < compactCap) {
                        editCompactToggles.add(spec)
                        selectedCompactIdx = editCompactToggles.lastIndex
                        status = "Added ${friendlyToggleName(spec)} to Slot #${editCompactToggles.size}"
                    } else {
                        val replaceAt = if (selectedCompactIdx in editCompactToggles.indices) selectedCompactIdx else (compactCap - 1)
                        editCompactToggles[replaceAt] = spec
                        selectedCompactIdx = replaceAt
                        status = "Set Slot #${replaceAt + 1} to ${friendlyToggleName(spec)}"
                    }
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    refreshEditChrome()
                    refreshEditBodyOnly()
                    showEditStatus(status)
                }
            ),
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(12f) }
        )
    }

    private fun buildPinnedMoveBar(
        label: String,
        canLeft: Boolean,
        canRight: Boolean,
        canUp: Boolean,
        canDown: Boolean,
        showVertical: Boolean,
        canRemove: Boolean,
        dark: Boolean,
        accent: Int,
        onMove: (Int) -> Unit,
        onRemove: () -> Unit
    ): View {
        val primary = OneUiSemanticColors.primaryText(dark)
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(OneUiSemanticColors.cardFill(dark))
                cornerRadius = sdpF(18f)
            }
            setPadding(sdp(12f), sdp(6f), sdp(8f), sdp(6f))
        }
        bar.addView(TextView(context).apply {
            text = label
            setTextColor(primary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = sdp(6f) })

        fun movePill(sym: String, enabled: Boolean, delta: Int): TextView = TextView(context).apply {
            text = sym
            setTextColor(if (enabled) Color.WHITE else Color.argb(68, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (enabled) accent else OneUiSemanticColors.inactiveTileFill(dark))
            }
            if (enabled) {
                attachPress(this)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                    onMove(delta)
                }
            }
        }
        val bSz = sdp(30f)
        bar.addView(movePill("◀", canLeft, -1), LinearLayout.LayoutParams(bSz, bSz).apply { marginEnd = sdp(4f) })
        if (showVertical) {
            bar.addView(movePill("▲", canUp, -4), LinearLayout.LayoutParams(bSz, bSz).apply { marginEnd = sdp(4f) })
            bar.addView(movePill("▼", canDown, +4), LinearLayout.LayoutParams(bSz, bSz).apply { marginEnd = sdp(4f) })
        }
        bar.addView(movePill("▶", canRight, +1), LinearLayout.LayoutParams(bSz, bSz).apply { marginEnd = sdp(6f) })

        if (canRemove) {
            val rm = TextView(context).apply {
                text = "Remove"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                maxLines = 1
                includeFontPadding = false
                setPadding(sdp(10f), sdp(6f), sdp(10f), sdp(6f))
                background = GradientDrawable().apply {
                    setColor(OneUiSemanticColors.REMOVE_RED)
                    cornerRadius = 999f
                }
                attachPress(this)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                    onRemove()
                }
            }
            bar.addView(rm)
        }
        return bar
    }

    private fun collectAvailableTogglePool(usedKeys: Set<String>): List<String> {
        val sysSpecs = bridge.getTileOrderFromSystem(config.tileOrder)
        val all = (DEFAULT_TOGGLES + listOf(
            "hotspot", "dnd", "reduce_brightness", "saver", "alarm",
            "cameratoggle", "mictoggle", "qr_code_scanner", "wallet", "cast", "controls", "quickshare"
        ) + sysSpecs)
            .filter { spec ->
                val k = BentoItem.canonicalKey(spec)
                k != "wifi" && k != "bt"
            }
            .distinctBy { BentoItem.canonicalKey(it) }
            .filter { BentoItem.canonicalKey(it) !in usedKeys }
        return when (editFilter) {
            1 -> all.filter { !it.startsWith("custom(", true) }
            2 -> all.filter { it.startsWith("custom(", true) }
            else -> all
        }
    }

    private fun buildAvailablePoolCard(
        title: String,
        pool: List<String>,
        dark: Boolean,
        accent: Int,
        tokens: com.qsstudio.app.config.ThemeTokens,
        onPick: (String) -> Unit
    ): View {
        val primary = OneUiSemanticColors.primaryText(dark)
        val secondary = OneUiSemanticColors.secondaryText(dark)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), oneUiCardRadiusPx(), dark)
            setPadding(sdp(12f), sdp(14f), sdp(12f), sdp(12f))
        }
        box.addView(TextView(context).apply {
            text = title
            setTextColor(primary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(sdp(4f), 0, sdp(4f), sdp(8f))
        })

        val filterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(sdp(2f), 0, sdp(2f), sdp(10f))
        }
        listOf("All", "System", "Custom").forEachIndexed { idx, lbl ->
            val sel = editFilter == idx
            val chip = TextView(context).apply {
                text = lbl
                setTextColor(if (sel) Color.WHITE else secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif-medium", if (sel) Typeface.BOLD else Typeface.NORMAL)
                setPadding(sdp(12f), sdp(5f), sdp(12f), sdp(5f))
                background = GradientDrawable().apply {
                    setColor(if (sel) accent else OneUiSemanticColors.inactiveTileFill(dark))
                    cornerRadius = 999f
                }
                setOnClickListener {
                    if (editFilter != idx) {
                        editFilter = idx
                        refreshEditBodyOnly()
                    }
                }
            }
            filterRow.addView(chip, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = sdp(6f)
            })
        }
        box.addView(filterRow)

        if (pool.isEmpty()) {
            box.addView(TextView(context).apply {
                text = if (editFilter == 2) "No unused custom app tiles found." else "All toggles in this category are already added."
                setTextColor(secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(sdp(4f), sdp(4f), sdp(4f), sdp(4f))
            })
            return box
        }

        val circleSz = sdp(46f)
        val iconSz = sdp(21f)
        var idx = 0
        while (idx < pool.size) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, sdp(10f))
            }
            for (c in 0 until 4) {
                val spec = pool.getOrNull(idx + c)
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                if (spec != null) {
                    val iconWrap = FrameLayout(context)
                    val dr = BentoIconDrawable.forContext(context, iconForSpec(spec), primary)
                    val nativeIc = if (spec.startsWith("custom(", true)) bridge.readCustomTileIcon(spec)?.apply {
                        setTintMode(android.graphics.PorterDuff.Mode.SRC_IN); setTint(primary)
                    } else null
                    val circle = FrameLayout(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(OneUiSemanticColors.inactiveTileFill(dark))
                        }
                        addView(ImageView(context).apply { setImageDrawable(nativeIc ?: dr) }, LayoutParams(iconSz, iconSz, Gravity.CENTER))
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
                        text = friendlyToggleName(spec)
                        setTextColor(primary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        setPadding(sdp(2f), sdp(4f), sdp(2f), 0)
                    })
                    attachPress(cell)
                    cell.setOnClickListener { onPick(spec) }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            }
            box.addView(row)
            idx += 4
        }
        return box
    }

    private fun friendlyToggleName(spec: String): String =
        when (spec.lowercase()) {
            "sound" -> "Sound"
            "quickshare" -> "Quick Share"
            else -> BentoItem.friendlyName(spec)
        }

    // -------------------------------------------------------------------------
    // NORMAL HEADER & 5 MODULAR CARDS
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
        val edtBtn = makeHeaderIconBtn(2, iconCol, dark) { enterEditMode(0) }
        val pwrBtn = makeHeaderIconBtn(0, iconCol, dark) { bridge.openPowerMenu() }
        val setBtn = makeHeaderIconBtn(1, iconCol, dark) { bridge.openSettings() }.apply {
            setOnLongClickListener { bridge.openCustomizerApp(); true }
        }
        row.addView(edtBtn, LinearLayout.LayoutParams(btnSz, btnSz).apply { marginEnd = gap })
        row.addView(pwrBtn, LinearLayout.LayoutParams(btnSz, btnSz).apply { marginEnd = gap })
        row.addView(setBtn, LinearLayout.LayoutParams(btnSz, btnSz))
        return row
    }

    private fun makeHeaderIconBtn(kind: Int, color: Int, dark: Boolean, onClick: () -> Unit): View {
        val rippleCol = if (dark) Color.argb(46, 255, 255, 255) else Color.argb(32, 24, 28, 36)
        val mask = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
        val box = FrameLayout(context).apply {
            background = RippleDrawable(ColorStateList.valueOf(rippleCol), null, mask)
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

    private fun buildConnectivityCard(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val gap = sdp(10f)
        val h = sdp(64f)
        val r = minOf(h * 0.5f, oneUiCardRadiusPx())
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
        val cardBg = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), radiusPx, dark)
        val badgeSz = sdp(42f)
        val badgeBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(OneUiSemanticColors.inactiveBadge(dark))
        }
        val iconDr = BentoIconDrawable.forContext(context, icon, OneUiSemanticColors.primaryText(dark))

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg
            setPadding(sdp(11f), 0, sdp(10f), 0)
            applyIosShadow(this, 6f, if (dark) 30 else 16)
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
        val badge = FrameLayout(context).apply {
            background = badgeBg
            addView(ImageView(context).apply { setImageDrawable(iconDr) }, LayoutParams(sdp(20f), sdp(20f), Gravity.CENTER))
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
        pill.addView(badge, LinearLayout.LayoutParams(badgeSz, badgeSz))

        val txtCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sdp(10f), 0, sdp(2f), 0)
        }
        val titleTv = TextView(context).apply {
            text = fallbackTitle
            setTextColor(OneUiSemanticColors.primaryText(dark))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f)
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
        pill.addView(chev, LinearLayout.LayoutParams(sdp(11f), sdp(11f)))

        connHolders.add(ConnPillHolder(spec, cardBg, badge, badgeBg, iconDr, titleTv, subTv, chev))
        return pill
    }

    private fun buildTogglesCard(
        specs: List<String>,
        dark: Boolean,
        accent: Int,
        tokens: com.qsstudio.app.config.ThemeTokens
    ): View {
        val cardBg = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), oneUiCardRadiusPx(), dark)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(sdp(10f), sdp(14f), sdp(10f), sdp(12f))
            applyIosShadow(this, 6f, if (dark) 30 else 16)
        }

        val chunks = if (specs.isEmpty()) listOf(emptyList()) else specs.chunked(12)
        val usePager = chunks.size > 1

        fun buildGridChunk(chunk: List<String>): LinearLayout {
            val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val circleSz = sdp(50f)
            val iconSz = sdp(23f)
            for (r in 0 until 3) {
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until 4) {
                    val spec = chunk.getOrNull(r * 4 + c)
                    val cell = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(sdp(2f), sdp(2f), sdp(2f), sdp(2f))
                    }
                    if (spec != null) {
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
                            if (spec.equals("flashlight", true) || spec.equals("torch", true)) {
                                bridge.openTorchDialog(circle)
                            } else {
                                bridge.openTileSettings(spec)
                            }
                            true
                        }
                        val lbl = TextView(context).apply {
                            text = friendlyToggleName(spec)
                            setTextColor(OneUiSemanticColors.primaryText(dark))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            gravity = Gravity.CENTER
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            includeFontPadding = false
                            setPadding(sdp(2f), sdp(6f), sdp(2f), 0)
                            visibility = if (config.tileShowLabel) View.VISIBLE else View.GONE
                        }
                        cell.addView(circle, LinearLayout.LayoutParams(circleSz, circleSz))
                        cell.addView(lbl, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                        toggleHolders.add(ToggleHolder(spec, false, circle, cBg, iv, iconDr, lbl, nativeIcon))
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
                onScrollProgress = { pos -> updateToggleDotsContinuous(pos) }
            }
            pager.setPages(chunks.map { buildGridChunk(it) }, 0)
            togglesPager = pager
            card.addView(pager, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val dots = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, sdp(8f), 0, 0)
            }
            chunks.indices.forEach { i ->
                val d = View(context).apply { setOnClickListener { pager.setCurrentPage(i, smooth = true) } }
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
        updateToggleDotsContinuous(activeIdx.toFloat())
    }

    private fun updateToggleDotsContinuous(pos: Float) {
        if (toggleDotViews.isEmpty()) return
        val pal = config.resolvePalette(context)
        val actCol = pal.accent
        val inactCol = if (pal.isDark) Color.argb(90, 255, 255, 255) else Color.argb(72, 24, 28, 36)
        val minW = sdp(6f)
        val maxW = sdp(14f)
        val h = sdp(6f)
        toggleDotViews.forEachIndexed { idx, v ->
            val weight = (1f - abs(pos - idx)).coerceIn(0f, 1f)
            val w = (minW + (maxW - minW) * weight).roundToInt()
            val lp = v.layoutParams as? LinearLayout.LayoutParams
            if (lp != null && (lp.width != w || lp.height != h)) {
                lp.width = w
                lp.height = h
                v.layoutParams = lp
            }
            val a = (Color.alpha(inactCol) + (Color.alpha(actCol) - Color.alpha(inactCol)) * weight).roundToInt()
            val r = (Color.red(inactCol) + (Color.red(actCol) - Color.red(inactCol)) * weight).roundToInt()
            val g = (Color.green(inactCol) + (Color.green(actCol) - Color.green(inactCol)) * weight).roundToInt()
            val b = (Color.blue(inactCol) + (Color.blue(actCol) - Color.blue(inactCol)) * weight).roundToInt()
            val gd = (v.background as? GradientDrawable) ?: GradientDrawable().also {
                it.cornerRadius = 999f
                v.background = it
            }
            gd.setColor(Color.argb(a, r, g, b))
        }
    }

    private fun buildMediaCard(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens): View {
        val cardBg = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), oneUiCardRadiusPx(), dark)
        mediaCardBg = cardBg

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg
            setPadding(sdp(14f), sdp(12f), sdp(14f), sdp(12f))
            applyIosShadow(this, 6f, if (dark) 30 else 16)
            attachPress(this)
            setOnClickListener {
                if (config.mediaPopupOnLongPress) bridge.openMediaApp()
                else openExpandedMedia(accent, this)
            }
            setOnLongClickListener {
                if (config.mediaPopupOnLongPress) openExpandedMedia(accent, this)
                else bridge.openMediaApp()
                true
            }
        }

        val artSz = sdp(56f)
        val artIv = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(if (dark) Color.argb(46, 255, 255, 255) else Color.argb(32, 24, 28, 36))
                cornerRadius = sdpF(14f)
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
            text = "Media output"
            setTextColor(OneUiSemanticColors.primaryText(dark))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(sdp(10f), 0, sdp(10f), 0)
            background = GradientDrawable().apply {
                setColor(if (dark) Color.argb(38, 255, 255, 255) else Color.argb(28, 24, 28, 36))
                cornerRadius = 999f
            }
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                bridge.openMediaOutput()
            }
        }
        topRow.addView(outPill, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, sdp(24f)))
        rightCol.addView(topRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val ctrlRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, sdp(6f), 0, 0)
        }
        val fg = OneUiSemanticColors.primaryText(dark)
        val prevBtn = makeMediaBtn(BentoIcon.PREV, sdp(18f), fg) {
            bridge.mediaPrev()
            postDelayed({ refreshMedia() }, 180L)
            postDelayed({ refreshMedia() }, 450L)
        }
        val playBtn = makeMediaBtn(BentoIcon.PLAY, sdp(22f), fg) {
            bridge.mediaPlayPause()
            postDelayed({ refreshMedia() }, 160L)
            postDelayed({ refreshMedia() }, 450L)
        }
        mediaPlayIcon = playBtn
        val nextBtn = makeMediaBtn(BentoIcon.NEXT, sdp(18f), fg) {
            bridge.mediaNext()
            postDelayed({ refreshMedia() }, 180L)
            postDelayed({ refreshMedia() }, 450L)
        }
        ctrlRow.addView(prevBtn, LinearLayout.LayoutParams(sdp(28f), sdp(28f)).apply { marginEnd = sdp(6f) })
        ctrlRow.addView(playBtn, LinearLayout.LayoutParams(sdp(30f), sdp(28f)).apply { marginEnd = sdp(6f) })
        ctrlRow.addView(nextBtn, LinearLayout.LayoutParams(sdp(28f), sdp(28f)).apply { marginEnd = sdp(10f) })

        val scrub = OneUiThinScrubber(context, dark, accent).apply {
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
            attachPress(this)
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                onClick()
            }
        }

    private fun openExpandedMedia(accent: Int, anchor: View? = null) {
        val pal = config.resolvePalette(context)
        OneUiExpandedOverlay.showMedia(
            context = context,
            bridge = bridge,
            anchorView = anchor,
            isDark = pal.isDark,
            accentColor = accent,
            useAccentSliders = config.oneUiAccentSliders,
            trimLetterbox = config.mediaTrimLetterbox,
            hapticsEnabled = config.sliderHaptics,
            onChanged = {
                refreshMedia()
                refreshSliders()
            }
        )
    }

    private fun buildSlidersCard(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens): View {
        val cardBg = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), oneUiCardRadiusPx(), dark)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(sdp(12f), sdp(12f), sdp(12f), sdp(12f))
            applyIosShadow(this, 6f, if (dark) 30 else 16)
        }

        val aBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(OneUiSemanticColors.inactiveTileFill(dark))
        }
        val aIcon = BentoIconDrawable.forContext(context, BentoIcon.AUTO_BRIGHTNESS, OneUiSemanticColors.primaryText(dark))
        autoBtnBg = aBg
        autoIconDr = aIcon

        fun makeAutoBtn(): FrameLayout = FrameLayout(context).apply {
            background = aBg
            addView(ImageView(context).apply { setImageDrawable(aIcon) }, LayoutParams(sdp(18f), sdp(18f), Gravity.CENTER))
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

        fun makeVolMixBtn(): FrameLayout = FrameLayout(context).apply {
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

        if (config.oneUiVerticalSliders) {
            val vRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(sdp(6f), sdp(4f), sdp(6f), sdp(4f))
            }
            val capW = sdp(62f)
            val capH = sdp(146f)
            val btnSz = sdp(40f)

            val bCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val bSl = VerticalSliderView(context, BentoIcon.BRIGHTNESS).apply {
                oneUiStyle = true
                oneUiDark = dark
                oneUiAccentColor = accent
                oneUiUseAccentFill = config.oneUiAccentSliders
                showOneUiPercent = config.oneUiShowSliderPercent
                cornerRadiusPx = capW * 0.5f
                iconSizePx = sdpF(21f)
                hapticsEnabled = config.sliderHaptics
                accidentalTouchGuard = config.accidentalTouchGuard
                progress = bridge.getBrightnessProgress()
                onProgressChange = { p, fromUser -> if (fromUser) bridge.setBrightnessProgress(p, forceWrite = false) }
                onProgressCommit = { p -> bridge.setBrightnessProgress(p, forceWrite = true) }
                onOneUiLongPress = {
                    OneUiExpandedOverlay.showBrightnessMenu(context, bridge, this, dark, accent, config.sliderHaptics) {
                        refreshSliders()
                    }
                }
            }
            brightSlider = bSl
            bCol.addView(bSl, LinearLayout.LayoutParams(capW, capH))
            bCol.addView(makeAutoBtn(), LinearLayout.LayoutParams(btnSz, btnSz).apply { topMargin = sdp(10f) })
            bCol.addView(TextView(context).apply {
                text = "Brightness"
                setTextColor(OneUiSemanticColors.secondaryText(dark))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                gravity = Gravity.CENTER
                setPadding(0, sdp(4f), 0, 0)
            })

            val vCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val vSl = VerticalSliderView(context, BentoIcon.VOLUME).apply {
                oneUiStyle = true
                oneUiDark = dark
                oneUiAccentColor = accent
                oneUiUseAccentFill = config.oneUiAccentSliders
                showOneUiPercent = config.oneUiShowSliderPercent
                cornerRadiusPx = capW * 0.5f
                iconSizePx = sdpF(21f)
                hapticsEnabled = config.sliderHaptics
                accidentalTouchGuard = config.accidentalTouchGuard
                progress = bridge.getVolumeProgress()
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
            volSlider = vSl
            vCol.addView(vSl, LinearLayout.LayoutParams(capW, capH))
            vCol.addView(makeVolMixBtn(), LinearLayout.LayoutParams(btnSz, btnSz).apply { topMargin = sdp(10f) })
            vCol.addView(TextView(context).apply {
                text = "Volume"
                setTextColor(OneUiSemanticColors.secondaryText(dark))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                gravity = Gravity.CENTER
                setPadding(0, sdp(4f), 0, 0)
            })

            vRow.addView(bCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            vRow.addView(vCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            card.addView(vRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            return card
        }

        val slH = sdp(42f)
        val subSz = sdp(38f)

        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bSl = VerticalSliderView(context, BentoIcon.BRIGHTNESS).apply {
            oneUiStyle = true
            oneUiDark = dark
            oneUiAccentColor = accent
            oneUiUseAccentFill = config.oneUiAccentSliders
            showOneUiPercent = config.oneUiShowSliderPercent
            cornerRadiusPx = slH * 0.5f
            iconSizePx = sdpF(20f)
            hapticsEnabled = config.sliderHaptics
            accidentalTouchGuard = config.accidentalTouchGuard
            progress = bridge.getBrightnessProgress()
            onProgressChange = { p, fromUser -> if (fromUser) bridge.setBrightnessProgress(p, forceWrite = false) }
            onProgressCommit = { p -> bridge.setBrightnessProgress(p, forceWrite = true) }
            onOneUiLongPress = {
                OneUiExpandedOverlay.showBrightnessMenu(context, bridge, this, dark, accent, config.sliderHaptics) {
                    refreshSliders()
                }
            }
        }
        brightSlider = bSl
        row1.addView(bSl, LinearLayout.LayoutParams(0, slH, 1f).apply { marginEnd = sdp(10f) })
        row1.addView(makeAutoBtn(), LinearLayout.LayoutParams(subSz, subSz))
        card.addView(row1, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val vSl = VerticalSliderView(context, BentoIcon.VOLUME).apply {
            oneUiStyle = true
            oneUiDark = dark
            oneUiAccentColor = accent
            oneUiUseAccentFill = config.oneUiAccentSliders
            showOneUiPercent = config.oneUiShowSliderPercent
            cornerRadiusPx = slH * 0.5f
            iconSizePx = sdpF(20f)
            hapticsEnabled = config.sliderHaptics
            accidentalTouchGuard = config.accidentalTouchGuard
            progress = bridge.getVolumeProgress()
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
        volSlider = vSl
        row2.addView(vSl, LinearLayout.LayoutParams(0, slH, 1f).apply { marginEnd = sdp(10f) })
        row2.addView(makeVolMixBtn(), LinearLayout.LayoutParams(subSz, subSz))
        card.addView(row2, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(10f) })

        if (config.oneUiSliderDockToggles) {
            val dockRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            dockRow.addView(
                makeInlineDockedToggle("night", "Eye comfort shield", dark, accent),
                LinearLayout.LayoutParams(0, sdp(44f), 1.15f).apply { marginEnd = sdp(8f) }
            )
            dockRow.addView(
                makeInlineDockedToggle("dark", "Dark mode", dark, accent),
                LinearLayout.LayoutParams(0, sdp(44f), 0.95f)
            )
            card.addView(dockRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = sdp(12f)
            })
        }

        return card
    }

    private fun utilLabelFor(spec: String): String = when (spec.lowercase()) {
        "controls" -> "Device Control"
        "cast" -> "Smart View"
        "dnd" -> "Modes"
        "quickshare" -> "Quick Share"
        "wallet" -> "Wallet"
        "qr_code_scanner" -> "QR Scanner"
        "screenrecord" -> "Screen Record"
        "settings" -> "Settings"
        else -> friendlyToggleName(spec)
    }

    private fun buildUtilityCard(dark: Boolean, accent: Int, tokens: com.qsstudio.app.config.ThemeTokens): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val gap = sdp(10f)
        val h = sdp(50f)

        fun makeUtilPill(spec: String): View {
            val label = utilLabelFor(spec)
            val icon = if (spec.equals("settings", true)) BentoIcon.SETTINGS else iconForSpec(spec)
            val cardBg = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), h * 0.5f, dark)
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = cardBg
                setPadding(sdp(12f), 0, sdp(12f), 0)
                applyIosShadow(this, 6f, if (dark) 30 else 16)
                addView(
                    ImageView(context).apply {
                        setImageDrawable(BentoIconDrawable.forContext(context, icon, OneUiSemanticColors.primaryText(dark)))
                    },
                    LinearLayout.LayoutParams(sdp(18f), sdp(18f)).apply { marginEnd = sdp(8f) }
                )
                addView(TextView(context).apply {
                    text = label
                    setTextColor(OneUiSemanticColors.primaryText(dark))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                attachPress(this)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    when (spec.lowercase()) {
                        "settings" -> bridge.openSettings()
                        "quickshare" -> bridge.openQuickShare()
                        "dnd" -> bridge.openTileDialog("dnd")
                        else -> bridge.clickTile(spec)
                    }
                }
                setOnLongClickListener {
                    if (spec.equals("settings", true)) bridge.openCustomizerApp()
                    else bridge.openTileSettings(spec)
                    true
                }
            }
        }

        row.addView(makeUtilPill(config.oneUiUtilLeftSpec), LinearLayout.LayoutParams(0, h, 1f).apply { marginEnd = gap / 2 })
        row.addView(makeUtilPill(config.oneUiUtilRightSpec), LinearLayout.LayoutParams(0, h, 1f).apply { marginStart = gap / 2 })
        return row
    }

    // -------------------------------------------------------------------------
    // ONE UI 9.0 & 9.5 MODULAR GLASS BUILDERS
    // -------------------------------------------------------------------------
    private fun oneUiFriendlyLabel(spec: String): String = when (spec.lowercase()) {
        "wifi", "internet" -> "Wi-Fi"
        "bt", "bluetooth" -> "Bluetooth"
        "cell", "mobile_data" -> "Mobile data"
        "airplane", "aeroplane" -> "Airplane"
        "rotation" -> "Auto-rotate"
        "flashlight", "torch" -> "Flashlight"
        "night", "night_display" -> "Eye comfort shield"
        "dark" -> "Dark mode"
        "reduce_brightness" -> "Extra dim"
        "screenrecord", "screen_record" -> "Screen recorder"
        "quickshare" -> "Quick Share"
        "cast" -> "Smart View"
        "controls" -> "Device control"
        "dnd", "modes" -> "Modes"
        "battery" -> "Power saving"
        "hotspot" -> "Mobile Hotspot"
        "sound" -> "Sound"
        else -> friendlyToggleName(spec)
    }

    private fun oneUiDefaultSubtitle(spec: String): String = when (spec.lowercase()) {
        "cast" -> "Mirror screen"
        "quickshare" -> "Everyone"
        "controls" -> "SmartThings"
        else -> ""
    }

    private fun makeStandaloneCircle(
        spec: String,
        sizePx: Int,
        iconPx: Int,
        dark: Boolean
    ): View {
        val cBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(OneUiSemanticColors.standaloneCircleFill(dark, config.oneUiSurfaceMode))
            setStroke((0.85f * density).roundToInt().coerceAtLeast(1), OneUiSemanticColors.cardStroke(dark, config.oneUiSurfaceMode))
        }
        val iconDr = BentoIconDrawable.forContext(context, iconForSpec(spec), OneUiSemanticColors.primaryText(dark))
        val nativeIcon = if (spec.startsWith("custom(", true)) bridge.readCustomTileIcon(spec) else null
        val iv = ImageView(context).apply { setImageDrawable(nativeIcon ?: iconDr) }
        val dummyLbl = TextView(context).apply { visibility = View.GONE }
        val circle = FrameLayout(context).apply {
            background = cBg
            applyIosShadow(this, 6f, if (dark) 28 else 16)
            addView(iv, LayoutParams(iconPx, iconPx, Gravity.CENTER))
            attachPress(this)
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                if (spec.equals("sound", true)) {
                    bridge.setRingerModeIndex((bridge.getRingerModeIndex() + 1) % 3)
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
                } else if (spec.equals("wifi", true) || spec.equals("bt", true) || spec.equals("cell", true)) {
                    bridge.openTileDialog(spec)
                } else {
                    bridge.openTileSettings(spec)
                }
                true
            }
        }
        toggleHolders.add(ToggleHolder(spec, true, circle, cBg, iv, iconDr, dummyLbl, nativeIcon))
        return circle
    }

    private fun makeInlineDockedToggle(spec: String, title: String, dark: Boolean, accent: Int): View {
        val badgeSz = sdp(36f)
        val badgeBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(OneUiSemanticColors.inactiveTileFill(dark))
        }
        val iconDr = BentoIconDrawable.forContext(context, iconForSpec(spec), OneUiSemanticColors.primaryText(dark))
        val iv = ImageView(context).apply { setImageDrawable(iconDr) }
        val badge = FrameLayout(context).apply {
            background = badgeBg
            addView(iv, LayoutParams(sdp(18f), sdp(18f), Gravity.CENTER))
        }
        val titleTv = TextView(context).apply {
            text = title
            setTextColor(OneUiSemanticColors.primaryText(dark))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(sdp(9f), 0, 0, 0)
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(badge, LinearLayout.LayoutParams(badgeSz, badgeSz))
            addView(titleTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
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
        actionPillHolders.add(ActionPillHolder(spec, title, "", null, badge, badgeBg, iv, iconDr, titleTv, null))
        return row
    }

    private fun makeActionPill(
        spec: String,
        heightPx: Int,
        dark: Boolean,
        accent: Int,
        showSubtitle: Boolean = true
    ): View {
        val label = oneUiFriendlyLabel(spec)
        val defSub = oneUiDefaultSubtitle(spec)
        val cardBg = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), heightPx * 0.5f, dark)
        val badgeSz = (heightPx - sdp(16f)).coerceIn(sdp(34f), sdp(42f))
        val badgeBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(OneUiSemanticColors.inactiveBadge(dark))
        }
        val iconDr = BentoIconDrawable.forContext(context, iconForSpec(spec), OneUiSemanticColors.primaryText(dark))
        val iv = ImageView(context).apply { setImageDrawable(iconDr) }
        val badge = FrameLayout(context).apply {
            background = badgeBg
            addView(iv, LayoutParams(sdp(18f), sdp(18f), Gravity.CENTER))
        }
        val titleTv = TextView(context).apply {
            text = label
            setTextColor(OneUiSemanticColors.primaryText(dark))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val subTv = if (showSubtitle) {
            TextView(context).apply {
                text = defSub
                setTextColor(OneUiSemanticColors.secondaryText(dark))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.6f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                setPadding(0, sdp(1.5f), 0, 0)
                visibility = if (defSub.isNotEmpty()) View.VISIBLE else View.GONE
            }
        } else null
        val txtCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sdp(10f), 0, sdp(4f), 0)
            addView(titleTv)
            if (subTv != null) addView(subTv)
        }
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg
            setPadding(sdp(9f), 0, sdp(11f), 0)
            applyIosShadow(this, 6f, if (dark) 28 else 15)
            addView(badge, LinearLayout.LayoutParams(badgeSz, badgeSz))
            addView(txtCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            attachPress(this)
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                when (spec.lowercase()) {
                    "settings" -> bridge.openSettings()
                    "quickshare" -> bridge.openQuickShare()
                    "controls", "cast" -> bridge.clickTile(spec)
                    "sound" -> bridge.setRingerModeIndex((bridge.getRingerModeIndex() + 1) % 3)
                    else -> bridge.toggleTileDirect(spec)
                }
                post { refreshTile(spec) }
                postDelayed({ refreshTile(spec) }, 180L)
                postDelayed({ refreshTile(spec) }, 500L)
            }
            setOnLongClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                when (spec.lowercase()) {
                    "flashlight", "torch" -> bridge.openTorchDialog(this)
                    "settings" -> bridge.openCustomizerApp()
                    "dnd", "modes", "wifi", "bt" -> bridge.openTileDialog(spec)
                    else -> bridge.openTileSettings(spec)
                }
                true
            }
        }
        actionPillHolders.add(ActionPillHolder(spec, label, defSub, cardBg, badge, badgeBg, iv, iconDr, titleTv, subTv))
        return pill
    }

    /** One UI 9.0 / 9.5 4x2 Frosted Glass Toggles Dock with bottom pull handle & horizontal paging. */
    private fun buildOneUi9TogglesDock(
        specs: List<String>,
        dark: Boolean,
        accent: Int
    ): View {
        val cardBg = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), oneUiCardRadiusPx(), dark)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(sdp(10f), sdp(13f), sdp(10f), sdp(10f))
            applyIosShadow(this, 6f, if (dark) 30 else 16)
        }
        val chunks = if (specs.isEmpty()) listOf(emptyList()) else specs.chunked(8)
        val circleSz = sdp(46f)
        val iconSz = sdp(21f)

        fun buildDockPage(chunk: List<String>): LinearLayout {
            val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            for (r in 0 until 2) {
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until 4) {
                    val spec = chunk.getOrNull(r * 4 + c)
                    val cell = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(sdp(2f), sdp(2f), sdp(2f), sdp(2f))
                    }
                    if (spec != null) {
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
                        attachPress(cell)
                        cell.setOnClickListener {
                            if (config.sliderHaptics) BentoMotion.performHaptic(cell, BentoMotion.HapticKind.TOGGLE_ON)
                            if (spec.equals("sound", true)) {
                                bridge.setRingerModeIndex((bridge.getRingerModeIndex() + 1) % 3)
                            } else {
                                bridge.toggleTileDirect(spec)
                            }
                            post { refreshTile(spec) }
                            postDelayed({ refreshTile(spec) }, 180L)
                            postDelayed({ refreshTile(spec) }, 500L)
                        }
                        cell.setOnLongClickListener {
                            if (config.sliderHaptics) BentoMotion.performHaptic(cell, BentoMotion.HapticKind.LONG_PRESS)
                            if (spec.equals("flashlight", true) || spec.equals("torch", true)) {
                                bridge.openTorchDialog(circle)
                            } else {
                                bridge.openTileSettings(spec)
                            }
                            true
                        }
                        val lbl = TextView(context).apply {
                            text = oneUiFriendlyLabel(spec)
                            setTextColor(OneUiSemanticColors.primaryText(dark))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            gravity = Gravity.CENTER
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            includeFontPadding = false
                            setPadding(sdp(2f), sdp(5f), sdp(2f), 0)
                            visibility = if (config.tileShowLabel) View.VISIBLE else View.GONE
                        }
                        cell.addView(circle, LinearLayout.LayoutParams(circleSz, circleSz))
                        cell.addView(lbl, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                        toggleHolders.add(ToggleHolder(spec, false, circle, cBg, iv, iconDr, lbl, nativeIcon))
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                }
                grid.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    if (r > 0) topMargin = sdp(10f)
                })
            }
            return grid
        }

        if (chunks.size > 1) {
            val pager = QsHorizontalPager(context).apply {
                onPageChanged = { pg -> updateToggleDots(pg) }
                onScrollProgress = { pos -> updateToggleDotsContinuous(pos) }
            }
            pager.setPages(chunks.map { buildDockPage(it) }, 0)
            togglesPager = pager
            card.addView(pager, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val dots = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, sdp(8f), 0, sdp(2f))
            }
            chunks.indices.forEach { i ->
                val d = View(context).apply { setOnClickListener { pager.setCurrentPage(i, smooth = true) } }
                toggleDotViews.add(d)
                dots.addView(d, LinearLayout.LayoutParams(sdp(6f), sdp(5f)).apply { if (i > 0) marginStart = sdp(6f) })
            }
            card.addView(dots)
            updateToggleDots(0)
        } else {
            card.addView(buildDockPage(specs), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            val handle = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(if (dark) Color.argb(95, 255, 255, 255) else Color.argb(72, 24, 28, 36))
                    cornerRadius = 999f
                }
            }
            card.addView(handle, LinearLayout.LayoutParams(sdp(32f), sdp(3.5f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = sdp(9f)
                bottomMargin = sdp(1f)
            })
        }
        return card
    }

    /** One UI 9.0 2x2 Square Dynamic Album-Art Media Card with glowing waveform seekbar. */
    private fun buildOneUi9SquareMediaCard(dark: Boolean, accent: Int, heightPx: Int): View {
        val rPx = oneUiCardRadiusPx()
        val cardBg = makeOneUiCardBg(
            if (dark) Color.argb(196, 20, 24, 34) else Color.argb(230, 246, 249, 254),
            rPx,
            dark
        )
        mediaCardBg = cardBg

        val root = FrameLayout(context).apply {
            background = cardBg
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            applyIosShadow(this, 8f, if (dark) 36 else 18)
            attachPress(this)
            setOnClickListener {
                if (config.mediaPopupOnLongPress) bridge.openMediaApp()
                else openExpandedMedia(accent, this)
            }
            setOnLongClickListener {
                if (config.mediaPopupOnLongPress) openExpandedMedia(accent, this)
                else bridge.openMediaApp()
                true
            }
        }

        val artBg = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.58f
        }
        mediaSquareArtView = artBg
        root.addView(artBg, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val scrim = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    if (dark) Color.argb(80, 10, 14, 22) else Color.argb(46, 240, 245, 252),
                    if (dark) Color.argb(195, 10, 14, 22) else Color.argb(190, 242, 246, 252)
                )
            )
        }
        root.addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sdp(13f), sdp(12f), sdp(13f), sdp(10f))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val fg = OneUiSemanticColors.primaryText(dark)
        val sub = OneUiSemanticColors.secondaryText(dark)

        val thumbIv = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(OneUiSemanticColors.inactiveTileFill(dark))
                cornerRadius = sdpF(10f)
            }
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            val p = sdp(6f)
            setPadding(p, p, p, p)
            setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, fg))
        }
        mediaArtView = thumbIv
        topRow.addView(thumbIv, LinearLayout.LayoutParams(sdp(30f), sdp(30f)))
        topRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        val outBtn = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (dark) Color.argb(56, 255, 255, 255) else Color.argb(30, 20, 28, 40))
            }
            addView(
                ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, fg))
                },
                LayoutParams(sdp(15f), sdp(15f), Gravity.CENTER)
            )
            attachPress(this)
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                bridge.openMediaOutput()
            }
        }
        topRow.addView(outBtn, LinearLayout.LayoutParams(sdp(28f), sdp(28f)))
        col.addView(topRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        col.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))

        val tTv = TextView(context).apply {
            text = "No media"
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val aTv = TextView(context).apply {
            text = "Tap to play"
            setTextColor(sub)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.6f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, sdp(1.5f), 0, 0)
        }
        mediaTitleTv = tTv
        mediaArtistTv = aTv
        col.addView(tTv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        col.addView(aTv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val wave = OneUiWaveformBar(context, dark, accent).apply {
            onSeek = { frac ->
                if (mediaDurationMs > 0L) {
                    bridge.seekMedia((mediaDurationMs * frac).toLong())
                    postDelayed({ refreshMedia() }, 180L)
                }
            }
        }
        mediaWaveformBar = wave
        col.addView(wave, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, sdp(22f)).apply { topMargin = sdp(4f) })

        val timeRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val eTv = TextView(context).apply {
            text = "0:00"
            setTextColor(sub)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.2f)
            fontFeatureSettings = "tnum"
        }
        val dTv = TextView(context).apply {
            text = "0:00"
            setTextColor(sub)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.2f)
            fontFeatureSettings = "tnum"
            gravity = Gravity.END
        }
        mediaElapsedTv = eTv
        mediaTotalTv = dTv
        timeRow.addView(eTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(dTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        col.addView(timeRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val ctrlRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, sdp(4f), 0, 0)
        }
        val prevBtn = makeMediaBtn(BentoIcon.PREV, sdp(18f), fg) {
            bridge.mediaPrev(); postDelayed({ refreshMedia() }, 180L)
        }
        val playBtn = makeMediaBtn(BentoIcon.PLAY, sdp(22f), fg) {
            bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 160L)
        }
        mediaPlayIcon = playBtn
        val nextBtn = makeMediaBtn(BentoIcon.NEXT, sdp(18f), fg) {
            bridge.mediaNext(); postDelayed({ refreshMedia() }, 180L)
        }
        ctrlRow.addView(prevBtn, LinearLayout.LayoutParams(0, sdp(28f), 1f))
        ctrlRow.addView(playBtn, LinearLayout.LayoutParams(0, sdp(30f), 1f))
        ctrlRow.addView(nextBtn, LinearLayout.LayoutParams(0, sdp(28f), 1f))
        col.addView(ctrlRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        root.addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        root.minimumHeight = heightPx
        return root
    }

    /** One UI 9.5 Sleek 4x1 "Play last song" / Live Media Bar with inline output & waveform. */
    private fun buildOneUi95SlimMediaBar(dark: Boolean, accent: Int): View {
        val h = sdp(58f)
        val cardBg = makeOneUiCardBg(OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode), h * 0.5f, dark)
        mediaCardBg = cardBg
        val fg = OneUiSemanticColors.primaryText(dark)
        val sub = OneUiSemanticColors.secondaryText(dark)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg
            setPadding(sdp(10f), sdp(7f), sdp(10f), sdp(7f))
            applyIosShadow(this, 6f, if (dark) 30 else 16)
            attachPress(this)
            setOnClickListener {
                if (config.mediaPopupOnLongPress) bridge.openMediaApp()
                else openExpandedMedia(accent, this)
            }
            setOnLongClickListener {
                if (config.mediaPopupOnLongPress) openExpandedMedia(accent, this)
                else bridge.openMediaApp()
                true
            }
        }

        val artIv = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(OneUiSemanticColors.inactiveTileFill(dark))
            }
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            val p = sdp(10f)
            setPadding(p, p, p, p)
            setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, fg))
        }
        mediaArtView = artIv
        row.addView(artIv, LinearLayout.LayoutParams(sdp(42f), sdp(42f)))

        val midCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sdp(10f), 0, sdp(8f), 0)
        }
        val tTv = TextView(context).apply {
            text = "Play last song"
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val aTv = TextView(context).apply {
            text = "Tap to open player"
            setTextColor(sub)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, sdp(1.5f), 0, 0)
        }
        mediaTitleTv = tTv
        mediaArtistTv = aTv
        midCol.addView(tTv)
        midCol.addView(aTv)
        row.addView(midCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val playBtn = makeMediaBtn(BentoIcon.PLAY, sdp(20f), fg) {
            bridge.mediaPlayPause(); postDelayed({ refreshMedia() }, 160L)
        }
        mediaPlayIcon = playBtn
        val nextBtn = makeMediaBtn(BentoIcon.NEXT, sdp(17f), fg) {
            bridge.mediaNext(); postDelayed({ refreshMedia() }, 180L)
        }
        val outBtn = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(OneUiSemanticColors.inactiveTileFill(dark))
            }
            addView(
                ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, fg))
                },
                LayoutParams(sdp(16f), sdp(16f), Gravity.CENTER)
            )
            attachPress(this)
            setOnClickListener {
                if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                bridge.openMediaOutput()
            }
        }
        row.addView(playBtn, LinearLayout.LayoutParams(sdp(32f), sdp(32f)))
        row.addView(nextBtn, LinearLayout.LayoutParams(sdp(30f), sdp(30f)).apply { marginEnd = sdp(4f) })
        row.addView(outBtn, LinearLayout.LayoutParams(sdp(34f), sdp(34f)))
        return row
    }

    private fun makeOneUi9VerticalSlider(isVol: Boolean, dark: Boolean, accent: Int, capW: Int): VerticalSliderView =
        VerticalSliderView(context, if (isVol) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS).apply {
            oneUiStyle = true
            oneUiDark = dark
            oneUiAccentColor = accent
            oneUiUseAccentFill = config.oneUiAccentSliders
            showOneUiPercent = config.oneUiShowSliderPercent
            cornerRadiusPx = capW * 0.5f
            iconSizePx = sdpF(21f)
            hapticsEnabled = config.sliderHaptics
            accidentalTouchGuard = config.accidentalTouchGuard
            progress = if (isVol) bridge.getVolumeProgress() else bridge.getBrightnessProgress()
            onProgressChange = { p, fromUser ->
                if (fromUser) {
                    if (isVol) bridge.setVolumeProgress(p) else bridge.setBrightnessProgress(p, forceWrite = false)
                }
            }
            onProgressCommit = { p ->
                if (isVol) bridge.setVolumeProgress(p) else bridge.setBrightnessProgress(p, forceWrite = true)
            }
            onIconTap = {
                if (isVol) {
                    bridge.toggleVolumeMute()
                } else {
                    bridge.toggleAutoBrightness()
                }
                postDelayed({ refreshSliders() }, 80L)
            }
            onOneUiLongPress = {
                if (isVol) {
                    OneUiExpandedOverlay.showVolumeMixer(context, bridge, this, dark, accent, config.sliderHaptics) { refreshSliders() }
                } else {
                    OneUiExpandedOverlay.showBrightnessMenu(context, bridge, this, dark, accent, config.sliderHaptics) { refreshSliders() }
                }
            }
        }

    /**
     * ONE UI 9.0 LAYOUT (Modular Glass — matches One UI 9.0 right-phone reference):
     * 1) 4 standalone floating quick circles (Wi-Fi, Bluetooth, Airplane, Location)
     * 2) 4x2 Frosted Glass Toggles Dock with bottom pull handle (paged)
     * 3) Split Hero Row: Left = Brightness & Volume vertical glass capsules | Right = 2x2 Waveform Media Card
     * 4) Detached Companion Row: Sound & Mobile Data circles + Dark Mode pill
     * 5) Bottom Customizable Shortcut Pills
     */
    private fun buildOneUi90Cards(
        toggles: List<String>,
        dark: Boolean,
        accent: Int,
        tokens: com.qsstudio.app.config.ThemeTokens
    ): List<View> {
        val views = mutableListOf<View>()
        val gap = sdp(10f)

        // Row 1: 4 standalone floating circular tiles directly on the wallpaper blur
        val topSpecs = listOf("wifi", "bt", "airplane", "location")
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val topCircleSz = sdp(64f)
        topSpecs.forEach { spec ->
            val slot = FrameLayout(context).apply { clipChildren = false; clipToPadding = false }
            slot.addView(makeStandaloneCircle(spec, topCircleSz, sdp(26f), dark), LayoutParams(topCircleSz, topCircleSz, Gravity.CENTER))
            topRow.addView(slot, LinearLayout.LayoutParams(0, topCircleSz, 1f))
        }
        views.add(topRow)

        // Row 2: 4x2 Frosted Glass Toggles Dock (excluding the top 4 & bottom detached companions)
        val topKeys = topSpecs.map { BentoItem.canonicalKey(it) }.toSet()
        val dockSpecs = (toggles + listOf("rotation", "hotspot", "battery", "screenrecord", "quickshare", "night", "flashlight", "sync"))
            .distinctBy { BentoItem.canonicalKey(it) }
            .filter { BentoItem.canonicalKey(it) !in topKeys }
        views.add(buildOneUi9TogglesDock(dockSpecs, dark, accent))

        // Row 3: Split Hero Row — Vertical Brightness & Volume Capsules + 2x2 Waveform Media Card
        val heroH = sdp(168f)
        val heroRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val slidersHalf = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val capW = sdp(66f)
        val bSl = makeOneUi9VerticalSlider(isVol = false, dark = dark, accent = accent, capW = capW)
        val vSl = makeOneUi9VerticalSlider(isVol = true, dark = dark, accent = accent, capW = capW)
        brightSlider = bSl
        volSlider = vSl
        slidersHalf.addView(bSl, LinearLayout.LayoutParams(0, heroH, 1f).apply { marginEnd = gap / 2 })
        slidersHalf.addView(vSl, LinearLayout.LayoutParams(0, heroH, 1f).apply { marginStart = gap / 2 })

        val mediaBox = buildOneUi9SquareMediaCard(dark, accent, heroH)
        heroRow.addView(slidersHalf, LinearLayout.LayoutParams(0, heroH, 1f).apply { marginEnd = gap / 2 })
        heroRow.addView(mediaBox, LinearLayout.LayoutParams(0, heroH, 1f).apply { marginStart = gap / 2 })
        views.add(heroRow)

        // Row 4: Detached Companion Row (Sound + Mobile Data standalone circles + Dark Mode 2x1 pill)
        val compH = sdp(58f)
        val compRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val leftCircles = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        listOf("sound", "cell").forEach { sp ->
            val slot = FrameLayout(context).apply { clipChildren = false; clipToPadding = false }
            slot.addView(makeStandaloneCircle(sp, compH, sdp(24f), dark), LayoutParams(compH, compH, Gravity.CENTER))
            leftCircles.addView(slot, LinearLayout.LayoutParams(0, compH, 1f))
        }
        compRow.addView(leftCircles, LinearLayout.LayoutParams(0, compH, 1f).apply { marginEnd = gap / 2 })
        compRow.addView(makeActionPill("dark", compH, dark, accent, showSubtitle = true), LinearLayout.LayoutParams(0, compH, 1f).apply { marginStart = gap / 2 })
        views.add(compRow)

        // Row 5: Bottom customizable One UI 9 utility pills
        val utilH = sdp(54f)
        val utilRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        utilRow.addView(makeActionPill(config.oneUiUtilLeftSpec, utilH, dark, accent, showSubtitle = true), LinearLayout.LayoutParams(0, utilH, 1f).apply { marginEnd = gap / 2 })
        utilRow.addView(makeActionPill(config.oneUiUtilRightSpec, utilH, dark, accent, showSubtitle = true), LinearLayout.LayoutParams(0, utilH, 1f).apply { marginStart = gap / 2 })
        views.add(utilRow)

        return views
    }

    /**
     * ONE UI 9.5 LAYOUT (Bento Hybrid — matches freeform modular glass references):
     * 1) Wi-Fi & Bluetooth sleek translucent stadium pills
     * 2) Asymmetric Bento Hero: Left = Vertical Brightness/Volume + detached Sound & Dark mode circles | Right = 3 stacked 2x1 action pills
     * 3) Sleek 4x1 "Play last song" / Live Media Pill
     * 4) Smart View (Mirror screen) + Quick Share (Everyone) pills
     * 5) 4x2 Frosted Glass Toggles Dock with bottom handle
     */
    private fun buildOneUi95Cards(
        toggles: List<String>,
        dark: Boolean,
        accent: Int,
        tokens: com.qsstudio.app.config.ThemeTokens
    ): List<View> {
        val views = mutableListOf<View>()
        val gap = sdp(10f)

        // Row 1: Wi-Fi & Bluetooth translucent stadium pills
        views.add(buildConnectivityCard(dark, accent, tokens))

        // Row 2: Asymmetric Bento Hero
        val pillH = sdp(56f)
        val heroRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }

        // Left half: 2 tall vertical sliders + 2 detached circular buttons right underneath
        val leftHalf = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val slidersRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val slH = sdp(120f)
        val capW = sdp(64f)
        val bSl = makeOneUi9VerticalSlider(isVol = false, dark = dark, accent = accent, capW = capW)
        val vSl = makeOneUi9VerticalSlider(isVol = true, dark = dark, accent = accent, capW = capW)
        brightSlider = bSl
        volSlider = vSl
        slidersRow.addView(bSl, LinearLayout.LayoutParams(0, slH, 1f).apply { marginEnd = gap / 2 })
        slidersRow.addView(vSl, LinearLayout.LayoutParams(0, slH, 1f).apply { marginStart = gap / 2 })
        leftHalf.addView(slidersRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, slH))

        val subCirclesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val subSz = sdp(58f)
        listOf("sound", "dark").forEach { sp ->
            val slot = FrameLayout(context).apply { clipChildren = false; clipToPadding = false }
            slot.addView(makeStandaloneCircle(sp, subSz, sdp(23f), dark), LayoutParams(subSz, subSz, Gravity.CENTER))
            subCirclesRow.addView(slot, LinearLayout.LayoutParams(0, subSz, 1f))
        }
        leftHalf.addView(subCirclesRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, subSz).apply { topMargin = gap })

        // Right half: 3 stacked 2x1 action pills
        val rightHalf = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        listOf("rotation", "screenrecord", "reduce_brightness").forEachIndexed { idx, sp ->
            rightHalf.addView(
                makeActionPill(sp, pillH, dark, accent, showSubtitle = false),
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, pillH).apply { if (idx > 0) topMargin = gap }
            )
        }
        heroRow.addView(leftHalf, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = gap / 2 })
        heroRow.addView(rightHalf, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = gap / 2 })
        views.add(heroRow)

        // Row 3: Sleek 4x1 Media Bar
        views.add(buildOneUi95SlimMediaBar(dark, accent))

        // Row 4: Smart View & Quick Share pills
        val midPillH = sdp(54f)
        val midRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        midRow.addView(makeActionPill(config.oneUiUtilRightSpec, midPillH, dark, accent, showSubtitle = true), LinearLayout.LayoutParams(0, midPillH, 1f).apply { marginEnd = gap / 2 })
        midRow.addView(makeActionPill("quickshare", midPillH, dark, accent, showSubtitle = true), LinearLayout.LayoutParams(0, midPillH, 1f).apply { marginStart = gap / 2 })
        views.add(midRow)

        // Row 5: Bottom 4x2 Frosted Toggles Dock
        val usedKeys = setOf("wifi", "bt", "sound", "dark", "rotation", "screenrecord", "reduce_brightness", "quickshare", BentoItem.canonicalKey(config.oneUiUtilRightSpec))
        val dockSpecs = (toggles + listOf("cell", "airplane", "flashlight", "location", "battery", "hotspot", "night", "dnd"))
            .distinctBy { BentoItem.canonicalKey(it) }
            .filter { BentoItem.canonicalKey(it) !in usedKeys }
        views.add(buildOneUi9TogglesDock(dockSpecs, dark, accent))

        // Row 6: Modes + Device control pills
        val botRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        botRow.addView(makeActionPill("dnd", midPillH, dark, accent, showSubtitle = true), LinearLayout.LayoutParams(0, midPillH, 1f).apply { marginEnd = gap / 2 })
        botRow.addView(makeActionPill(config.oneUiUtilLeftSpec, midPillH, dark, accent, showSubtitle = true), LinearLayout.LayoutParams(0, midPillH, 1f).apply { marginStart = gap / 2 })
        views.add(botRow)

        return views
    }

    // -------------------------------------------------------------------------
    // LIVE STATE REFRESH
    // -------------------------------------------------------------------------
    fun refreshAllStates() {
        ensureBuilt()
        if (isEditing) return
        clockTv?.text = formatTimeNow()
        dateTv?.text = formatDateNow()
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        connHolders.forEach { applyConnHolder(it, bridge.readTileState(it.spec), dark, accent, animate = false) }
        toggleHolders.forEach { applyToggleHolder(it, dark, accent, animate = false) }
        actionPillHolders.forEach { applyActionPillHolder(it, dark, accent, animate = false) }
        refreshSliders()
        refreshMedia()
    }

    fun refreshTile(spec: String) {
        if (isEditing) return
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        val key = BentoItem.canonicalKey(spec)
        connHolders.filter { it.spec.equals(spec, true) || BentoItem.canonicalKey(it.spec) == key }
            .forEach { applyConnHolder(it, bridge.readTileState(it.spec), dark, accent, animate = true) }
        toggleHolders.filter { it.spec.equals(spec, true) || BentoItem.canonicalKey(it.spec) == key }
            .forEach { applyToggleHolder(it, dark, accent, animate = true) }
        actionPillHolders.filter { it.spec.equals(spec, true) || BentoItem.canonicalKey(it.spec) == key }
            .forEach { applyActionPillHolder(it, dark, accent, animate = true) }
        if (spec.equals("auto_brightness", true)) refreshSliders()
    }

    fun refreshSliders() {
        if (isEditing) return
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val accent = pal.accent
        brightSlider?.progress = bridge.getBrightnessProgress()
        volSlider?.progress = bridge.getVolumeProgress()
        val autoOn = bridge.isAutoBrightnessEnabled()
        autoBtnBg?.setColor(if (autoOn) accent else OneUiSemanticColors.inactiveTileFill(dark))
        autoIconDr?.iconTint = if (autoOn) pal.activeIcon else OneUiSemanticColors.primaryText(dark)
        autoIconDr?.invalidateSelf()
    }

    fun refreshMedia() {
        if (isEditing || mediaPlayIcon == null) return
        applyMediaState(bridge.readMediaState())
    }

    private fun fmtMediaTime(ms: Long): String {
        val sec = (ms.coerceAtLeast(0L) / 1000L)
        return String.format(Locale.US, "%d:%02d", sec / 60L, sec % 60L)
    }

    fun applyMediaState(m: MediaUiState) {
        if (isEditing) return
        val pal = config.resolvePalette(context)
        val dark = pal.isDark
        val hasTrack = !m.title.isNullOrBlank()
        mediaTitleTv?.text = if (hasTrack) m.title else if (config.oneUiLayoutStyle == 2) "Play last song" else "No media playing"
        mediaArtistTv?.text = m.artist?.takeIf { it.isNotBlank() } ?: if (hasTrack) "" else "Tap to open player"
        mediaDurationMs = m.durationMs

        if (m.playing != lastMediaPlaying || mediaPlayIcon?.drawable == null) {
            lastMediaPlaying = m.playing
            val ic = if (m.playing) BentoIcon.PAUSE else BentoIcon.PLAY
            mediaPlayIcon?.setImageDrawable(BentoIconDrawable.forContext(context, ic, OneUiSemanticColors.primaryText(dark)))
        }

        if (hasTrack && m.durationMs > 0L) {
            val frac = (m.positionMs.toFloat() / m.durationMs.toFloat()).coerceIn(0f, 1f)
            if (mediaScrubber?.isDragging != true) mediaScrubber?.progress = frac
            if (mediaWaveformBar?.isDragging != true) mediaWaveformBar?.progress = frac
            mediaElapsedTv?.text = fmtMediaTime(m.positionMs)
            mediaTotalTv?.text = fmtMediaTime(m.durationMs)
        } else {
            mediaScrubber?.progress = 0f
            mediaWaveformBar?.progress = 0f
            mediaElapsedTv?.text = "0:00"
            mediaTotalTv?.text = "0:00"
        }
        mediaWaveformBar?.isPlaying = m.playing

        val art = m.art
        val gen = if (art != null && !art.isRecycled) runCatching { art.generationId }.getOrDefault(System.identityHashCode(art)) else 0
        if (gen != lastMediaArtGen) {
            lastMediaArtGen = gen
            val iv = mediaArtView
            val sqBg = mediaSquareArtView
            val baseFill = OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode)
            if (art != null && !art.isRecycled) {
                val proc = MediaArtUtils.process(art, config.mediaTrimLetterbox, baseFill)
                iv?.setPadding(0, 0, 0, 0)
                iv?.setImageBitmap(proc.croppedThumb)
                sqBg?.setImageBitmap(proc.croppedThumb)
                mediaWaveformBar?.accentColor = proc.vibrantColor
                val dom = proc.dominantColor
                if (sqBg == null) {
                    val tinted = if (dark) blendColor(baseFill, dom, 0.22f) else blendColor(baseFill, dom, 0.08f)
                    mediaCardBg?.setColor(tinted)
                }
            } else {
                val p = sdp(if (sqBg != null) 6f else 12f)
                iv?.setPadding(p, p, p, p)
                iv?.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, OneUiSemanticColors.primaryText(dark)))
                sqBg?.setImageDrawable(null)
                mediaWaveformBar?.accentColor = pal.accent
                if (sqBg == null) mediaCardBg?.setColor(baseFill)
            }
        }
    }

    private fun animateDrawableColor(
        bg: GradientDrawable,
        fromColor: Int,
        toColor: Int,
        initialized: Boolean,
        animate: Boolean,
        prevAnim: ValueAnimator?,
        onUpdateColor: (Int) -> Unit,
        onStoreAnim: (ValueAnimator?) -> Unit,
        popTarget: View?
    ) {
        if (!animate || !initialized || fromColor == toColor) {
            prevAnim?.cancel()
            onStoreAnim(null)
            onUpdateColor(toColor)
            bg.setColor(toColor)
            return
        }
        prevAnim?.cancel()
        val anim = ValueAnimator.ofArgb(fromColor, toColor).apply {
            duration = 190L
            interpolator = BentoMotion.emphasizedDecel
            addUpdateListener {
                val c = it.animatedValue as Int
                onUpdateColor(c)
                bg.setColor(c)
            }
            start()
        }
        onStoreAnim(anim)
        popTarget?.let { v ->
            v.animate().cancel()
            v.scaleX = 0.90f
            v.scaleY = 0.90f
            v.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(OvershootInterpolator(1.35f)).start()
        }
    }

    private fun applyConnHolder(h: ConnPillHolder, st: TileUiState, dark: Boolean, accent: Int, animate: Boolean) {
        val active = st.active
        val baseCard = OneUiSemanticColors.cardFill(dark, config.oneUiSurfaceMode)
        val actVis = OneUiSemanticColors.resolveActiveVisual(h.spec, accent, config.oneUiActiveStyle, dark)
        h.cardBg.setColor(
            if (active && config.oneUiActiveStyle == 1) blendColor(baseCard, accent, if (dark) 0.14f else 0.07f)
            else baseCard
        )
        val targetBadgeCol = if (active) actVis.fill else OneUiSemanticColors.inactiveBadge(dark)
        val strokeW = if (active && actVis.stroke != Color.TRANSPARENT) sdp(1.6f).coerceAtLeast(2) else 0
        h.badgeBg.setStroke(strokeW, if (active) actVis.stroke else Color.TRANSPARENT)
        animateDrawableColor(
            bg = h.badgeBg,
            fromColor = h.curBgColor,
            toColor = targetBadgeCol,
            initialized = h.initialized,
            animate = animate,
            prevAnim = h.bgAnim,
            onUpdateColor = { h.curBgColor = it },
            onStoreAnim = { h.bgAnim = it },
            popTarget = h.badgeView
        )
        h.initialized = true
        h.iconDr.iconTint = if (active) actVis.icon else if (dark) Color.argb(195, 255, 255, 255) else Color.argb(185, 24, 28, 36)
        h.iconDr.invalidateSelf()
        h.titleTv.text = st.label
        h.subTv.text = st.subtitle.ifBlank { if (active) "Connected" else "Off" }
        h.chevron.visibility = if (active) View.VISIBLE else View.INVISIBLE
    }

    private fun applyActionPillHolder(h: ActionPillHolder, dark: Boolean, accent: Int, animate: Boolean) {
        val isSound = h.spec.equals("sound", true)
        val active: Boolean
        val subText: String
        if (isSound) {
            val rm = bridge.getRingerModeIndex()
            active = rm != 0
            val (ic, lbl) = when (rm) {
                0 -> BentoIcon.SILENT to "Mute"
                1 -> BentoIcon.VIBRATE to "Vibrate"
                else -> BentoIcon.SOUND to "Sound"
            }
            val actVis = OneUiSemanticColors.resolveActiveVisual(h.spec, accent, config.oneUiActiveStyle, dark)
            val ink = if (active) actVis.icon else OneUiSemanticColors.primaryText(dark)
            h.lastRingerMode = rm
            h.iconView.setImageDrawable(BentoIconDrawable.forContext(context, ic, ink))
            h.titleTv.text = lbl
            subText = if (rm == 0) "Muted" else if (rm == 1) "Vibrate" else "On"
        } else {
            val st = bridge.readTileState(h.spec)
            active = st.active
            h.titleTv.text = h.fallbackTitle
            subText = st.subtitle.ifBlank {
                if (h.defaultSubtitle.isNotEmpty()) h.defaultSubtitle
                else if (active) "On" else "Off"
            }
        }
        val actVis = OneUiSemanticColors.resolveActiveVisual(h.spec, accent, config.oneUiActiveStyle, dark)
        val targetBadge = if (active) actVis.fill else OneUiSemanticColors.inactiveBadge(dark)
        val strokeW = if (active && actVis.stroke != Color.TRANSPARENT) sdp(1.6f).coerceAtLeast(2) else 0
        h.badgeBg.setStroke(strokeW, if (active) actVis.stroke else Color.TRANSPARENT)
        animateDrawableColor(
            bg = h.badgeBg,
            fromColor = h.curBgColor,
            toColor = targetBadge,
            initialized = h.initialized,
            animate = animate,
            prevAnim = h.bgAnim,
            onUpdateColor = { h.curBgColor = it },
            onStoreAnim = { h.bgAnim = it },
            popTarget = h.badgeView
        )
        h.initialized = true
        if (!isSound) {
            h.iconDr.iconTint = if (active) actVis.icon else OneUiSemanticColors.primaryText(dark)
            h.iconDr.invalidateSelf()
        }
        h.subTv?.let { stv ->
            stv.text = subText
            stv.visibility = if (subText.isNotEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun applyToggleHolder(h: ToggleHolder, dark: Boolean, accent: Int, animate: Boolean) {
        val offFill = if (h.standalone) OneUiSemanticColors.standaloneCircleFill(dark, config.oneUiSurfaceMode) else OneUiSemanticColors.inactiveTileFill(dark)
        val offStrokeCol = if (h.standalone) OneUiSemanticColors.cardStroke(dark, config.oneUiSurfaceMode) else Color.TRANSPARENT
        val offStrokeW = if (h.standalone) (0.85f * density).roundToInt().coerceAtLeast(1) else 0

        if (h.spec.equals("sound", true)) {
            val rm = bridge.getRingerModeIndex()
            val active = rm != 0
            val (icon, lbl) = when (rm) {
                0 -> BentoIcon.SILENT to "Mute"
                1 -> BentoIcon.VIBRATE to "Vibrate"
                else -> BentoIcon.SOUND to "Sound"
            }
            val actVis = OneUiSemanticColors.resolveActiveVisual(h.spec, accent, config.oneUiActiveStyle, dark)
            val targetBg = if (active) actVis.fill else offFill
            if (active && actVis.stroke != Color.TRANSPARENT) {
                h.circleBg.setStroke(sdp(1.8f).coerceAtLeast(2), actVis.stroke)
            } else {
                h.circleBg.setStroke(offStrokeW, offStrokeCol)
            }
            animateDrawableColor(
                bg = h.circleBg,
                fromColor = h.curBgColor,
                toColor = targetBg,
                initialized = h.initialized,
                animate = animate,
                prevAnim = h.bgAnim,
                onUpdateColor = { h.curBgColor = it },
                onStoreAnim = { h.bgAnim = it },
                popTarget = h.circleView
            )
            h.initialized = true
            h.circleView.alpha = 1f
            val ink = if (active) actVis.icon else OneUiSemanticColors.primaryText(dark)
            h.lastRingerMode = rm
            h.iconView.setImageDrawable(BentoIconDrawable.forContext(context, icon, ink))
            h.labelTv.text = lbl
            return
        }
        val st = bridge.readTileState(h.spec)
        val active = st.active
        val actVis = OneUiSemanticColors.resolveActiveVisual(h.spec, accent, config.oneUiActiveStyle, dark)
        val targetBg = when {
            !st.available -> OneUiSemanticColors.disabledTileFill(dark)
            active -> actVis.fill
            else -> offFill
        }
        if (active && st.available && actVis.stroke != Color.TRANSPARENT) {
            h.circleBg.setStroke(sdp(1.8f).coerceAtLeast(2), actVis.stroke)
        } else {
            h.circleBg.setStroke(offStrokeW, offStrokeCol)
        }
        animateDrawableColor(
            bg = h.circleBg,
            fromColor = h.curBgColor,
            toColor = targetBg,
            initialized = h.initialized,
            animate = animate,
            prevAnim = h.bgAnim,
            onUpdateColor = { h.curBgColor = it },
            onStoreAnim = { h.bgAnim = it },
            popTarget = h.circleView
        )
        h.initialized = true
        h.circleView.alpha = if (st.available) 1f else 0.62f
        val ink = when {
            !st.available -> if (dark) OneUiSemanticColors.DISABLED_FG_DARK else OneUiSemanticColors.DISABLED_FG_LIGHT
            active -> actVis.icon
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
        h.labelTv.text = st.label.ifBlank { oneUiFriendlyLabel(h.spec) }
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

    private fun formatTimeNow(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    private fun formatDateNow(): String = SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).format(Date())

    /** Pure-Canvas One UI pill toggle switch for Cards visibility tab. */
    private class EditSwitchView(
        context: Context,
        private val activeColor: Int,
        private val isDark: Boolean
    ) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val rect = RectF()
        private var checked = false
        private var frac = 0f
        private var anim: ValueAnimator? = null

        fun setChecked(value: Boolean, animate: Boolean) {
            checked = value
            anim?.cancel()
            val target = if (value) 1f else 0f
            if (animate) {
                val start = frac
                anim = ValueAnimator.ofFloat(start, target).apply {
                    duration = 180L
                    interpolator = DecelerateInterpolator(1.5f)
                    addUpdateListener { frac = it.animatedValue as Float; invalidate() }
                    start()
                }
            } else {
                frac = target
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val off = if (isDark) Color.argb(90, 255, 255, 255) else Color.argb(72, 24, 28, 36)
            val a = (Color.alpha(off) + (Color.alpha(activeColor) - Color.alpha(off)) * frac).roundToInt()
            val r = (Color.red(off) + (Color.red(activeColor) - Color.red(off)) * frac).roundToInt()
            val g = (Color.green(off) + (Color.green(activeColor) - Color.green(off)) * frac).roundToInt()
            val b = (Color.blue(off) + (Color.blue(activeColor) - Color.blue(off)) * frac).roundToInt()
            trackPaint.color = Color.argb(a, r, g, b)
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, h * 0.5f, h * 0.5f, trackPaint)
            val pad = 3f * d
            val thumbR = (h * 0.5f - pad).coerceAtLeast(4f)
            val cx = pad + thumbR + (w - 2f * (pad + thumbR)) * frac
            canvas.drawCircle(cx, h * 0.5f, thumbR, thumbPaint)
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            super.onDetachedFromWindow()
        }
    }

    /** Compact 3 dp draggable timeline scrubber for One UI Card 3 Media Player. */
    private class OneUiThinScrubber(context: Context, private val dark: Boolean, accent: Int) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var downX = 0f
        private var downY = 0f
        private var axisRejected = false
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
            color = if (dark) Color.argb(215, 255, 255, 255) else accent
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 3f * d
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.WHITE else accent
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
                    downX = event.x
                    downY = event.y
                    isDragging = false
                    axisRejected = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (axisRejected) return false
                    if (!isDragging) {
                        val dx = abs(event.x - downX)
                        val dy = abs(event.y - downY)
                        if (dy > slop && dy > dx * 1.15f) {
                            axisRejected = true
                            parent?.requestDisallowInterceptTouchEvent(false)
                            return false
                        }
                        if (dx > slop * 0.85f && dx >= dy * 1.1f) {
                            isDragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    if (isDragging) {
                        progress = ((event.x - pad) / usable).coerceIn(0f, 1f)
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging) {
                        progress = ((event.x - pad) / usable).coerceIn(0f, 1f)
                        onSeek?.invoke(progress)
                    } else if (!axisRejected && abs(event.x - downX) <= slop && abs(event.y - downY) <= slop) {
                        progress = ((event.x - pad) / usable).coerceIn(0f, 1f)
                        onSeek?.invoke(progress)
                    }
                    isDragging = false
                    axisRejected = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    axisRejected = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    /** One UI 9.0 dynamic glowing waveform media progress visualizer + draggable seekbar. */
    private class OneUiWaveformBar(
        context: Context,
        private val dark: Boolean,
        initialAccent: Int
    ) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var downX = 0f
        private var downY = 0f
        private var axisRejected = false
        var accentColor: Int = initialAccent
            set(value) {
                field = value
                invalidate()
            }
        var progress: Float = 0f
            set(value) {
                val c = value.coerceIn(0f, 1f)
                if (field != c) {
                    field = c
                    invalidate()
                }
            }
        var isPlaying: Boolean = false
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }
        var isDragging: Boolean = false
            private set
        var onSeek: ((Float) -> Unit)? = null

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.6f * d
        }
        private val waveFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val waveStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 2.2f * d
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val wavePath = Path()
        private val fillPath = Path()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val pad = 5f * d
            val usable = (w - pad * 2f).coerceAtLeast(1f)
            val baseY = h * 0.72f
            val fx = pad + usable * progress

            trackPaint.color = if (dark) Color.argb(66, 255, 255, 255) else Color.argb(54, 24, 28, 36)
            canvas.drawLine(fx, baseY, pad + usable, baseY, trackPaint)

            if (fx > pad + 2f) {
                val phase = if (isPlaying) ((SystemClock.uptimeMillis() % 1800L) / 1800f) * (2f * kotlin.math.PI.toFloat()) else 0.8f
                val maxAmp = (h * 0.44f).coerceAtLeast(4f * d)
                wavePath.reset()
                fillPath.reset()
                fillPath.moveTo(pad, baseY)
                var x = pad
                var first = true
                while (x <= fx) {
                    val norm = ((x - pad) / usable).coerceIn(0f, 1f)
                    val env = kotlin.math.sin(norm * kotlin.math.PI.toFloat()).coerceAtLeast(0.25f)
                    val peak = (0.45f + 0.55f * kotlin.math.sin(norm * 14f - phase).coerceAtLeast(0f)) * env
                    val y = baseY - (if (isPlaying) maxAmp * peak else maxAmp * 0.22f * env)
                    if (first) {
                        wavePath.moveTo(x, y)
                        fillPath.lineTo(x, y)
                        first = false
                    } else {
                        wavePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    x += 3f * d
                }
                wavePath.lineTo(fx, baseY)
                fillPath.lineTo(fx, baseY)
                fillPath.close()

                val topCol = Color.argb(175, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                val botCol = Color.argb(18, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                waveFillPaint.shader = android.graphics.LinearGradient(
                    0f, baseY - maxAmp, 0f, baseY, topCol, botCol, android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawPath(fillPath, waveFillPaint)
                waveFillPaint.shader = null

                waveStrokePaint.color = if (dark) Color.argb(235, 255, 255, 255) else accentColor
                canvas.drawPath(wavePath, waveStrokePaint)

                if (isPlaying && isAttachedToWindow && isShown) {
                    postInvalidateOnAnimation()
                }
            }

            thumbPaint.color = accentColor
            canvas.drawCircle(fx, baseY, (if (isDragging) 5.5f else 4.2f) * d, thumbPaint)
            thumbPaint.color = Color.WHITE
            canvas.drawCircle(fx, baseY, (if (isDragging) 2.6f else 2.0f) * d, thumbPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val pad = 5f * d
            val usable = (width - pad * 2f).coerceAtLeast(1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x; downY = event.y
                    isDragging = false; axisRejected = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (axisRejected) return false
                    if (!isDragging) {
                        val dx = abs(event.x - downX); val dy = abs(event.y - downY)
                        if (dy > slop && dy > dx * 1.15f) {
                            axisRejected = true
                            parent?.requestDisallowInterceptTouchEvent(false)
                            return false
                        }
                        if (dx > slop * 0.85f && dx >= dy * 1.1f) {
                            isDragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    if (isDragging) progress = ((event.x - pad) / usable).coerceIn(0f, 1f)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging || (!axisRejected && abs(event.x - downX) <= slop && abs(event.y - downY) <= slop)) {
                        progress = ((event.x - pad) / usable).coerceIn(0f, 1f)
                        onSeek?.invoke(progress)
                    }
                    isDragging = false; axisRejected = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isDragging = false; axisRejected = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
