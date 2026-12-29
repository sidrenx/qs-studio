package com.axionqs.bento.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Adaptive AxionOS / iOS-style capsule slider (Volume & Brightness).
 * Automatically adapts to ANY Bento size:
 *   - 1x2 / 2x2 (height >= width): Vertical capsule slider (drag up/down)
 *   - 2x1 / 4x1 (width > height):  Horizontal capsule slider (drag left/right)
 *   - 1x1 (nearly square):         Compact vertical fill + icon tap action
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

    var trackColor: Int = Color.parseColor("#E010171B")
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
    var showPercentOnLarge: Boolean = false
    var onProgressChange: ((Float, Boolean) -> Unit)? = null
    var onProgressCommit: ((Float) -> Unit)? = null
    var onIconTap: (() -> Unit)? = null
    var isUserDragging: Boolean = false
        private set

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = trackColor }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 13f * context.resources.displayMetrics.density
    }
    private val clipPath = Path()
    private val rect = RectF()
    private val iconDrawable = BentoIconDrawable(icon, iconColorOnFill, density = context.resources.displayMetrics.density)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var lastHapticStep = -1

    private val isHorizontal: Boolean get() = width > height * 1.25f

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

        // Track
        canvas.drawRect(rect, trackPaint)

        val iconSize = iconSizePx.coerceIn(12f, minOf(w, h) * 0.58f)
        val half = (iconSize / 2f).toInt()

        if (isHorizontal) {
            // Left-anchored horizontal fill bar (for 2x1 and 4x1 sliders)
            val fillRight = w * progress
            if (fillRight > 0f) {
                canvas.drawRect(0f, 0f, fillRight, h, fillPaint)
            }
            val iconCenterX = (h / 2f).coerceIn(iconSize / 2f, w / 2f)
            val iconCenterY = h / 2f
            iconDrawable.iconTint = if (fillRight >= iconCenterX) iconColorOnFill else iconColorOnTrack
            iconDrawable.setBounds(
                iconCenterX.toInt() - half, iconCenterY.toInt() - half,
                iconCenterX.toInt() + half, iconCenterY.toInt() + half
            )
            iconDrawable.draw(canvas)

            if (showPercentOnLarge) {
                val pct = "${(progress * 100f).roundToInt()}%"
                val tx = w - h * 0.55f
                textPaint.color = if (fillRight >= tx) iconColorOnFill else iconColorOnTrack
                canvas.drawText(pct, tx, iconCenterY + textPaint.textSize * 0.35f, textPaint)
            }
        } else {
            // Bottom-anchored vertical fill bar (for 1x2, 2x2, and 1x1)
            val fillTop = h * (1f - progress)
            if (fillTop < h) {
                canvas.drawRect(0f, fillTop, w, h, fillPaint)
            }
            val isSmallSquare = abs(w - h) < minOf(w, h) * 0.2f && !showPercentOnLarge
            val iconCenterX = w / 2f
            val iconCenterY = if (isSmallSquare) {
                h / 2f
            } else {
                val iconBottomMargin = (minOf(w, h) - iconSize) / 2f
                (h - iconBottomMargin - iconSize / 2f).coerceIn(iconSize / 2f, h - iconSize / 2f)
            }
            iconDrawable.iconTint = if (fillTop <= iconCenterY) iconColorOnFill else iconColorOnTrack
            iconDrawable.setBounds(
                iconCenterX.toInt() - half, iconCenterY.toInt() - half,
                iconCenterX.toInt() + half, iconCenterY.toInt() + half
            )
            iconDrawable.draw(canvas)

            if (showPercentOnLarge) {
                val pct = "${(progress * 100f).roundToInt()}%"
                val ty = (h * 0.24f).coerceAtLeast(textPaint.textSize + 8f)
                textPaint.color = if (fillTop <= ty) iconColorOnFill else iconColorOnTrack
                canvas.drawText(pct, iconCenterX, ty, textPaint)
            }
        }

        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragging = false
                isUserDragging = true
                animate().cancel()
                animate().scaleX(0.97f).scaleY(0.985f).setDuration(70L).start()
                if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val delta = if (isHorizontal) abs(event.x - downX) else abs(event.y - downY)
                if (!dragging && delta > touchSlop) dragging = true
                if (dragging) updateFromTouch(event.x, event.y, true)
                return true
            }
            MotionEvent.ACTION_UP -> {
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
                if (dragging) {
                    updateFromTouch(event.x, event.y, true)
                    onProgressCommit?.invoke(progress)
                } else {
                    val onIconZone = if (isHorizontal) {
                        event.x <= height.coerceAtMost((width * 0.30f).toInt())
                    } else {
                        val iconZoneH = minOf(width.toFloat(), height * 0.24f).coerceAtLeast(iconSizePx * 1.4f)
                        event.y >= height - iconZoneH
                    }
                    if (onIconZone && onIconTap != null) {
                        onIconTap?.invoke()
                        if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    } else {
                        updateFromTouch(event.x, event.y, true)
                        onProgressCommit?.invoke(progress)
                    }
                }
                dragging = false
                isUserDragging = false
                lastHapticStep = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                dragging = false
                isUserDragging = false
                lastHapticStep = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float, y: Float, fromUser: Boolean) {
        val p = if (isHorizontal) {
            (x / width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
        } else {
            (1f - y / height.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
        }
        progress = p
        onProgressChange?.invoke(p, fromUser)

        if (hapticsEnabled) {
            val step = (p * 10f).toInt()
            if (step != lastHapticStep && (step == 0 || step == 10)) {
                BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
            } else if (step != lastHapticStep && step == 5) {
                BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
            }
            lastHapticStep = step
        }
    }
}
