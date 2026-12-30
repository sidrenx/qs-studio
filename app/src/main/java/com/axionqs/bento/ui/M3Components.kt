package com.axionqs.bento.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * Pure Android Framework Material 3 Expressive tokens & Canvas widgets
 * matching PixelOS 17 Settings polish (zero AndroidX / Material deps).
 */
data class M3Tokens(
    val isDark: Boolean,
    val bgRoot: Int,
    val bgCard: Int,
    val bgHigh: Int,
    val bgNav: Int,
    val stroke: Int,
    val divider: Int,
    val accent: Int,
    val accentInk: Int,
    val accentContainer: Int,
    val onAccentContainer: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textTertiary: Int,
    val ok: Int,
    val okBg: Int,
    val warn: Int,
    val warnBg: Int,
    val switchOffTrack: Int,
    val switchOffOutline: Int,
    val switchOffThumb: Int,
    val ripple: Int
) {
    companion object {
        fun of(dark: Boolean): M3Tokens = if (dark) {
            M3Tokens(
                isDark = true,
                bgRoot = Color.parseColor("#0D1114"),
                bgCard = Color.parseColor("#151B20"),
                bgHigh = Color.parseColor("#1E262E"),
                bgNav = Color.parseColor("#13191E"),
                stroke = Color.parseColor("#232E37"),
                divider = Color.parseColor("#1E272F"),
                accent = Color.parseColor("#A8D8FF"),
                accentInk = Color.parseColor("#062033"),
                accentContainer = Color.parseColor("#1C3548"),
                onAccentContainer = Color.parseColor("#D4ECFF"),
                textPrimary = Color.parseColor("#EFF4F8"),
                textSecondary = Color.parseColor("#94A3B0"),
                textTertiary = Color.parseColor("#6B7B88"),
                ok = Color.parseColor("#6AD6A8"),
                okBg = Color.parseColor("#122D23"),
                warn = Color.parseColor("#FFB4A9"),
                warnBg = Color.parseColor("#3B1D1A"),
                switchOffTrack = Color.parseColor("#25303A"),
                switchOffOutline = Color.parseColor("#627382"),
                switchOffThumb = Color.parseColor("#96A7B5"),
                ripple = Color.argb(38, 255, 255, 255)
            )
        } else {
            M3Tokens(
                isDark = false,
                bgRoot = Color.parseColor("#F1F5F8"),
                bgCard = Color.parseColor("#FFFFFF"),
                bgHigh = Color.parseColor("#E6ECF2"),
                bgNav = Color.parseColor("#FFFFFF"),
                stroke = Color.parseColor("#DCE4EC"),
                divider = Color.parseColor("#EBF0F4"),
                accent = Color.parseColor("#14669E"),
                accentInk = Color.WHITE,
                accentContainer = Color.parseColor("#D4EAFC"),
                onAccentContainer = Color.parseColor("#093554"),
                textPrimary = Color.parseColor("#111920"),
                textSecondary = Color.parseColor("#546574"),
                textTertiary = Color.parseColor("#7D8E9C"),
                ok = Color.parseColor("#147A53"),
                okBg = Color.parseColor("#D7F3E7"),
                warn = Color.parseColor("#B3261E"),
                warnBg = Color.parseColor("#FCE6E4"),
                switchOffTrack = Color.parseColor("#E4EBF0"),
                switchOffOutline = Color.parseColor("#6B7D8C"),
                switchOffThumb = Color.parseColor("#586A79"),
                ripple = Color.argb(28, 20, 102, 158)
            )
        }
    }
}

fun m3Rounded(color: Int, radiusPx: Float, strokePx: Int = 0, strokeColor: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusPx
        if (strokePx > 0) setStroke(strokePx, strokeColor)
    }

fun m3Ripple(
    baseColor: Int,
    rippleColor: Int,
    radiusPx: Float,
    strokePx: Int = 0,
    strokeColor: Int = 0
): RippleDrawable {
    val content = m3Rounded(baseColor, radiusPx, strokePx, strokeColor)
    val mask = m3Rounded(Color.WHITE, radiusPx)
    return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
}

fun m3LerpColor(a: Int, b: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val aa = (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * f).roundToInt()
    val rr = (Color.red(a) + (Color.red(b) - Color.red(a)) * f).roundToInt()
    val gg = (Color.green(a) + (Color.green(b) - Color.green(a)) * f).roundToInt()
    val bb = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).roundToInt()
    return Color.argb(aa, rr, gg, bb)
}

