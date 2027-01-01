package com.qsstudio.app.ui

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure Android Framework horizontal snapping pager (zero AndroidX ViewPager deps).
 * Features:
 *  - Silky OverScroller snapping with velocity fling detection
 *  - Directional axis locking: horizontal swipes claim pager & cancel child tiles/sliders;
 *    vertical swipes yield straight back to SystemUI so pulling up closes the shade cleanly
 *  - Tracks lastDragEndMs so accidental-touch guards suppress stray post-swipe clicks
 */
class QsHorizontalPager(context: Context) : ViewGroup(context) {

    private val snapSpring = BentoMotion.SpringRunner(
        stiffness = 380f,
        dampingRatio = 0.84f,
        valueThreshold = 0.5f,
        velocityThreshold = 8f,
        onUpdate = { x ->
            scrollTo(x.roundToInt(), 0)
        }
    )
    private val vc = ViewConfiguration.get(context)
    private val touchSlop = vc.scaledTouchSlop.toFloat()
    private val minFlingVelocity = (420f * context.resources.displayMetrics.density).roundToInt()

    private var velocityTracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var isDragging = false
    private var rejectedVertical = false

    var currentPage: Int = 0
        private set
    var lastDragEndMs: Long = 0L
        private set
    var onPageChanged: ((Int) -> Unit)? = null
    var onScrollProgress: ((Float) -> Unit)? = null

    fun isRecentSwipe(windowMs: Long = 160L): Boolean =
        isDragging || (SystemClock.uptimeMillis() - lastDragEndMs) < windowMs

    fun setPages(pages: List<View>, initialPage: Int = 0) {
        val prevPage = currentPage
        removeAllViews()
        pages.forEach { addView(it) }
        val target = if (pages.isEmpty()) 0 else initialPage.coerceIn(0, pages.lastIndex)
        currentPage = target
        snapSpring.snapTo((target * width).toFloat())
        if (width > 0) {
            scrollTo(target * width, 0)
            if (target != prevPage) onPageChanged?.invoke(target)
        }
        requestLayout()
    }

    fun setCurrentPage(page: Int, smooth: Boolean = true) {
        if (childCount == 0 || width <= 0) {
            currentPage = page.coerceIn(0, (childCount - 1).coerceAtLeast(0))
            return
        }
        val target = page.coerceIn(0, childCount - 1)
        val changed = target != currentPage
        currentPage = target
        val targetX = target * width
        if (smooth) {
            if (targetX != scrollX) {
                snapSpring.snapTo(scrollX.toFloat())
                snapSpring.setTarget(targetX.toFloat())
            }
        } else {
            snapSpring.snapTo(targetX.toFloat())
            scrollTo(targetX, 0)
        }
        if (changed) onPageChanged?.invoke(target)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val hSize = MeasureSpec.getSize(heightMeasureSpec)
        val childWSpec = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        var maxChildH = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val childHSpec = when (hMode) {
                MeasureSpec.EXACTLY -> MeasureSpec.makeMeasureSpec(hSize, MeasureSpec.EXACTLY)
                MeasureSpec.AT_MOST -> MeasureSpec.makeMeasureSpec(hSize, MeasureSpec.AT_MOST)
                else -> MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            }
            child.measure(childWSpec, childHSpec)
            maxChildH = maxOf(maxChildH, child.measuredHeight)
        }
        val finalH = when (hMode) {
            MeasureSpec.EXACTLY -> hSize
            MeasureSpec.AT_MOST -> maxChildH.coerceAtMost(hSize)
            else -> maxChildH
        }
        setMeasuredDimension(w, finalH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = (r - l).coerceAtLeast(0)
        val h = (b - t).coerceAtLeast(0)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            child.layout(i * w, 0, (i + 1) * w, h)
        }
        if (w > 0 && !isDragging && !snapSpring.isRunning) {
            val clamped = currentPage.coerceIn(0, (childCount - 1).coerceAtLeast(0))
            if (scrollX != clamped * w) scrollTo(clamped * w, 0)
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (width > 0 && childCount > 1) {
            val pos = (l.toFloat() / width.toFloat()).coerceIn(0f, (childCount - 1).toFloat())
            onScrollProgress?.invoke(pos)
        }
    }

    override fun computeScroll() {
        // Driven directly by 120Hz Choreographer SpringRunner
    }

    private val tmpLoc = IntArray(2)
    private var yieldToHorizChild = false
    private var touchRinger: RingerSliderView? = null
    private var touchRingerOnThumb = false
    private var interceptVel: VelocityTracker? = null
    private val fastRingerBypassVelPx = 620f * context.resources.displayMetrics.density

    private fun isPointInView(v: View, rawX: Float, rawY: Float): Boolean {
        if (v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) return false
        v.getLocationOnScreen(tmpLoc)
        val x = tmpLoc[0]
        val y = tmpLoc[1]
        return rawX >= x && rawX <= x + v.width && rawY >= y && rawY <= y + v.height
    }

    private fun findRingerAt(v: View, rawX: Float, rawY: Float): RingerSliderView? {
        if (!isPointInView(v, rawX, rawY)) return null
        if (v is RingerSliderView) return v
        if (v is ViewGroup) {
            for (i in v.childCount - 1 downTo 0) {
                findRingerAt(v.getChildAt(i), rawX, rawY)?.let { return it }
            }
        }
        return null
    }

