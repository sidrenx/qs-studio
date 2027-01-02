package com.qsstudio.app.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.min

/**
 * Pure-Canvas One UI 7 / 8.5 / 9.0 / 9.5 optical surface drawable:
 * - MODE_CLASSIC (0): Frosted/Matte C2 squircle with soft cool-slate edge in light mode
 * - MODE_BORDERLESS_90 (1): One UI 9.0 borderless floating surface with airy top luminescence
 *   and whisper-soft light-mode wallpaper separation
 * - MODE_MIRROR_95 (2): One UI 9.5 Glass-Mirror surface with diagonal mirror sheen,
 *   luminous top-left specular rim reflection, and calibrated cool-slate depth halo
 * - Subtle sculpted top highlight on opaque active tiles so ON tiles feel dimensional
 */
class OneUiGlassDrawable(
    fillColor: Int,
    private var radiusPx: Float,
    private val density: Float,
    private val isDark: Boolean,
    private val opticalMode: Int,
    private val isCircle: Boolean = false
) : Drawable() {

    companion object {
        const val MODE_CLASSIC = 0
        const val MODE_BORDERLESS_90 = 1
        const val MODE_MIRROR_95 = 2
    }

    private var fillColor: Int = fillColor
    private var accentRingWidthPx: Float = 0f
    private var accentRingColor: Int = Color.TRANSPARENT

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val activeSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val depthHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val accentRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val path = Path()
    private val ringPath = Path()

    private var cachedL = Float.NaN
    private var cachedT = Float.NaN
    private var cachedR = Float.NaN
    private var cachedB = Float.NaN

    fun setFillColor(color: Int) {
        if (fillColor != color) {
            fillColor = color
            fillPaint.color = color
            invalidateSelf()
        }
    }

    fun setAccentRing(widthPx: Float, color: Int) {
        val w = widthPx.coerceAtLeast(0f)
        if (accentRingWidthPx != w || accentRingColor != color) {
            accentRingWidthPx = w
            accentRingColor = color
            accentRingPaint.strokeWidth = w
            accentRingPaint.color = color
            invalidateSelf()
        }
    }

    private fun rebuildGeometry(l: Float, t: Float, r: Float, b: Float) {
        cachedL = l
        cachedT = t
        cachedR = r
        cachedB = b
        val w = (r - l).coerceAtLeast(1f)
        val h = (b - t).coerceAtLeast(1f)
        val minDim = min(w, h)

        if (isCircle) {
            path.reset()
            path.addOval(l, t, r, b, Path.Direction.CW)
        } else {
            val effR = radiusPx.coerceIn(0f, minDim * 0.5f)
            buildSquirclePath(path, l, t, r, b, effR, 0.6f)
        }

        // Subtle sculpted top sheen for opaque active tiles (dimensional glass feel)
        activeSheenPaint.shader = LinearGradient(
            l, t, l, b,
            intArrayOf(
                Color.argb(if (isDark) 26 else 36, 255, 255, 255),
                Color.TRANSPARENT,
                Color.argb(if (isDark) 18 else 14, 0, 0, 0)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        when (opticalMode) {
            MODE_MIRROR_95 -> {
                val topA = if (isDark) 44 else 94
                val midA = if (isDark) 8 else 18
                val botA = if (isDark) 22 else 40
                sheenPaint.shader = LinearGradient(
                    l, t, r * 0.85f + l * 0.15f, b,
                    intArrayOf(
                        Color.argb(topA, 255, 255, 255),
                        Color.argb(midA, 255, 255, 255),
                        Color.argb(botA, 255, 255, 255)
                    ),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP
                )
                rimPaint.strokeWidth = (if (isDark) 1.05f else 1.25f) * density
                rimPaint.shader = LinearGradient(
                    l, t, r, b,
                    intArrayOf(
                        Color.argb(if (isDark) 136 else 248, 255, 255, 255),
                        Color.argb(if (isDark) 22 else 122, 255, 255, 255),
                        Color.argb(if (isDark) 64 else 204, 255, 255, 255)
                    ),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            MODE_BORDERLESS_90 -> {
                val topA = if (isDark) 18 else 52
                sheenPaint.shader = LinearGradient(
                    l, t, l, b,
                    intArrayOf(
                        Color.argb(topA, 255, 255, 255),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.56f),
                    Shader.TileMode.CLAMP
                )
                rimPaint.shader = null
                rimPaint.strokeWidth = 0.65f * density
                rimPaint.color = if (isDark) Color.TRANSPARENT else Color.argb(20, 22, 34, 52)
            }
            else -> {
                sheenPaint.shader = null
                rimPaint.shader = null
                rimPaint.strokeWidth = 0.75f * density
                rimPaint.color = if (isDark) Color.TRANSPARENT else Color.argb(26, 20, 30, 46)
            }
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return

        val rimInset = when (opticalMode) {
            MODE_MIRROR_95 -> (if (isDark) 0.55f else 0.65f) * density
            MODE_BORDERLESS_90 -> if (isDark) 0f else 0.35f * density
            else -> if (isDark) 0f else 0.4f * density
        }
        val l = b.left + rimInset
        val t = b.top + rimInset
        val r = b.right - rimInset
        val bot = b.bottom - rimInset
        if (r <= l || bot <= t) return

        if (l != cachedL || t != cachedT || r != cachedR || bot != cachedB) {
            rebuildGeometry(l, t, r, bot)
        }

        canvas.drawPath(path, fillPaint)

        val fillAlpha = Color.alpha(fillColor)
        if (fillAlpha < 236) {
            if (sheenPaint.shader != null) canvas.drawPath(path, sheenPaint)
        } else if (activeSheenPaint.shader != null) {
            canvas.drawPath(path, activeSheenPaint)
        }

        when (opticalMode) {
            MODE_MIRROR_95 -> {
                if (fillAlpha < 242) {
                    depthHaloPaint.strokeWidth = (if (isDark) 1.6f else 1.85f) * density
                    depthHaloPaint.color = if (isDark) Color.argb(30, 0, 0, 0) else Color.argb(26, 20, 32, 50)
                    canvas.drawPath(path, depthHaloPaint)
                    canvas.drawPath(path, rimPaint)
                }
            }
            MODE_BORDERLESS_90 -> {
                if (!isDark && fillAlpha < 244) {
                    canvas.drawPath(path, rimPaint)
                }
            }
            MODE_CLASSIC -> {
                if (!isDark && fillAlpha < 248) {
                    canvas.drawPath(path, rimPaint)
                }
            }
        }

        if (accentRingWidthPx > 0.1f && Color.alpha(accentRingColor) > 0) {
            val ins = accentRingWidthPx * 0.5f
            val rl = b.left + ins
            val rt = b.top + ins
            val rr = b.right - ins
            val rb = b.bottom - ins
            if (rr > rl && rb > rt) {
                if (isCircle) {
                    ringPath.reset()
                    ringPath.addOval(rl, rt, rr, rb, Path.Direction.CW)
                } else {
                    val effR = (radiusPx - ins).coerceIn(0f, min(rr - rl, rb - rt) * 0.5f)
                    buildSquirclePath(ringPath, rl, rt, rr, rb, effR, 0.6f)
                }
                canvas.drawPath(ringPath, accentRingPaint)
            }
        }
    }

    override fun getOutline(outline: Outline) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        if (isCircle) {
            outline.setOval(b)
        } else {
            val r = radiusPx.coerceIn(0f, min(b.width(), b.height()) * 0.5f)
            outline.setRoundRect(b, r)
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
