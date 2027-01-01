package com.qsstudio.app.ui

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
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Companion app surface treatment — switchable instantly from Style → App Surface.
 *  - TONAL:   Borderless PixelOS 17 segmented tonal cards (default, zero outer border)
 *  - OUTLINE: Crisp 1dp hairline border on cards & controls
 *  - FLAT:    Minimal flat dividers directly on the canvas
 */
enum class SurfaceStyle(val index: Int, val label: String) {
    TONAL(0, "Tonal"),
    OUTLINE(1, "Outline"),
    FLAT(2, "Flat");

    companion object {
        fun fromIndex(i: Int): SurfaceStyle = values().firstOrNull { it.index == i } ?: TONAL
    }
}

/**
 * Neutral, restrained Material You palette modeled directly on PixelOS 17 Settings
 * (high readability, calm hierarchy, zero loud neon gradients).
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
                bgRoot = Color.parseColor("#111315"),
                bgCard = Color.parseColor("#1B1E22"),
                bgHigh = Color.parseColor("#25292E"),
                bgNav = Color.parseColor("#171A1D"),
                stroke = Color.parseColor("#2E343B"),
                divider = Color.parseColor("#23282E"),
                accent = Color.parseColor("#A9CEEE"),
                accentInk = Color.parseColor("#0D2F48"),
                accentContainer = Color.parseColor("#233A4E"),
                onAccentContainer = Color.parseColor("#D4E7F8"),
                textPrimary = Color.parseColor("#E3E6EA"),
                textSecondary = Color.parseColor("#9DA5AE"),
                textTertiary = Color.parseColor("#737B84"),
                ok = Color.parseColor("#7CD2A7"),
                okBg = Color.parseColor("#172D23"),
                warn = Color.parseColor("#F2B8B5"),
                warnBg = Color.parseColor("#3D1E1D"),
                switchOffTrack = Color.parseColor("#2B3036"),
                switchOffOutline = Color.parseColor("#6E7781"),
                switchOffThumb = Color.parseColor("#9EA7B1"),
                ripple = Color.argb(30, 255, 255, 255)
            )
        } else {
            M3Tokens(
                isDark = false,
                bgRoot = Color.parseColor("#EFF2F6"),
                bgCard = Color.parseColor("#FFFFFF"),
                bgHigh = Color.parseColor("#E4E9EF"),
                bgNav = Color.parseColor("#F8FAFC"),
                stroke = Color.parseColor("#D3DBE3"),
                divider = Color.parseColor("#E7ECF1"),
                accent = Color.parseColor("#1C5E8E"),
                accentInk = Color.WHITE,
                accentContainer = Color.parseColor("#D4E7F7"),
                onAccentContainer = Color.parseColor("#0C314E"),
                textPrimary = Color.parseColor("#181C20"),
                textSecondary = Color.parseColor("#545D66"),
                textTertiary = Color.parseColor("#7D8791"),
                ok = Color.parseColor("#14744D"),
                okBg = Color.parseColor("#D8F1E5"),
                warn = Color.parseColor("#B3261E"),
                warnBg = Color.parseColor("#F9E3E1"),
                switchOffTrack = Color.parseColor("#E2E7ED"),
                switchOffOutline = Color.parseColor("#727C87"),
                switchOffThumb = Color.parseColor("#5B6570"),
                ripple = Color.argb(22, 24, 28, 32)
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

/** Android 16/17 M3 Expressive corner radii for grouped list items (22dp outer, 4dp inner). */
fun m3ItemRadii(index: Int, count: Int, outerPx: Float, innerPx: Float): FloatArray {
    val isFirst = index == 0
    val isLast = index == count - 1
    val top = if (isFirst) outerPx else innerPx
    val bot = if (isLast) outerPx else innerPx
    return floatArrayOf(top, top, top, top, bot, bot, bot, bot)
}

/** Connected horizontal segment corner radii (999dp outer ends, innerPx inner seams). */
fun m3SegmentRadii(index: Int, count: Int, outerPx: Float, innerPx: Float): FloatArray {
    val l = if (index == 0) outerPx else innerPx
    val r = if (index == count - 1) outerPx else innerPx
    return floatArrayOf(l, l, r, r, r, r, l, l)
}

fun m3ShapeRipple(
    baseColor: Int,
    rippleColor: Int,
    radii: FloatArray,
    strokePx: Int = 0,
    strokeColor: Int = 0
): RippleDrawable {
    val content = GradientDrawable().apply {
        setColor(baseColor)
        cornerRadii = radii
        if (strokePx > 0) setStroke(strokePx, strokeColor)
    }
    val mask = GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadii = radii
    }
    return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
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