    private fun hasHorizontalControlAt(v: View, rawX: Float, rawY: Float): Boolean {
        if (!isPointInView(v, rawX, rawY)) return false
        if (v is MediaCardView && v.isSeekBarAt(rawX, rawY)) return true
        // Only yield horizontal swipes to horizontal sliders; vertical 1x2 sliders must allow page flips!
        if (v is VerticalSliderView && v.isHorizontalSlider) return true
        if (v is ViewGroup) {
            for (i in v.childCount - 1 downTo 0) {
                if (hasHorizontalControlAt(v.getChildAt(i), rawX, rawY)) return true
            }
        }
        return false
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (childCount <= 1) return false
        if (interceptVel == null) interceptVel = VelocityTracker.obtain()
        interceptVel?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                lastX = ev.x
                isDragging = false
                rejectedVertical = false
                val curChild = getChildAt(currentPage.coerceIn(0, childCount - 1))
                touchRinger = curChild?.let { findRingerAt(it, ev.rawX, ev.rawY) }
                touchRingerOnThumb = touchRinger?.isRawPointOnThumb(ev.rawX, ev.rawY) == true
                yieldToHorizChild = curChild != null && hasHorizontalControlAt(curChild, ev.rawX, ev.rawY)
                if (snapSpring.isRunning && !yieldToHorizChild && touchRinger == null) {
                    snapSpring.cancel()
                    isDragging = true
                    lastDragEndMs = SystemClock.uptimeMillis()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) return true
                if (rejectedVertical || yieldToHorizChild) return false
                val dx = ev.x - downX
                val dy = ev.y - downY
                val absDx = abs(dx)
                val absDy = abs(dy)
                if (absDx > touchSlop && absDx > absDy * 1.15f) {
                    if (touchRinger != null && touchRingerOnThumb) {
                        interceptVel?.computeCurrentVelocity(1000)
                        val vx = abs(interceptVel?.xVelocity ?: 0f)
                        // Slow deliberate drag on the active thumb -> let RingerSliderView slide smoothly!
                        if (vx <= fastRingerBypassVelPx) {
                            yieldToHorizChild = true
                            return false
                        }
                    }
                    // Fast page flick OR horizontal swipe started outside active thumb -> flip QS page!
                    isDragging = true
                    lastX = ev.x
                    lastDragEndMs = SystemClock.uptimeMillis()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                } else if (absDy > touchSlop && absDy > absDx * 1.3f) {
                    rejectedVertical = true
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                rejectedVertical = false
                yieldToHorizChild = false
                touchRinger = null
                touchRingerOnThumb = false
                interceptVel?.recycle()
                interceptVel = null
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (childCount <= 1 || width <= 0) return super.onTouchEvent(ev)
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(ev)

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                lastX = ev.x
                isDragging = false
                rejectedVertical = false
                snapSpring.cancel()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - lastX
                if (!isDragging) {
                    val totalDx = abs(ev.x - downX)
                    val totalDy = abs(ev.y - downY)
                    if (totalDx > touchSlop && totalDx > totalDy * 1.2f) {
                        isDragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    } else if (totalDy > touchSlop && totalDy > totalDx * 1.3f) {
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                }
                if (isDragging) {
                    lastDragEndMs = SystemClock.uptimeMillis()
                    val maxScroll = (childCount - 1) * width
                    val next = (scrollX - dx).roundToInt()
                    // Gentle rubber-band overscroll at page 0 and last page
                    val clamped = when {
                        next < 0 -> (next * 0.25f).roundToInt().coerceAtLeast((-width * 0.14f).roundToInt())
                        next > maxScroll -> maxScroll + ((next - maxScroll) * 0.25f).roundToInt().coerceAtMost((width * 0.14f).roundToInt())
                        else -> next
                    }
                    scrollTo(clamped, 0)
                    lastX = ev.x
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    lastDragEndMs = SystemClock.uptimeMillis()
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val target = when {
                        vx < -minFlingVelocity -> (currentPage + 1).coerceAtMost(childCount - 1)
                        vx > minFlingVelocity -> (currentPage - 1).coerceAtLeast(0)
                        else -> ((scrollX.toFloat() / width.toFloat()).roundToInt()).coerceIn(0, childCount - 1)
                    }
                    val changed = target != currentPage
                    currentPage = target
                    val destX = target * width
                    snapSpring.snapTo(scrollX.toFloat())
                    // Inherit real horizontal finger velocity (scrollX moves opposite to finger dx)
                    snapSpring.setTarget(destX.toFloat(), initialVelocity = (-vx).coerceIn(-6500f, 6500f))
                    if (changed) onPageChanged?.invoke(target)
                }
                isDragging = false
                rejectedVertical = false
                parent?.requestDisallowInterceptTouchEvent(false)
                velocityTracker?.recycle()
                velocityTracker = null
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    override fun onDetachedFromWindow() {
        snapSpring.cancel()
        velocityTracker?.recycle()
        velocityTracker = null
        interceptVel?.recycle()
        interceptVel = null
        super.onDetachedFromWindow()
    }
}
