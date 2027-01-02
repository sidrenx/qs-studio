package com.qsstudio.app.ui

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
import com.qsstudio.app.config.BentoGridPacker
import com.qsstudio.app.config.BentoItem
import com.qsstudio.app.config.IosSemanticColors
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.config.ThemeTokens
import com.qsstudio.app.hook.SystemUiBridge
import com.qsstudio.app.hook.TileUiState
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
    private val onRequestStyleEditor: () -> Unit,
    private val onRequestToggleStock: () -> Unit,
    private val onSaveConfig: (QsConfig, Boolean) -> Unit = { _, _ -> }
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpF(v: Int): Float = v * density

    private val pager = QsHorizontalPager(context).apply {
        clipChildren = true
        clipToPadding = true
        onPageChanged = { page -> updatePageDots(page) }
        onScrollProgress = { pos -> updatePageDotsContinuous(pos) }
    }
    private val dotsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        visibility = View.GONE
    }
    private val editInspectorBar = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
    }
    private val editAddTray = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
    }
    private val pageDotViews = mutableListOf<View>()
    private val iosPageDotViews = mutableListOf<View>()
    private val iosDots = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
    }
    private val connectivityViews = mutableListOf<IosConnectivityView>()
    private var oneUiPanelView: OneUiPanelView? = null
    private var iosOverlay: FrameLayout? = null
    private var iosRail: IosPageIndicatorRail? = null
    private var iosSubPages: IosControlPagesView? = null
    private var iosActiveSubPage: Int = 0 // 0 = Favorites, 1 = Now Playing, 2 = Connectivity
    private val iosJiggleAnims = mutableListOf<android.animation.ObjectAnimator>()
    private val tiltRefreshCb: () -> Unit = {
        if (config.isIosStyle && visibility == View.VISIBLE && !isEditing && !elasticSpring.isRunning) {
            tileHolders.forEach { it.glassBg?.invalidateSelf() }
            connectivityViews.forEach { it.invalidate() }
            mediaCards.forEach { it.invalidate() }
            volumeSliders.forEach { it.invalidate() }
            brightnessSliders.forEach { it.invalidate() }
        }
    }
    private var emptyHoldDownX = 0f
    private var emptyHoldDownY = 0f
    private var emptyHoldArmed = false
    private val emptyHoldEditRunnable = Runnable {
        if (emptyHoldArmed && config.isIosStyle && !isEditing && iosActiveSubPage == 0 && visibility == View.VISIBLE) {
            emptyHoldArmed = false
            if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
            enterEditMode(editShort = false)
        }
    }
    private var iosRevealPlayed = false
    private var lastPanelOpenMs = 0L
    private var usingPagedMode = false

    // ---- In-shade Bento Edit Mode + Long-Press Drag State ----
    var isEditing: Boolean = false
        private set
    var onEditModeChanged: ((Boolean) -> Unit)? = null

    private var panelBlurDrawable: android.graphics.drawable.Drawable? = null
    private var panelTintDrawable: android.graphics.drawable.Drawable? = null
    private var lastBgAlpha255: Int = 255
    private var lastResolvedTopClearance: Int = -1
    private var isWallpaperBright: Boolean = false

    private fun refreshWallpaperBrightness() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O_MR1) return
        runCatching {
            val wm = android.app.WallpaperManager.getInstance(context)
            val wc = wm.getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM) ?: return@runCatching
            val primary = wc.primaryColor.toArgb()
            isWallpaperBright = Color.luminance(primary) > 0.62
            IosTiltLighting.wallpaperTintColor = primary
        }
    }
    private var lastExpProgress: Float = 0f
    private var lastExpVel: Float = 0f
    private var lastExpClosing: Boolean = false
    private var lastExpSplitLand: Boolean = false
    private var elasticOvershoot: Float = 0f

    private val elasticSpring = BentoMotion.SpringRunner(
        stiffness = 340f,
        dampingRatio = 0.76f,
        valueThreshold = 0.001f,
        velocityThreshold = 0.008f,
        onUpdate = { v ->
            elasticOvershoot = v
            if (!isEditing && !lastExpSplitLand && visibility == View.VISIBLE) {
                applyRowParallax(lastExpProgress, lastExpVel, elasticOvershoot, lastExpClosing)
            }
        }
    )

    private fun activeContentHost(): View =
        if (config.isOneUiStyle && oneUiPanelView != null) oneUiPanelView!! else outerColumn

    private fun activeGridCanvas(): FrameLayout? {
        val pageHost = if (usingPagedMode) {
            pager.getChildAt(pager.currentPage.coerceIn(0, (pager.childCount - 1).coerceAtLeast(0))) as? ViewGroup
        } else {
            rootColumn
        } ?: return null
        return pageHost.getChildAt(0) as? FrameLayout
    }

    private fun syncPanelBackdropAlpha(alpha01: Float) {
        val a255 = (alpha01.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        if (a255 == lastBgAlpha255) return
        lastBgAlpha255 = a255
        panelBlurDrawable?.alpha = a255
        panelTintDrawable?.alpha = a255
    }

    /** Fires a velocity-scaled rubber-band landing impulse when arriving at Full QS after a fast pull. */
    fun triggerLandingElastic(openVelocityPerSec: Float) {
        if (isEditing || lastExpSplitLand || visibility != View.VISIBLE) return
        val clamped = openVelocityPerSec.coerceIn(0f, 6.5f)
        if (clamped < 0.55f) return

        // Style-matched spring character
        when {
            config.isIosStyle -> {
                elasticSpring.stiffness = 340f
                elasticSpring.dampingRatio = 0.70f // Liquid iOS spring settle
            }
            config.isOneUiStyle -> {
                elasticSpring.stiffness = 300f
                elasticSpring.dampingRatio = 0.88f // Calm weighted One UI settle
            }
            else -> {
                elasticSpring.stiffness = 410f
                elasticSpring.dampingRatio = 0.75f // Snappy M3 Expressive settle
            }
        }
        val amp = when {
            config.isIosStyle -> 0.56f
            config.isOneUiStyle -> 0.28f
            else -> 0.44f
        }
        elasticSpring.snapTo(0f)
        elasticSpring.impulse(clamped * amp, restTarget = 0f)
    }

    private fun applyRowParallax(
        p: Float,
        velocityPerSec: Float,
        overshoot: Float,
        isClosing: Boolean
    ) {
        if (config.isOneUiStyle) {
            oneUiPanelView?.setElasticExpansion(p, velocityPerSec, overshoot, isClosing)
            return
        }
        val grid = activeGridCanvas()
        if (isEditing || (p >= 0.999f && kotlin.math.abs(overshoot) < 0.0015f)) {
            if (headerSlot.translationY != 0f) headerSlot.translationY = 0f
            if (headerSlot.alpha != 1f) headerSlot.alpha = 1f
            if (grid != null) {
                for (i in 0 until grid.childCount) {
                    val child = grid.getChildAt(i)
                    if (child.translationY != 0f) child.translationY = 0f
                    if (child.scaleX != 1f) child.scaleX = 1f
                    if (child.scaleY != 1f) child.scaleY = 1f
                }
            }
            return
        }

        val inv = 1f - p
        val velBoost = (kotlin.math.abs(velocityPerSec) / 3.2f).coerceIn(0f, 1f)
        val isIos = config.isIosStyle

        // Header glides cleanly ahead of the grid
        headerSlot.translationY = -inv * dpF(if (isClosing) 14 else 10)
        headerSlot.alpha = ((p - 0.02f) / 0.38f).coerceIn(0f, 1f)

        if (grid == null || grid.childCount == 0) return
        val gridW = grid.width.toFloat().coerceAtLeast(1f)
        val rowStepPx = dp(82).coerceAtLeast(1).toFloat()

        for (i in 0 until grid.childCount) {
            val child = grid.getChildAt(i)
            val rowNorm = (child.top / rowStepPx / 4.5f).coerceIn(0f, 1f)

            // Style-matched spatial depth wave:
            // - iOS Control: diagonal liquid wave (top-right leading slightly ahead of bottom-left)
            // - Axion / Realme: crisp row-by-row M3 Expressive unfold
            val waveDepth = if (isIos) {
                val colNorm = ((child.left + child.width * 0.5f) / gridW).coerceIn(0f, 1f)
                (rowNorm * 0.84f + (1f - colNorm) * 0.16f).coerceIn(0f, 1f)
            } else {
                rowNorm
            }

            // Asymmetric open vs close: opening unfolds smoothly; closing compresses lower rows up quickly
            val stagger = if (isClosing) {
                (1f - waveDepth) * 0.08f
            } else {
                waveDepth * (if (isIos) 0.18f else 0.14f)
            }
            val local = ((p - stagger) / (1f - stagger).coerceAtLeast(0.24f)).coerceIn(0f, 1f)
            val localInv = 1f - local
            val easedInv = localInv * localInv

            val lagDp = if (isClosing) {
                12f + waveDepth * 26f
            } else {
                10f + waveDepth * ((if (isIos) 28f else 22f) + 12f * velBoost)
            }
            val stretchDp = overshoot * (5f + waveDepth * (if (isIos) 30f else 22f))
            child.translationY = (-easedInv * lagDp * density) + (stretchDp * density)

            val scaleDrop = (if (isIos) 0.068f else 0.048f) * (0.45f + 0.55f * waveDepth) * easedInv
            val sc = (1f - scaleDrop).coerceIn(0.89f, 1.0f)
            if (child.width > 0) child.pivotX = child.width * 0.5f
            if (child.height > 0) child.pivotY = child.height * 0.25f
            child.scaleX = sc
            child.scaleY = sc
        }
    }

    private fun applyHorizontalPageParallax(position: Float) {
        if (isEditing || !usingPagedMode || pager.childCount <= 1) return
        val rowStepPx = dp(82).coerceAtLeast(1).toFloat()
        for (pgIdx in 0 until pager.childCount) {
            val host = pager.getChildAt(pgIdx) as? ViewGroup ?: continue
            val grid = host.getChildAt(0) as? FrameLayout ?: continue
            val offset = (position - pgIdx).coerceIn(-1f, 1f)
            val nearRest = kotlin.math.abs(offset) < 0.004f
            for (i in 0 until grid.childCount) {
                val child = grid.getChildAt(i)
                if (nearRest) {
                    if (child.translationX != 0f) child.translationX = 0f
                } else {
                    val rowNorm = (child.top / rowStepPx / 4.5f).coerceIn(0f, 1f)
                    // Lower rows trail subtly by up to 4.5dp during horizontal page flips
                    child.translationX = -offset * rowNorm * (4.5f * density)
                }
            }
        }
    }

    /**
     * 120Hz zero-jank 1:1 finger-coupled expansion driver:
     * - Portrait: keeps root stationary so BackgroundBlurDrawable never shifts bounds;
     *   fades backdrop alpha smoothly while driving style-matched per-row RenderNode parallax.
     * - Landscape split-shade: glides the rounded QS card cleanly without offscreen blur clipping.
     */
    fun applyExpansionTransition(
        alpha: Float,
        rawProgress: Float,
        velocityPerSec: Float = 0f,
        isClosing: Boolean = false,
        isSplitLand: Boolean,
        transitioning: Boolean,
        slideDistPx: Float
    ) {
        val p = rawProgress.coerceIn(0f, 1f)
        lastExpProgress = p
        lastExpVel = velocityPerSec
        lastExpClosing = isClosing
        lastExpSplitLand = isSplitLand
        if (p < 0.96f && elasticSpring.isRunning) {
            elasticSpring.cancel()
            elasticOvershoot = 0f
        }

        val content = activeContentHost()
        if (isSplitLand) {
            elasticSpring.cancel()
            elasticOvershoot = 0f
            syncPanelBackdropAlpha(1f)
            if (content.layerType != View.LAYER_TYPE_NONE) content.setLayerType(View.LAYER_TYPE_NONE, null)
            if (content.alpha != 1f) content.alpha = 1f
            if (content.translationY != 0f) content.translationY = 0f
            if (content.scaleX != 1f) content.scaleX = 1f
            if (content.scaleY != 1f) content.scaleY = 1f
            if (iosDots.visibility == View.VISIBLE && iosDots.alpha != 1f) iosDots.alpha = 1f

            if (layerType != View.LAYER_TYPE_NONE) setLayerType(View.LAYER_TYPE_NONE, null)
            if (width > 0) pivotX = width * 0.5f
            pivotY = 0f
            this.alpha = alpha
            val eased = BentoMotion.emphasizedDecel.getInterpolation(p)
            this.translationY = (1f - eased) * (-slideDistPx)
            val bScale = 0.93f + 0.07f * eased
            this.scaleX = bScale
            this.scaleY = bScale
            return
        }

        // Portrait: root stays locked at identity; content uses LAYER_TYPE_NONE so per-row
        // RenderNode transforms run directly on GPU without re-rasterizing a parent FBO!
        if (layerType != View.LAYER_TYPE_NONE) setLayerType(View.LAYER_TYPE_NONE, null)
        if (this.alpha != 1f) this.alpha = 1f
        if (this.translationY != 0f) this.translationY = 0f
        if (this.scaleX != 1f) this.scaleX = 1f
        if (this.scaleY != 1f) this.scaleY = 1f

        syncPanelBackdropAlpha(alpha)

        if (content.layerType != View.LAYER_TYPE_NONE) content.setLayerType(View.LAYER_TYPE_NONE, null)
        if (content.translationY != 0f) content.translationY = 0f
        if (content.scaleX != 1f) content.scaleX = 1f
        if (content.scaleY != 1f) content.scaleY = 1f

        // One UI drives feathered per-card alpha itself; other styles fade outerColumn cleanly
        content.alpha = if (config.isOneUiStyle) 1f else alpha
        if (iosDots.visibility == View.VISIBLE) iosDots.alpha = alpha
        iosRail?.alpha = alpha

        applyRowParallax(p, velocityPerSec, elasticOvershoot, isClosing)
    }

    fun resetTransitionHidden() {
        elasticSpring.cancel()
        elasticOvershoot = 0f
        lastExpProgress = 0f
        lastExpVel = 0f
        lastExpClosing = false
        syncPanelBackdropAlpha(0f)
        if (layerType != View.LAYER_TYPE_NONE) setLayerType(View.LAYER_TYPE_NONE, null)
        if (this.alpha != 1f) this.alpha = 1f
        if (this.translationY != 0f) this.translationY = 0f
        if (this.scaleX != 1f) this.scaleX = 1f
        if (this.scaleY != 1f) this.scaleY = 1f
        val content = activeContentHost()
        if (content.layerType != View.LAYER_TYPE_NONE) content.setLayerType(View.LAYER_TYPE_NONE, null)
        content.alpha = 0f
        content.translationY = 0f
        content.scaleX = 1f
        content.scaleY = 1f
        if (iosDots.visibility == View.VISIBLE) iosDots.alpha = 0f
        iosRail?.alpha = 0f
        if (config.isIosStyle) {
            IosTiltLighting.removeListener(tiltRefreshCb)
            IosTiltLighting.stop()
        }
        if (config.isOneUiStyle) {
            oneUiPanelView?.setElasticExpansion(0f, 0f, 0f, false)
        } else {
            applyRowParallax(1f, 0f, 0f, false)
        }
    }

    fun setOneUiExpansionProgress(progress: Float) {
        if (config.isOneUiStyle) {
            oneUiPanelView?.setExpansionProgress(progress)
        }
    }
    fun resetToMainPage() {
        if (config.isOneUiStyle) {
            oneUiPanelView?.resetToMainPage()
            return
        }
        if (isEditing) return
        if (iosActiveSubPage != 0) switchIosSubPage(0, animate = false)
        if (pager.childCount > 0 && pager.currentPage != 0) {
            pager.setCurrentPage(0, smooth = false)
            updatePageDots(0)
        }
        if (scrollView.scrollY != 0) {
            scrollView.scrollTo(0, 0)
        }
    }
    private var editTargetQqs = false
    private val editFullItems = mutableListOf<BentoItem>()
    private val editQqsItems = mutableListOf<BentoItem>()
    private var editSelectedIndex = -1

    private data class EditTileTarget(
        val index: Int,
        val itemKey: String,
        val view: View,
        val removeBtn: View? = null,
        val resizeRightHandle: View? = null,
        val resizeBottomHandle: View? = null,
        val resizeCornerHandle: View? = null,
        val pageIdx: Int
    )

    private val editTargets = mutableListOf<EditTileTarget>()
    private val editTouchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var dragCandidate: EditTileTarget? = null
    private var dragItemIndex = -1
    private var dragActive = false
    private var dragDownRawX = 0f
    private var dragDownRawY = 0f
    private var dragLastRawX = 0f
    private var dragLastRawY = 0f
    private var dragGrabOffX = 0f
    private var dragGrabOffY = 0f
    private var lastSwapMs = 0L
    private var edgeFlipStartMs = 0L
    private var edgeFlipDir = 0
    private var lastAutoScrollMs = 0L
    private var ghostView: ImageView? = null
    private var ghostBitmap: android.graphics.Bitmap? = null
    private val dragLoc = IntArray(2)
    private val selfLoc = IntArray(2)

    // Android 17 edge drag-to-resize state
    private var lastCellStepX = 1f
    private var lastCellStepY = 1f
    private var resizeAxis = 0 // 0 = none, 1 = horizontal (colSpan), 2 = vertical (rowSpan)
    private var resizeTargetIndex = -1
    private var resizeDownRawX = 0f
    private var resizeDownRawY = 0f
    private var resizeStartColSpan = 1
    private var resizeStartRowSpan = 1
    private var pendingSelectPopIndex = -1

    private fun spanBoundsFor(item: BentoItem, maxCols: Int): Pair<IntRange, IntRange> {
        val cap = maxCols.coerceAtLeast(1)
        return when {
            item.isRinger -> (2..cap.coerceAtLeast(2)) to (1..1)
            item.isAutoBrightness || item.isVolumeMute -> (1..minOf(2, cap)) to (1..1)
            else -> (1..minOf(4, cap)) to (1..2)
        }
    }

    private fun captureEditPositions(pageIdx: Int): Map<String, IntArray> {
        val out = HashMap<String, IntArray>(editTargets.size)
        val loc = IntArray(2)
        editTargets.forEach { t ->
            if ((!usingPagedMode || t.pageIdx == pageIdx) && t.view.width > 0 && t.view.height > 0) {
                t.view.getLocationOnScreen(loc)
                out[t.itemKey] = intArrayOf(loc[0], loc[1], t.view.width, t.view.height)
            }
        }
        return out
    }

    private fun rebuildWithReflow(oldPositions: Map<String, IntArray>, pageIdx: Int, skipIndex: Int = -1) {
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w <= 0) return
        rebuildLayoutSafe(w)
        if (skipIndex >= 0) {
            editTargets.firstOrNull { it.index == skipIndex }?.view?.alpha = 0.22f
        }
        if (oldPositions.isEmpty()) return
        val vto = viewTreeObserver ?: return
        vto.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val curVto = viewTreeObserver
                if (curVto != null && curVto.isAlive) {
                    curVto.removeOnPreDrawListener(this)
                }
                val loc = IntArray(2)
                editTargets.forEach { t ->
                    if (t.index == skipIndex) return@forEach
                    if (usingPagedMode && t.pageIdx != pageIdx) return@forEach
                    val prev = oldPositions[t.itemKey] ?: return@forEach
                    t.view.getLocationOnScreen(loc)
                    val dx = (prev[0] - loc[0]).toFloat()
                    val dy = (prev[1] - loc[1]).toFloat()
                    val newW = t.view.width.toFloat().coerceAtLeast(1f)
                    val newH = t.view.height.toFloat().coerceAtLeast(1f)
                    val sx = (prev[2].toFloat() / newW).coerceIn(0.45f, 2.2f)
                    val sy = (prev[3].toFloat() / newH).coerceIn(0.45f, 2.2f)
                    val moved = kotlin.math.abs(dx) > 1.5f || kotlin.math.abs(dy) > 1.5f
                    val resized = kotlin.math.abs(sx - 1f) > 0.03f || kotlin.math.abs(sy - 1f) > 0.03f
                    if (moved || resized) {
                        t.view.animate().cancel()
                        t.view.pivotX = 0f
                        t.view.pivotY = 0f
                        t.view.translationX = dx
                        t.view.translationY = dy
                        t.view.scaleX = if (resized) sx else 1f
                        t.view.scaleY = if (resized) sy else 1f
                        t.view.animate()
                            .translationX(0f)
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(260L)
                            .setInterpolator(BentoMotion.emphasizedDecel)
                            .withEndAction {
                                t.view.pivotX = t.view.width * 0.5f
                                t.view.pivotY = t.view.height * 0.5f
                            }
                            .start()
                    }
                }
                return true
            }
        })
    }

    private val longPressRunnable = Runnable {
        val cand = dragCandidate ?: return@Runnable
        if (!isEditing || dragActive || resizeAxis != 0) return@Runnable
        startTileDrag(cand)
    }

    private fun activeEditList(): MutableList<BentoItem> =
        if (editTargetQqs) editQqsItems else editFullItems

    fun enterEditMode(editShort: Boolean = false) {
        if (config.isOneUiStyle) {
            oneUiPanelView?.enterEditMode()
            return
        }
        if (bridge.isDeviceLocked()) {
            bridge.runAfterUnlock("edit Quick Settings") {
                enterEditMode(editShort)
            }
            return
        }
        if (isEditing && editTargetQqs == editShort) return
        val wasEditing = isEditing
        val availableSpecs = bridge.getTileOrderFromSystem(config.tileOrder)
        if (!isEditing) {
            editFullItems.clear()
            editFullItems.addAll(config.resolvedFullLayout(availableSpecs))
            editQqsItems.clear()
            editQqsItems.addAll(config.resolvedQqsLayout())
        }
        isEditing = true
        com.qsstudio.app.config.MicroLogger.log(
            "EDIT",
            "ENTER style=${config.themeStyle} target=${if (editShort) "SHORT" else "FULL"} fullCnt=${editFullItems.size} shortCnt=${editQqsItems.size} w=$width h=$height"
        )
        onEditModeChanged?.invoke(true)
        editTargetQqs = editShort
        editSelectedIndex = -1
        resizeAxis = 0
        resizeTargetIndex = -1
        pendingSelectPopIndex = -1
        cancelPendingDrag()
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) rebuildLayoutSafe(w)
        if (!wasEditing) {
            headerSlot.alpha = 0f
            headerSlot.translationY = -dpF(10)
            headerSlot.animate().alpha(1f).translationY(0f).setDuration(260L).setInterpolator(BentoMotion.emphasizedDecel).start()
            editAddTray.alpha = 0f
            editAddTray.translationY = dpF(22)
            editAddTray.animate().alpha(1f).translationY(0f).setDuration(300L).setInterpolator(BentoMotion.emphasizedDecel).start()
            val gridHost = if (usingPagedMode) pager else scrollView
            gridHost.alpha = 0.72f
            gridHost.scaleX = 0.965f
            gridHost.scaleY = 0.965f
            gridHost.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(280L).setInterpolator(BentoMotion.emphasizedDecel).start()
        }
    }

    fun exitEditMode(save: Boolean, openStyleAfter: Boolean = false) {
        if (config.isOneUiStyle && oneUiPanelView != null) {
            oneUiPanelView?.exitEditMode(save)
            return
        }
        if (!isEditing) return
        cancelPendingDrag()
        resizeAxis = 0
        resizeTargetIndex = -1
        pendingSelectPopIndex = -1
        if (save) {
            val cols = config.columns.coerceIn(3, 10)
            val fullClean = editFullItems.map { it.normalized(cols) }
            val qqsClean = editQqsItems.map { it.normalized(cols) }
            val nextCfg = config.copy(
                qsLayoutJson = BentoItem.encodeList(fullClean),
                qqsLayoutJson = BentoItem.encodeList(qqsClean)
            )
            config = nextCfg
            lastConfigJson = nextCfg.toJson()
            onSaveConfig(nextCfg, openStyleAfter)
        }
        isEditing = false
        com.qsstudio.app.config.MicroLogger.log(
            "EDIT",
            "EXIT save=$save openStyle=$openStyleAfter fullCnt=${editFullItems.size} shortCnt=${editQqsItems.size}"
        )
        onEditModeChanged?.invoke(false)
        editSelectedIndex = -1
        editInspectorBar.visibility = View.GONE
        editAddTray.visibility = View.GONE
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) rebuildLayoutSafe(w)
        val gridHost = if (usingPagedMode) pager else scrollView
        gridHost.alpha = 0.78f
        gridHost.scaleX = 1.02f
        gridHost.scaleY = 1.02f
        gridHost.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240L).setInterpolator(BentoMotion.emphasizedDecel).start()
    }

    private fun cancelPendingDrag() {
        removeCallbacks(longPressRunnable)
        dragCandidate = null
        if (dragActive) {
            endTileDrag(cancelled = true)
        }
    }

    private fun startTileDrag(target: EditTileTarget) {
        val list = activeEditList()
        if (target.index !in list.indices) return
        dragActive = true
        dragItemIndex = target.index
        com.qsstudio.app.config.MicroLogger.log(
            "EDIT",
            "DRAG_START idx=${target.index} key=${target.itemKey} size=${target.view.width}x${target.view.height} raw=(${dragDownRawX.toInt()},${dragDownRawY.toInt()})"
        )
        editSelectedIndex = target.index
        lastSwapMs = 0L
        edgeFlipDir = 0
        edgeFlipStartMs = 0L

        if (config.sliderHaptics) {
            BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
        }
        parent?.requestDisallowInterceptTouchEvent(true)

        // Cancel any in-flight down event on children (pager / scrollView)
        val now = android.os.SystemClock.uptimeMillis()
        val cancelEv = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        runCatching { super.dispatchTouchEvent(cancelEv) }
        cancelEv.recycle()

        // Snapshot lifted tile into a floating ghost ImageView above the whole panel
        target.view.getLocationOnScreen(dragLoc)
        getLocationOnScreen(selfLoc)
        dragGrabOffX = (dragDownRawX - dragLoc[0]).coerceIn(0f, target.view.width.toFloat().coerceAtLeast(1f))
        dragGrabOffY = (dragDownRawY - dragLoc[1]).coerceIn(0f, target.view.height.toFloat().coerceAtLeast(1f))

        clearGhost()
        val bmp = runCatching {
            val vw = target.view.width.coerceAtLeast(1)
            val vh = target.view.height.coerceAtLeast(1)
            android.graphics.Bitmap.createBitmap(vw, vh, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
                val c = android.graphics.Canvas(b)
                target.view.draw(c)
            }
        }.getOrNull()
        ghostBitmap = bmp
        if (bmp != null) {
            val iv = ImageView(context).apply {
                setImageBitmap(bmp)
                alpha = 0.96f
                scaleX = 1.0f
                scaleY = 1.0f
                elevation = dpF(16)
                isClickable = false
                isFocusable = false
            }
            addView(iv, LayoutParams(bmp.width, bmp.height, Gravity.TOP or Gravity.START))
            ghostView = iv
            positionGhost(dragLastRawX, dragLastRawY)
            iv.animate()
                .scaleX(1.06f)
                .scaleY(1.06f)
                .alpha(0.94f)
                .setDuration(160L)
                .setInterpolator(BentoMotion.emphasizedDecel)
                .start()
        }

        target.view.alpha = 0.22f
        rebuildEditInspectorOnly()
    }

    private fun positionGhost(rawX: Float, rawY: Float) {
        val g = ghostView ?: return
        getLocationOnScreen(selfLoc)
        g.translationX = (rawX - selfLoc[0] - dragGrabOffX)
        g.translationY = (rawY - selfLoc[1] - dragGrabOffY)
    }

    private var settlingGhostView: ImageView? = null
    private var settlingGhostBitmap: android.graphics.Bitmap? = null

    private fun clearGhost() {
        ghostView?.let { gv ->
            gv.animate().cancel()
            gv.setImageDrawable(null)
            removeView(gv)
        }
        ghostView = null
        ghostBitmap?.let { if (!it.isRecycled) it.recycle() }
        ghostBitmap = null
        settlingGhostView?.let { sv ->
            sv.animate().cancel()
            sv.setImageDrawable(null)
            removeView(sv)
        }
        settlingGhostView = null
        settlingGhostBitmap?.let { if (!it.isRecycled) it.recycle() }
        settlingGhostBitmap = null
    }

    private fun endTileDrag(cancelled: Boolean) {
        removeCallbacks(longPressRunnable)
        dragCandidate = null
        if (!dragActive) return
        dragActive = false
        val droppedIdx = dragItemIndex
        dragItemIndex = -1
        edgeFlipDir = 0
        edgeFlipStartMs = 0L
        parent?.requestDisallowInterceptTouchEvent(false)

        if (!cancelled && config.sliderHaptics) {
            BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
        }

        val settleTarget = if (!cancelled) editTargets.firstOrNull { it.index == droppedIdx }?.view else null
        val curGhost = ghostView
        val curBmp = ghostBitmap
        if (droppedIdx in activeEditList().indices) {
            editSelectedIndex = droppedIdx
        }
        if (curGhost != null && settleTarget != null && !cancelled) {
            settleTarget.getLocationOnScreen(dragLoc)
            getLocationOnScreen(selfLoc)
            val destX = (dragLoc[0] - selfLoc[0]).toFloat()
            val destY = (dragLoc[1] - selfLoc[1]).toFloat()
            ghostView = null
            ghostBitmap = null
            settlingGhostView = curGhost
            settlingGhostBitmap = curBmp
            curGhost.animate().cancel()
            curGhost.animate()
                .translationX(destX)
                .translationY(destY)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(200L)
                .setInterpolator(BentoMotion.emphasizedDecel)
                .withEndAction {
                    if (settlingGhostView === curGhost) {
                        settlingGhostView = null
                        settlingGhostBitmap = null
                    }
                    curGhost.setImageDrawable(null)
                    removeView(curGhost)
                    curBmp?.let { if (!it.isRecycled) it.recycle() }
                    editTargets.forEach { if (it.view.alpha < 1f) it.view.alpha = 1f }
                    val w = if (width > 0) width else resources.displayMetrics.widthPixels
                    if (w > 0 && isEditing && !dragActive) rebuildLayoutSafe(w)
                }
                .start()
        } else {
            clearGhost()
            editTargets.forEach { if (it.view.alpha < 1f) it.view.alpha = 1f }
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            if (w > 0) rebuildLayoutSafe(w)
        }
    }

    private fun handleDragMove(rawX: Float, rawY: Float) {
        positionGhost(rawX, rawY)
        val now = android.os.SystemClock.uptimeMillis()

        // 1) Auto page-flip when hovering near left/right edge in paged portrait mode
        if (usingPagedMode && pager.childCount > 1) {
            pager.getLocationOnScreen(dragLoc)
            val edgeW = dpF(34)
            val nearLeft = rawX < dragLoc[0] + edgeW
            val nearRight = rawX > dragLoc[0] + pager.width - edgeW
            val dir = when {
                nearLeft && pager.currentPage > 0 -> -1
                nearRight && pager.currentPage < pager.childCount - 1 -> 1
                else -> 0
            }
            if (dir != 0) {
                if (dir != edgeFlipDir) {
                    edgeFlipDir = dir
                    edgeFlipStartMs = now
                } else if (now - edgeFlipStartMs > 560L) {
                    val nextPg = (pager.currentPage + dir).coerceIn(0, pager.childCount - 1)
                    pager.setCurrentPage(nextPg, smooth = true)
                    edgeFlipStartMs = now + 260L
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                }
            } else {
                edgeFlipDir = 0
                edgeFlipStartMs = 0L
            }
        } else if (!usingPagedMode && scrollView.visibility == View.VISIBLE && now - lastAutoScrollMs > 40L) {
            // 2) Auto vertical scroll when hovering near top/bottom edge
            scrollView.getLocationOnScreen(dragLoc)
            val edgeH = dpF(44)
            if (rawY < dragLoc[1] + edgeH && scrollView.canScrollVertically(-1)) {
                scrollView.smoothScrollBy(0, -dp(14))
                lastAutoScrollMs = now
            } else if (rawY > dragLoc[1] + scrollView.height - edgeH && scrollView.canScrollVertically(1)) {
                scrollView.smoothScrollBy(0, dp(14))
                lastAutoScrollMs = now
            }
        }

        // 3) Live reorder when finger passes over another tile on the active page (with slide-out-of-the-way reflow!)
        if (now - lastSwapMs < 150L) return
        val curPage = if (usingPagedMode) pager.currentPage else -1
        val hit = editTargets.firstOrNull { t ->
            t.index != dragItemIndex &&
                (!usingPagedMode || t.pageIdx == curPage) &&
                isRawPointInView(t.view, rawX, rawY)
        } ?: return

        val list = activeEditList()
        if (dragItemIndex !in list.indices || hit.index !in list.indices) return
        val oldPositions = captureEditPositions(curPage)
        val moved = list.removeAt(dragItemIndex)
        list.add(hit.index, moved)
        com.qsstudio.app.config.MicroLogger.log("EDIT", "REORDER spec=${moved.id} $dragItemIndex->${hit.index} page=$curPage")
        dragItemIndex = hit.index
        editSelectedIndex = hit.index
        lastSwapMs = now
        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)

        rebuildWithReflow(oldPositions, curPage, skipIndex = dragItemIndex)
    }

    private fun handleResizeMove(rawX: Float, rawY: Float) {
        val list = activeEditList()
        if (resizeTargetIndex !in list.indices) return
        val item = list[resizeTargetIndex]
        val cols = config.effectiveColumns(isLandscapeView())
        val (colRange, rowRange) = spanBoundsFor(item, cols)

        val newCs = if (resizeAxis == 1 || resizeAxis == 3) {
            val deltaCols = ((rawX - resizeDownRawX) / lastCellStepX.coerceAtLeast(dpF(40))).roundToInt()
            (resizeStartColSpan + deltaCols).coerceIn(colRange)
        } else item.colSpan

        val newRs = if (resizeAxis == 2 || resizeAxis == 3) {
            val deltaRows = ((rawY - resizeDownRawY) / lastCellStepY.coerceAtLeast(dpF(40))).roundToInt()
            (resizeStartRowSpan + deltaRows).coerceIn(rowRange)
        } else item.rowSpan

        if (newCs != item.colSpan || newRs != item.rowSpan) {
            val curPage = if (usingPagedMode) pager.currentPage else -1
            val oldPositions = captureEditPositions(curPage)
            list[resizeTargetIndex] = item.copy(colSpan = newCs, rowSpan = newRs)
            com.qsstudio.app.config.MicroLogger.log(
                "EDIT",
                "RESIZE spec=${item.id} ${item.colSpan}x${item.rowSpan}->${newCs}x${newRs} axis=$resizeAxis step=${lastCellStepX.toInt()}x${lastCellStepY.toInt()}"
            )
            editSelectedIndex = resizeTargetIndex
            if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
            rebuildWithReflow(oldPositions, curPage)
        }
    }

    private fun hitsAnyInteractiveControl(rawX: Float, rawY: Float): Boolean {
        if (headerSlot.visibility == View.VISIBLE && isRawPointInView(headerSlot, rawX, rawY)) return true
        if (iosRail?.let { isRawPointInView(it, rawX, rawY, dpF(8)) } == true) return true
        if (dotsRow.visibility == View.VISIBLE && isRawPointInView(dotsRow, rawX, rawY, dpF(6))) return true
        if (connectivityViews.any { isRawPointInView(it, rawX, rawY) }) return true
        if (mediaCards.any { isRawPointInView(it, rawX, rawY) }) return true
        if (compactMedias.any { isRawPointInView(it, rawX, rawY) }) return true
        if (volumeSliders.any { isRawPointInView(it, rawX, rawY) }) return true
        if (brightnessSliders.any { isRawPointInView(it, rawX, rawY) }) return true
        if (ringerSliders.any { isRawPointInView(it, rawX, rawY) }) return true
        if (tileHolders.any { isRawPointInView(it.root, rawX, rawY) }) return true
        if (autoBrightControls.any { isRawPointInView(it.view, rawX, rawY) }) return true
        if (volMuteControls.any { isRawPointInView(it.view, rawX, rawY) }) return true
        return false
    }

    private fun isRawPointInView(v: View, rawX: Float, rawY: Float, padPx: Float = 0f): Boolean {
        if (v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) return false
        v.getLocationOnScreen(dragLoc)
        val x = dragLoc[0] - padPx
        val y = dragLoc[1] - padPx
        return rawX >= x && rawX <= dragLoc[0] + v.width + padPx && rawY >= y && rawY <= dragLoc[1] + v.height + padPx
    }

    private fun findEditTileAt(rawX: Float, rawY: Float): EditTileTarget? {
        val curPage = if (usingPagedMode) pager.currentPage else -1
        return editTargets.firstOrNull { t ->
            (!usingPagedMode || t.pageIdx == curPage) && isRawPointInView(t.view, rawX, rawY)
        }
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (isEditing) {
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (config.isOneUiStyle) {
            if (isEditing) parent?.requestDisallowInterceptTouchEvent(true)
            return super.dispatchTouchEvent(ev)
        }
        if (!isEditing) {
            if (config.isIosStyle && iosActiveSubPage == 0) {
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        removeCallbacks(emptyHoldEditRunnable)
                        emptyHoldArmed = false
                        val rx = ev.rawX
                        val ry = ev.rawY
                        if (!hitsAnyInteractiveControl(rx, ry)) {
                            emptyHoldDownX = rx
                            emptyHoldDownY = ry
                            emptyHoldArmed = true
                            postDelayed(emptyHoldEditRunnable, com.qsstudio.app.config.IosControlSpec.EDIT_EMPTY_HOLD_MS)
                        }
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (emptyHoldArmed) {
                            val dMax = maxOf(kotlin.math.abs(ev.rawX - emptyHoldDownX), kotlin.math.abs(ev.rawY - emptyHoldDownY))
                            if (dMax > editTouchSlop) {
                                emptyHoldArmed = false
                                removeCallbacks(emptyHoldEditRunnable)
                            }
                        }
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        if (emptyHoldArmed) {
                            emptyHoldArmed = false
                            removeCallbacks(emptyHoldEditRunnable)
                        }
                    }
                }
            }
            return super.dispatchTouchEvent(ev)
        }
        parent?.requestDisallowInterceptTouchEvent(true)

        val rawX = ev.rawX
        val rawY = ev.rawY
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragDownRawX = rawX
                dragDownRawY = rawY
                dragLastRawX = rawX
                dragLastRawY = rawY
                removeCallbacks(longPressRunnable)
                dragCandidate = null

                // 1) Priority: Resize handles (iOS bottom-right curved arc on ANY tile, or PixelOS handles on selected tile)
                val curPage = if (usingPagedMode) pager.currentPage else -1
                if (config.isIosStyle) {
                    val hitPad = dpF(12)
                    val cornerTarget = editTargets.firstOrNull { t ->
                        (!usingPagedMode || t.pageIdx == curPage) &&
                            t.resizeCornerHandle?.let { isRawPointInView(it, rawX, rawY, hitPad) } == true
                    }
                    if (cornerTarget != null) {
                        val item = activeEditList().getOrNull(cornerTarget.index)
                        if (item != null) {
                            resizeAxis = 3
                            resizeTargetIndex = cornerTarget.index
                            editSelectedIndex = cornerTarget.index
                            resizeDownRawX = rawX
                            resizeDownRawY = rawY
                            resizeStartColSpan = item.colSpan
                            resizeStartRowSpan = item.rowSpan
                            parent?.requestDisallowInterceptTouchEvent(true)
                            if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                            return true
                        }
                    }
                }
                val selTarget = editTargets.firstOrNull {
                    it.index == editSelectedIndex && (!usingPagedMode || it.pageIdx == curPage)
                }
                if (selTarget != null && !config.isIosStyle) {
                    val hitPad = dpF(10)
                    val hitRight = selTarget.resizeRightHandle?.let { isRawPointInView(it, rawX, rawY, hitPad) } == true
                    val hitBottom = selTarget.resizeBottomHandle?.let { isRawPointInView(it, rawX, rawY, hitPad) } == true
                    if (hitRight || hitBottom) {
                        val item = activeEditList().getOrNull(selTarget.index)
                        if (item != null) {
                            resizeAxis = if (hitRight) 1 else 2
                            resizeTargetIndex = selTarget.index
                            resizeDownRawX = rawX
                            resizeDownRawY = rawY
                            resizeStartColSpan = item.colSpan
                            resizeStartRowSpan = item.rowSpan
                            parent?.requestDisallowInterceptTouchEvent(true)
                            if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                            return true
                        }
                    }
                }


                // 2) Let chrome controls (header, inspector, add tray, dots, remove badges) handle taps normally
                val inChrome = isRawPointInView(headerSlot, rawX, rawY) ||
                    isRawPointInView(editInspectorBar, rawX, rawY) ||
                    isRawPointInView(editAddTray, rawX, rawY) ||
                    (dotsRow.visibility == View.VISIBLE && isRawPointInView(dotsRow, rawX, rawY))
                if (!inChrome) {
                    val hit = findEditTileAt(rawX, rawY)
                    val hitRem = hit?.removeBtn?.let { isRawPointInView(it, rawX, rawY) } == true
                    if (hit != null && !hitRem) {
                        dragCandidate = hit
                        postDelayed(longPressRunnable, 230L)
                    }
                }
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                dragLastRawX = rawX
                dragLastRawY = rawY
                if (resizeAxis != 0) {
                    handleResizeMove(rawX, rawY)
                    return true
                }
                if (dragActive) {
                    handleDragMove(rawX, rawY)
                    return true
                }
                if (dragCandidate != null) {
                    val dx = kotlin.math.abs(rawX - dragDownRawX)
                    val dy = kotlin.math.abs(rawY - dragDownRawY)
                    if (dx > editTouchSlop * 1.15f || dy > editTouchSlop * 1.15f) {
                        removeCallbacks(longPressRunnable)
                        dragCandidate = null
                    }
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                if (resizeAxis != 0) {
                    resizeAxis = 0
                    resizeTargetIndex = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                    val w = if (width > 0) width else resources.displayMetrics.widthPixels
                    if (w > 0) rebuildLayoutSafe(w)
                    return true
                }
                if (dragActive) {
                    endTileDrag(cancelled = false)
                    return true
                }
                val cand = dragCandidate
                dragCandidate = null
                val movedDist = maxOf(kotlin.math.abs(rawX - dragDownRawX), kotlin.math.abs(rawY - dragDownRawY))
                val hitRem = cand?.removeBtn?.let { isRawPointInView(it, rawX, rawY) } == true
                if (cand != null && movedDist <= editTouchSlop * 1.15f && !hitRem) {
                    if (!config.isIosStyle) {
                        editSelectedIndex = if (editSelectedIndex == cand.index) -1 else cand.index
                        pendingSelectPopIndex = editSelectedIndex
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                        val w = if (width > 0) width else resources.displayMetrics.widthPixels
                        if (w > 0) rebuildLayoutSafe(w)
                    }
                    return true
                } else if (config.isIosStyle && cand == null && movedDist <= editTouchSlop * 1.15f) {
                    val inChrome = isRawPointInView(headerSlot, rawX, rawY) ||
                        isRawPointInView(editAddTray, rawX, rawY)
                    if (!inChrome && findEditTileAt(rawX, rawY) == null) {
                        if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                        exitEditMode(save = true)
                        return true
                    }
                }
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                dragCandidate = null
                if (resizeAxis != 0) {
                    resizeAxis = 0
                    resizeTargetIndex = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    val w = if (width > 0) width else resources.displayMetrics.widthPixels
                    if (w > 0) rebuildLayoutSafe(w)
                    return true
                }
                if (dragActive) {
                    endTileDrag(cancelled = true)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    fun notifyPanelOpened() {
        lastPanelOpenMs = android.os.SystemClock.uptimeMillis()
    }

    private fun isTouchGuarded(): Boolean {
        if (isEditing || !config.accidentalTouchGuard) return false
        val now = android.os.SystemClock.uptimeMillis()
        return (now - lastPanelOpenMs) < 160L || (usingPagedMode && pager.isRecentSwipe(160L))
    }

    private fun lerpColor(from: Int, to: Int, t: Float): Int {
        val c = t.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + ((Color.alpha(to) - Color.alpha(from)) * c)).roundToInt()
        val r = (Color.red(from) + ((Color.red(to) - Color.red(from)) * c)).roundToInt()
        val g = (Color.green(from) + ((Color.green(to) - Color.green(from)) * c)).roundToInt()
        val b = (Color.blue(from) + ((Color.blue(to) - Color.blue(from)) * c)).roundToInt()
        return Color.argb(a, r, g, b)
    }

    private fun updatePageDotsContinuous(position: Float) {
        applyHorizontalPageParallax(position)
        val pal = currentPalette()
        val inactiveColor = if (pal.isDark) Color.argb(95, 255, 255, 255) else Color.argb(72, 17, 28, 34)
        val minW = dp(6)
        val maxW = dp(18)
        val activeColor = if (config.isIosStyle) (if (pal.isDark) Color.WHITE else Color.parseColor("#1C1C1E")) else pal.accent
        pageDotViews.forEachIndexed { idx, v ->
            val proximity = (1f - kotlin.math.abs(position - idx)).coerceIn(0f, 1f)
            val w = (minW + (maxW - minW) * proximity).roundToInt()
            val lp = (v.layoutParams as? LinearLayout.LayoutParams) ?: LinearLayout.LayoutParams(w, minW)
            if (lp.width != w) {
                lp.width = w
                lp.height = minW
                v.layoutParams = lp
            }
            val bg = (v.background as? GradientDrawable) ?: GradientDrawable().apply {
                cornerRadius = 999f
                v.background = this
            }
            bg.setColor(lerpColor(inactiveColor, activeColor, proximity))
        }
        iosPageDotViews.forEachIndexed { idx, v ->
            val proximity = (1f - kotlin.math.abs(position - idx)).coerceIn(0f, 1f)
            val h = (minW + (maxW - minW) * proximity).roundToInt()
            val lp = (v.layoutParams as? LinearLayout.LayoutParams) ?: LinearLayout.LayoutParams(minW, h)
            if (lp.height != h) {
                lp.width = minW
                lp.height = h
                v.layoutParams = lp
            }
            val bg = (v.background as? GradientDrawable) ?: GradientDrawable().apply {
                cornerRadius = 999f
                v.background = this
            }
            bg.setColor(lerpColor(inactiveColor, activeColor, proximity))
        }
    }

    private fun updatePageDots(activeIdx: Int) {
        updatePageDotsContinuous(activeIdx.toFloat())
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
                    if (isEditing || isChildControlDragging()) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (isEditing || isChildControlDragging()) {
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
                    if (!isEditing) parent?.requestDisallowInterceptTouchEvent(false)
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
        val style: com.qsstudio.app.config.TileStyle?,
        var bgDrawable: GradientDrawable? = null,
        var animInitialized: Boolean = false,
        var curBgColor: Int = Color.TRANSPARENT,
        var curIconColor: Int = Color.TRANSPARENT,
        var curBorderColor: Int = Color.TRANSPARENT,
        var curBorderW: Int = -1,
        var stateAnim: android.animation.ValueAnimator? = null,
        var glassBg: IosGlassDrawable? = null
    )

    private val mediaCards = mutableListOf<MediaCardView>()
    private val compactMedias = mutableListOf<CompactMediaView>()
    private val volumeSliders = mutableListOf<VerticalSliderView>()
    private val brightnessSliders = mutableListOf<VerticalSliderView>()
    private val ringerSliders = mutableListOf<RingerSliderView>()
    private val autoBrightControls = mutableListOf<ControlHolder>()
    private val volMuteControls = mutableListOf<ControlHolder>()
    private var dateTextView: TextView? = null
    private var iosPrivacyPill: LinearLayout? = null
    private var iosPrivacyDotCam: View? = null
    private var iosPrivacyDotMic: View? = null
    private var iosPrivacyLabel: TextView? = null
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
        var glassBg: IosGlassDrawable? = null,
        var badgeGlassBg: IosGlassDrawable? = null
    )

    private var isRebuildingLayout = false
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
        clipChildren = true
        clipToPadding = true
        scrollView.addView(rootColumn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerColumn.addView(headerSlot, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerColumn.addView(editInspectorBar, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerColumn.addView(pager, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        outerColumn.addView(dotsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        outerColumn.addView(scrollView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(outerColumn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(
            iosDots,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = dp(8)
            }
        )
        setOnApplyWindowInsetsListener { _, insets ->
            lastResolvedTopClearance = -1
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

    private fun makeEditPill(
        label: String,
        bgColor: Int,
        textColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        onClick: () -> Unit
    ): TextView =
        TextView(context).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 999f
                if (strokeColor != Color.TRANSPARENT) setStroke(dp(1), strokeColor)
            }
            BentoMotion.attachAxionPress(this, 0.92f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
            setOnClickListener { onClick() }
        }

    private fun makeEditBackArrow(color: Int, onClick: () -> Unit): View =
        object : View(context) {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 2.1f * resources.displayMetrics.density
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
            }
            private val path = android.graphics.Path()

            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val cx = width * 0.5f
                val cy = height * 0.5f
                val r = 7.2f * resources.displayMetrics.density
                path.reset()
                path.moveTo(cx + r, cy)
                path.lineTo(cx - r, cy)
                path.moveTo(cx - r * 0.1f, cy - r * 0.85f)
                path.lineTo(cx - r, cy)
                path.lineTo(cx - r * 0.1f, cy + r * 0.85f)
                canvas.drawPath(path, paint)
            }
        }.apply {
            BentoMotion.attachAxionPress(this, 0.86f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(currentPalette().ripple),
                null,
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                }
            )
            setOnClickListener { onClick() }
        }

    private fun makePixelOsEditContainerBg(pal: com.qsstudio.app.config.QsPalette): GradientDrawable =
        GradientDrawable().apply {
            val fillAlpha = if (pal.isDark) 34 else 22
            val strokeAlpha = if (pal.isDark) 215 else 195
            setColor(QsConfig.applyAlpha(pal.accent, fillAlpha))
            cornerRadius = dpF(28)
            setStroke((1.5f * resources.displayMetrics.density).roundToInt().coerceAtLeast(2), QsConfig.applyAlpha(pal.accent, strokeAlpha))
        }

    private fun rebuildEditInspectorOnly() {
        // PixelOS Edit tiles design displays the title, selection status, Style… and Remove directly inside headerSlot.
        editInspectorBar.removeAllViews()
        editInspectorBar.visibility = View.GONE
    }

    private fun rebuildEditAddTray(availableSpecs: List<String>, padL: Int, padR: Int, safeBot: Int) {
        editAddTray.removeAllViews()
        if (!isEditing) {
            editAddTray.visibility = View.GONE
            editAddTray.background = null
            return
        }
        if (config.isIosStyle) {
            val pal = currentPalette()
            val dark = pal.isDark
            editAddTray.visibility = View.VISIBLE
            editAddTray.background = null
            editAddTray.setPadding(0, dp(20), 0, safeBot + dp(8))
            val pillGlass = IosGlassDrawable(
                fillColor = IosSemanticColors.inactiveTileFill(dark, config.isGlassTinted),
                radiusPx = dpF(26),
                smoothing = 0.6f,
                tokens = config.tokens(),
                density = density,
                isDark = dark
            )
            val addControlPill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = pillGlass
                setPadding(dp(22), dp(13), dp(22), dp(13))
                applyIosShadow(this, com.qsstudio.app.config.IosControlSpec.SHADOW_IDLE_ELEV_DP)
                addView(TextView(context).apply {
                    text = "+  Add a Control"
                    setTextColor(if (dark) Color.WHITE else IosSemanticColors.darkInk())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                })
                BentoMotion.attachIosPress(this, 1.05f, { config.sliderHaptics }, onDownHaptic = null) { p ->
                    pillGlass.setPressedHighlight(p)
                }
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    openIosControlsGallery()
                }
            }
            editAddTray.addView(
                addControlPill,
                LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            )
            return
        }
        if (false) {
            editAddTray.visibility = View.GONE
            editAddTray.background = null
            return
        }
        val pal = currentPalette()
        editAddTray.visibility = View.VISIBLE
        editAddTray.background = null
        editAddTray.setPadding(0, dp(14), 0, safeBot)

        val list = activeEditList()
        val usedKeys = list.map { BentoItem.canonicalKey(it.id) }.toSet()

        val builtinWidgets = listOf(
            BentoItem(BentoItem.ID_MEDIA, 2, 2),
            BentoItem(BentoItem.ID_VOLUME, 1, 2),
            BentoItem(BentoItem.ID_BRIGHTNESS, 1, 2),
            BentoItem(BentoItem.ID_RINGER, 3, 1),
            BentoItem(BentoItem.ID_AUTO_BRIGHTNESS, 1, 1),
            BentoItem(BentoItem.ID_VOLUME_MUTE, 1, 1)
        )
        val allTileSpecs = (
            availableSpecs +
                com.qsstudio.app.hook.SystemUiRegistry.tiles.keys.sorted() +
                listOf(
                    "wifi", "bt", "cell", "hotspot", "flashlight", "rotation",
                    "dnd", "airplane", "battery", "dark", "night", "reduce_brightness",
                    "location", "screenrecord", "cast", "alarm", "cameratoggle",
                    "mictoggle", "saver", "sync", "qr_code_scanner", "controls", "wallet"
                )
            ).map { it.trim() }.filter { it.isNotEmpty() }

        val addable = mutableListOf<BentoItem>()
        val seen = usedKeys.toMutableSet()
        builtinWidgets.forEach { wItem ->
            if (seen.add(BentoItem.canonicalKey(wItem.id))) addable.add(wItem)
        }
        allTileSpecs.forEach { spec ->
            if (seen.add(BentoItem.canonicalKey(spec))) {
                val cs = if (spec == "wifi" || spec == "bt") 2 else 1
                addable.add(BentoItem(spec, cs, 1))
            }
        }

        // Pixel OS 17 style rounded bottom sheet card with 4-column circular Add Tiles grid
        val sheetCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(
                    if (pal.isDark) QsConfig.applyAlpha(Color.parseColor("#182328"), 230)
                    else QsConfig.applyAlpha(Color.WHITE, 236)
                )
                cornerRadius = dpF(26)
            }
        }

        val trayHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(10))
        }
        trayHeader.addView(
            ImageView(context).apply {
                setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.EDIT, pal.primaryText))
                alpha = 0.85f
            },
            LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) }
        )
        trayHeader.addView(TextView(context).apply {
            text = if (addable.isEmpty()) "All tiles & widgets added" else "Add tiles (${addable.size})"
            setTextColor(pal.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        })
        sheetCard.addView(trayHeader)

        if (addable.isNotEmpty()) {
            val gridCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            val circleBg = if (pal.isDark) Color.argb(46, 255, 255, 255) else Color.argb(18, 17, 28, 34)
            var idx = 0
            while (idx < addable.size) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(10))
                }
                for (c in 0 until 4) {
                    val cand = addable.getOrNull(idx + c)
                    val cell = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(dp(2), dp(2), dp(2), dp(2))
                    }
                    if (cand != null) {
                        val iconBox = FrameLayout(context)
                        val circle = FrameLayout(context).apply {
                            background = GradientDrawable().apply {
                                setColor(circleBg)
                                cornerRadius = 999f
                            }
                            addView(
                                ImageView(context).apply {
                                    setImageDrawable(BentoIconDrawable.forContext(context, iconForSpec(cand.id), pal.primaryText))
                                },
                                FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER)
                            )
                        }
                        iconBox.addView(circle, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))

                        val plusBadge = TextView(context).apply {
                            text = "+"
                            setTextColor(pal.activeIcon)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                            gravity = Gravity.CENTER
                            background = GradientDrawable().apply {
                                setColor(pal.accent)
                                cornerRadius = 999f
                            }
                        }
                        iconBox.addView(plusBadge, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END))
                        cell.addView(iconBox, LinearLayout.LayoutParams(dp(56), dp(52)))

                        cell.addView(TextView(context).apply {
                            text = BentoItem.friendlyName(cand.id)
                            setTextColor(pal.primaryText)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            gravity = Gravity.CENTER
                            setPadding(dp(2), dp(4), dp(2), 0)
                        })

                        BentoMotion.attachAxionPress(cell, 0.92f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                        cell.setOnClickListener {
                            val l = activeEditList()
                            val cols = config.effectiveColumns(isLandscapeView())
                            l.add(cand.normalized(cols))
                            editSelectedIndex = l.lastIndex
                            pendingSelectPopIndex = editSelectedIndex
                            if (config.sliderHaptics) BentoMotion.performHaptic(cell, BentoMotion.HapticKind.TOGGLE_ON)
                            val w = if (width > 0) width else resources.displayMetrics.widthPixels
                            if (w > 0) {
                                rebuildLayoutSafe(w)
                            }
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                }
                gridCol.addView(row)
                idx += 4
            }
            sheetCard.addView(gridCol, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        editAddTray.addView(sheetCard, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun contentItemCount(): Int =
        if (config.isOneUiStyle && oneUiPanelView != null) 12 else
        tileHolders.size + connectivityViews.size + mediaCards.size + compactMedias.size +
        volumeSliders.size + brightnessSliders.size + ringerSliders.size +
        autoBrightControls.size + volMuteControls.size

    fun isLayoutEmpty(): Boolean {
        if (config.isOneUiStyle) return oneUiPanelView == null
        if (isEditing && activeEditList().isEmpty()) return false
        return (pager.childCount == 0 && rootColumn.childCount == 0) || contentItemCount() == 0
    }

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
        if (isEditing && !forceRebuild) return
        val json = newConfig.toJson()
        if (!forceRebuild && json == lastConfigJson && !isLayoutEmpty()) return
        config = newConfig
        lastConfigJson = json
        lastBuiltOrientation = resources.configuration.orientation
        lastUiNightMask = currentNightMask()
        com.qsstudio.app.config.MicroLogger.log("FULL", "updateConfig force=$forceRebuild w=$width h=$height orient=$lastBuiltOrientation night=$lastUiNightMask cols=${config.effectiveColumns(isLandscapeView())} rows=${config.qsRowsPerPage} split=${config.landscapeSplitShade}")
        applyPanelBackground()
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        if (w > 0) {
            if (width > 0) lastBuiltWidthPx = w
            rebuildLayoutSafe(w)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshWallpaperBrightness()
        requestApplyInsets()
        ensureLayoutBuilt()
        post {
            applyPanelBackground()
            updateTopClearance()
            refreshAllStates()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(emptyHoldEditRunnable)
        emptyHoldArmed = false
        elasticSpring.cancel()
        stopIosJiggle()
        IosTiltLighting.removeListener(tiltRefreshCb)
        IosTiltLighting.stop()
        super.onDetachedFromWindow()
    }

    private fun stopIosJiggle() {
        iosJiggleAnims.forEach { it.cancel() }
        iosJiggleAnims.clear()
    }

    private fun switchIosSubPage(pageIndex: Int, animate: Boolean = true) {
        val target = pageIndex.coerceIn(0, 2)
        if (target != iosActiveSubPage) {
            com.qsstudio.app.config.MicroLogger.log("TOUCH", "IOS_RAIL page=$iosActiveSubPage->$target anim=$animate")
        }
        iosActiveSubPage = target
        iosRail?.activePage = target
        val sub = iosSubPages
        val mainGridHost = if (usingPagedMode) pager else scrollView
        if (target == 0) {
            sub?.visibility = View.GONE
            mainGridHost.visibility = View.VISIBLE
            val showBottomDots = usingPagedMode && pageDotViews.size > 1
            dotsRow.visibility = if (showBottomDots) View.VISIBLE else View.GONE
            if (showBottomDots && pager.paddingBottom != 0) pager.setPadding(0, 0, 0, 0)
            if (animate) {
                mainGridHost.animate().cancel()
                mainGridHost.alpha = 0f
                mainGridHost.translationY = -dpF(18)
                mainGridHost.animate().alpha(1f).translationY(0f).setDuration(220L)
                    .setInterpolator(BentoMotion.emphasizedDecel).start()
            } else {
                mainGridHost.alpha = 1f
                mainGridHost.translationY = 0f
            }
        } else {
            mainGridHost.visibility = View.GONE
            dotsRow.visibility = View.GONE
            sub?.visibility = View.VISIBLE
            sub?.showSubPage(target - 1, animate = animate)
        }
    }

    private fun openIosControlsGallery() {
        val pal = currentPalette()
        val availableSpecs = bridge.getTileOrderFromSystem(config.tileOrder)
        val used = activeEditList().map { BentoItem.canonicalKey(it.id) }.toSet()
        IosControlsGallerySheet.show(
            context = context,
            bridge = bridge,
            availableSpecs = availableSpecs,
            usedKeys = used,
            isDark = pal.isDark,
            tinted = config.isGlassTinted,
            hapticsEnabled = config.sliderHaptics,
            onAddControl = { item ->
                val list = activeEditList()
                val cols = config.effectiveColumns(isLandscapeView())
                val norm = item.normalized(cols)
                list.add(norm)
                com.qsstudio.app.config.MicroLogger.log("EDIT", "GALLERY_ADD spec=${norm.id} span=${norm.colSpan}x${norm.rowSpan} total=${list.size}")
                val w = if (width > 0) width else resources.displayMetrics.widthPixels
                if (w > 0) rebuildLayoutSafe(w)
            }
        )
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this) {
            if (visibility == View.VISIBLE) {
                if (isLayoutEmpty()) ensureLayoutBuilt()
                if (lastResolvedTopClearance <= 0) post { updateTopClearance() }
                if (config.isIosStyle) {
                    IosTiltLighting.addListener(tiltRefreshCb)
                    IosTiltLighting.start(context)
                }
            } else {
                IosTiltLighting.removeListener(tiltRefreshCb)
                IosTiltLighting.stop()
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val curOrient = resources.configuration.orientation
        val curNight = currentNightMask()
        com.qsstudio.app.config.MicroLogger.logIfChanged(
            "full_size",
            "FULL",
            "onSizeChanged ${oldw}x${oldh}->${w}x${h} orient=$curOrient night=$curNight lastBuiltW=$lastBuiltWidthPx pad=($paddingLeft,$paddingTop,$paddingRight,$paddingBottom)"
        )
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
        val prevNight = lastUiNightMask
        lastBuiltWidthPx = -1
        lastResolvedTopClearance = -1
        com.qsstudio.app.config.MicroLogger.log("FULL", "onConfigChanged orient=${newConfig?.orientation} uiMode=${newConfig?.uiMode} w=$width h=$height")
        post {
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            if (w > 0) {
                lastBuiltWidthPx = w
                lastBuiltOrientation = resources.configuration.orientation
                val nextNight = currentNightMask()
                lastUiNightMask = nextNight
                applyPanelBackground()
                rebuildLayoutSafe(w)
                if (prevNight != -1 && prevNight != nextNight && config.themeMode == 0 && (!config.isIosStyle || config.iosFollowSystemLight) && visibility == View.VISIBLE) {
                    val content = activeContentHost()
                    content.animate().cancel()
                    content.alpha = 0.25f
                    content.scaleX = 0.985f
                    content.scaleY = 0.985f
                    content.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(260L)
                        .setInterpolator(BentoMotion.emphasizedDecel)
                        .start()
                }
            }
        }
    }

    private fun tryCreateBackgroundBlur(blurRadiusPx: Int): android.graphics.drawable.Drawable? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return null
        if (!isAttachedToWindow || blurRadiusPx <= 0) return null
        // Cap full-screen live blur at 48dp (~120px) for locked 120Hz GPU fill-rate while keeping creamy frost
        val safeRadius = blurRadiusPx.coerceAtMost(dp(48))
        return runCatching {
            val mGetRoot = View::class.java.getMethod("getViewRootImpl")
            val vri = mGetRoot.invoke(this) ?: return@runCatching null
            val mCreate = vri.javaClass.getMethod("createBackgroundBlurDrawable")
            val blurD = mCreate.invoke(vri) as? android.graphics.drawable.Drawable ?: return@runCatching null
            blurD.javaClass.getMethod("setBlurRadius", Int::class.javaPrimitiveType).invoke(blurD, safeRadius)
            blurD
        }.getOrNull()
    }

    private fun noPadInset(d: android.graphics.drawable.Drawable, l: Int, t: Int, r: Int, b: Int) =
        object : android.graphics.drawable.InsetDrawable(d, l, t, r, b) {
            override fun getPadding(padding: android.graphics.Rect): Boolean {
                padding.setEmpty()
                return false
            }
        }

    private fun applyPanelBackground() {
        val pal = currentPalette()
        val base = pal.panelBase
        val alpha = pal.panelAlpha
        val isSplitLand = isLandscapeView() && config.landscapeSplitShade
        val cardRadiusPx = if (isSplitLand) dpF(28) else 0f
        val effectiveAlpha255 = if (isSplitLand) 255 else lastBgAlpha255.coerceIn(0, 255)

        fun installBackdrop(blur: android.graphics.drawable.Drawable?, tint: android.graphics.drawable.Drawable?) {
            panelBlurDrawable = blur
            panelTintDrawable = tint
            blur?.alpha = effectiveAlpha255
            tint?.alpha = effectiveAlpha255
            val rawBg: android.graphics.drawable.Drawable? = when {
                blur != null && tint != null -> android.graphics.drawable.LayerDrawable(arrayOf(blur, tint))
                tint != null -> tint
                blur != null -> blur
                else -> null
            }
            background = if (rawBg != null && isSplitLand) {
                noPadInset(rawBg, dp(4), dp(2), dp(10), dp(10))
            } else {
                rawBg
            }
            clipToOutline = false
            if (paddingLeft != 0 || paddingTop != 0 || paddingRight != 0 || paddingBottom != 0) {
                setPadding(0, 0, 0, 0)
            }
        }

        if (config.isIosStyle) {
            val tokens = config.tokens()
            val scrimColor = com.qsstudio.app.config.IosSemanticColors.panelScrimColor(pal.isDark)
            val dimA = com.qsstudio.app.config.IosSemanticColors.panelScrimAlpha(pal.isDark, config.isGlassTinted, isWallpaperBright)
            val tint = GradientDrawable().apply {
                setColor(QsConfig.applyAlpha(scrimColor, dimA))
                if (cardRadiusPx > 0f) cornerRadius = cardRadiusPx
            }
            val blur = tryCreateBackgroundBlur(dp(tokens.backdropBlurRadiusDp))?.also { bd ->
                if (cardRadiusPx > 0f) {
                    runCatching {
                        bd.javaClass.getMethod("setCornerRadius", Float::class.javaPrimitiveType).invoke(bd, cardRadiusPx)
                    }
                }
            }
            installBackdrop(blur, tint)
            return
        }
        if (config.isRealmeStyle || config.isOneUiStyle) {
            val tokens = config.tokens()
            val tint = GradientDrawable().apply {
                setColor(QsConfig.applyAlpha(base, alpha))
                if (cardRadiusPx > 0f) cornerRadius = cardRadiusPx
            }
            val skipBlur = config.isOneUiStyle && config.oneUiSurfaceMode == 2
            val blur = if (skipBlur) null else tryCreateBackgroundBlur(dp(tokens.backdropBlurRadiusDp))?.also { bd ->
                if (cardRadiusPx > 0f) {
                    runCatching {
                        bd.javaClass.getMethod("setCornerRadius", Float::class.javaPrimitiveType).invoke(bd, cardRadiusPx)
                    }
                }
            }
            installBackdrop(blur, tint)
            return
        }
        if (alpha <= 0 && !(config.panelTranslucentMode && config.transparencyIntensity > 0)) {
            installBackdrop(null, null)
        } else if (config.panelTranslucentMode) {
            val topA = (alpha * 0.42f).roundToInt().coerceIn(0, 255)
            val tint = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(QsConfig.applyAlpha(base, topA), QsConfig.applyAlpha(base, alpha))
            ).apply {
                if (cardRadiusPx > 0f) cornerRadius = cardRadiusPx
            }
            val blurPx = (14 + ((config.transparencyIntensity.coerceIn(0, 100) / 100f) * 64f)).roundToInt()
            val blur = if (config.transparencyIntensity > 0) tryCreateBackgroundBlur(blurPx)?.also { bd ->
                if (cardRadiusPx > 0f) {
                    runCatching {
                        bd.javaClass.getMethod("setCornerRadius", Float::class.javaPrimitiveType).invoke(bd, cardRadiusPx)
                    }
                }
            } else null
            installBackdrop(blur, tint)
        } else {
            val solid = GradientDrawable().apply {
                setColor(QsConfig.applyAlpha(base, alpha))
                if (cardRadiusPx > 0f) cornerRadius = cardRadiusPx
            }
            installBackdrop(null, solid)
        }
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
                    refreshSliders()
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

    private fun rebuildLayoutSafe(totalWidthPx: Int) {
        if (isRebuildingLayout) {
            com.qsstudio.app.config.MicroLogger.logIfChanged(
                "reentrant_rebuild",
                "ERR",
                "FULL/rebuildLayout REENTRANT_BLOCKED w=$totalWidthPx edit=$isEditing items=${contentItemCount()}"
            )
            return
        }
        isRebuildingLayout = true
        val t0 = android.os.SystemClock.elapsedRealtimeNanos()
        try {
            lastBuiltOrientation = resources.configuration.orientation
            lastUiNightMask = currentNightMask()
            rebuildLayout(totalWidthPx)
            lastBuildError = null
            if (com.qsstudio.app.config.MicroLogger.enabled) {
                val ms = (android.os.SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f
                com.qsstudio.app.config.MicroLogger.log(
                    "PERF",
                    "REBUILD dur=${String.format(Locale.US, "%.2f", ms)}ms w=$totalWidthPx h=$height style=${config.themeStyle} edit=$isEditing items=${contentItemCount()} paged=$usingPagedMode"
                )
            }
        } catch (t: Throwable) {
            com.qsstudio.app.config.MicroLogger.logError("FULL", "rebuildLayout", t)
            lastBuildError = "${t.javaClass.simpleName}: ${t.message}"
            android.util.Log.e("QsStudio", "rebuildLayout failed", t)
        } finally {
            isRebuildingLayout = false
        }
    }

    private fun computeHorizontalPads(isLand: Boolean, isSplitLand: Boolean): Pair<Int, Int> {
        val (insetL, insetR) = horizontalInsets()
        val padH = if (config.isIosStyle && !isLand) {
            val s = com.qsstudio.app.config.IosControlSpec.scaleForWidth(resources.displayMetrics.widthPixels / density)
            (com.qsstudio.app.config.IosControlSpec.OUTER_MARGIN_DP * density * s).roundToInt()
        } else {
            dp(if (isLand) config.outerPaddingH.coerceAtMost(12) else config.outerPaddingH)
        }
        val padL = if (isSplitLand) dp(14) else padH + insetL
        val padR = if (isSplitLand) dp(32) else padH + insetR
        return padL to padR
    }

    private fun rebuildLayout(totalWidthPx: Int) {
        if (config.isOneUiStyle) {
            applyPanelBackground()
            outerColumn.visibility = View.GONE
            iosDots.visibility = View.GONE
            stopIosJiggle()
            iosRail?.let { removeView(it) }
            iosRail = null
            iosSubPages?.let { (it.parent as? ViewGroup)?.removeView(it) }
            iosSubPages = null
            iosActiveSubPage = 0
            IosTiltLighting.removeListener(tiltRefreshCb)
            IosTiltLighting.stop()
            val existing = oneUiPanelView
            val panel = if (existing != null && existing.parent === this) {
                existing.also { it.updateConfig(config, force = true, skipRebuild = true) }
            } else {
                existing?.let { (it.parent as? ViewGroup)?.removeView(it) }
                OneUiPanelView(context, bridge, config) { updatedCfg, openStyleAfter ->
                    config = updatedCfg
                    lastConfigJson = updatedCfg.toJson()
                    onSaveConfig(updatedCfg, openStyleAfter)
                }.also { p ->
                    p.onEditModeChanged = { ed ->
                        isEditing = ed
                        onEditModeChanged?.invoke(ed)
                    }
                    addView(p, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                    oneUiPanelView = p
                }
            }
            panel.visibility = View.VISIBLE
            panel.setTopClearancePx(resolveTopPaddingPx(isLandscapeView()))
            panel.rebuild(totalWidthPx)
            return
        } else {
            oneUiPanelView?.let { p ->
                p.visibility = View.GONE
                removeView(p)
            }
            oneUiPanelView = null
            outerColumn.visibility = View.VISIBLE
        }
        headerSlot.removeAllViews()
        rootColumn.removeAllViews()
        pager.removeAllViews()
        dotsRow.removeAllViews()
        pageDotViews.clear()
        iosDots.removeAllViews()
        iosPageDotViews.clear()
        iosDots.visibility = View.GONE
        connectivityViews.clear()
        stopIosJiggle()
        iosRail?.let { removeView(it) }
        iosRail = null
        iosSubPages?.let { (it.parent as? ViewGroup)?.removeView(it) }
        iosSubPages = null
        iosActiveSubPage = 0
        dismissIosOverlay(keepGallery = isEditing)
        editTargets.clear()
        tileHolders.forEach { it.stateAnim?.cancel(); it.stateAnim = null }
        tileHolders.clear()
        mediaCards.clear()
        compactMedias.clear()
        volumeSliders.clear()
        brightnessSliders.clear()
        ringerSliders.clear()
        autoBrightControls.forEach { it.stateAnim?.cancel(); it.stateAnim = null }
        autoBrightControls.clear()
        volMuteControls.forEach { it.stateAnim?.cancel(); it.stateAnim = null }
        volMuteControls.clear()
        dateTextView = null
        iosPrivacyPill = null
        iosPrivacyDotCam = null
        iosPrivacyDotMic = null
        iosPrivacyLabel = null

        val pal = currentPalette()
        val isLand = isLandscapeView()
        val isSplitLand = isLand && config.landscapeSplitShade
        applyPanelBackground()
        val (padL, padR) = computeHorizontalPads(isLand, isSplitLand)
        val padTop = resolveTopPaddingPx(isLand) + if (isSplitLand) dp(2) else 0
        val padBot = dp(if (isLand) config.outerPaddingBottom.coerceAtMost(16) else config.outerPaddingBottom)
        outerColumn.setPadding(0, padTop, 0, 0)
        val contentTopPad = if ((config.showHeader && !isLand) || isEditing) dp((config.headerBottomGap - 8).coerceAtLeast(0)) else 0
        val navInsetBot = runCatching {
            rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
        }.getOrDefault(0)
        val safeBot = (padBot + navInsetBot).coerceAtLeast(dp(if (isLand) 20 else 24))

        val iosScale = if (config.isIosStyle && !isLand) {
            com.qsstudio.app.config.IosControlSpec.scaleForWidth(resources.displayMetrics.widthPixels / density)
        } else 1f
        val gapH = if (config.isIosStyle && !isLand) {
            (com.qsstudio.app.config.IosControlSpec.GUTTER_DP * density * iosScale).roundToInt()
        } else {
            dp(if (isLand) config.gapH.coerceAtMost(10) else config.gapH)
        }
        val baseGapV = if (config.isIosStyle && !isLand) gapH else dp(if (isLand) config.gapV.coerceAtMost(10) else config.gapV)
        val cols = config.effectiveColumns(isLand)
        val screenW = resources.displayMetrics.widthPixels
        val actualBentoW = if (width > 0) width else totalWidthPx
        val effectiveTotalW = if (isSplitLand) {
            val baseHalf = if (actualBentoW > screenW * 0.7f) (actualBentoW * 0.50f).roundToInt() else actualBentoW
            val (iL, iR) = horizontalInsets()
            val selfLeft = if (isAttachedToWindow) {
                val loc = IntArray(2)
                getLocationOnScreen(loc)
                loc[0].coerceIn(0, (screenW * 0.25f).toInt())
            } else 0
            // Real physical screen width is displayMetrics.widthPixels + cutout inset; keep right edge strictly left of 50%
            val realScreenHalf = (screenW + iL + iR) / 2
            val maxSafeW = (realScreenHalf - selfLeft - dp(4)).coerceAtLeast(dp(220))
            minOf(baseHalf, maxSafeW)
        } else actualBentoW
        val editBoxPad = if (isEditing && !config.isIosStyle) dp(10) else 0
        val usableW = (effectiveTotalW - padL - padR - editBoxPad * 2).coerceAtLeast(dp(180))
        val cellW = ((usableW - gapH * (cols - 1)) / cols.toFloat()).toInt().coerceAtLeast(dp(40))
        val (iL, iR) = horizontalInsets()
        com.qsstudio.app.config.MicroLogger.log(
            if (isLand) "LAND" else "FULL",
            "rebuildLayout w=$width totalW=$totalWidthPx effW=$effectiveTotalW usableW=$usableW cellW=$cellW cols=$cols pad=($padL,$padTop,$padR,$safeBot) selfPad=($paddingLeft,$paddingTop,$paddingRight,$paddingBottom) ins=($iL,$iR) split=$isSplitLand edit=$isEditing"
        )
        if (isLand) {
            android.util.Log.i("QsStudio", "land rebuild: w=$width totalW=$totalWidthPx effW=$effectiveTotalW padL=$padL padR=$padR iL=$iL iR=$iR usableW=$usableW cellW=$cellW cols=$cols split=$isSplitLand")
        }
        val maxLandCell = dp(if (isSplitLand) 92 else 72)
        val effectiveCellSize = if (isLand) cellW.coerceAtMost(maxLandCell) else cellW
        val rawTileW = (effectiveCellSize * (config.tileWidthPercent / 100f)).roundToInt().coerceAtLeast(dp(40))
        val baseRowUnitH = if (config.isIosStyle) {
            if (isLand) minOf(cellW, dp(if (isSplitLand) 70 else 64)) else cellW
        } else if (isLand) {
            minOf(if (config.tileSquareLock) rawTileW else dp(config.tileHeight), dp(if (isSplitLand) 86 else 62))
        } else {
            if (config.tileSquareLock) rawTileW else dp(config.tileHeight)
        }
        val basePillH = if (config.isIosStyle) {
            baseRowUnitH
        } else if (isLand) dp(config.pillHeight.coerceAtMost(if (isSplitLand) 84 else 62)) else dp(config.pillHeight)
        val baseMediaH = if (config.isIosStyle) {
            baseRowUnitH * 2 + baseGapV
        } else if (isLand) dp(config.mediaHeight.coerceAtMost(if (isSplitLand) 182 else 136)) else dp(config.mediaHeight)
        val baseSliderH = if (config.isIosStyle) {
            baseRowUnitH * 2 + baseGapV
        } else if (isLand) dp(config.sliderHeight.coerceAtMost(if (isSplitLand) 182 else 136)) else dp(config.sliderHeight)

        val accent = pal.accent
        val activeIcon = pal.activeIcon
        val inactiveSurface = pal.inactiveSurface
        val mediaSurface = pal.mediaSurface
        val sliderTrack = pal.sliderTrack
        val primaryText = pal.primaryText
        val secondaryText = pal.secondaryText

        val availableSpecs = bridge.getTileOrderFromSystem(config.tileOrder)

        // ---- 1) Pinned Header Row (stays cleanly below ShadeHeader) ----
        var headerEstH = 0
        if (isEditing && config.isIosStyle) {
            headerSlot.visibility = View.VISIBLE
            val headerBotPad = dp(12)
            headerSlot.setPadding(padL, 0, padR, headerBotPad)
            val iosScale = com.qsstudio.app.config.IosControlSpec.scaleForWidth(resources.displayMetrics.widthPixels / density)
            val btnSize = (com.qsstudio.app.config.IosControlSpec.HEADER_BTN_SIZE_DP * density * iosScale).roundToInt()
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val addBtn = IosCircleGlyphView(context, 0, config.tokens(), pal.isDark).apply {
                BentoMotion.attachIosPress(this, 1.07f, { config.sliderHaptics }, onDownHaptic = null)
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    openIosControlsGallery()
                }
            }
            val doneGlass = IosGlassDrawable(
                fillColor = IosSemanticColors.inactiveTileFill(pal.isDark, config.isGlassTinted),
                radiusPx = dpF(18),
                smoothing = 0.6f,
                tokens = config.tokens(),
                density = density,
                isDark = pal.isDark
            )
            val doneBtn = TextView(context).apply {
                text = "Done"
                setTextColor(if (pal.isDark) Color.WHITE else IosSemanticColors.darkInk())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(7), dp(16), dp(7))
                background = doneGlass
                BentoMotion.attachIosPress(this, 1.06f, { config.sliderHaptics }, onDownHaptic = null) { p ->
                    doneGlass.setPressedHighlight(p)
                }
                setOnClickListener {
                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    exitEditMode(save = true)
                }
            }
            header.addView(addBtn, LinearLayout.LayoutParams(btnSize, btnSize))
            header.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            header.addView(doneBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, btnSize))
            headerSlot.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            headerEstH = btnSize + headerBotPad + contentTopPad
            rebuildEditInspectorOnly()
            rebuildEditAddTray(availableSpecs, padL, padR, safeBot)
        } else if (isEditing) {
            headerSlot.visibility = View.VISIBLE
            val headerBotPad = dp(if (isLand) 6 else 10)
            headerSlot.setPadding(padL, 0, padR, headerBotPad)

            val editHeaderCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }

            // Row 1: PixelOS Back arrow · [Full | Short] segmented toggle · Remove / Done pill
            val topBar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topBar.addView(
                makeEditBackArrow(primaryText) { exitEditMode(save = false) },
                LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                    marginStart = -dp(8)
                    marginEnd = dp(4)
                }
            )
            // Compact segmented Full / Short capsule
            val segTrack = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(3), dp(3), dp(3), dp(3))
                background = GradientDrawable().apply {
                    setColor(if (pal.isDark) Color.argb(55, 255, 255, 255) else Color.argb(22, 17, 28, 34))
                    cornerRadius = 999f
                }
            }
            fun segTab(label: String, active: Boolean, onTap: () -> Unit): TextView =
                TextView(context).apply {
                    text = label
                    setTextColor(if (active) activeIcon else secondaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setPadding(dp(11), dp(5), dp(11), dp(5))
                    if (active) {
                        background = GradientDrawable().apply {
                            setColor(accent)
                            cornerRadius = 999f
                        }
                    }
                    setOnClickListener { onTap() }
                }
            segTrack.addView(segTab("Full", !editTargetQqs) { if (editTargetQqs) enterEditMode(editShort = false) })
            segTrack.addView(segTab("Short", editTargetQqs) { if (!editTargetQqs) enterEditMode(editShort = true) })
            topBar.addView(segTrack, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            topBar.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

            val curEditList = activeEditList()
            val selItem = if (editSelectedIndex in curEditList.indices) curEditList[editSelectedIndex] else null
            if (selItem != null) {
                topBar.addView(
                    makeEditPill("Done", inactiveSurface, primaryText, QsConfig.applyAlpha(accent, 110)) {
                        exitEditMode(save = true)
                    },
                    LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) }
                )
                topBar.addView(
                    makeEditPill("Remove", accent, activeIcon) {
                        val l = activeEditList()
                        if (editSelectedIndex in l.indices) {
                            val curPage = if (usingPagedMode) pager.currentPage else -1
                            val oldPositions = captureEditPositions(curPage)
                            l.removeAt(editSelectedIndex)
                            editSelectedIndex = -1
                            if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                            rebuildWithReflow(oldPositions, curPage)
                        }
                    },
                    LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(34))
                )
            } else {
                topBar.addView(
                    makeEditPill("Done", accent, activeIcon) { exitEditMode(save = true) },
                    LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(34))
                )
            }
            editHeaderCol.addView(topBar, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))

            // Row 2: PixelOS "Edit tiles" headline + subtitle (+ Style… pill when a tile is selected)
            val titleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), if (isLand) dp(2) else dp(6), dp(2), dp(2))
            }
            val titleCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            titleCol.addView(TextView(context).apply {
                text = if (editTargetQqs) "Edit short QS" else "Edit tiles"
                setTextColor(primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLand) 19f else 24f)
                typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
                includeFontPadding = false
                maxLines = 1
            })
            val subText = if (selItem != null) {
                val (cR, rR) = spanBoundsFor(selItem, cols)
                val actHint = when {
                    cR.last > cR.first && rR.last > rR.first -> "Drag edge handle to resize"
                    cR.last > cR.first -> "Drag side handle to resize"
                    else -> "Long-press to move"
                }
                "${BentoItem.friendlyName(selItem.id)} · ${selItem.colSpan}×${selItem.rowSpan} · $actHint"
            } else {
                "Select tiles to rearrange and resize"
            }
            titleCol.addView(TextView(context).apply {
                text = subText
                setTextColor(secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            })
            titleRow.addView(titleCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (selItem != null) {
                titleRow.addView(
                    makeEditPill("Style…", inactiveSurface, primaryText, QsConfig.applyAlpha(accent, 110)) {
                        exitEditMode(save = true, openStyleAfter = true)
                    },
                    LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)).apply { marginStart = dp(8) }
                )
            }
            editHeaderCol.addView(titleRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            headerSlot.addView(editHeaderCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            headerEstH = dp(if (isLand) 78 else 96) + headerBotPad + contentTopPad
            rebuildEditInspectorOnly()
            rebuildEditAddTray(availableSpecs, padL, padR, safeBot)
        } else if (config.showHeader && !isLand) {
            editInspectorBar.visibility = View.GONE
            editAddTray.visibility = View.GONE
            headerSlot.visibility = View.VISIBLE
            val headerBotPad = dp(if (config.isIosStyle) 12 else config.headerBottomGap.coerceAtMost(8))
            headerSlot.setPadding(padL, 0, padR, headerBotPad)
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (config.isIosStyle) {
                val iosScale = com.qsstudio.app.config.IosControlSpec.scaleForWidth(resources.displayMetrics.widthPixels / density)
                val btnSize = (com.qsstudio.app.config.IosControlSpec.HEADER_BTN_SIZE_DP * density * iosScale).roundToInt()
                headerEstH = btnSize + headerBotPad + contentTopPad
                val addBtn = IosCircleGlyphView(context, 0, config.tokens(), pal.isDark).apply {
                    BentoMotion.attachIosPress(this, 1.07f, { config.sliderHaptics }, onDownHaptic = null)
                    setOnClickListener {
                        if (!isTouchGuarded()) {
                            if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                            enterEditMode(editShort = false)
                        }
                    }
                    setOnLongClickListener {
                        if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                        bridge.openCustomizerApp()
                        true
                    }
                }
                val powerBtn = IosCircleGlyphView(context, 1, config.tokens(), pal.isDark).apply {
                    hapticsEnabled = { config.sliderHaptics }
                    onPowerHoldTriggered = {
                        if (!isTouchGuarded()) bridge.openPowerMenu()
                    }
                }
                val privGlass = IosGlassDrawable(
                    fillColor = IosSemanticColors.inactiveTileFill(pal.isDark, config.isGlassTinted),
                    radiusPx = dpF(14),
                    smoothing = 0.6f,
                    tokens = config.tokens(),
                    density = density,
                    isDark = pal.isDark
                )
                val dotCam = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(com.qsstudio.app.config.IosControlSpec.COLOR_GREEN)
                    }
                    visibility = View.GONE
                }
                val dotMic = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(com.qsstudio.app.config.IosControlSpec.COLOR_ORANGE)
                    }
                    visibility = View.GONE
                }
                val privLbl = TextView(context).apply {
                    setTextColor(if (pal.isDark) Color.WHITE else IosSemanticColors.darkInk())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                    maxLines = 1
                }
                val privPill = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = privGlass
                    setPadding(dp(10), dp(5), dp(11), dp(5))
                    visibility = View.GONE
                    addView(dotCam, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(5) })
                    addView(dotMic, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(5) })
                    addView(privLbl)
                    setOnClickListener {
                        if (!isTouchGuarded()) {
                            if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                            bridge.openTileSettings("cameratoggle")
                        }
                    }
                }
                iosPrivacyPill = privPill
                iosPrivacyDotCam = dotCam
                iosPrivacyDotMic = dotMic
                iosPrivacyLabel = privLbl

                header.addView(addBtn, LinearLayout.LayoutParams(btnSize, btnSize))
                header.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                header.addView(privPill, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                header.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                header.addView(powerBtn, LinearLayout.LayoutParams(btnSize, btnSize))
            } else {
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
                        if (!isTouchGuarded()) enterEditMode(editShort = false)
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
            }
            headerSlot.addView(
                header,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
        } else {
            editInspectorBar.visibility = View.GONE
            editAddTray.visibility = View.GONE
            headerSlot.visibility = View.GONE
            headerSlot.setPadding(0, 0, 0, 0)
            headerEstH = contentTopPad
        }

        // ---- 2) Dynamic 2D Bento Grid (Horizontal Paged in Portrait vs Vertical Scroll in Landscape/Legacy) ----
        val rawLayout = if (isEditing) {
            activeEditList().toList()
        } else {
            val filteredLayout = config.resolvedFullLayout(availableSpecs).filter { item ->
                when {
                    item.isMedia -> config.showMediaCard
                    item.isSlider -> config.showVerticalSliders
                    else -> true
                }
            }
            if (filteredLayout.isNotEmpty()) filteredLayout else BentoItem.defaultFullLayout(availableSpecs)
        }

        usingPagedMode = config.qsHorizontalPaging && !isEditing

        fun buildGridPage(
            packed: com.qsstudio.app.config.PackedBentoGrid,
            rowUnitH: Int,
            pillH: Int,
            mediaH: Int,
            sliderH: Int,
            gapV: Int,
            tileW: Int,
            pageIdx: Int = 0
        ): Pair<FrameLayout, Int> {
            val gridCanvas = FrameLayout(context).apply {
            if (config.isIosStyle) {
                clipChildren = false
                clipToPadding = false
            }
        }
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
            val gridHeightPx = if (isEditing && config.isIosStyle) {
                val minEditRows = maxOf(packed.totalRows + 1, 6)
                val extraRows = (minEditRows - packed.totalRows).coerceAtLeast(0)
                cursorY + extraRows * (rowUnitH + gapV)
            } else cursorY

            if (isEditing && config.isIosStyle) {
                val totalEditRows = maxOf(packed.totalRows + 1, 6)
                val occupied = Array(totalEditRows) { BooleanArray(cols) }
                packed.placements.forEach { pl ->
                    for (rr in pl.row until (pl.row + pl.rowSpan).coerceAtMost(totalEditRows)) {
                        for (cc in pl.col until (pl.col + pl.colSpan).coerceAtMost(cols)) {
                            occupied[rr][cc] = true
                        }
                    }
                }
                for (r in 0 until totalEditRows) {
                    val rTop = if (r < packed.totalRows) rowTops[r]
                    else cursorY + (r - packed.totalRows) * (rowUnitH + gapV) + (if (packed.totalRows > 0) gapV else 0)
                    val rH = if (r < packed.totalRows) rowHeights[r] else rowUnitH
                    for (c in 0 until cols) {
                        if (!occupied[r][c]) {
                            val dSz = minOf(cellW, rH)
                            val dash = DashedCircleView(context, pal.isDark)
                            gridCanvas.addView(
                                dash,
                                LayoutParams(dSz, dSz).apply {
                                    leftMargin = c * (cellW + gapH) + (cellW - dSz) / 2
                                    topMargin = rTop + (rH - dSz) / 2
                                }
                            )
                        }
                    }
                }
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
                val view: View
                val lp: LayoutParams

                when {
                    item.isConnectivity && config.isIosStyle -> {
                        var cvAnchor: View? = null
                        val cv = IosConnectivityView(
                            context = context,
                            bridge = bridge,
                            isDark = pal.isDark,
                            tinted = config.isGlassTinted,
                            tokens = config.tokens(),
                            hapticsEnabled = { config.sliderHaptics },
                            onExpand = { showIosConnectivityOverlay(cvAnchor) }
                        )
                        cvAnchor = cv
                        connectivityViews.add(cv)
                        view = cv
                        lp = LayoutParams(boxW, boxH).apply { leftMargin = left; topMargin = top }
                    }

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
                        val effRadius = if (config.isIosStyle && (st == null || st.radiusDp < 0)) {
                        (minOf(cellW, rowUnitH) * 0.5f)
                    } else {
                        dpF(if (st != null && st.radiusDp >= 0) st.radiusDp else if (p.colSpan == 1 && p.rowSpan == 1) config.tileRadius else config.mediaRadius)
                    }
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
                                mediaStyle = if (config.isIosStyle) 6 else config.mediaStyle
                            iosDark = pal.isDark
                            iosTinted = config.isGlassTinted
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
                        val baseFill = when {
                            st?.activeBgHex?.isNotEmpty() == true -> QsConfig.parseColorSafe(st.activeBgHex, accent)
                            config.isRealmeStyle -> Color.argb(235, 255, 255, 255) // frosted white fill (PDF p.4/6/14)
                            else -> accent
                        }
                        val effTrack = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseTrack, st.bgAlpha) else baseTrack
                        val effFill = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseFill, st.bgAlpha) else baseFill
                        val wBorder = makeBorderForeground(slRadius, st, pal)
                        val sl = VerticalSliderView(context, if (isVol) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS).apply {
                            cornerRadiusPx = slRadius
                            sliderStyle = config.sliderStyle
                            trackColor = effTrack
                            fillColor = effFill
                            iconColorOnFill = when {
                                st?.activeIconHex?.isNotEmpty() == true -> QsConfig.parseColorSafe(st.activeIconHex, activeIcon)
                                config.isRealmeStyle -> Color.parseColor("#141E2A") // dark icon on frosted white fill
                                else -> activeIcon
                            }
                            iconColorOnTrack = if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, primaryText) else primaryText
                            iconSizePx = dpF(if (st != null && st.iconSizeDp > 0) st.iconSizeDp else config.sliderIconSize)
                            hapticsEnabled = config.sliderHaptics
                            accidentalTouchGuard = config.accidentalTouchGuard
                            showPercentOnLarge = (p.colSpan >= 2 && p.rowSpan >= 2) || p.colSpan >= 4
                            iosStyle = config.isIosStyle
                        iosIsBrightness = !isVol
                        iosIsVolume = isVol
                        iosDark = pal.isDark
                        iosTinted = config.isGlassTinted
                            if (iosStyle) {
                        iconSizePx = dpF(24)
                        onIosLongPress = { if (!isTouchGuarded()) showIosSliderExpanded(isVol, this) }
                    }
                    oneUiStyle = config.isOneUiStyle
                    oneUiDark = pal.isDark
                    oneUiAccentColor = accent
                    showOneUiPercent = true
                    if (oneUiStyle) {
                        onOneUiLongPress = { if (!isTouchGuarded()) showOneUiSliderOverlay(isVol, this) }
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

                if (isEditing) {
                    lastCellStepX = (cellW + gapH).toFloat().coerceAtLeast(dpF(48))
                    lastCellStepY = ((if (rowHeights.isNotEmpty()) rowHeights.average().toFloat() else rowUnitH.toFloat()) + gapV).coerceAtLeast(dpF(48))
                    val isSel = p.index == editSelectedIndex
                    val wrap = FrameLayout(context).apply {
                        clipChildren = false
                        clipToPadding = false
                    }
                    wrap.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

                    // Transparent touch shield blocks underlying sliders/toggles/popups while letting pager/scroll intercept
                    val blocker = View(context).apply {
                        setOnTouchListener { _, _ -> true }
                    }
                    wrap.addView(blocker, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

                    // PixelOS Edit Mode: unselected tiles stay completely clean (no borders, no badges).
                    // Only the selected tile shows a crisp pill accent border + border-straddling capsule handle!
                    var rightHandle: View? = null
                    var bottomHandle: View? = null
                    var cornerHandle: View? = null
                    var remBtn: View? = null
                    if (config.isIosStyle) {
                        val remGlass = IosGlassDrawable(
                            fillColor = if (pal.isDark) Color.argb(148, 88, 88, 94) else Color.argb(215, 232, 234, 240),
                            radiusPx = dpF(12),
                            smoothing = 0f,
                            tokens = config.tokens(),
                            density = density,
                            isDark = pal.isDark
                        )
                        val minusBadge = TextView(context).apply {
                            text = "−"
                            setTextColor(if (pal.isDark) Color.WHITE else IosSemanticColors.darkInk())
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                            typeface = android.graphics.Typeface.DEFAULT_BOLD
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            background = remGlass
                            elevation = dpF(8)
                            setOnClickListener {
                                val l = activeEditList()
                                if (p.index in l.indices) {
                                    val curPage = if (usingPagedMode) pager.currentPage else -1
                                    val oldPositions = captureEditPositions(curPage)
                                    l.removeAt(p.index)
                                    editSelectedIndex = -1
                                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                                    rebuildWithReflow(oldPositions, curPage)
                                }
                            }
                        }
                        wrap.addView(minusBadge, LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.START).apply {
                            leftMargin = -dp(4)
                            topMargin = -dp(4)
                        })
                        remBtn = minusBadge

                        val (colRange, rowRange) = spanBoundsFor(item, cols)
                        if (colRange.last > colRange.first || rowRange.last > rowRange.first) {
                            val arcView = IosResizeArcView(context, pal.isDark).apply {
                                elevation = dpF(8)
                            }
                            wrap.addView(arcView, LayoutParams(dp(34), dp(34), Gravity.BOTTOM or Gravity.END).apply {
                                rightMargin = -dp(3)
                                bottomMargin = -dp(3)
                            })
                            cornerHandle = arcView
                        }

                        val dir = if (p.index % 2 == 0) 1f else -1f
                        val jig = android.animation.ObjectAnimator.ofFloat(wrap, View.ROTATION, -1.05f * dir, 1.05f * dir).apply {
                            duration = 165L + (p.index % 3) * 18L
                            repeatMode = android.animation.ValueAnimator.REVERSE
                            repeatCount = android.animation.ValueAnimator.INFINITE
                            startDelay = (p.index % 4) * 35L
                            start()
                        }
                        iosJiggleAnims.add(jig)
                    } else if (config.isOneUiStyle) {
                        val dashR = when {
                            st != null && st.radiusDp >= 0 -> dpF(st.radiusDp)
                            item.isMedia -> dpF(config.mediaRadius)
                            item.isSlider -> dpF(config.sliderRadius)
                            p.colSpan == 1 && p.rowSpan == 1 -> dpF(config.tileRadius)
                            else -> dpF(config.pillRadius)
                        }.coerceAtMost(minOf(lp.width, lp.height) / 2f)
                        val dashedOutline = View(context).apply {
                            background = GradientDrawable().apply {
                                setColor(Color.TRANSPARENT)
                                cornerRadius = dashR
                                setStroke(
                                    dp(1).coerceAtLeast(2),
                                    if (isSel) accent else Color.argb(128, 255, 255, 255),
                                    dpF(5),
                                    dpF(4)
                                )
                            }
                            isClickable = false
                            isFocusable = false
                        }
                        wrap.addView(dashedOutline, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

                        val minusBadge = TextView(context).apply {
                            text = "−"
                            setTextColor(Color.WHITE)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            typeface = android.graphics.Typeface.DEFAULT_BOLD
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(Color.parseColor("#F53D68"))
                            }
                            elevation = dpF(6)
                            setOnClickListener {
                                val l = activeEditList()
                                if (p.index in l.indices) {
                                    val curPage = if (usingPagedMode) pager.currentPage else -1
                                    val oldPositions = captureEditPositions(curPage)
                                    l.removeAt(p.index)
                                    editSelectedIndex = -1
                                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                                    rebuildWithReflow(oldPositions, curPage)
                                }
                            }
                        }
                        wrap.addView(minusBadge, LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.START).apply {
                            leftMargin = -dp(5)
                            topMargin = -dp(5)
                        })
                        remBtn = minusBadge
                    }
                    if (isSel && !config.isIosStyle) {
                        val outlineR = when {
                            st != null && st.radiusDp >= 0 -> dpF(st.radiusDp)
                            item.isMedia -> dpF(config.mediaRadius)
                            item.isSlider -> dpF(config.sliderRadius)
                            p.colSpan == 1 && p.rowSpan == 1 -> dpF(config.tileRadius)
                            else -> dpF(config.pillRadius)
                        }.coerceAtMost(minOf(lp.width, lp.height) / 2f)

                        val outlineView = View(context).apply {
                            background = GradientDrawable().apply {
                                setColor(Color.TRANSPARENT)
                                cornerRadius = outlineR
                                setStroke(dp(2).coerceAtLeast(3), accent)
                            }
                            isClickable = false
                            isFocusable = false
                        }
                        wrap.addView(outlineView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

                        // Live span indicator appears only while actively dragging a resize handle
                        if (resizeAxis != 0) {
                            val spanPill = TextView(context).apply {
                                text = "${p.colSpan} × ${p.rowSpan}"
                                setTextColor(activeIcon)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                                setPadding(dp(8), dp(2), dp(8), dp(2))
                                background = GradientDrawable().apply {
                                    setColor(accent)
                                    cornerRadius = 999f
                                }
                                elevation = dpF(6)
                                isClickable = false
                            }
                            wrap.addView(spanPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                                bottomMargin = dp(6)
                            })
                        }

                        // PixelOS border-straddling capsule resize handles (large invisible hit target, crisp pill notch)
                        val (colRange, rowRange) = spanBoundsFor(item, cols)
                        val haloColor = if (pal.isDark) Color.argb(120, 12, 24, 29) else Color.argb(145, 255, 255, 255)
                        if (colRange.last > colRange.first) {
                            val activeH = resizeAxis == 1
                            val rHit = FrameLayout(context).apply {
                                val pill = View(context).apply {
                                    background = GradientDrawable().apply {
                                        setColor(accent)
                                        cornerRadius = 999f
                                        setStroke(dp(1), haloColor)
                                    }
                                    elevation = dpF(5)
                                }
                                addView(pill, LayoutParams(dp(if (activeH) 7 else 6), dp(if (activeH) 30 else 16), Gravity.CENTER))
                            }
                            wrap.addView(rHit, LayoutParams(dp(24), dp(46), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                                rightMargin = -dp(12)
                            })
                            rightHandle = rHit
                        }
                        if (rowRange.last > rowRange.first) {
                            val activeV = resizeAxis == 2
                            val bHit = FrameLayout(context).apply {
                                val pill = View(context).apply {
                                    background = GradientDrawable().apply {
                                        setColor(accent)
                                        cornerRadius = 999f
                                        setStroke(dp(1), haloColor)
                                    }
                                    elevation = dpF(5)
                                }
                                addView(pill, LayoutParams(dp(if (activeV) 30 else 16), dp(if (activeV) 7 else 6), Gravity.CENTER))
                            }
                            wrap.addView(bHit, LayoutParams(dp(46), dp(24), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                                bottomMargin = -dp(12)
                            })
                            bottomHandle = bHit
                        }

                        if (pendingSelectPopIndex == p.index) {
                            pendingSelectPopIndex = -1
                            wrap.scaleX = 0.96f
                            wrap.scaleY = 0.96f
                            wrap.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(200L)
                                .setInterpolator(BentoMotion.emphasizedDecel)
                                .start()
                        }
                    }

                    val baseKey = BentoItem.canonicalKey(item.id)
                    val occ = editTargets.count { it.itemKey.substringBefore('#') == baseKey }
                    val itemKey = "$baseKey#$occ"
                    editTargets.add(EditTileTarget(p.index, itemKey, wrap, remBtn, rightHandle, bottomHandle, cornerHandle, pageIdx))
                    gridCanvas.clipChildren = false
                    gridCanvas.clipToPadding = false
                    gridCanvas.addView(wrap, lp)
                } else {
                    gridCanvas.addView(view, lp)
                }
            }
            return gridCanvas to gridHeightPx
        }

        if (usingPagedMode) {
            scrollView.visibility = View.GONE
            pager.visibility = View.VISIBLE
            iosDots.visibility = View.GONE
            val rowsPerPage = if (isLand) config.qsRowsPerPage.coerceIn(2, 4) else config.qsRowsPerPage.coerceIn(3, 8)
            val pages = BentoGridPacker.packPaged(rawLayout, cols, rowsPerPage)
            val showDots = pages.size > 1
            val dotsH = if (showDots) dp(if (isSplitLand) 18 else 24) else dp(6)
            val editExtraH = if (isEditing) dp(188) + editBoxPad * 2 else 0
            val botReserve = if (isEditing) dp(6) else if (isSplitLand) dp(20) else safeBot
            val screenH = if (height > dp(320)) height else resources.displayMetrics.heightPixels
            val cardBotExtra = if (isSplitLand) dp(2) else 0
            val availH = (screenH - padTop - contentTopPad - headerEstH - dotsH - editExtraH - botReserve - cardBotExtra).coerceAtLeast(dp(180))

            // Compute natural height of the tallest page; auto-scale proportionally so all rows fit cleanly
            fun pageNatH(pg: com.qsstudio.app.config.PackedBentoGrid): Int {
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
            val fitScale = if (maxNatH > availH && maxNatH > 0) (availH.toFloat() / maxNatH.toFloat()).coerceIn(0.52f, 1f) else 1f
            com.qsstudio.app.config.MicroLogger.logIfChanged(
                if (isLand) "land_paged" else "full_paged",
                if (isLand) "LAND" else "FULL",
                "paged pages=${pages.size} rows/pg=$rowsPerPage screenH=$screenH availH=$availH maxNatH=$maxNatH fit=${"%.3f".format(fitScale)} padTop=$padTop contentTop=$contentTopPad dotsH=$dotsH botRes=$botReserve cardBot=$cardBotExtra"
            )
            val rowUnitH = (baseRowUnitH * fitScale).roundToInt()
            val pillH = (basePillH * fitScale).roundToInt()
            val mediaH = (baseMediaH * fitScale).roundToInt()
            val sliderH = (baseSliderH * fitScale).roundToInt()
            val gapV = (baseGapV * fitScale).roundToInt()
            val tileW = if (config.tileSquareLock) minOf(rawTileW, rowUnitH) else rawTileW

            val pageViews = pages.mapIndexed { pageIdx, pg ->
                val (grid, gridH) = buildGridPage(pg, rowUnitH, pillH, mediaH, sliderH, gapV, tileW, pageIdx)
                if (isEditing) {
                    val borderedBox = FrameLayout(context).apply {
                        clipChildren = false
                        clipToPadding = false
                        setPadding(editBoxPad, editBoxPad, editBoxPad, editBoxPad)
                        background = if (config.isIosStyle) null else makePixelOsEditContainerBg(pal)
                        addView(grid, LayoutParams(usableW, gridH))
                    }
                    FrameLayout(context).apply {
                        clipChildren = false
                        clipToPadding = false
                        setPadding(padL, dp(2), padR, 0)
                        addView(borderedBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                    }
                } else {
                    FrameLayout(context).apply {
                    clipChildren = !config.isIosStyle
                    clipToPadding = !config.isIosStyle
                    setPadding(padL, contentTopPad, padR, 0)
                        val gridLp = if (isSplitLand) {
                            LayoutParams(usableW, gridH, Gravity.CENTER_VERTICAL)
                        } else {
                            LayoutParams(usableW, gridH)
                        }
                        addView(grid, gridLp)
                    }
                }
            }
            val prevPg = pager.currentPage.coerceIn(0, (pageViews.size - 1).coerceAtLeast(0))
            pager.setPages(pageViews, prevPg)

            if (showDots) {
                iosDots.visibility = View.GONE
                dotsRow.visibility = View.VISIBLE
                dotsRow.setPadding(padL, dp(6), padR, botReserve)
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
                pager.setPadding(0, 0, 0, 0)
            } else {
                iosDots.visibility = View.GONE
                dotsRow.visibility = View.GONE
                dotsRow.setPadding(0, 0, 0, botReserve)
                pager.setPadding(0, 0, 0, botReserve)
            }
        } else {
            pager.visibility = View.GONE
            dotsRow.visibility = View.GONE
            iosDots.visibility = View.GONE
            scrollView.visibility = View.VISIBLE
            rootColumn.setPadding(padL, if (isEditing) dp(2) else contentTopPad, padR, if (isEditing) dp(10) else safeBot)
            val isCustomLayout = config.qsLayoutJson.isNotBlank()
            val layoutItems = if (!isEditing && !isCustomLayout && !isLand) {
                val widgets = rawLayout.filter { it.isWidget }
                val tiles = rawLayout.filter { !it.isWidget }
                val maxExtra = (config.maxIconTileRows * cols + 4).coerceAtLeast(cols)
                widgets + tiles.take(maxExtra)
            } else rawLayout
            val packed = BentoGridPacker.pack(layoutItems, cols)
            val tileW = if (isLand && config.tileSquareLock) minOf(rawTileW, baseRowUnitH) else rawTileW
            val (grid, gridH) = buildGridPage(packed, baseRowUnitH, basePillH, baseMediaH, baseSliderH, baseGapV, tileW, 0)
            if (isEditing) {
                val borderedBox = FrameLayout(context).apply {
                    clipChildren = false
                    clipToPadding = false
                    setPadding(editBoxPad, editBoxPad, editBoxPad, editBoxPad)
                    background = if (config.isIosStyle) null else makePixelOsEditContainerBg(pal)
                    addView(grid, LayoutParams(usableW, gridH))
                }
                rootColumn.clipChildren = false
                rootColumn.clipToPadding = false
                rootColumn.addView(borderedBox, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                (editAddTray.parent as? ViewGroup)?.removeView(editAddTray)
                rootColumn.addView(editAddTray, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            } else {
                rootColumn.clipChildren = true
                rootColumn.clipToPadding = true
                rootColumn.addView(grid, LinearLayout.LayoutParams(usableW, gridH))
            }
        }

        // Mount iOS 26 Right-Edge Vertical Icon Rail & Dedicated Now Playing / Connectivity Pages
        if (config.isIosStyle && !isEditing && !isLand) {
            val sub = IosControlPagesView(
                context = context,
                bridge = bridge,
                isDark = pal.isDark,
                tinted = config.isGlassTinted,
                hapticsEnabled = { config.sliderHaptics },
                onRequestExitToFavorites = { switchIosSubPage(0, animate = true) }
            ).apply {
                visibility = View.GONE
            }
            outerColumn.addView(sub, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            iosSubPages = sub

            val rail = IosPageIndicatorRail(context).apply {
                pageCount = 3
                activePage = 0
                isDark = pal.isDark
                hapticsEnabled = { config.sliderHaptics }
                onSelectPage = { pg -> switchIosSubPage(pg, animate = true) }
            }
            addView(
                rail,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    rightMargin = dp(2)
                }
            )
            iosRail = rail
        }

        refreshAllStatesInternal(ensureBuilt = false)
    }

    private fun makeIosRipple(glass: IosGlassDrawable, radiusPx: Float, isCircle: Boolean): RippleDrawable {
        val pal = currentPalette()
        val mask = if (isCircle) GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        } else GradientDrawable().apply {
            cornerRadius = radiusPx
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(pal.ripple), glass, mask)
    }

    private fun buildIosTileView(
        spec: String,
        colSpan: Int,
        rowSpan: Int,
        wPx: Int,
        hPx: Int,
        primaryText: Int,
        secondaryText: Int,
        style: com.qsstudio.app.config.TileStyle?
    ): View {
        val pal = currentPalette()
        val dark = pal.isDark
        val tinted = config.isGlassTinted
        val tokens = config.tokens()
        val smoothing = tokens.cornerSmoothing
        val inactiveFill = IosSemanticColors.inactiveTileFill(dark, tinted)
        val inactiveIcon = IosSemanticColors.inactiveIcon(dark)
        val inactiveBadge = IosSemanticColors.inactiveBadge(dark, tinted)
        val iconDrawable = BentoIconDrawable.forContext(context, iconForSpec(spec), inactiveIcon, iosStyle = true)
        val nativeIcon = if (spec.startsWith("custom(", ignoreCase = true)) {
            bridge.readCustomTileIcon(spec)?.apply {
                setTintMode(android.graphics.PorterDuff.Mode.SRC_IN)
                setTint(inactiveIcon)
            }
        } else null
        val displayIcon: android.graphics.drawable.Drawable = nativeIcon ?: iconDrawable
        val subCol = if (dark) Color.argb(172, 255, 255, 255) else Color.argb(166, 28, 28, 30)

        fun attachGlassPress(v: View, scale: Float, glass: IosGlassDrawable) {
            applyIosShadow(v, com.qsstudio.app.config.IosControlSpec.SHADOW_IDLE_ELEV_DP)
            BentoMotion.attachIosPress(
                v,
                scale,
                { config.sliderHaptics },
                onDownHaptic = null,
                onPressPoint = { x, y -> glass.setPressPoint(x, y) }
            ) { pressed ->
                glass.setPressedHighlight(pressed)
                applyIosShadow(
                    v,
                    if (pressed) com.qsstudio.app.config.IosControlSpec.SHADOW_PRESSED_ELEV_DP
                    else com.qsstudio.app.config.IosControlSpec.SHADOW_IDLE_ELEV_DP,
                    if (pressed) 76 else 46
                )
            }
        }

        // 1x1 true circle — crisp 26dp icon, zero Material ripple, glass illumination + spring lift
        if (colSpan == 1 && rowSpan == 1) {
            val radius = minOf(wPx, hPx) / 2f
            val glass = IosGlassDrawable(inactiveFill, radius, 0f, tokens, density, isDark = dark)
            val iconSize = dp(if (style != null && style.iconSizeDp > 0) style.iconSizeDp else config.tileIconSize.coerceAtLeast(26))
                .coerceAtMost(minOf(wPx, hPx) - dp(14))
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = glass
                attachGlassPress(this, tokens.pressScale, glass)
                setOnClickListener {
                    if (isTouchGuarded()) return@setOnClickListener
                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    bridge.toggleTileDirect(spec)
                    post { refreshTile(spec) }
                    postDelayed({ refreshTile(spec) }, 160)
                    postDelayed({ refreshTile(spec) }, 480)
                }
                setOnLongClickListener {
                    if (isTouchGuarded()) return@setOnLongClickListener true
                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                    if (isIosFocusSpec(spec)) showIosFocusOverlay(this) else bridge.longClickTile(spec)
                    true
                }
            }
            val iv = ImageView(context).apply { setImageDrawable(displayIcon) }
            root.addView(iv, LinearLayout.LayoutParams(iconSize, iconSize))
            tileHolders.add(
                TileHolder(
                    spec, colSpan, rowSpan, root, null, iv, null, null, iconDrawable,
                    badgeSizePx = 0, cornerRadiusPx = radius, style = style, nativeIcon = nativeIcon, glassBg = glass
                )
            )
            return root
        }

        // 2x1 / 4x1 stadium glass pill (e.g. Focus / DND)
        if (rowSpan == 1 && colSpan >= 2) {
            val radius = minOf(hPx / 2f, wPx / 2f)
            val maxBadge = (hPx - dp(10)).coerceAtLeast(dp(24))
        val minBadge = dp(38).coerceAtMost(maxBadge)
        val badgeSize = (hPx * 0.62f).roundToInt().coerceIn(minBadge, maxBadge)
        val maxIcon = (badgeSize - dp(8)).coerceAtLeast(dp(14))
        val minIcon = dp(18).coerceAtMost(maxIcon)
        val iconSize = (badgeSize * 0.50f).roundToInt().coerceIn(minIcon, maxIcon)
            val glass = IosGlassDrawable(inactiveFill, radius, smoothing, tokens, density, isDark = dark)
            val badgeGlass = IosGlassDrawable(inactiveBadge, badgeSize / 2f, 0f, tokens, density, isDark = dark)
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val padStart = ((hPx - badgeSize) / 2).coerceAtLeast(dp(10))
                setPadding(padStart, 0, dp(14), 0)
                background = glass
                attachGlassPress(this, 1.035f, glass)
                setOnClickListener {
                    if (isTouchGuarded()) return@setOnClickListener
                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    bridge.toggleTileDirect(spec)
                    post { refreshTile(spec) }
                    postDelayed({ refreshTile(spec) }, 200)
                    postDelayed({ refreshTile(spec) }, 520)
                }
                setOnLongClickListener {
                    if (isTouchGuarded()) return@setOnLongClickListener true
                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                    if (isIosFocusSpec(spec)) showIosFocusOverlay(this) else bridge.openTileDialog(spec)
                    true
                }
            }
            val badge = FrameLayout(context).apply {
                background = badgeGlass
                BentoMotion.attachIosPress(this, 1.08f, { config.sliderHaptics }, onDownHaptic = null) { p ->
                    badgeGlass.setPressedHighlight(p)
                }
                setOnClickListener {
                    if (isTouchGuarded()) return@setOnClickListener
                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    bridge.toggleTileDirect(spec)
                    post { refreshTile(spec) }
                    postDelayed({ refreshTile(spec) }, 200)
                    postDelayed({ refreshTile(spec) }, 520)
                }
                setOnLongClickListener {
                    if (isTouchGuarded()) return@setOnLongClickListener true
                    if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                    if (isIosFocusSpec(spec)) showIosFocusOverlay(this) else bridge.openTileDialog(spec)
                    true
                }
            }
            val iv = ImageView(context).apply { setImageDrawable(displayIcon) }
            badge.addView(iv, LayoutParams(iconSize, iconSize, Gravity.CENTER))
            root.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))

            val texts = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(11), 0, 0, 0)
            }
            val titleTv = TextView(context).apply {
                setTextColor(primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else 13.5f)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }
            val subTv = TextView(context).apply {
                setTextColor(subCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style != null && style.subtitleSizeSp > 0) style.subtitleSizeSp.toFloat() else 11.8f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                setPadding(0, dp(1), 0, 0)
            }
            texts.addView(titleTv)
            texts.addView(subTv)
            root.addView(texts, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            tileHolders.add(
                TileHolder(
                    spec, colSpan, rowSpan, root, badge, iv, titleTv, subTv, iconDrawable,
                    badgeSizePx = badgeSize, cornerRadiusPx = radius, style = style,
                    nativeIcon = nativeIcon, glassBg = glass, badgeGlassBg = badgeGlass
                )
            )
            return root
        }

        // 1x2 / 2x2 / 4x2 iOS glass module
        val isBigCard = colSpan >= 2 && rowSpan >= 2
        val radius = (if (colSpan == 1 && rowSpan >= 2) minOf(wPx / 2f, hPx / 2f) else minOf(wPx, hPx) * 0.24f)
            .coerceAtMost(minOf(wPx, hPx) / 2f)
        val glass = IosGlassDrawable(inactiveFill, radius, if (colSpan == 1) 0f else smoothing, tokens, density, isDark = dark)
        val badgeSize = dp(if (style != null && style.badgeSizeDp > 0) style.badgeSizeDp else if (isBigCard) 54 else 44)
            .coerceAtMost(minOf(wPx, hPx) - dp(16))
        val badgeGlass = IosGlassDrawable(inactiveBadge, badgeSize / 2f, 0f, tokens, density, isDark = dark)
        val iconSize = dp(if (style != null && style.iconSizeDp > 0) style.iconSizeDp else 26).coerceAtMost(badgeSize - dp(10))
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (isBigCard) Gravity.START else Gravity.CENTER_HORIZONTAL
            val pad = dp(if (isBigCard) 14 else 10)
            setPadding(pad, pad, pad, pad)
            background = glass
            attachGlassPress(this, 1.035f, glass)
            setOnClickListener {
                if (isTouchGuarded()) return@setOnClickListener
                if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                bridge.openTileDialog(spec)
                postDelayed({ refreshTile(spec) }, 220)
                postDelayed({ refreshTile(spec) }, 560)
            }
            setOnLongClickListener {
                if (isTouchGuarded()) return@setOnLongClickListener true
                if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                bridge.longClickTile(spec)
                true
            }
        }
        val badge = FrameLayout(context).apply {
            background = badgeGlass
            BentoMotion.attachIosPress(this, 1.07f, { config.sliderHaptics }, onDownHaptic = null) { p ->
                badgeGlass.setPressedHighlight(p)
            }
            setOnClickListener {
                if (isTouchGuarded()) return@setOnClickListener
                if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                bridge.toggleTileDirect(spec)
                post { refreshTile(spec) }
                postDelayed({ refreshTile(spec) }, 200)
                postDelayed({ refreshTile(spec) }, 560)
            }
            setOnLongClickListener {
                if (isTouchGuarded()) return@setOnLongClickListener true
                if (config.sliderHaptics) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                bridge.longClickTile(spec)
                true
            }
        }
        val iv = ImageView(context).apply { setImageDrawable(displayIcon) }
        badge.addView(iv, LayoutParams(iconSize, iconSize, Gravity.CENTER))
        root.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))
        if (isBigCard) root.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
        else root.addView(View(context), LinearLayout.LayoutParams(1, dp(10)))
        val titleTv = TextView(context).apply {
            setTextColor(primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else 13f)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            gravity = if (isBigCard) Gravity.START else Gravity.CENTER
            includeFontPadding = false
        }
        val subTv = TextView(context).apply {
            setTextColor(subCol)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style != null && style.subtitleSizeSp > 0) style.subtitleSizeSp.toFloat() else 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = if (isBigCard) Gravity.START else Gravity.CENTER
            includeFontPadding = false
            setPadding(0, dp(2), 0, 0)
        }
        root.addView(titleTv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        root.addView(subTv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        tileHolders.add(
            TileHolder(
                spec, colSpan, rowSpan, root, badge, iv, titleTv, subTv, iconDrawable,
                badgeSizePx = badgeSize, cornerRadiusPx = radius, style = style,
                nativeIcon = nativeIcon, glassBg = glass, badgeGlassBg = badgeGlass
            )
        )
        return root
    }
    private fun applyIosTileState(holder: TileHolder, state: TileUiState, animate: Boolean) {
        val pal = currentPalette()
        val dark = pal.isDark
        val tinted = config.isGlassTinted
        val active = state.active
        val semantic = IosSemanticColors.activeFor(holder.spec)
        val inactiveFill = IosSemanticColors.inactiveTileFill(dark, tinted)
        val inactiveIcon = IosSemanticColors.inactiveIcon(dark)
        val inactiveBadge = IosSemanticColors.inactiveBadge(dark, tinted)
        val primaryText = pal.primaryText
        val secondaryText = pal.secondaryText
        val st = holder.style
        val effLabel = if (st?.customLabel?.isNotEmpty() == true) st.customLabel else state.label
        val effShowSub = when (st?.showSubtitle ?: -1) {
            1 -> true
            0 -> false
            else -> config.pillShowSubtitle
        }
        val isWhiteActiveFill = QsConfig.isLightColor(semantic.fill)
        val targetRoot = if (holder.badge != null) {
            when {
                !active -> inactiveFill
                isWhiteActiveFill -> IosSemanticColors.activePillWhite()
                else -> semantic.fill
            }
        } else {
            if (active) semantic.fill else inactiveFill
        }
        val targetBadge = if (holder.badge != null) {
            when {
                !active -> inactiveBadge
                isWhiteActiveFill -> semantic.icon
                else -> Color.argb(56, 255, 255, 255)
            }
        } else targetRoot
        val targetIcon = if (holder.badge != null) {
            when {
                !active -> inactiveIcon
                isWhiteActiveFill -> Color.WHITE
                else -> semantic.icon
            }
        } else {
            if (active) semantic.icon else inactiveIcon
        }
        val targetTitle = if (holder.badge != null && active) {
            if (isWhiteActiveFill) IosSemanticColors.darkInk() else Color.WHITE
        } else primaryText
        val targetSubColor = if (holder.badge != null && active) {
            if (isWhiteActiveFill) Color.argb(166, 28, 28, 30) else Color.argb(200, 255, 255, 255)
        } else Color.argb(166, Color.red(secondaryText), Color.green(secondaryText), Color.blue(secondaryText))
        val targetAlpha = if (state.available || config.isOneUiStyle) 1f else 0.45f
        if (holder.root.alpha != targetAlpha) {
            if (animate && holder.animInitialized) holder.root.animate().alpha(targetAlpha).setDuration(180L).start()
            else holder.root.alpha = targetAlpha
        }
        holder.titleView?.text = effLabel
        holder.subtitleView?.setTextColor(targetSubColor)
        if (effShowSub && state.subtitle.isNotBlank() && (holder.rowSpan == 1 || holder.colSpan >= 2)) {
            holder.subtitleView?.text = state.subtitle
            holder.subtitleView?.visibility = View.VISIBLE
        } else {
            holder.subtitleView?.visibility = View.GONE
        }

        fun applyColors(rC: Int, bC: Int, iC: Int, tC: Int) {
            holder.curRootColor = rC
            holder.curBadgeColor = bC
            holder.curIconColor = iC
            holder.curTitleColor = tC
            holder.glassBg?.fillColor = rC
            holder.glassBg?.invalidateSelf()
            holder.badgeGlassBg?.fillColor = bC
            holder.badgeGlassBg?.invalidateSelf()
            if (holder.nativeIcon != null) holder.nativeIcon.setTint(iC)
            else {
                holder.drawable.iconTint = iC
                holder.drawable.cutoutColor = bC
            }
            holder.titleView?.setTextColor(tC)
            holder.iconView.invalidate()
        }

        if (!holder.animInitialized) {
            holder.curRootColor = inactiveFill
            holder.curBadgeColor = if (holder.badge != null) inactiveBadge else inactiveFill
            holder.curIconColor = inactiveIcon
            holder.curTitleColor = primaryText
        }
        val changed = holder.curRootColor != targetRoot || holder.curBadgeColor != targetBadge ||
            holder.curIconColor != targetIcon || holder.curTitleColor != targetTitle
        holder.stateAnim?.cancel()
        holder.stateAnim = null
        if (animate && holder.animInitialized && changed) {
            val fR = holder.curRootColor
            val fB = holder.curBadgeColor
            val fI = holder.curIconColor
            val fT = holder.curTitleColor
            holder.stateAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 220L
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    applyColors(
                        lerpColor(fR, targetRoot, f),
                        lerpColor(fB, targetBadge, f),
                        lerpColor(fI, targetIcon, f),
                        lerpColor(fT, targetTitle, f)
                    )
                }
                start()
            }
        } else {
            applyColors(targetRoot, targetBadge, targetIcon, targetTitle)
        }
        if (animate && holder.animInitialized && active != holder.curActive) {
            val s = holder.spec.lowercase()
            holder.iconView.animate().cancel()
            if (s.contains("rotat")) {
                val startRot = holder.iconView.rotation % 360f
                holder.iconView.rotation = startRot
                holder.iconView.animate()
                    .rotation(startRot + if (active) 360f else -360f)
                    .setDuration(380L)
                    .setInterpolator(BentoMotion.emphasizedDecel)
                    .start()
            } else {
                holder.iconView.scaleX = 0.84f
                holder.iconView.scaleY = 0.84f
                holder.iconView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(230L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.8f))
                    .start()
            }
        }
        holder.animInitialized = true
        holder.curActive = active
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
        style: com.qsstudio.app.config.TileStyle? = null
    ): View {
        if (config.isIosStyle) {
            return buildIosTileView(spec, colSpan, rowSpan, wPx, hPx, primaryText, secondaryText, style)
        }
        val iconDrawable = BentoIconDrawable.forContext(context, iconForSpec(spec), primaryText)
        val nativeIcon = if (spec.startsWith("custom(", ignoreCase = true)) {
            bridge.readCustomTileIcon(spec)?.apply {
                setTintMode(android.graphics.PorterDuff.Mode.SRC_IN)
                setTint(primaryText)
            }
        } else null
        val displayIcon: android.graphics.drawable.Drawable = nativeIcon ?: iconDrawable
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
            if (config.isOneUiStyle) {
                val t = config.tokens()
                val radius = dpF(effRadiusDp).coerceAtMost(minOf(wPx, hPx) / 2f)
                val iconSize = dp(if (style != null && style.iconSizeDp > 0) style.iconSizeDp else config.tileIconSize)
                    .coerceAtMost(minOf(wPx, hPx) - dp(24))
                val oneUiGlass = IosGlassDrawable(inactiveSurface, radius, t.cornerSmoothing, t, density)
                val root = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                    background = makeIosRipple(oneUiGlass, radius, isCircle = false)
                    BentoMotion.attachAxionPress(this, 0.94f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                    setOnClickListener {
                        if (isTouchGuarded()) return@setOnClickListener
                        BentoMotion.pulsePop(this)
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                        bridge.toggleTileDirect(spec)
                        post { refreshTile(spec) }
                        postDelayed({ refreshTile(spec) }, 160)
                        postDelayed({ refreshTile(spec) }, 480)
                    }
                    setOnLongClickListener {
                        if (isTouchGuarded()) return@setOnLongClickListener true
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                        bridge.longClickTile(spec)
                        true
                    }
                }
                val iv = ImageView(context).apply { setImageDrawable(displayIcon) }
                root.addView(iv, LinearLayout.LayoutParams(iconSize, iconSize))
                val labelTv = if (effShowSingleLabel) {
                    TextView(context).apply {
                        setTextColor(primaryText)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else 10.5f)
                        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setPadding(dp(2), dp(5), dp(2), 0)
                    }.also { root.addView(it, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
                } else null
                tileHolders.add(TileHolder(spec, colSpan, rowSpan, root, null, iv, labelTv, null, iconDrawable, 0, radius, style, nativeIcon = nativeIcon, glassBg = oneUiGlass))
                return root
            }
            if (config.isRealmeStyle) {
                val t = config.tokens()
                val labelReservePx = if (effShowSingleLabel) dp(18) else 0
                val boxSide = minOf(wPx, (hPx - labelReservePx).coerceAtLeast(dp(40)))
                val radius = dpF(effRadiusDp).coerceAtMost(boxSide / 2f)
                val iconSize = dp(if (style != null && style.iconSizeDp > 0) style.iconSizeDp else config.tileIconSize).coerceAtMost(boxSide - dp(16))
                val realmeGlass = IosGlassDrawable(inactiveSurface, radius, t.cornerSmoothing, t, density)
                val tileBox = FrameLayout(context).apply {
                    background = makeIosRipple(realmeGlass, radius, isCircle = false)
                    BentoMotion.attachAxionPress(this, 0.94f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                    setOnClickListener {
                        if (isTouchGuarded()) return@setOnClickListener
                        BentoMotion.pulsePop(this)
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                        bridge.toggleTileDirect(spec)
                    post { refreshTile(spec) }
                    postDelayed({ refreshTile(spec) }, 160)
                    postDelayed({ refreshTile(spec) }, 480)
                    }
                    setOnLongClickListener {
                        if (isTouchGuarded()) return@setOnLongClickListener true
                        if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                        bridge.longClickTile(spec)
                        true
                    }
                }
                val iv = ImageView(context).apply { setImageDrawable(displayIcon) }
                tileBox.addView(iv, LayoutParams(iconSize, iconSize, Gravity.CENTER))

                val outer = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                    clipChildren = false
                    clipToPadding = false
                }
                outer.addView(tileBox, LinearLayout.LayoutParams(boxSide, boxSide))
                val labelTv = if (effShowSingleLabel) {
                    TextView(context).apply {
                        setTextColor(primaryText)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else 10f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        setPadding(dp(2), dp(4), dp(2), 0)
                    }.also { outer.addView(it, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
                } else null
                tileHolders.add(TileHolder(spec, colSpan, rowSpan, tileBox, null, iv, labelTv, null, iconDrawable, 0, radius, style, nativeIcon = nativeIcon, glassBg = realmeGlass))
                return outer
            }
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
                    bridge.toggleTileDirect(spec)
                    post { refreshTile(spec) }
                    postDelayed({ refreshTile(spec) }, 160)
                    postDelayed({ refreshTile(spec) }, 480)
                }
                setOnLongClickListener {
                    if (isTouchGuarded()) return@setOnLongClickListener true
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
                    bridge.longClickTile(spec)
                    true
                }
            }
            val iv = ImageView(context).apply { setImageDrawable(displayIcon) }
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
            tileHolders.add(TileHolder(spec, colSpan, rowSpan, root, null, iv, labelTv, null, iconDrawable, 0, radius, style, nativeIcon = nativeIcon))
            return root
        }

        // 2x1 / 4x1 horizontal pill tile with split-click icon badge
        if (rowSpan == 1 && colSpan >= 2) {
            val radius = dpF(effPillRadiusDp).coerceAtMost(minOf(wPx, hPx) / 2f)
            val badgeSize = dp(if (style != null && style.badgeSizeDp > 0) style.badgeSizeDp else config.pillBadgeSize).coerceAtMost(hPx - dp(12))
            val iconSize = dp(if (style != null && style.iconSizeDp > 0) style.iconSizeDp else config.pillIconSize).coerceAtMost(badgeSize - dp(8))
            val realmeGlass = if (config.isRealmeStyle || config.isOneUiStyle) {
                val t = config.tokens()
                IosGlassDrawable(inactiveSurface, radius, t.cornerSmoothing, t, density)
            } else null
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val padStart = if (config.isRealmeStyle) dp(16) else ((hPx - badgeSize) / 2).coerceAtLeast(dp(8))
                setPadding(padStart, 0, dp(if (config.isRealmeStyle) 16 else 14), 0)
                background = if (realmeGlass != null) makeIosRipple(realmeGlass, radius, isCircle = false) else makeRipple(inactiveSurface, radius)
                BentoMotion.attachAxionPress(this, if (config.isRealmeStyle) 0.94f else 0.95f, { config.areaPressScale }, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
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
            val iv = ImageView(context).apply { setImageDrawable(displayIcon) }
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
            tileHolders.add(TileHolder(spec, colSpan, rowSpan, root, badge, iv, titleTv, subTv, iconDrawable, badgeSize, radius, style, nativeIcon = nativeIcon, glassBg = realmeGlass))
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
        val iv = ImageView(context).apply { setImageDrawable(displayIcon) }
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

        tileHolders.add(TileHolder(spec, colSpan, rowSpan, root, badge, iv, titleTv, subTv, iconDrawable, badgeSize, radius, style, nativeIcon = nativeIcon))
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
        if (bridge.isDeviceLocked()) {
            bridge.runAfterUnlock("open Quick Settings menu") { showMoreMenu(anchor) }
            return
        }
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
                    1 -> enterEditMode(editShort = false)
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
        if (paddingLeft != 0 || paddingTop != 0 || paddingRight != 0 || paddingBottom != 0) {
            setPadding(0, 0, 0, 0)
        }
        val isLand = isLandscapeView()
        val isSplitLand = isLand && config.landscapeSplitShade
        val targetTop = resolveTopPaddingPx(isLand) + if (isSplitLand) dp(2) else 0
        lastResolvedTopClearance = targetTop
        if (config.isOneUiStyle) {
            oneUiPanelView?.syncLandscapeBounds(targetTop)
        }
        if (outerColumn.paddingTop != targetTop) {
            outerColumn.setPadding(0, targetTop, 0, 0)
        }
        val (padL, padR) = computeHorizontalPads(isLand, isSplitLand)
        val navInsetBot = runCatching {
            rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
        }.getOrDefault(0)
        val padBot = dp(if (isLand) config.outerPaddingBottom.coerceAtMost(16) else config.outerPaddingBottom)
        val safeBot = (padBot + navInsetBot).coerceAtLeast(dp(if (isLand) 20 else 24))
        val colBot = if (isEditing) dp(12) else if (isSplitLand) dp(20) else safeBot
        if (rootColumn.paddingLeft != padL || rootColumn.paddingRight != padR || rootColumn.paddingBottom != colBot) {
            rootColumn.setPadding(padL, rootColumn.paddingTop, padR, colBot)
        }
        if (((config.showHeader && !isLand) || isEditing) && (headerSlot.paddingLeft != padL || headerSlot.paddingRight != padR)) {
            headerSlot.setPadding(padL, 0, padR, headerSlot.paddingBottom)
        }
        if (isEditing) {
            if (editInspectorBar.paddingLeft != padL || editInspectorBar.paddingRight != padR) {
                editInspectorBar.setPadding(padL, editInspectorBar.paddingTop, padR, editInspectorBar.paddingBottom)
            }
            if (editAddTray.paddingLeft != padL || editAddTray.paddingRight != padR || editAddTray.paddingBottom != safeBot) {
                editAddTray.setPadding(padL, editAddTray.paddingTop, padR, safeBot)
            }
        }
        if (usingPagedMode) {
            if (pager.width > 0 && pager.width != lastBuiltWidthPx && !isEditing) {
                post {
                    val pw = pager.width
                    if (pw > 0 && pw != lastBuiltWidthPx && !isEditing) {
                        lastBuiltWidthPx = pw
                        rebuildLayoutSafe(pw)
                    }
                }
            }
            val botReserve = if (isEditing) dp(8) else if (isSplitLand) dp(20) else safeBot
            for (i in 0 until pager.childCount) {
                val page = pager.getChildAt(i)
                if (page.paddingLeft != padL || page.paddingRight != padR) {
                    page.setPadding(padL, page.paddingTop, padR, page.paddingBottom)
                }
            }
            if (dotsRow.visibility == View.VISIBLE) {
                if (dotsRow.paddingLeft != padL || dotsRow.paddingRight != padR || dotsRow.paddingBottom != botReserve) {
                    dotsRow.setPadding(padL, dotsRow.paddingTop, padR, botReserve)
                }
                if (pager.paddingBottom != 0) pager.setPadding(0, 0, 0, 0)
            } else {
                if (pager.paddingBottom != botReserve) pager.setPadding(0, 0, 0, botReserve)
            }
        }
        com.qsstudio.app.config.MicroLogger.logIfChanged(
            "full_clear",
            if (isLand) "LAND" else "FULL",
            "updateTopClearance top=$targetTop pad=($padL,$padR) selfPad=($paddingLeft,$paddingTop,$paddingRight,$paddingBottom) pagerW=${pager.width} lastW=$lastBuiltWidthPx dotsV=${dotsRow.visibility} dotsPad=(${dotsRow.paddingLeft},${dotsRow.paddingRight},${dotsRow.paddingBottom})"
        )
    }

    fun refreshAllStates() = refreshAllStatesInternal(ensureBuilt = true)

    private fun refreshAllStatesInternal(ensureBuilt: Boolean) {
        if (ensureBuilt && !isRebuildingLayout) ensureLayoutBuilt()
        if (config.isOneUiStyle) {
            oneUiPanelView?.refreshAllStates()
            return
        }
        updateTopClearance()
        val isLand = isLandscapeView()
        dateTextView?.text = if (config.showHeaderDate || isLand) formatToday() else ""
        refreshIosPrivacyPill()
        tileHolders.forEach { applyTileState(it, bridge.readTileState(it.spec)) }
        refreshControls()
        refreshSliders()
        refreshMedia()
        connectivityViews.forEach { it.refresh() }
        if (iosActiveSubPage == 2) iosSubPages?.refreshConnectivity()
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

        fun applyControlState(ch: ControlHolder, active: Boolean, animate: Boolean) {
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

            val targetBg = if (active) effAct else effInact
            val targetIcon = if (active) effActiveIcon else effPrimary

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
            if (animate && ch.animInitialized && (ch.curBgColor != targetBg || ch.curIconColor != targetIcon)) {
                val fromBg = ch.curBgColor
                val fromIc = ch.curIconColor
                ch.stateAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 190L
                    interpolator = android.view.animation.DecelerateInterpolator()
                    addUpdateListener { va ->
                        val f = va.animatedValue as Float
                        applyColors(lerpColor(fromBg, targetBg, f), lerpColor(fromIc, targetIcon, f))
                    }
                    start()
                }
            } else {
                ch.animInitialized = true
                applyColors(targetBg, targetIcon)
            }
        }

        val autoOn = bridge.isAutoBrightnessEnabled()
        autoBrightControls.forEach { applyControlState(it, autoOn, animate = it.animInitialized) }

        val muted = bridge.isVolumeMuted()
        volMuteControls.forEach { applyControlState(it, muted, animate = it.animInitialized) }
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

    private val tmpLoc = IntArray(2)

    private fun resolveTopPaddingPx(isLand: Boolean = isLandscapeView()): Int {
        if (isLand && config.landscapeSplitShade) {
            val insetTop = runCatching {
                rootWindowInsets?.getInsets(
                    android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()
                )?.top ?: 0
            }.getOrDefault(0)
            val selfY = if (isAttachedToWindow) {
                getLocationOnScreen(tmpLoc)
                tmpLoc[1]
            } else 0
            // Split-shade QS card already sits below the status bar on PixelOS 17; only clear actual overlap.
            return if (insetTop > 0 && selfY < insetTop) (insetTop - selfY) + dp(8) else dp(12)
        }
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
        if (config.isOneUiStyle) {
            oneUiPanelView?.refreshTile(spec)
            return
        }
        connectivityViews.forEach { it.refresh() }
        if (iosActiveSubPage == 2) iosSubPages?.refreshConnectivity()
        if (spec.equals("auto_brightness", ignoreCase = true) || spec.equals("volume_mute", ignoreCase = true)) {
            refreshControls()
        }
        val targetKey = BentoItem.canonicalKey(spec)
        val matching = tileHolders.filter {
            it.spec.equals(spec, ignoreCase = true) || BentoItem.canonicalKey(it.spec) == targetKey
        }
        if (matching.isEmpty()) return
        matching.forEach { holder ->
            val state = bridge.readTileState(holder.spec)
            applyTileState(holder, state, animate = true)
        }
    }

    private fun applyTileState(holder: TileHolder, state: TileUiState, animate: Boolean = false) {
        if (config.isIosStyle) {
            applyIosTileState(holder, state, animate)
            return
        }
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

        // Reuse a single RippleDrawable/GradientDrawable per tile (or keep G2 squircle IosGlassDrawable for Realme UI)
        val glassBgD = holder.glassBg
        val rootBgD: GradientDrawable? = if (glassBgD != null) {
            null
        } else {
            holder.rootBgDrawable ?: run {
                val content = GradientDrawable().apply { cornerRadius = holder.cornerRadiusPx }
                val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = holder.cornerRadiusPx }
                holder.root.background = RippleDrawable(ColorStateList.valueOf(pal.ripple), content, mask)
                holder.rootBgDrawable = content
                content
            }
        }
        if (rootBgD != null && (holder.curBorderW != borderW || holder.curBorderColor != borderCol)) {
            holder.curBorderW = borderW
            holder.curBorderColor = borderCol
            if (borderW > 0 && borderCol != Color.TRANSPARENT) rootBgD.setStroke(borderW, borderCol)
            else rootBgD.setStroke(0, Color.TRANSPARENT)
        }

        val targetAlpha = if (state.available) 1f else 0.45f
        if (holder.root.alpha != targetAlpha) {
            if (animate && holder.animInitialized) {
                holder.root.animate().alpha(targetAlpha).setDuration(180L).start()
            } else {
                holder.root.alpha = targetAlpha
            }
        }

        val targetRootCol: Int
        val targetBadgeCol: Int
        val targetIconCol: Int
        val targetTitleCol: Int
        val badgeBgD: GradientDrawable?

        if (holder.badge != null) {
            badgeBgD = holder.badgeBgDrawable ?: run {
                val content = GradientDrawable().apply { cornerRadius = holder.badgeSizePx / 2f }
                val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = holder.badgeSizePx / 2f }
                holder.badge.background = RippleDrawable(ColorStateList.valueOf(pal.ripple), content, mask)
                holder.badgeBgDrawable = content
                content
            }
            targetRootCol = inactiveSurface
            targetBadgeCol = if (state.active) effActiveBg else pal.inactiveBadge
            targetIconCol = if (state.active) activeIcon else primaryText
            targetTitleCol = primaryText
            holder.titleView?.text = effLabel
            holder.subtitleView?.setTextColor(pal.secondaryText)
            if (effShowSub && state.subtitle.isNotBlank() && (holder.rowSpan == 1 || holder.colSpan >= 2)) {
                holder.subtitleView?.text = state.subtitle
                holder.subtitleView?.visibility = View.VISIBLE
            } else {
                holder.subtitleView?.visibility = View.GONE
            }
        } else {
            badgeBgD = null
            val oneUiDisabled = config.isOneUiStyle && !state.available
            val disabledInk = if (pal.isDark) com.qsstudio.app.config.OneUiSemanticColors.DISABLED_FG_DARK else com.qsstudio.app.config.OneUiSemanticColors.DISABLED_FG_LIGHT
            targetRootCol = when {
                oneUiDisabled -> Color.TRANSPARENT
                state.active -> effActiveBg
                else -> inactiveSurface
            }
            targetBadgeCol = targetRootCol
            targetIconCol = when {
                oneUiDisabled -> disabledInk
                state.active -> activeIcon
                else -> primaryText
            }
            targetTitleCol = when {
                oneUiDisabled -> disabledInk
                state.active && !config.isRealmeStyle -> activeIcon
                else -> primaryText
            }
            holder.titleView?.text = effLabel
        }

        fun applyColors(rC: Int, bC: Int, iC: Int, tC: Int) {
            holder.curRootColor = rC
            holder.curBadgeColor = bC
            holder.curIconColor = iC
            holder.curTitleColor = tC
            if (glassBgD != null) {
                glassBgD.fillColor = rC
                glassBgD.invalidateSelf()
            } else {
                rootBgD?.setColor(rC)
            }
            if (badgeBgD != null) {
                badgeBgD.setColor(bC)
                if (holder.nativeIcon == null) holder.drawable.cutoutColor = bC
            } else {
                if (holder.nativeIcon == null) holder.drawable.cutoutColor = rC
            }
            if (holder.nativeIcon != null) {
                holder.nativeIcon.setTint(iC)
            } else {
                holder.drawable.iconTint = iC
            }
            holder.titleView?.setTextColor(tC)
            holder.iconView.invalidate()
        }

        val stateChanged = holder.animInitialized && (
            holder.curRootColor != targetRootCol ||
                holder.curBadgeColor != targetBadgeCol ||
                holder.curIconColor != targetIconCol ||
                holder.curTitleColor != targetTitleCol
            )
        holder.stateAnim?.cancel()
        holder.stateAnim = null

        if (animate && stateChanged) {
            val fR = holder.curRootColor
            val fB = holder.curBadgeColor
            val fI = holder.curIconColor
            val fT = holder.curTitleColor
            holder.stateAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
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
            holder.animInitialized = true
            applyColors(targetRootCol, targetBadgeCol, targetIconCol, targetTitleCol)
        }
        holder.curActive = state.active
    }

    fun refreshSliders() {
        if (config.isOneUiStyle) {
            oneUiPanelView?.refreshSliders()
            return
        }
        val vp = bridge.getVolumeProgress()
        val bp = bridge.getBrightnessProgress()
        volumeSliders.forEach { it.progress = vp }
        brightnessSliders.forEach { it.progress = bp }
    }

    fun refreshMedia() {
        if (!isShown) return
        applyMediaState(bridge.readMediaState())
    }

    fun applyMediaState(m: com.qsstudio.app.hook.MediaUiState) {
        if (config.isOneUiStyle) {
            oneUiPanelView?.applyMediaState(m)
            return
        }
        mediaCards.forEach { it.updateMedia(m.title, m.artist, m.playing, m.art, m.positionMs, m.durationMs, m.packageName) }
        compactMedias.forEach { it.updateMedia(m.title, m.artist, m.playing, m.art) }
        if (iosActiveSubPage == 1) iosSubPages?.applyMediaState(m)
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

    private fun dismissIosOverlay(keepGallery: Boolean = false) {
        runCatching { SystemUiDialogs.dismissActive() }
        runCatching { IosExpandedOverlay.dismissActive() }
        if (!keepGallery) runCatching { IosControlsGallerySheet.dismissActive() }
        runCatching { OneUiExpandedOverlay.dismissActive() }
    }

    private fun showOneUiSliderOverlay(isVolume: Boolean, anchor: View? = null) {
        val pal = currentPalette()
        if (isVolume) {
            OneUiExpandedOverlay.showVolumeMixer(
                context = context,
                bridge = bridge,
                anchorView = anchor,
                isDark = pal.isDark,
                accentColor = pal.accent,
                hapticsEnabled = config.sliderHaptics,
                onChanged = {
                    refreshSliders()
                    refreshControls()
                    refreshAllStates()
                }
            )
        } else {
            OneUiExpandedOverlay.showBrightnessMenu(
                context = context,
                bridge = bridge,
                anchorView = anchor,
                isDark = pal.isDark,
                accentColor = pal.accent,
                hapticsEnabled = config.sliderHaptics,
                onChanged = {
                    refreshSliders()
                    refreshControls()
                    refreshAllStates()
                }
            )
        }
    }

    private fun showIosConnectivityOverlay(anchor: View? = null) {
        val pal = currentPalette()
        IosExpandedOverlay.showConnectivity(
            isDark = pal.isDark,
            tinted = config.isGlassTinted,
            context = context,
            bridge = bridge,
            anchorView = anchor,
            hapticsEnabled = config.sliderHaptics,
            onChanged = {
                connectivityViews.forEach { it.refresh() }
                refreshAllStates()
            }
        )
    }

    private fun isIosFocusSpec(spec: String): Boolean {
        val s = spec.lowercase()
        return s == "dnd" || s == "modes" || s == "zen" || s.contains("focus")
    }

    private fun refreshIosPrivacyPill() {
        val pill = iosPrivacyPill ?: return
        if (!config.isIosStyle || isEditing) {
            pill.visibility = View.GONE
            return
        }
        val camOn = bridge.isCameraActiveNow()
        val micOn = bridge.isMicActiveNow()
        if (!camOn && !micOn) {
            pill.visibility = View.GONE
            return
        }
        iosPrivacyDotCam?.visibility = if (camOn) View.VISIBLE else View.GONE
        iosPrivacyDotMic?.visibility = if (micOn) View.VISIBLE else View.GONE
        iosPrivacyLabel?.text = when {
            camOn && micOn -> "Camera & Mic"
            camOn -> "Camera"
            else -> "Mic"
        }
        pill.visibility = View.VISIBLE
    }

    private fun showIosFocusOverlay(anchor: View? = null) {
        val pal = currentPalette()
        IosExpandedOverlay.showFocus(
            context = context,
            bridge = bridge,
            anchorView = anchor,
            isDark = pal.isDark,
            tinted = config.isGlassTinted,
            hapticsEnabled = config.sliderHaptics,
            onChanged = {
                refreshTile("dnd")
                refreshTile("modes")
                refreshAllStates()
            }
        )
    }

    private fun showIosSliderExpanded(isVolume: Boolean, anchor: View? = null) {
        val pal = currentPalette()
        IosExpandedOverlay.showSlider(
            isDark = pal.isDark,
            tinted = config.isGlassTinted,
            context = context,
            bridge = bridge,
            isVolume = isVolume,
            anchorView = anchor,
            hapticsEnabled = config.sliderHaptics,
            onChanged = {
                refreshSliders()
                refreshControls()
                refreshAllStates()
            }
        )
    } }