/** Material 3 Expressive 52×32dp animated pill toggle with crisp checkmark thumb. */
class M3Switch(context: Context, private var tokens: M3Tokens) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()
    private val checkPath = Path()
    private var progress = 0f
    private var anim: ValueAnimator? = null

    var isChecked: Boolean = false
        private set

    var onCheckedChanged: ((Boolean) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener {
            toggle(notify = true)
        }
    }

    fun applyTokens(t: M3Tokens) {
        tokens = t
        invalidate()
    }

    fun setCheckedState(checked: Boolean, animate: Boolean = false) {
        if (isChecked == checked && anim == null) {
            progress = if (checked) 1f else 0f
            invalidate()
            return
        }
        isChecked = checked
        anim?.cancel()
        val target = if (checked) 1f else 0f
        if (!animate || !isAttachedToWindow) {
            progress = target
            invalidate()
            return
        }
        anim = ValueAnimator.ofFloat(progress, target).apply {
            duration = 220L
            interpolator = BentoMotion.emphasizedDecel
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun toggle(notify: Boolean = true) {
        val next = !isChecked
        setCheckedState(next, animate = true)
        runCatching { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
        if (notify) onCheckedChanged?.invoke(next)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (52f * density).roundToInt()
        val h = (32f * density).roundToInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h * 0.5f

        val trackCol = m3LerpColor(tokens.switchOffTrack, tokens.accent, progress)
        rect.set(0f, 0f, w, h)
        paint.style = Paint.Style.FILL
        paint.color = trackCol
        canvas.drawRoundRect(rect, r, r, paint)

        // Subtle outline fades away cleanly as switch turns ON
        val outA = ((1f - progress) * 255f).roundToInt().coerceIn(0, 255)
        if (outA > 0) {
            val sw = 1.6f * density
            rect.set(sw * 0.5f, sw * 0.5f, w - sw * 0.5f, h - sw * 0.5f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = sw
            paint.color = Color.argb(
                ((Color.alpha(tokens.switchOffOutline) * outA) / 255),
                Color.red(tokens.switchOffOutline),
                Color.green(tokens.switchOffOutline),
                Color.blue(tokens.switchOffOutline)
            )
            canvas.drawRoundRect(rect, r, r, paint)
        }

        // Thumb grows smoothly from 16dp (off) to 24dp (on)
        val thumbR = (8f + 4f * progress) * density
        val minCx = 16f * density
        val maxCx = w - 16f * density
        val cx = minCx + (maxCx - minCx) * progress
        val cy = h * 0.5f
        paint.style = Paint.Style.FILL
        paint.color = m3LerpColor(tokens.switchOffThumb, tokens.accentInk, progress)
        canvas.drawCircle(cx, cy, thumbR, paint)

        // Crisp inner checkmark fades in when checked
        if (progress > 0.45f) {
            val ckA = (((progress - 0.45f) / 0.55f) * 255f).roundToInt().coerceIn(0, 255)
            checkPaint.strokeWidth = 2.0f * density
            checkPaint.color = Color.argb(ckA, Color.red(tokens.accent), Color.green(tokens.accent), Color.blue(tokens.accent))
            val s = 4.6f * density
            checkPath.reset()
            checkPath.moveTo(cx - s * 0.95f, cy + s * 0.08f)
            checkPath.lineTo(cx - s * 0.22f, cy + s * 0.78f)
            checkPath.lineTo(cx + s * 1.0f, cy - s * 0.62f)
            canvas.drawPath(checkPath, checkPaint)
        }
    }
}

/** Material 3 Expressive capsule slider (8dp rounded track + 4×24dp vertical pill thumb). */
class M3Slider(
    context: Context,
    private var tokens: M3Tokens,
    val minValue: Int,
    val maxValue: Int
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var dragging = false
    private var lastReported = Int.MIN_VALUE

    var value: Int = minValue
        private set

    var onValueChanged: ((Int, Boolean) -> Unit)? = null
    var onValueCommitted: ((Int) -> Unit)? = null

    fun setSliderValue(v: Int) {
        value = v.coerceIn(minValue, maxValue)
        invalidate()
    }

    fun applyTokens(t: M3Tokens) {
        tokens = t
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (32f * density).roundToInt()
        setMeasuredDimension(w, h)
    }

    private fun fraction(): Float {
        val span = (maxValue - minValue).coerceAtLeast(1)
        return ((value - minValue).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    private fun updateFromX(x: Float, commit: Boolean) {
        val thumbPad = 10f * density
        val trackW = (width - thumbPad * 2f).coerceAtLeast(1f)
        val f = ((x - thumbPad) / trackW).coerceIn(0f, 1f)
        val next = (minValue + f * (maxValue - minValue)).roundToInt().coerceIn(minValue, maxValue)
        if (next != value) {
            value = next
            if (next != lastReported) {
                lastReported = next
                onValueChanged?.invoke(next, true)
            }
            invalidate()
        }
        if (commit) {
            onValueCommitted?.invoke(value)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                lastReported = value
                updateFromX(event.x, commit = false)
                runCatching { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) updateFromX(event.x, commit = false)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    updateFromX(event.x, commit = true)
                    dragging = false
                    invalidate()
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val cy = height * 0.5f
        val trackH = 10f * density
        val trackR = trackH * 0.5f
        val thumbPad = 10f * density
        val usable = (w - thumbPad * 2f).coerceAtLeast(1f)
        val f = fraction()
        val tx = thumbPad + usable * f
        val gap = (if (dragging) 5.5f else 6.5f) * density

        // Inactive right track
        val rightStart = tx + gap
        if (w - thumbPad > rightStart) {
            rect.set(rightStart, cy - trackR, w - thumbPad, cy + trackR)
            paint.style = Paint.Style.FILL
            paint.color = tokens.bgHigh
            canvas.drawRoundRect(rect, trackR, trackR, paint)
        }

        // Active left track
        val leftEnd = tx - gap
        if (leftEnd > thumbPad) {
            rect.set(thumbPad, cy - trackR, leftEnd, cy + trackR)
            paint.style = Paint.Style.FILL
            paint.color = tokens.accent
            canvas.drawRoundRect(rect, trackR, trackR, paint)
        }

        // M3 Expressive vertical pill handle
        val hw = (if (dragging) 2.2f else 2.6f) * density
        val hh = (if (dragging) 13f else 11.5f) * density
        rect.set(tx - hw, cy - hh, tx + hw, cy + hh)
        paint.style = Paint.Style.FILL
        paint.color = tokens.accent
        canvas.drawRoundRect(rect, hw, hw, paint)
    }
}

/** Crisp vector-drawn UI icon for companion app navigation, rows, and buttons. */
class UiIconView(
    context: Context,
    private var iconName: String,
    private var iconColor: Int
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val rect = RectF()

    fun setIcon(name: String, color: Int) {
        iconName = name
        iconColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val sz = minOf(width, height).toFloat()
        if (sz <= 0f) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        val u = sz / 24f
        stroke.color = iconColor
        stroke.strokeWidth = (1.9f * u).coerceAtLeast(1.3f * density * 0.65f)
        fill.color = iconColor

        when (iconName) {
            "home" -> {
                path.reset()
                path.moveTo(cx - 8 * u, cy - 0.5f * u)
                path.lineTo(cx, cy - 8 * u)
                path.lineTo(cx + 8 * u, cy - 0.5f * u)
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(cx - 6 * u, cy - 1 * u)
                path.lineTo(cx - 6 * u, cy + 7.5f * u)
                path.lineTo(cx + 6 * u, cy + 7.5f * u)
                path.lineTo(cx + 6 * u, cy - 1 * u)
                canvas.drawPath(path, stroke)
            }
            "style", "palette" -> {
                rect.set(cx - 8 * u, cy - 8 * u, cx + 8 * u, cy + 8 * u)
                canvas.drawRoundRect(rect, 8 * u, 8 * u, stroke)
                canvas.drawCircle(cx - 3 * u, cy - 2.5f * u, 1.3f * u, fill)
                canvas.drawCircle(cx + 2.8f * u, cy - 3 * u, 1.3f * u, fill)
                canvas.drawCircle(cx - 2 * u, cy + 3 * u, 1.3f * u, fill)
                canvas.drawCircle(cx + 3 * u, cy + 2.5f * u, 1.5f * u, fill)
            }
            "system", "tune" -> {
                canvas.drawLine(cx - 8 * u, cy - 5 * u, cx + 8 * u, cy - 5 * u, stroke)
                canvas.drawLine(cx - 8 * u, cy, cx + 8 * u, cy, stroke)
                canvas.drawLine(cx - 8 * u, cy + 5 * u, cx + 8 * u, cy + 5 * u, stroke)
                canvas.drawCircle(cx - 3 * u, cy - 5 * u, 2.2f * u, fill)
                canvas.drawCircle(cx + 3.5f * u, cy, 2.2f * u, fill)
                canvas.drawCircle(cx - 1.5f * u, cy + 5 * u, 2.2f * u, fill)
            }
            "grid" -> {
                val r = 2.0f * u
                rect.set(cx - 7.5f * u, cy - 7.5f * u, cx - 1.2f * u, cy - 1.2f * u)
                canvas.drawRoundRect(rect, r, r, stroke)
                rect.set(cx + 1.2f * u, cy - 7.5f * u, cx + 7.5f * u, cy - 1.2f * u)
                canvas.drawRoundRect(rect, r, r, stroke)
                rect.set(cx - 7.5f * u, cy + 1.2f * u, cx - 1.2f * u, cy + 7.5f * u)
                canvas.drawRoundRect(rect, r, r, stroke)
                rect.set(cx + 1.2f * u, cy + 1.2f * u, cx + 7.5f * u, cy + 7.5f * u)
                canvas.drawRoundRect(rect, r, r, fill)
            }
            "refresh" -> {
                rect.set(cx - 6.8f * u, cy - 6.8f * u, cx + 6.8f * u, cy + 6.8f * u)
                canvas.drawArc(rect, -55f, 285f, false, stroke)
                path.reset()
                path.moveTo(cx + 4.0f * u, cy - 9.0f * u)
                path.lineTo(cx + 4.8f * u, cy - 4.0f * u)
                path.lineTo(cx + 0.0f * u, cy - 4.8f * u)
                canvas.drawPath(path, stroke)
            }
            "chevron" -> {
                path.reset()
                path.moveTo(cx - 2.5f * u, cy - 5 * u)
                path.lineTo(cx + 2.8f * u, cy)
                path.lineTo(cx - 2.5f * u, cy + 5 * u)
                canvas.drawPath(path, stroke)
            }
            "expand" -> {
                path.reset()
                path.moveTo(cx + 2 * u, cy - 7 * u); path.lineTo(cx + 7 * u, cy - 7 * u); path.lineTo(cx + 7 * u, cy - 2 * u)
                path.moveTo(cx + 7 * u, cy - 7 * u); path.lineTo(cx + 1.5f * u, cy - 1.5f * u)
                path.moveTo(cx - 2 * u, cy + 7 * u); path.lineTo(cx - 7 * u, cy + 7 * u); path.lineTo(cx - 7 * u, cy + 2 * u)
                path.moveTo(cx - 7 * u, cy + 7 * u); path.lineTo(cx - 1.5f * u, cy + 1.5f * u)
                canvas.drawPath(path, stroke)
            }
            "music" -> {
                path.reset()
                path.moveTo(cx - 2 * u, cy + 5 * u); path.lineTo(cx - 2 * u, cy - 6.5f * u); path.lineTo(cx + 6.5f * u, cy - 8 * u); path.lineTo(cx + 6.5f * u, cy + 3 * u)
                canvas.drawPath(path, stroke)
                canvas.drawCircle(cx - 4.2f * u, cy + 5.2f * u, 2.4f * u, fill)
                canvas.drawCircle(cx + 4.3f * u, cy + 3.2f * u, 2.4f * u, fill)
            }
            "torch" -> {
                rect.set(cx - 4.5f * u, cy - 8 * u, cx + 4.5f * u, cy - 3 * u)
                canvas.drawRoundRect(rect, 1.5f * u, 1.5f * u, stroke)
                path.reset()
                path.moveTo(cx - 3.5f * u, cy - 3 * u); path.lineTo(cx - 2.5f * u, cy + 8 * u)
                path.lineTo(cx + 2.5f * u, cy + 8 * u); path.lineTo(cx + 3.5f * u, cy - 3 * u)
                canvas.drawPath(path, stroke)
                canvas.drawCircle(cx, cy + 1.5f * u, 1.1f * u, fill)
            }
            "update" -> {
                canvas.drawLine(cx, cy - 7 * u, cx, cy + 3.5f * u, stroke)
                path.reset()
                path.moveTo(cx - 4.5f * u, cy - 0.5f * u); path.lineTo(cx, cy + 4 * u); path.lineTo(cx + 4.5f * u, cy - 0.5f * u)
                canvas.drawPath(path, stroke)
                canvas.drawLine(cx - 6.5f * u, cy + 7.5f * u, cx + 6.5f * u, cy + 7.5f * u, stroke)
            }
            "shield" -> {
                path.reset()
                path.moveTo(cx, cy - 8 * u)
                path.lineTo(cx + 6.8f * u, cy - 5 * u)
                path.lineTo(cx + 6.2f * u, cy + 1.5f * u)
                path.quadTo(cx + 5 * u, cy + 6 * u, cx, cy + 8.5f * u)
                path.quadTo(cx - 5 * u, cy + 6 * u, cx - 6.2f * u, cy + 1.5f * u)
                path.lineTo(cx - 6.8f * u, cy - 5 * u)
                path.close()
                canvas.drawPath(path, stroke)
            }
            "log" -> {
                rect.set(cx - 6 * u, cy - 8 * u, cx + 6 * u, cy + 8 * u)
                canvas.drawRoundRect(rect, 2 * u, 2 * u, stroke)
                canvas.drawLine(cx - 3.2f * u, cy - 3.5f * u, cx + 3.2f * u, cy - 3.5f * u, stroke)
                canvas.drawLine(cx - 3.2f * u, cy, cx + 3.2f * u, cy, stroke)
                canvas.drawLine(cx - 3.2f * u, cy + 3.5f * u, cx + 1.5f * u, cy + 3.5f * u, stroke)
            }
            "info" -> {
                canvas.drawCircle(cx, cy, 7.5f * u, stroke)
                canvas.drawCircle(cx, cy - 3.3f * u, 1.0f * u, fill)
                canvas.drawLine(cx, cy - 0.5f * u, cx, cy + 4.2f * u, stroke)
            }
            "backup" -> {
                rect.set(cx - 7 * u, cy - 6.5f * u, cx + 7 * u, cy + 6.5f * u)
                canvas.drawRoundRect(rect, 2 * u, 2 * u, stroke)
                canvas.drawLine(cx - 7 * u, cy - 2 * u, cx + 7 * u, cy - 2 * u, stroke)
                canvas.drawLine(cx - 2.5f * u, cy + 2.5f * u, cx + 2.5f * u, cy + 2.5f * u, stroke)
            }
            "layers" -> {
                path.reset()
                path.moveTo(cx, cy - 6.8f * u); path.lineTo(cx + 7.5f * u, cy - 2.5f * u); path.lineTo(cx, cy + 1.8f * u); path.lineTo(cx - 7.5f * u, cy - 2.5f * u); path.close()
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(cx - 7.5f * u, cy + 2.2f * u); path.lineTo(cx, cy + 6.5f * u); path.lineTo(cx + 7.5f * u, cy + 2.2f * u)
                canvas.drawPath(path, stroke)
            }
            "eye" -> {
                path.reset()
                path.moveTo(cx - 8 * u, cy)
                path.quadTo(cx, cy - 6.5f * u, cx + 8 * u, cy)
                path.quadTo(cx, cy + 6.5f * u, cx - 8 * u, cy)
                canvas.drawPath(path, stroke)
                canvas.drawCircle(cx, cy, 2.3f * u, fill)
            }
            "warn" -> {
                path.reset()
                path.moveTo(cx, cy - 7.5f * u); path.lineTo(cx + 7.8f * u, cy + 6.5f * u); path.lineTo(cx - 7.8f * u, cy + 6.5f * u); path.close()
                canvas.drawPath(path, stroke)
                canvas.drawLine(cx, cy - 2.5f * u, cx, cy + 1.8f * u, stroke)
                canvas.drawCircle(cx, cy + 4.2f * u, 0.9f * u, fill)
            }
            "check" -> {
                path.reset()
                path.moveTo(cx - 5.5f * u, cy + 0.5f * u)
                path.lineTo(cx - 1.5f * u, cy + 4.5f * u)
                path.lineTo(cx + 6 * u, cy - 4.5f * u)
                canvas.drawPath(path, stroke)
            }
            else -> {
                canvas.drawCircle(cx, cy, 6 * u, stroke)
            }
        }
    }
}
