package com.qsstudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.qsstudio.app.config.IosSemanticColors
import kotlin.math.roundToInt

/**
 * Authentic iOS 18–26 right-edge vertical icon rail:
 * - Page 0: Favorites (heart)
 * - Page 1: Now Playing (music note)
 * - Page 2: Connectivity (concentric radio arcs)
 * Supports tapping any glyph directly OR scrubbing vertically along the rail with Taptic ticks.
 */
class IosPageIndicatorRail(context: Context) : View(context) {

    var pageCount: Int = 3
        set(value) {
            field = value.coerceIn(1, 3)
            requestLayout()
            invalidate()
        }

    var activePage: Int = 0
        set(value) {
            val clamped = value.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var isDark: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var hapticsEnabled: () -> Boolean = { true }
    var onSelectPage: ((Int) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private val path = Path()
    private var scrubbing = false

    private fun indexForY(y: Float): Int {
        val step = dp(24f)
        val startY = (height - (pageCount - 1) * step) * 0.5f
        val rel = ((y - startY) / step).roundToInt()
        return rel.coerceIn(0, pageCount - 1)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scrubbing = true
                parent?.requestDisallowInterceptTouchEvent(true)
                val target = indexForY(event.y)
                if (target != activePage) {
                    activePage = target
                    if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                    onSelectPage?.invoke(target)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrubbing) {
                    val target = indexForY(event.y)
                    if (target != activePage) {
                        activePage = target
                        if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                        onSelectPage?.invoke(target)
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                scrubbing = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = dp(26f).roundToInt()
        val h = dp(pageCount * 24f + 22f).roundToInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f
        val step = dp(24f)
        val startY = (height - (pageCount - 1) * step) * 0.5f

        if (scrubbing) {
            pillPaint.color = if (isDark) Color.argb(56, 255, 255, 255) else Color.argb(38, 28, 28, 30)
            rect.set(dp(3f), dp(4f), width - dp(3f), height - dp(4f))
            canvas.drawRoundRect(rect, rect.width() * 0.5f, rect.width() * 0.5f, pillPaint)
        }

        val activeCol = if (isDark) Color.WHITE else IosSemanticColors.darkInk()
        val inactiveCol = if (isDark) Color.argb(115, 255, 255, 255) else Color.argb(105, 28, 28, 30)

        for (i in 0 until pageCount) {
            val cy = startY + i * step
            val isAct = i == activePage
            val col = if (isAct) activeCol else inactiveCol
            val r = dp(if (isAct) 5.6f else 4.2f)
            fillPaint.color = col
            strokePaint.color = col
            strokePaint.strokeWidth = dp(if (isAct) 1.45f else 1.15f)

            when (i) {
                0 -> {
                    path.reset()
                    path.moveTo(cx, cy + r * 0.85f)
                    path.cubicTo(cx - r * 1.15f, cy + r * 0.1f, cx - r * 1.05f, cy - r * 0.9f, cx, cy - r * 0.25f)
                    path.cubicTo(cx + r * 1.05f, cy - r * 0.9f, cx + r * 1.15f, cy + r * 0.1f, cx, cy + r * 0.85f)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
                1 -> {
                    canvas.drawCircle(cx - r * 0.25f, cy + r * 0.45f, r * 0.36f, fillPaint)
                    canvas.drawLine(cx + r * 0.05f, cy + r * 0.45f, cx + r * 0.05f, cy - r * 0.78f, strokePaint)
                    canvas.drawLine(cx + r * 0.05f, cy - r * 0.78f, cx + r * 0.65f, cy - r * 0.55f, strokePaint)
                }
                else -> {
                    canvas.drawCircle(cx, cy, r * 0.24f, fillPaint)
                    rect.set(cx - r * 0.62f, cy - r * 0.62f, cx + r * 0.62f, cy + r * 0.62f)
                    canvas.drawArc(rect, -45f, 90f, false, strokePaint)
                    canvas.drawArc(rect, 135f, 90f, false, strokePaint)
                    rect.set(cx - r * 1.02f, cy - r * 1.02f, cx + r * 1.02f, cy + r * 1.02f)
                    canvas.drawArc(rect, -42f, 84f, false, strokePaint)
                    canvas.drawArc(rect, 138f, 84f, false, strokePaint)
                }
            }
        }
    }
}