/** Material 3 Expressive 52×32dp animated toggle with exact AOSP proportions. */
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
        setOnClickListener { toggle(notify = true) }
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
            duration = 200L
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
        setMeasuredDimension((52f * density).roundToInt(), (32f * density).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h * 0.5f

        rect.set(0f, 0f, w, h)
        paint.style = Paint.Style.FILL
        paint.color = m3LerpColor(tokens.switchOffTrack, tokens.accent, progress)
        canvas.drawRoundRect(rect, r, r, paint)

        val outA = ((1f - progress) * 255f).roundToInt().coerceIn(0, 255)
        if (outA > 0) {
            val sw = 1.5f * density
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

        val thumbR = (8f + 4f * progress) * density
        val minCx = 16f * density
        val maxCx = w - 16f * density
        val cx = minCx + (maxCx - minCx) * progress
        val cy = h * 0.5f
        paint.style = Paint.Style.FILL
        paint.color = m3LerpColor(tokens.switchOffThumb, tokens.accentInk, progress)
        canvas.drawCircle(cx, cy, thumbR, paint)

        if (progress > 0.5f) {
            val ckA = (((progress - 0.5f) / 0.5f) * 255f).roundToInt().coerceIn(0, 255)
            checkPaint.strokeWidth = 1.9f * density
            checkPaint.color = Color.argb(
                ckA,
                Color.red(tokens.accent),
                Color.green(tokens.accent),
                Color.blue(tokens.accent)
            )
            val s = 4.4f * density
            checkPath.reset()
            checkPath.moveTo(cx - s * 0.95f, cy + s * 0.08f)
            checkPath.lineTo(cx - s * 0.22f, cy + s * 0.78f)
            checkPath.lineTo(cx + s * 0.98f, cy - s * 0.62f)
            canvas.drawPath(checkPath, checkPaint)
        }
    }
}

/**
 * Android 16/17 Material 3 Expressive slider:
 * 12dp capsule track, subtle stop dot at end, crisp 4dp vertical pill handle with breathing gap.
 */
