package com.qsstudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.roundToInt

class IosPageIndicatorRail(context: Context) : View(context) {

    enum class PageGlyph(val symbol: String) {
        FAVORITES("♥"),
        MEDIA("♪"),
        HOME("⌂"),
        CONNECTIVITY("((•))")
    }

    var pageCount: Int = 4
        set(value) {
            field = value.coerceIn(1, PageGlyph.entries.size)
            requestLayout()
            invalidate()
        }

    var activePage: Int = 0
        set(value) {
            field = value.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            invalidate()
        }

    var onSelectPage: ((Int) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(89, 255, 255, 255)
        style = Paint.Style.FILL
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        textSize = dp(10f)
    }

    init {
        setOnClickListener {
            val next = (activePage + 1) % pageCount
            activePage = next
            onSelectPage?.invoke(next)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = dp(20f).roundToInt()
        val h = (dp(pageCount * 18f + 12f)).roundToInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f
        val step = dp(18f)
        val startY = (height - (pageCount - 1) * step) * 0.5f
        for (i in 0 until pageCount) {
            val y = startY + i * step
            if (i == activePage) {
                val glyph = PageGlyph.entries.getOrElse(i) { PageGlyph.FAVORITES }.symbol
                canvas.drawText(glyph, cx, y + glyphPaint.textSize * 0.35f, glyphPaint)
            } else {
                canvas.drawCircle(cx, y, dp(2.5f), dotPaint)
            }
        }
    }
}
