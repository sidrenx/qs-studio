package com.axionqs.bento.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.axionqs.bento.config.QsConfig

/**
 * Live scaled preview of the Bento QS panel inside MainActivity so users can tune
 * size, length, height, border radius, gaps, and slider width with instant visual feedback.
 */
class BentoPreviewView(context: Context) : View(context) {

    var config: QsConfig = QsConfig()
        set(value) {
            field = value
            invalidate()
        }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = false }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clipPath = Path()

    private val icons = mutableMapOf<BentoIcon, BentoIconDrawable>()
    private fun icon(i: BentoIcon): BentoIconDrawable =
        icons.getOrPut(i) { BentoIconDrawable(i, density = context.resources.displayMetrics.density) }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Reference width = 432dp (cancunf @ 400dpi) scaled cleanly into preview width
        val s = w / 432f
        val cfg = config

        val panelBase = QsConfig.parseColorSafe(cfg.panelTintColor, Color.parseColor("#0E1B20"))
        val accent = if (cfg.useMonetAccent) {
            runCatching { context.getColor(android.R.color.system_accent1_200) }
                .getOrDefault(QsConfig.parseColorSafe(cfg.accentColor, Color.parseColor("#B7DEFA")))
        } else {
            QsConfig.parseColorSafe(cfg.accentColor, Color.parseColor("#B7DEFA"))
        }
        val activeIcon = QsConfig.parseColorSafe(cfg.activeIconColor, Color.parseColor("#0E1A22"))
        val surfaceBase = QsConfig.parseColorSafe(cfg.inactiveSurfaceColor, Color.parseColor("#1B2429"))
        val trackBase = QsConfig.parseColorSafe(cfg.sliderTrackColor, Color.parseColor("#151D22"))
        val primaryText = QsConfig.parseColorSafe(cfg.primaryTextColor, Color.parseColor("#F2F7FA"))
        val secondaryText = QsConfig.parseColorSafe(cfg.secondaryTextColor, Color.parseColor("#A9BBC4"))

        // Rounded phone preview background
        rect.set(0f, 0f, w, h)
        bgPaint.color = QsConfig.applyAlpha(panelBase, cfg.panelTintAlpha.coerceAtLeast(210))
        canvas.drawRoundRect(rect, 22f * s, 22f * s, bgPaint)

        val padH = cfg.outerPaddingH * s
        var y = 18f * s
        val gapH = cfg.gapH * s
        val gapV = cfg.gapV * s
        val cols = cfg.columns.coerceIn(3, 5)
        val usableW = (w - padH * 2f).coerceAtLeast(60f)
        val cellW = (usableW - gapH * (cols - 1)) / cols
        val twoColW = cellW * 2f + gapH

        cardPaint.color = QsConfig.applyAlpha(surfaceBase, cfg.tileBgAlpha)
        accentPaint.color = accent
        textPaint.color = primaryText
        subTextPaint.color = secondaryText

        // Header
        if (cfg.showHeader) {
            if (cfg.showHeaderDate) {
                textPaint.textSize = cfg.headerDateSize * s
                canvas.drawText("Tue, Dec 29", padH, y + 18f * s, textPaint)
            }

            val bs = cfg.headerBtnSize * s
            val br = (cfg.headerBtnRadius * s).coerceAtMost(bs / 2f)
            val headerIcons = listOf(BentoIcon.MORE, BentoIcon.SETTINGS, BentoIcon.EDIT)
            var bx = w - padH - bs
            headerIcons.forEach { bi ->
                rect.set(bx, y, bx + bs, y + bs)
                canvas.drawRoundRect(rect, br, br, cardPaint)
                drawIcon(canvas, bi, bx + bs / 2f, y + bs / 2f, bs * 0.45f, primaryText)
                bx -= (bs + 8f * s)
            }
            y += bs + cfg.headerBottomGap * s
        }

        // Top row: 2x2 Media Card + 2x1 Pills
        val pillH = cfg.pillHeight * s
        val mediaH = cfg.mediaHeight * s
        val topBlockH = maxOf(if (cfg.showMediaCard) mediaH else 0f, pillH * 2f + gapV)

        if (cfg.showMediaCard) {
            rect.set(padH, y, padH + twoColW, y + mediaH)
            cardPaint.color = QsConfig.applyAlpha(surfaceBase, cfg.mediaBgAlpha)
            val mr = (cfg.mediaRadius * s).coerceAtMost(minOf(twoColW, mediaH) / 2f)
            canvas.drawRoundRect(rect, mr, mr, cardPaint)

            val mp = cfg.mediaPadding * s
            val badge = 38f * s
            rect.set(padH + mp, y + mp, padH + mp + badge, y + mp + badge)
            cardPaint.color = Color.argb(65, 255, 255, 255)
            canvas.drawRoundRect(rect, 10f * s, 10f * s, cardPaint)
            drawIcon(canvas, BentoIcon.MUSIC, rect.centerX(), rect.centerY(), 18f * s, primaryText)
            drawIcon(canvas, BentoIcon.PHONE_DEVICE, padH + twoColW - mp - 12f * s, y + mp + 14f * s, 18f * s, primaryText)

            textPaint.textSize = 13.5f * s
            canvas.drawText("No media playing", padH + mp, y + mediaH - mp - 30f * s, textPaint)
            val cy = y + mediaH - mp - 10f * s
            drawIcon(canvas, BentoIcon.PREV, padH + twoColW * 0.25f, cy, 16f * s, primaryText)
            drawIcon(canvas, BentoIcon.PLAY, padH + twoColW * 0.50f, cy, 18f * s, primaryText)
            drawIcon(canvas, BentoIcon.NEXT, padH + twoColW * 0.75f, cy, 16f * s, primaryText)
        }

        val pillX = if (cfg.showMediaCard) padH + twoColW + gapH else padH
        val pillW = if (cfg.showMediaCard) usableW - twoColW - gapH else usableW
        val pillData = listOf(
            Triple(BentoIcon.WIFI, "Ashik", "8.16 GB used"),
            Triple(BentoIcon.BLUETOOTH, "Bluetooth", "On")
        )
        pillData.forEachIndexed { idx, (bi, title, sub) ->
            val py = y + idx * (pillH + gapV)
            rect.set(pillX, py, pillX + pillW, py + pillH)
            cardPaint.color = QsConfig.applyAlpha(surfaceBase, cfg.tileBgAlpha)
            val pr = (cfg.pillRadius * s).coerceAtMost(minOf(pillW, pillH) / 2f)
            canvas.drawRoundRect(rect, pr, pr, cardPaint)

            val bs = (cfg.pillBadgeSize * s).coerceAtMost(pillH - 10f * s)
            val bStart = pillX + ((pillH - bs) / 2f).coerceAtLeast(8f * s)
            canvas.drawCircle(bStart + bs / 2f, py + pillH / 2f, bs / 2f, accentPaint)
            drawIcon(canvas, bi, bStart + bs / 2f, py + pillH / 2f, (cfg.pillIconSize * s).coerceAtMost(bs * 0.6f), activeIcon)

            val tx = bStart + bs + 10f * s
            textPaint.textSize = cfg.pillTitleSize * s
            val showSub = cfg.pillShowSubtitle && sub.isNotBlank() && idx == 0
            canvas.drawText(title, tx, py + pillH / 2f + if (showSub) -2f * s else 5f * s, textPaint)
            if (showSub) {
                subTextPaint.textSize = cfg.pillSubtitleSize * s
                canvas.drawText(sub, tx, py + pillH / 2f + 14f * s, subTextPaint)
            }
        }

        y += topBlockH + gapV

        // Middle row: 2x2 small icon tiles + 2 vertical capsule sliders
        val tileW = cellW * (cfg.tileWidthPercent / 100f)
        val tileH = if (cfg.tileSquareLock) tileW else cfg.tileHeight * s
        val tileR = (cfg.tileRadius * s).coerceAtMost(minOf(tileW, tileH) / 2f)
        val tileIcon = (cfg.tileIconSize * s).coerceAtMost(minOf(tileW, tileH) * 0.6f)

        val sliderH = if (cfg.tileSquareLock && cfg.sliderHeight == 175) tileH * 2f + gapV else cfg.sliderHeight * s
        val sliderW = cellW * (cfg.sliderWidthPercent / 100f)
        val sliderR = (cfg.sliderRadius * s).coerceAtMost(minOf(sliderW, sliderH) / 2f)

        if (cfg.showVerticalSliders) {
            val midIcons = listOf(BentoIcon.CELL, BentoIcon.FLASHLIGHT, BentoIcon.QR, BentoIcon.HOTSPOT)
            for (r in 0 until 2) {
                for (c in 0 until 2) {
                    val cx = padH + c * (cellW + gapH) + cellW / 2f
                    val cy = y + r * (tileH + gapV) + tileH / 2f
                    rect.set(cx - tileW / 2f, cy - tileH / 2f, cx + tileW / 2f, cy + tileH / 2f)
                    cardPaint.color = QsConfig.applyAlpha(surfaceBase, cfg.tileBgAlpha)
                    canvas.drawRoundRect(rect, tileR, tileR, cardPaint)
                    drawIcon(canvas, midIcons[r * 2 + c], cx, cy, tileIcon, primaryText)
                }
            }

            val slidersStart = padH + twoColW + gapH
            val sliderColW = (usableW - twoColW - gapH * 2f) / 2f
            val sliderData = listOf(
                Triple(BentoIcon.VOLUME, 0.42f, 0),
                Triple(BentoIcon.BRIGHTNESS, 0.56f, 1)
            )
            sliderData.forEach { (bi, prog, idx) ->
                val cx = slidersStart + idx * (sliderColW + gapH) + sliderColW / 2f
                rect.set(cx - sliderW / 2f, y, cx + sliderW / 2f, y + sliderH)
                clipPath.reset()
                clipPath.addRoundRect(rect, sliderR, sliderR, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                cardPaint.color = QsConfig.applyAlpha(trackBase, cfg.sliderTrackAlpha)
                canvas.drawRect(rect, cardPaint)
                canvas.drawRect(rect.left, rect.top + sliderH * (1f - prog), rect.right, rect.bottom, accentPaint)
                val icy = rect.bottom - (sliderW / 2f).coerceAtMost(sliderH * 0.3f)
                drawIcon(canvas, bi, cx, icy, cfg.sliderIconSize * s, activeIcon)
                canvas.restore()
            }
            y += maxOf(tileH * 2f + gapV, sliderH) + gapV
        }

        // Bottom sample icon tile rows (2 rows in preview)
        val bottomIcons = listOf(
            BentoIcon.ROTATION to false,
            BentoIcon.DARK_MODE to true,
            BentoIcon.AIRPLANE to false,
            BentoIcon.DOLBY to true,
            BentoIcon.SOUND to false,
            BentoIcon.CAST to false,
            BentoIcon.LOCATION to true,
            BentoIcon.SCREEN_RECORD to false
        )
        for (r in 0 until 2) {
            if (y + tileH > h - 8f * s) break
            for (c in 0 until cols) {
                val (bi, active) = bottomIcons[(r * cols + c) % bottomIcons.size]
                val cx = padH + c * (cellW + gapH) + cellW / 2f
                val cy = y + tileH / 2f
                rect.set(cx - tileW / 2f, cy - tileH / 2f, cx + tileW / 2f, cy + tileH / 2f)
                canvas.drawRoundRect(rect, tileR, tileR, if (active) accentPaint else cardPaint.apply {
                    color = QsConfig.applyAlpha(surfaceBase, cfg.tileBgAlpha)
                })
                drawIcon(canvas, bi, cx, cy, tileIcon, if (active) activeIcon else primaryText)
            }
            y += tileH + gapV
        }
    }

    private fun drawIcon(canvas: Canvas, bi: BentoIcon, cx: Float, cy: Float, size: Float, color: Int) {
        val d = icon(bi)
        d.iconTint = color
        val half = (size / 2f).toInt()
        d.setBounds(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
        d.draw(canvas)
    }
}