class M3Slider(
    context: Context,
    private var tokens: M3Tokens,
    val minValue: Int,
    val maxValue: Int
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var rejectedForScroll = false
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
        val h = (36f * density).roundToInt()
        setMeasuredDimension(w, h)
    }

    private fun fraction(): Float {
        val span = (maxValue - minValue).coerceAtLeast(1)
        return ((value - minValue).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    private fun updateFromX(x: Float, commit: Boolean) {
        val thumbPad = 6f * density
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
        if (commit) onValueCommitted?.invoke(value)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragging = false
                rejectedForScroll = false
                lastReported = value
                // Do NOT disallow parent scroll or jump value on initial touch-down
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (rejectedForScroll) return false
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                if (!dragging) {
                    if (dy > touchSlop && dy > dx * 1.15f) {
                        // Vertical gesture -> yield to ScrollView immediately
                        rejectedForScroll = true
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                    if (dx > touchSlop && dx >= dy * 1.15f) {
                        // Deliberate horizontal drag -> claim touch & scrub
                        dragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        runCatching { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                    } else {
                        return true
                    }
                }
                updateFromX(event.x, commit = false)
                return true
            }
            MotionEvent.ACTION_UP -> {
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                if (dragging) {
                    updateFromX(event.x, commit = true)
                } else if (!rejectedForScroll && dx <= touchSlop && dy <= touchSlop) {
                    // Clean intentional tap on the slider track
                    updateFromX(event.x, commit = true)
                    runCatching { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                }
                dragging = false
                rejectedForScroll = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                rejectedForScroll = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private val segPath = Path()
    private val leftRadii: FloatArray
    private val rightRadii: FloatArray
    private val trackH = 12f * density
    private val outerR = trackH * 0.5f
    private val innerR = 2.2f * density

    init {
        leftRadii = floatArrayOf(outerR, outerR, innerR, innerR, innerR, innerR, outerR, outerR)
        rightRadii = floatArrayOf(innerR, innerR, outerR, outerR, outerR, outerR, innerR, innerR)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val cy = height * 0.5f
        val edgePad = 6f * density
        val usable = (w - edgePad * 2f).coerceAtLeast(1f)
        val f = fraction()
        val tx = edgePad + usable * f
        val gap = (if (dragging) 5.2f else 6.2f) * density

        // Inactive right track (tight inner seam + capsule outer end + stop dot)
        val rStart = tx + gap
        if (w - edgePad > rStart + 2f * density) {
            rect.set(rStart, cy - outerR, w - edgePad, cy + outerR)
            segPath.reset()
            segPath.addRoundRect(rect, rightRadii, Path.Direction.CW)
            paint.style = Paint.Style.FILL
            paint.color = tokens.bgHigh
            canvas.drawPath(segPath, paint)
            if (f < 0.94f) {
                paint.color = tokens.accent
                canvas.drawCircle(w - edgePad - outerR, cy, 1.9f * density, paint)
            }
        }

        // Active left track (capsule outer end + tight inner seam)
        val lEnd = tx - gap
        if (lEnd > edgePad + 2f * density) {
            rect.set(edgePad, cy - outerR, lEnd, cy + outerR)
            segPath.reset()
            segPath.addRoundRect(rect, leftRadii, Path.Direction.CW)
            paint.style = Paint.Style.FILL
            paint.color = tokens.accent
            canvas.drawPath(segPath, paint)
        }

        // Vertical pill handle (slightly slimmer while dragging like M3 Expressive)
        val hw = (if (dragging) 1.7f else 2.15f) * density
        val hh = (if (dragging) 15.5f else 13.5f) * density
        rect.set(tx - hw, cy - hh, tx + hw, cy + hh)
        paint.style = Paint.Style.FILL
        paint.color = tokens.accent
        canvas.drawRoundRect(rect, hw, hw, paint)
    }
}

/** Crisp thin-stroke Material Symbols Rounded vector icon drawn directly on Canvas. */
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
        stroke.strokeWidth = (1.65f * u).coerceAtLeast(1.25f * density * 0.6f)
        fill.color = iconColor

        when (iconName) {
            "home" -> {
                path.reset()
                path.moveTo(cx - 8 * u, cy - 0.5f * u)
                path.lineTo(cx, cy - 8 * u)
                path.lineTo(cx + 8 * u, cy - 0.5f * u)
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(cx - 6 * u, cy - 0.8f * u)
                path.lineTo(cx - 6 * u, cy + 7.5f * u)
                path.lineTo(cx + 6 * u, cy + 7.5f * u)
                path.lineTo(cx + 6 * u, cy - 0.8f * u)
                canvas.drawPath(path, stroke)
            }
            "style", "palette" -> {
                rect.set(cx - 8 * u, cy - 8 * u, cx + 8 * u, cy + 8 * u)
                canvas.drawRoundRect(rect, 8 * u, 8 * u, stroke)
                canvas.drawCircle(cx - 3 * u, cy - 2.5f * u, 1.25f * u, fill)
                canvas.drawCircle(cx + 2.8f * u, cy - 3 * u, 1.25f * u, fill)
                canvas.drawCircle(cx - 2 * u, cy + 3 * u, 1.25f * u, fill)
                canvas.drawCircle(cx + 3 * u, cy + 2.5f * u, 1.4f * u, fill)
            }
            "system", "tune" -> {
                canvas.drawLine(cx - 8 * u, cy - 5 * u, cx + 8 * u, cy - 5 * u, stroke)
                canvas.drawLine(cx - 8 * u, cy, cx + 8 * u, cy, stroke)
                canvas.drawLine(cx - 8 * u, cy + 5 * u, cx + 8 * u, cy + 5 * u, stroke)
                canvas.drawCircle(cx - 3 * u, cy - 5 * u, 2.0f * u, fill)
                canvas.drawCircle(cx + 3.5f * u, cy, 2.0f * u, fill)
                canvas.drawCircle(cx - 1.5f * u, cy + 5 * u, 2.0f * u, fill)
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
                rect.set(cx - 6.6f * u, cy - 6.6f * u, cx + 6.6f * u, cy + 6.6f * u)
                canvas.drawArc(rect, -55f, 285f, false, stroke)
                path.reset()
                path.moveTo(cx + 3.8f * u, cy - 8.8f * u)
                path.lineTo(cx + 4.6f * u, cy - 4.0f * u)
                path.lineTo(cx + 0.0f * u, cy - 4.6f * u)
                canvas.drawPath(path, stroke)
            }
            "chevron" -> {
                path.reset()
                path.moveTo(cx - 2.3f * u, cy - 4.8f * u)
                path.lineTo(cx + 2.6f * u, cy)
                path.lineTo(cx - 2.3f * u, cy + 4.8f * u)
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
            "update" -> {
                canvas.drawLine(cx, cy - 7 * u, cx, cy + 3.5f * u, stroke)
                path.reset()
                path.moveTo(cx - 4.2f * u, cy - 0.5f * u); path.lineTo(cx, cy + 3.8f * u); path.lineTo(cx + 4.2f * u, cy - 0.5f * u)
                canvas.drawPath(path, stroke)
                canvas.drawLine(cx - 6.5f * u, cy + 7.5f * u, cx + 6.5f * u, cy + 7.5f * u, stroke)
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
                path.moveTo(cx - 5.8f * u, cy + 0.5f * u)
                path.lineTo(cx - 1.6f * u, cy + 4.8f * u)
                path.lineTo(cx + 6.2f * u, cy - 4.4f * u)
                canvas.drawPath(path, stroke)
            }
            "back" -> {
                canvas.drawLine(cx - 6.5f * u, cy, cx + 6.8f * u, cy, stroke)
                path.reset()
                path.moveTo(cx - 1.0f * u, cy - 5.8f * u)
                path.lineTo(cx - 6.8f * u, cy)
                path.lineTo(cx - 1.0f * u, cy + 5.8f * u)
                canvas.drawPath(path, stroke)
            }
            "undo" -> {
                path.reset()
                path.moveTo(cx - 3.6f * u, cy - 6.8f * u)
                path.lineTo(cx - 7.6f * u, cy - 2.6f * u)
                path.lineTo(cx - 3.6f * u, cy + 1.4f * u)
                canvas.drawPath(path, stroke)
                rect.set(cx - 7.2f * u, cy - 2.6f * u, cx + 7.2f * u, cy + 7.2f * u)
                canvas.drawArc(rect, -90f, 180f, false, stroke)
            }
            "plus" -> {
                canvas.drawLine(cx - 6.2f * u, cy, cx + 6.2f * u, cy, stroke)
                canvas.drawLine(cx, cy - 6.2f * u, cx, cy + 6.2f * u, stroke)
            }
            "minus" -> {
                canvas.drawLine(cx - 6.2f * u, cy, cx + 6.2f * u, cy, stroke)
            }
            "close" -> {
                canvas.drawLine(cx - 5.4f * u, cy - 5.4f * u, cx + 5.4f * u, cy + 5.4f * u, stroke)
                canvas.drawLine(cx + 5.4f * u, cy - 5.4f * u, cx - 5.4f * u, cy + 5.4f * u, stroke)
            }
            "trash" -> {
                canvas.drawLine(cx - 7.0f * u, cy - 4.8f * u, cx + 7.0f * u, cy - 4.8f * u, stroke)
                rect.set(cx - 2.6f * u, cy - 7.8f * u, cx + 2.6f * u, cy - 4.8f * u)
                canvas.drawRoundRect(rect, 1.2f * u, 1.2f * u, stroke)
                path.reset()
                path.moveTo(cx - 5.2f * u, cy - 4.8f * u)
                path.lineTo(cx - 4.4f * u, cy + 6.2f * u)
                path.quadTo(cx - 4.2f * u, cy + 7.6f * u, cx - 2.8f * u, cy + 7.6f * u)
                path.lineTo(cx + 2.8f * u, cy + 7.6f * u)
                path.quadTo(cx + 4.2f * u, cy + 7.6f * u, cx + 4.4f * u, cy + 6.2f * u)
                path.lineTo(cx + 5.2f * u, cy - 4.8f * u)
                canvas.drawPath(path, stroke)
                canvas.drawLine(cx - 1.8f * u, cy - 1.4f * u, cx - 1.5f * u, cy + 4.2f * u, stroke)
                canvas.drawLine(cx + 1.8f * u, cy - 1.4f * u, cx + 1.5f * u, cy + 4.2f * u, stroke)
            }
            "search" -> {
                canvas.drawCircle(cx - 1.6f * u, cy - 1.6f * u, 5.6f * u, stroke)
                canvas.drawLine(cx + 2.6f * u, cy + 2.6f * u, cx + 7.2f * u, cy + 7.2f * u, stroke)
            }
            "arrow_left" -> {
                path.reset()
                path.moveTo(cx + 2.5f * u, cy - 5.2f * u)
                path.lineTo(cx - 2.8f * u, cy)
                path.lineTo(cx + 2.5f * u, cy + 5.2f * u)
                canvas.drawPath(path, stroke)
            }
            "arrow_right" -> {
                path.reset()
                path.moveTo(cx - 2.5f * u, cy - 5.2f * u)
                path.lineTo(cx + 2.8f * u, cy)
                path.lineTo(cx - 2.5f * u, cy + 5.2f * u)
                canvas.drawPath(path, stroke)
            }
            "arrow_up" -> {
                path.reset()
                path.moveTo(cx - 5.2f * u, cy + 2.5f * u)
                path.lineTo(cx, cy - 2.8f * u)
                path.lineTo(cx + 5.2f * u, cy + 2.5f * u)
                canvas.drawPath(path, stroke)
            }
            "arrow_down" -> {
                path.reset()
                path.moveTo(cx - 5.2f * u, cy - 2.5f * u)
                path.lineTo(cx, cy + 2.8f * u)
                path.lineTo(cx + 5.2f * u, cy - 2.5f * u)
                canvas.drawPath(path, stroke)
            }
            else -> {
                canvas.drawCircle(cx, cy, 5.5f * u, stroke)
            }
        }
    }
}
