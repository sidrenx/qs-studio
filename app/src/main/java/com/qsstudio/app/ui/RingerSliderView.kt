package com.qsstudio.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * AxionOS 2.8 3-way Ringer Mode pill slider (Silent / Vibrate / Ring).
 * Pure Android Framework + Canvas (zero AndroidX/Compose deps).
 * Tap any third or drag horizontally to switch mode smoothly (250ms ease-out).
 */
class RingerSliderView(context: Context) : View(context) {

    // Mode mapping matching AxionOS RingerSliderViewModel: 0 = Silent, 1 = Vibrate, 2 = Ring
    var ringerModeIndex: Int = 2
        set(value) {
            val clamped = value.coerceIn(0, 2)
            val changed = field != clamped
            field = clamped
            if (changed) animateTo(clamped.toFloat()) else if (width == 0) animPos = clamped.toFloat()
        }

    var zenMuted: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                alpha = if (value) 0.5f else 1f
                invalidate()
            }
        }

    var surfaceColor: Int = Color.parseColor("#D71A2328")
        set(value) {
            field = value
            trackPaint.color = value
            invalidate()
        }

    var activeColor: Int = Color.parseColor("#B7DEFA")
        set(value) {
            field = value
            thumbPaint.color = value
            invalidate()
        }

    var activeIconColor: Int = Color.parseColor("#0E1A22")
        set(value) {
            field = value
            invalidate()
        }

    var inactiveIconColor: Int = Color.parseColor("#F2F7FA")
        set(value) {
            field = value
            invalidate()
        }

    var cornerRadiusPx: Float = 999f
        set(value) {
            field = value
            invalidate()
        }

    var trackStrokeColor: Int = Color.TRANSPARENT
        set(value) {
            field = value
            trackStrokePaint.color = value
            invalidate()
        }

    var trackStrokeWidthPx: Float = 0f
        set(value) {
            field = value
            trackStrokePaint.strokeWidth = value
            invalidate()
        }

    var hapticsEnabled: Boolean = true
    var onModeSelected: ((Int) -> Unit)? = null
    var isUserDragging: Boolean = false
        private set

    private val density = context.resources.displayMetrics.density
    private val outerPad = 6f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor }
    private val trackStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = trackStrokeColor
        strokeWidth = trackStrokeWidthPx
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = activeColor }
    private val rect = RectF()
    private val thumbRect = RectF()
    private val animInterpolator = DecelerateInterpolator(1.6f)

    private val icons = arrayOf(
        BentoIconDrawable(BentoIcon.SILENT, inactiveIconColor, density = density),
        BentoIconDrawable(BentoIcon.VIBRATE, inactiveIconColor, density = density),
        BentoIconDrawable(BentoIcon.SOUND, activeIconColor, density = density)
    )

    private var animPos = 2f
    private var animator: ValueAnimator? = null
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var axisRejected = false
    var accidentalTouchGuard: Boolean = true

    fun setModeImmediate(index: Int) {
        val clamped = index.coerceIn(0, 2)
        ringerModeIndex = clamped
        animator?.cancel()
        animPos = clamped.toFloat()
        invalidate()
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        val start = animPos
        if (abs(start - target) < 0.005f) {
            animPos = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(start, target).apply {
            duration = 250L
            interpolator = animInterpolator
            addUpdateListener {
                animPos = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val outerR = cornerRadiusPx.coerceIn(0f, minOf(w, h) / 2f)
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, outerR, outerR, trackPaint)
        if (trackStrokeWidthPx > 0f && trackStrokeColor != Color.TRANSPARENT) {
            val inset = trackStrokeWidthPx / 2f
            rect.set(inset, inset, w - inset, h - inset)
            canvas.drawRoundRect(rect, (outerR - inset).coerceAtLeast(0f), (outerR - inset).coerceAtLeast(0f), trackStrokePaint)
        }

        val innerPad = outerPad.coerceAtMost(minOf(w, h) * 0.14f)
        val slotW = ((w - innerPad * 2f) / 3f).coerceAtLeast(16f)
        val slotH = (h - innerPad * 2f).coerceAtLeast(16f)
        val travel = (w - innerPad * 2f - slotW).coerceAtLeast(0f)
        val thumbLeft = innerPad + (travel * (animPos / 2f).coerceIn(0f, 1f))
        val thumbR = (outerR - innerPad * 0.6f).coerceIn(0f, minOf(slotW, slotH) / 2f)

        thumbRect.set(thumbLeft, innerPad, thumbLeft + slotW, innerPad + slotH)
        canvas.drawRoundRect(thumbRect, thumbR, thumbR, thumbPaint)

        val iconSize = (minOf(slotW, slotH) * 0.48f).coerceIn(14f * density, 24f * density)
        val half = (iconSize / 2f).roundToInt()
        val activeIdx = animPos.roundToInt().coerceIn(0, 2)

        for (i in 0..2) {
            val cx = innerPad + slotW * i + slotW / 2f
            val cy = h / 2f
            val isAct = i == activeIdx
            val d = icons[i]
            d.iconTint = if (isAct) activeIconColor else inactiveIconColor
            d.cutoutColor = if (isAct) activeColor else surfaceColor
            d.setBounds(cx.roundToInt() - half, cy.roundToInt() - half, cx.roundToInt() + half, cy.roundToInt() + half)
            d.draw(canvas)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || zenMuted) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragging = false
                axisRejected = false
                isUserDragging = false
                if (!accidentalTouchGuard) {
                    isUserDragging = true
                    animate().cancel()
                    animate().scaleX(0.96f).scaleY(0.96f).setDuration(80L).start()
                    if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (axisRejected) return false
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                if (!dragging) {
                    if (accidentalTouchGuard && dy > touchSlop * 1.1f && dy > dx * 1.1f) {
                        axisRejected = true
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                    if (dx > touchSlop * 0.85f && dx > dy * 1.15f) {
                        dragging = true
                        isUserDragging = true
                        animate().cancel()
                        animate().scaleX(0.96f).scaleY(0.96f).setDuration(80L).start()
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                if (dragging) {
                    val norm = ((event.x - outerPad) / (width - outerPad * 2f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    animator?.cancel()
                    animPos = norm * 2f
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(190L).start()
                if (!axisRejected) {
                    val idx = ((event.x / width.toFloat().coerceAtLeast(1f)) * 3f).toInt().coerceIn(0, 2)
                    val changed = idx != ringerModeIndex
                    ringerModeIndex = idx
                    animateTo(idx.toFloat())
                    if (changed || !dragging) {
                        if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                        onModeSelected?.invoke(idx)
                    }
                }
                dragging = false
                axisRejected = false
                isUserDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                animateTo(ringerModeIndex.toFloat())
                dragging = false
                axisRejected = false
                isUserDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
