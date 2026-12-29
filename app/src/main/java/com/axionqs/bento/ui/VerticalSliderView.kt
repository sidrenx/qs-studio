package com.axionqs.bento.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * AxionOS 2.8-style vertical capsule slider (Volume & Brightness).
 * Supports custom corner radius, icon size, dynamic fill/track color,
 * smooth drag with haptics, and tap-icon action (mute / auto-brightness).
 */
class VerticalSliderView(
    context: Context,
    private val icon: BentoIcon
) : View(context) {

    var progress: Float = 0.45f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var cornerRadiusPx: Float = 999f
        set(value) {
            field = value
            invalidate()
        }

    var trackColor: Int = Color.parseColor("#D8151D22")
        set(value) {
            field = value
            trackPaint.color = value
            invalidate()
        }

    var fillColor: Int = Color.parseColor("#B7DEFA")
        set(value) {
            field = value
            fillPaint.color = value
            invalidate()
        }

    var iconColorOnFill: Int = Color.parseColor("#0E1A22")
        set(value) {
            field = value
            invalidate()
        }

    var iconColorOnTrack: Int = Color.parseColor("#E8F2F7")
        set(value) {
            field = value
            invalidate()
        }

    var iconSizePx: Float = 22f * context.resources.displayMetrics.density
        set(value) {
            field = value
            invalidate()
        }

    var hapticsEnabled: Boolean = true
    var onProgressChange: ((Float, Boolean) -> Unit)? = null
    var onIconTap: (() -> Unit)? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = trackColor }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
    private val clipPath = Path()
    private val rect = RectF()
    private val iconDrawable = BentoIconDrawable(icon, iconColorOnFill, density = context.resources.displayMetrics.density)

    private var downY = 0f
    private var dragging = false
    private var lastHapticStep = -1

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val maxR = minOf(w, h) / 2f
        val r = cornerRadiusPx.coerceIn(0f, maxR)

        rect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        // Track background
        canvas.drawRect(rect, trackPaint)

        // Bottom-anchored fill bar
        val fillTop = h * (1f - progress)
        if (fillTop < h) {
            canvas.drawRect(0f, fillTop, w, h, fillPaint)
        }

        // Icon centered horizontally near the bottom (switches contrast if fill drops below icon)
        val iconSize = iconSizePx.coerceIn(12f, minOf(w, h) * 0.65f)
        val iconBottomMargin = (w - iconSize) / 2f
        val iconCenterY = (h - iconBottomMargin - iconSize / 2f).coerceIn(iconSize / 2f, h - iconSize / 2f)
        val iconOnFill = fillTop <= iconCenterY
        iconDrawable.iconTint = if (iconOnFill) iconColorOnFill else iconColorOnTrack

        val half = (iconSize / 2f).toInt()
        val cx = (w / 2f).toInt()
        val cy = iconCenterY.toInt()
        iconDrawable.setBounds(cx - half, cy - half, cx + half, cy + half)
        iconDrawable.draw(canvas)

        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = event.y
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(event.y - downY) > 6f) {
                    dragging = true
                }
                if (dragging) {
                    updateFromY(event.y, fromUser = true)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    updateFromY(event.y, fromUser = true)
                } else {
                    // Quick tap near bottom icon triggers icon action (mute / auto-brightness)
                    if (event.y > height * 0.68f && onIconTap != null) {
                        onIconTap?.invoke()
                        if (hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } else {
                        updateFromY(event.y, fromUser = true)
                    }
                }
                dragging = false
                lastHapticStep = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                lastHapticStep = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromY(y: Float, fromUser: Boolean) {
        val h = height.toFloat().coerceAtLeast(1f)
        val p = (1f - y / h).coerceIn(0f, 1f)
        progress = p
        onProgressChange?.invoke(p, fromUser)

        if (hapticsEnabled) {
            val step = (p * 10).toInt()
            if (step != lastHapticStep && (step == 0 || step == 10)) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            lastHapticStep = step
        }
    }
}
