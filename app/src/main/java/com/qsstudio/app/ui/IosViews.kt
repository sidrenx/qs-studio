package com.qsstudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.qsstudio.app.config.IosSemanticColors
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.config.ThemeTokens
import com.qsstudio.app.hook.SystemUiBridge
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** G2 continuous-corner squircle path (superellipse corner blending). */
fun buildSquirclePath(
    path: Path,
    l: Float,
    t: Float,
    r: Float,
    b: Float,
    radius: Float,
    smoothing: Float
) {
    val w = r - l
    val h = b - t
    if (w <= 0f || h <= 0f) return
    val rad = radius.coerceIn(0f, min(w, h) / 2f)
    if (rad <= 0.01f) {
        path.reset()
        path.addRect(l, t, r, b, Path.Direction.CW)
        return
    }
    val s = smoothing.coerceIn(0f, 1f)
    val n = 2f + 4f * s
    val exp = 2f / n
    path.reset()
    if (rad >= min(w, h) / 2f - 0.25f) {
        // True circle when square, true stadium capsule/pill when rectangular (never stretched addOval)
        path.addRoundRect(l, t, r, b, rad, rad, Path.Direction.CW)
        return
    }
    val steps = 9
    // top edge start after top-left corner
    path.moveTo(l + rad, t)
    path.lineTo(r - rad, t)
    // top-right corner: from (r-rad, t) to (r, t+rad)
    for (i in 1..steps) {
        val a = (i.toFloat() / steps) * (PI.toFloat() / 2f)
        val px = r - rad + rad * sin(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        val py = t + rad - rad * cos(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        path.lineTo(px, py)
    }
    path.lineTo(r, b - rad)
    // bottom-right corner: from (r, b-rad) to (r-rad, b)
    for (i in 1..steps) {
        val a = (i.toFloat() / steps) * (PI.toFloat() / 2f)
        val px = r - rad + rad * cos(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        val py = b - rad + rad * sin(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        path.lineTo(px, py)
    }
    path.lineTo(l + rad, b)
    // bottom-left corner: from (l+rad, b) to (l, b-rad)
    for (i in 1..steps) {
        val a = (i.toFloat() / steps) * (PI.toFloat() / 2f)
        val px = l + rad - rad * sin(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        val py = b - rad + rad * cos(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        path.lineTo(px, py)
    }
    path.lineTo(l, t + rad)
    // top-left corner: from (l, t+rad) to (l+rad, t)
    for (i in 1..steps) {
        val a = (i.toFloat() / steps) * (PI.toFloat() / 2f)
        val px = l + rad - rad * cos(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        val py = t + rad - rad * sin(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        path.lineTo(px, py)
    }
    path.close()
}

fun drawGlassRim(
    canvas: Canvas,
    path: Path,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    tokens: ThemeTokens,
    density: Float
) {
    if (tokens.rimStrokeDp <= 0f || tokens.rimTopAlpha <= 0) return
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        strokeWidth = tokens.rimStrokeDp * density
    }
    paint.shader = LinearGradient(
        left, top, right, bottom,
        intArrayOf(
            Color.argb(tokens.rimTopAlpha, 255, 255, 255),
            Color.argb(tokens.rimMidAlpha, 255, 255, 255),
            Color.argb(tokens.rimBottomAlpha, 255, 255, 255)
        ),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP
    )
    canvas.drawPath(path, paint)
}

/**
 * Liquid Glass tile surface: G2 squircle fill + 1dp specular inner rim gradient.
 * Used as the content Drawable of a RippleDrawable so press ripples keep working.
 */
class IosGlassDrawable(
    var fillColor: Int,
    var radiusPx: Float,
    var smoothing: Float,
    private val tokens: ThemeTokens,
    private val density: Float
) : Drawable() {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val inset = if (tokens.rimStrokeDp > 0f && tokens.rimTopAlpha > 0) (tokens.rimStrokeDp * density) * 0.5f else 0f
        val l = b.left + inset
        val t = b.top + inset
        val r = b.right - inset
        val bot = b.bottom - inset
        buildSquirclePath(path, l, t, r, bot, (radiusPx - inset).coerceAtLeast(0f), smoothing)
        fillPaint.color = fillColor
        canvas.drawPath(path, fillPaint)
        drawGlassRim(canvas, path, l, t, r, bot, tokens, density)
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

/** iOS connectivity 2x2 cluster: Airplane, AirDrop, Wi-Fi + micro cluster (BT/Cell/Hotspot/Timer). */
class IosConnectivityView(
    context: Context,
    private val bridge: SystemUiBridge,
    private var isDark: Boolean,
    private var tinted: Boolean,
    private val tokens: ThemeTokens,
    private val hapticsEnabled: () -> Boolean,
    private val onExpand: () -> Unit
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private fun dpF(v: Float) = v * density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(0.75f)
        color = Color.argb(46, 255, 255, 255)
    }
    private val cardPath = Path()
    private val path = Path()
    private val iconDrawables = HashMap<BentoIcon, BentoIconDrawable>()
    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private data class Cell(val spec: String, val icon: BentoIcon, val small: Boolean, val rect: RectF)
    private val cells = listOf(
        Cell("airplane", BentoIcon.AIRPLANE, false, RectF()),
        Cell("cast", BentoIcon.QUICK_SHARE, false, RectF()),
        Cell("wifi", BentoIcon.WIFI, false, RectF()),
        Cell("bt", BentoIcon.BLUETOOTH, true, RectF()),
        Cell("cell", BentoIcon.CELL, true, RectF()),
        Cell("hotspot", BentoIcon.HOTSPOT, true, RectF()),
        Cell("alarm", BentoIcon.ALARM, true, RectF())
    )

    private var pressedCell = -1
    private var downX = 0f
    private var downY = 0f
    private var longFired = false
    private val longRunnable = Runnable {
        longFired = true
        if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
        onExpand()
    }

    init {
        isClickable = true
        isFocusable = true
    }

    fun refresh() {
        invalidate()
    }

    private fun layoutCells() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // Design space is 160x160; scale uniformly in px and center so circles stay perfectly round
        val scale = min(w, h) / 160f
        val ox = (w - 160f * scale) * 0.5f
        val oy = (h - 160f * scale) * 0.5f
        fun setCell(idx: Int, x: Float, y: Float, sz: Float) {
            cells[idx].rect.set(
                ox + x * scale,
                oy + y * scale,
                ox + (x + sz) * scale,
                oy + (y + sz) * scale
            )
        }
        setCell(0, 14f, 14f, 58f)
        setCell(1, 88f, 14f, 58f)
        setCell(2, 14f, 88f, 58f)
        // Micro cluster inside bottom-right 58x58 block (26x26 circles + 6 gap)
        setCell(3, 88f, 88f, 26f)
        setCell(4, 120f, 88f, 26f)
        setCell(5, 88f, 120f, 26f)
        setCell(6, 120f, 120f, 26f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Draw rounded Liquid Glass card container behind the 2x2 cluster
        val inset = if (tokens.rimStrokeDp > 0f && tokens.rimTopAlpha > 0) (tokens.rimStrokeDp * density) * 0.5f else 0f
        val cardRadius = (dpF(28f) - inset).coerceAtLeast(0f).coerceAtMost(min(w, h) * 0.5f)
        buildSquirclePath(cardPath, inset, inset, w - inset, h - inset, cardRadius, tokens.cornerSmoothing)
        fillPaint.color = IosSemanticColors.inactiveTileFill(isDark, tinted)
        canvas.drawPath(cardPath, fillPaint)
        drawGlassRim(canvas, cardPath, inset, inset, w - inset, h - inset, tokens, density)

        layoutCells()
        for (c in cells) {
            val active = runCatching { bridge.readTileState(c.spec).active }.getOrDefault(false)
            val fill = if (active) IosSemanticColors.activeFor(c.spec).fill
            else IosSemanticColors.inactiveBadge(isDark, tinted)
            val iconColor = if (active) IosSemanticColors.activeFor(c.spec).icon
            else IosSemanticColors.inactiveIcon(isDark)
            path.reset()
            path.addOval(c.rect, Path.Direction.CW)
            fillPaint.color = fill
            canvas.drawPath(path, fillPaint)
            if (!active) {
                canvas.drawPath(path, rimPaint)
            }

            val icon = iconDrawables.getOrPut(c.icon) { BentoIconDrawable(c.icon, iconColor, density = density) }
            icon.iconTint = iconColor
            val iconSize = c.rect.width() * if (c.small) 0.50f else 0.46f
            val cx = c.rect.centerX()
            val cy = c.rect.centerY()
            icon.setBounds(
                (cx - iconSize / 2f).toInt(), (cy - iconSize / 2f).toInt(),
                (cx + iconSize / 2f).toInt(), (cy + iconSize / 2f).toInt()
            )
            icon.draw(canvas)
        }
    }

    private fun hitCell(x: Float, y: Float): Int {
        layoutCells()
        for (i in cells.indices.reversed()) {
            if (cells[i].rect.contains(x, y)) return i
        }
        return -1
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                longFired = false
                pressedCell = hitCell(event.x, event.y)
                handler.removeCallbacks(longRunnable)
                handler.postDelayed(longRunnable, 420L)
                animate().cancel()
                animate().scaleX(1.02f).scaleY(1.02f).setDuration(110L).start()
                if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) > slop * 1.4) {
                    handler.removeCallbacks(longRunnable)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longRunnable)
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
                if (!longFired) {
                    val idx = pressedCell
                    if (idx >= 0) {
                        val spec = cells[idx].spec
                        runCatching { bridge.toggleTileDirect(spec) }
                        if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                        postDelayed({ invalidate() }, 160L)
                        postDelayed({ invalidate() }, 520L)
                    } else {
                        onExpand()
                    }
                }
                pressedCell = -1
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longRunnable)
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                pressedCell = -1
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(longRunnable)
        super.onDetachedFromWindow()
    }
}

/** Dashed 72dp 1dp white 20% edit-mode placeholder circle. */
class DashedCircleView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = Color.argb(51, 255, 255, 255)
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = paint.strokeWidth
        val d = minOf(width, height).toFloat() - inset * 2
        if (d <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawCircle(cx, cy, d / 2f, paint)
    }
}

/** Curved white resize arc at bottom-right of selected tile (3.5dp, 18dp radius, 85% white). */
class IosResizeArcView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(217, 255, 255, 255)
    }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = 18f * density
        val pad = paint.strokeWidth / 2f
        rect.set(width - r * 2f - pad, height - r * 2f - pad, width - pad, height - pad)
        canvas.drawArc(rect, 180f, 90f, false, paint)
    }
}

/** Circular 36dp glass icon button used by iOS edit mode (+ / Power). */
class IosCircleGlyphView(
    context: Context,
    private val glyph: Int, // 0 = plus, 1 = power
    private val tokens: ThemeTokens
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = IosSemanticColors.inactiveTileFill(false, false)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val circlePath = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        fillPaint.color = Color.argb(44, 28, 28, 30)
        circlePath.reset()
        circlePath.addOval(RectF(0f, 0f, w, h), Path.Direction.CW)
        canvas.drawPath(circlePath, fillPaint)
        drawGlassRim(canvas, circlePath, 0f, 0f, w, h, tokens, density)
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) * 0.19f
        strokePaint.color = Color.WHITE
        if (glyph == 0) {
            canvas.drawLine(cx - r, cy, cx + r, cy, strokePaint)
            canvas.drawLine(cx, cy - r, cx, cy + r, strokePaint)
        } else {
            val rect = RectF(cx - r, cy - r, cx + r, cy + r)
            canvas.drawArc(rect, -60f, 300f, false, strokePaint)
            canvas.drawLine(cx, cy - r * 1.35f, cx, cy - r * 0.15f, strokePaint)
        }
    }
}
