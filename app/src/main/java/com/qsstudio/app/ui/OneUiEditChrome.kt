package com.qsstudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Authentic Samsung One UI 9 / 9.5 translucent white edit frame wrapping each live module.
 * Drawn as a foreground overlay so inner live previews never clip the crisp border.
 */
class OneUiEditFrameDrawable(
    private val radiusPx: Float,
    private val density: Float,
    private val isDark: Boolean,
    private val selected: Boolean,
    private val accentColor: Int
) : Drawable() {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private var lastW = -1
    private var lastH = -1

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width()
        val h = b.height()
        if (w <= 0 || h <= 0) return

        val strokeW = (if (selected) 2.15f else 1.35f) * density
        val inset = strokeW * 0.5f + 0.5f * density
        if (w != lastW || h != lastH) {
            lastW = w
            lastH = h
            val effR = (radiusPx - inset).coerceIn(0f, min(w - inset * 2f, h - inset * 2f) * 0.5f)
            buildSquirclePath(path, b.left + inset, b.top + inset, b.right - inset, b.bottom - inset, effR, 0.6f)
        }

        if (!isDark) {
            haloPaint.strokeWidth = strokeW + 1.4f * density
            haloPaint.color = Color.argb(if (selected) 46 else 26, 20, 30, 46)
            canvas.drawPath(path, haloPaint)
        } else if (selected) {
            haloPaint.strokeWidth = strokeW + 2.4f * density
            haloPaint.color = Color.argb(72, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            canvas.drawPath(path, haloPaint)
        }

        strokePaint.strokeWidth = strokeW
        strokePaint.color = when {
            selected -> if (isDark) Color.argb(248, 255, 255, 255) else accentColor
            isDark -> Color.argb(148, 255, 255, 255)
            else -> Color.argb(232, 255, 255, 255)
        }
        canvas.drawPath(path, strokePaint)
    }

    override fun setAlpha(alpha: Int) {
        strokePaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        strokePaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Authentic One UI 9 / 9.5 white circular minus badge (top-left of each removable module/tile).
 */
class OneUiMinusBadge(
    context: Context,
    private val isDark: Boolean
) : View(context) {

    private val d = context.resources.displayMetrics.density
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(if (isDark) 68 else 42, 0, 0, 0)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isDark) Color.argb(246, 245, 248, 252) else Color.WHITE
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * d
        color = Color.argb(34, 20, 30, 46)
    }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * d
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#181C22")
    }

    init {
        isClickable = true
        isFocusable = true
        BentoMotion.attachOneUiSpringPress(this, pressedScale = 0.86f)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w * 0.5f
        val cy = h * 0.5f
        val r = min(w, h) * 0.44f
        canvas.drawCircle(cx, cy + 0.9f * d, r, shadowPaint)
        canvas.drawCircle(cx, cy, r, fillPaint)
        if (!isDark) canvas.drawCircle(cx, cy, r - 0.4f * d, rimPaint)
        val dashHalf = r * 0.44f
        canvas.drawLine(cx - dashHalf, cy, cx + dashHalf, cy, dashPaint)
    }
}

/**
 * Authentic One UI 9 / 9.5 curved white bottom-right resize handle.
 * Supports BOTH:
 * - Drag outward/inward past threshold -> step resize (+1 / -1)
 * - Quick tap -> cycle to next allowed size
 */
class OneUiResizeArcHandle(
    context: Context,
    private val isDark: Boolean,
    private val accentColor: Int,
    private val compact: Boolean = false
) : View(context) {

    var onTapCycle: (() -> Unit)? = null
    var onStepResize: ((Int) -> Unit)? = null

    private val d = context.resources.displayMetrics.density
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (if (compact) 4.4f else 5.2f) * d
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(if (isDark) 96 else 56, 0, 0, 0)
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (if (compact) 2.9f else 3.6f) * d
        strokeCap = Paint.Cap.ROUND
        color = if (isDark) Color.argb(246, 255, 255, 255) else accentColor
    }
    private val arcRect = RectF()
    private var downRawX = 0f
    private var downRawY = 0f
    private var stepped = false

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pad = (if (compact) 3.2f else 4.2f) * d
        val r = (min(w, h) * 0.60f).coerceAtLeast(6f * d)
        arcRect.set(w - r * 2f - pad, h - r * 2f - pad, w - pad, h - pad)
        canvas.drawArc(arcRect, 8f, 74f, false, shadowPaint)
        canvas.drawArc(arcRect, 8f, 74f, false, arcPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                stepped = false
                parent?.requestDisallowInterceptTouchEvent(true)
                animate().cancel()
                animate().scaleX(1.22f).scaleY(1.22f).setDuration(90L).setInterpolator(DecelerateInterpolator()).start()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val diag = (dx + dy) * 0.707f
                if (!stepped && abs(diag) >= 22f * d) {
                    stepped = true
                    onStepResize?.invoke(if (diag > 0f) 1 else -1)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(190L).setInterpolator(BentoMotion.emphasizedDecel).start()
                if (!stepped && hypot((event.rawX - downRawX).toDouble(), (event.rawY - downRawY).toDouble()) <= 16f * d) {
                    onTapCycle?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(150L).start()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

/**
 * Frosted centered "Edit" pill floating over the Quick Toggles dock in WYSIWYG Edit Mode.
 */
fun makeOneUiEditOverlayPill(
    context: Context,
    label: String,
    isDark: Boolean,
    density: Float,
    onClick: () -> Unit
): View {
    val pill = TextView(context).apply {
        text = label
        setTextColor(if (isDark) Color.WHITE else Color.parseColor("#161B22"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding((18f * density).roundToInt(), (8f * density).roundToInt(), (18f * density).roundToInt(), (8f * density).roundToInt())
        background = GradientDrawable().apply {
            setColor(if (isDark) Color.argb(214, 24, 28, 38) else Color.argb(236, 255, 255, 255))
            cornerRadius = 999f
            setStroke((1.0f * density).roundToInt().coerceAtLeast(1), if (isDark) Color.argb(90, 255, 255, 255) else Color.argb(42, 20, 30, 46))
        }
        applyIosShadow(this, 8f, if (isDark) 58 else 28)
        BentoMotion.attachOneUiSpringPress(this, pressedScale = 0.92f)
        setOnClickListener { onClick() }
    }
    return pill
}

/**
 * Transparent touch interceptor used inside WYSIWYG Edit Mode cards so tapping/holding
 * live previews triggers selection & drag-and-drop without toggling hardware switches.
 */
class OneUiPreviewTouchShield(context: Context) : FrameLayout(context) {
    init {
        clipChildren = false
        clipToPadding = false
    }
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true
    override fun onTouchEvent(event: MotionEvent): Boolean = false
}
