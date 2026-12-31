package com.qsstudio.app.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

class IosLiquidGlassDrawable(
    private var fillColor: Int = Color.argb(36, 255, 255, 255),
    private var radiusPx: Float = 96f,
    private var strokeWidthPx: Float = 2.5f,
    private var showRim: Boolean = true
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
    }
    private val rect = RectF()
    private var lastW = -1f
    private var lastH = -1f

    fun update(fill: Int, radius: Float, strokePx: Float = strokeWidthPx, rim: Boolean = true) {
        fillColor = fill
        radiusPx = radius
        strokeWidthPx = strokePx
        showRim = rim
        fillPaint.color = fillColor
        rimPaint.strokeWidth = strokeWidthPx
        lastW = -1f
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val inset = if (showRim) strokeWidthPx * 0.5f else 0f
        rect.set(
            b.left + inset,
            b.top + inset,
            b.right - inset,
            b.bottom - inset
        )
        val r = radiusPx.coerceAtMost(minOf(rect.width(), rect.height()) * 0.5f)
        canvas.drawRoundRect(rect, r, r, fillPaint)

        if (showRim && strokeWidthPx > 0f) {
            if (rect.width() != lastW || rect.height() != lastH) {
                lastW = rect.width()
                lastH = rect.height()
                rimPaint.shader = LinearGradient(
                    rect.left,
                    rect.top,
                    rect.right,
                    rect.bottom,
                    intArrayOf(
                        Color.argb(97, 255, 255, 255),
                        Color.argb(15, 255, 255, 255),
                        Color.argb(46, 255, 255, 255)
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(rect, r, r, rimPaint)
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
