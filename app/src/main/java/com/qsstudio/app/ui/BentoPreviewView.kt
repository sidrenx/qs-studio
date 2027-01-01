package com.qsstudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import com.qsstudio.app.config.BentoGridPacker
import com.qsstudio.app.config.BentoItem
import com.qsstudio.app.config.QsConfig
import kotlin.math.roundToInt

/**
 * Full WYSIWYG live preview of the Bento QS panel inside MainActivity.
 * Driven directly by BentoGridPacker and the user's real qsLayoutJson / qqsLayoutJson
 * so EVERY tile, row, slider, media bar, and custom size is shown without clipping.
 */
class BentoPreviewView(context: Context) : View(context) {

    var config: QsConfig = QsConfig()
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    var systemSpecs: List<String> = emptyList()
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    var previewQqs: Boolean = false
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    var previewLandscape: Boolean = false
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val waveTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val subTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clipPath = Path()
    private val wavePath = Path()

    private val icons = mutableMapOf<BentoIcon, BentoIconDrawable>()
    private fun icon(i: BentoIcon): BentoIconDrawable =
        icons.getOrPut(i) { BentoIconDrawable(i, density = context.resources.displayMetrics.density) }

    private fun resolveActiveItems(): List<BentoItem> {
        val cols = config.effectiveColumns(previewLandscape)
        return if (previewQqs) {
            val base = config.resolvedQqsLayout()
            if (!config.qqsShowIconRow) base
            else {
                val usedKeys = base.map { BentoItem.canonicalKey(it.id) }.toMutableSet()
                val source = if (systemSpecs.isNotEmpty()) systemSpecs else config.tileOrder.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val extras = source.filter { usedKeys.add(BentoItem.canonicalKey(it)) }.take(cols).map { BentoItem(it, 1, 1) }
                if (extras.isNotEmpty()) base + extras else base
            }
        } else {
            val isCustom = config.qsLayoutJson.isNotBlank()
            val raw = config.resolvedFullLayout(systemSpecs).filter { item ->
                when {
                    item.isMedia -> config.showMediaCard
                    item.isSlider -> config.showVerticalSliders
                    else -> true
                }
            }
            if (!isCustom) {
                val widgets = raw.filter { it.isWidget }
                val tiles = raw.filter { !it.isWidget }
                val maxExtra = (config.maxIconTileRows * cols + 4).coerceAtLeast(cols)
                widgets + tiles.take(maxExtra)
            } else raw
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(100)
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val desiredH = computeDesiredHeightPx(w)
        val finalH = when (heightMode) {
            MeasureSpec.EXACTLY -> MeasureSpec.getSize(heightMeasureSpec)
            MeasureSpec.AT_MOST -> desiredH.coerceAtMost(MeasureSpec.getSize(heightMeasureSpec))
            else -> desiredH
        }
        setMeasuredDimension(w, finalH)
    }

    private fun computeRowHeights(packed: com.qsstudio.app.config.PackedBentoGrid, rowUnitH: Float, gapV: Float, s: Float): FloatArray {
        val isSplitLand = previewLandscape && config.landscapeSplitShade
        val pillH = (if (previewLandscape) config.pillHeight.coerceAtMost(if (isSplitLand) 68 else 62) else config.pillHeight) * s
        val qqsExtraH = (if (previewLandscape) config.qqsTileHeight.coerceAtMost(if (isSplitLand) 56 else 54) else config.qqsTileHeight) * s
        val mediaHalfH = (((if (previewLandscape) config.mediaHeight.coerceAtMost(if (isSplitLand) 148 else 136) else config.mediaHeight) * s - gapV) / 2f).coerceAtLeast(52f * s)
        val sliderHalfH = (((if (previewLandscape) config.sliderHeight.coerceAtMost(if (isSplitLand) 148 else 136) else config.sliderHeight) * s - gapV) / 2f).coerceAtLeast(52f * s)
        return FloatArray(packed.totalRows) { r ->
            if (previewQqs) {
                val onlySingle = packed.placements.any { !it.item.isWidget && it.colSpan == 1 && it.rowSpan == 1 && it.row == r } &&
                    packed.placements.none { (it.item.isWidget || it.colSpan >= 2 || it.rowSpan >= 2) && it.row <= r && r < it.row + it.rowSpan }
                if (onlySingle && config.qqsShowIconRow) qqsExtraH else pillH
            } else {
                val overlapping = packed.placements.filter { it.row <= r && r < it.row + it.rowSpan }
                val hasCircle = overlapping.any { !it.item.isWidget && it.colSpan == 1 && it.rowSpan == 1 }
                val hasPill = overlapping.any { (!it.item.isWidget || it.item.isRinger) && it.colSpan >= 2 && it.rowSpan == 1 }
                val hasMedia2x2 = overlapping.any { it.item.isMedia && it.rowSpan >= 2 }
                val hasSlider1x2 = overlapping.any { it.item.isSlider && it.rowSpan >= 2 }
                when {
                    hasPill && !hasCircle -> pillH
                    hasMedia2x2 && !hasCircle && !hasPill -> mediaHalfH
                    hasSlider1x2 && !hasCircle && !hasPill && !hasMedia2x2 -> sliderHalfH
                    else -> rowUnitH
                }
            }
        }
    }

    private fun refWidthDp(): Float = if (previewLandscape) 860f else 432f

    private fun computeDesiredHeightPx(wPx: Int): Int {
        if (config.isOneUiStyle) return computeOneUiDesiredHeightPx(wPx)
        if (config.isIosStyle && !previewQqs) return computeIosDesiredHeightPx(wPx)
        val s = wPx / refWidthDp()
        val cfg = config
        val isSplitLand = previewLandscape && cfg.landscapeSplitShade
        val qsAreaW = if (isSplitLand) wPx * 0.50f else wPx.toFloat()
        val padH = (if (previewLandscape) cfg.outerPaddingH.coerceAtMost(16) else cfg.outerPaddingH) * s
        val padR = if (isSplitLand) 10f * s else padH
        val gapH = (if (previewLandscape) cfg.gapH.coerceAtMost(12) else cfg.gapH) * s
        val gapV = (if (previewLandscape) cfg.gapV.coerceAtMost(12) else cfg.gapV) * s
        val cols = cfg.effectiveColumns(previewLandscape)
        val usableW = (qsAreaW - padH - padR).coerceAtLeast(60f)
        val cellW = (usableW - gapH * (cols - 1)) / cols
        val rawTileW = (if (previewLandscape) cellW.coerceAtMost((if (isSplitLand) 88f else 74f) * s) else cellW) * (cfg.tileWidthPercent / 100f)
        val rowUnitH = if (previewQqs) {
            (if (previewLandscape) cfg.pillHeight.coerceAtMost(if (isSplitLand) 64 else 58) else cfg.pillHeight) * s
        } else if (cfg.tileSquareLock) {
            if (previewLandscape) rawTileW.coerceAtMost((if (isSplitLand) 74f else 64f) * s) else rawTileW
        } else {
            (if (previewLandscape) cfg.tileHeight.coerceAtMost(if (isSplitLand) 74 else 64) else cfg.tileHeight) * s
        }

        var y = 16f * s
        if (!previewQqs && cfg.showHeader) {
            y += (if (previewLandscape) cfg.headerBtnSize.coerceAtMost(34) else cfg.headerBtnSize) * s + cfg.headerBottomGap * s
        }

        val usePaged = !previewQqs && !previewLandscape && cfg.qsHorizontalPaging
        val pagedList = if (usePaged) BentoGridPacker.packPaged(resolveActiveItems(), cols, cfg.qsRowsPerPage.coerceIn(3, 7)) else emptyList()
        val packed = if (usePaged) pagedList.first() else BentoGridPacker.pack(resolveActiveItems(), cols)
        if (packed.totalRows > 0) {
            val rowHeights = computeRowHeights(packed, rowUnitH, gapV, s)
            y += rowHeights.sum() + (packed.totalRows - 1) * gapV
        } else {
            y += 60f * s
        }
        if (usePaged && pagedList.size > 1) {
            y += 18f * s
        }
        y += cfg.outerPaddingBottom.coerceAtLeast(16) * s
        return y.roundToInt().coerceAtLeast((120f * s).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val s = w / refWidthDp()
        val cfg = config
        val pal = cfg.resolvePalette(context)

        val panelBase = pal.panelBase
        val accent = pal.accent
        val activeIcon = pal.activeIcon
        val inactiveSurface = pal.inactiveSurface
        val mediaSurface = pal.mediaSurface
        val trackColor = pal.sliderTrack
        val primaryText = pal.primaryText
        val secondaryText = pal.secondaryText
        strokePaint.color = pal.glassStroke
        strokePaint.strokeWidth = (1f * s).coerceAtLeast(1f)

        // Rounded phone preview with soft blurred-wallpaper mock backdrop behind translucent panel
        rect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(rect, 22f * s, 22f * s, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        bgPaint.shader = android.graphics.LinearGradient(
            0f, 0f, w, h,
            if (pal.isDark) intArrayOf(
                Color.parseColor("#183247"),
                Color.parseColor("#35284A"),
                Color.parseColor("#1B3B48"),
                Color.parseColor("#0F1E28")
            ) else intArrayOf(
                Color.parseColor("#C7DFF5"),
                Color.parseColor("#E8D6F5"),
                Color.parseColor("#C6E6EA"),
                Color.parseColor("#DDE8F3")
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, bgPaint)
        bgPaint.shader = null
        val effPanelAlpha = pal.panelAlpha
        if (effPanelAlpha > 0) {
            if (cfg.panelTranslucentMode) {
                val topA = (effPanelAlpha * 0.42f).roundToInt().coerceIn(0, 255)
                bgPaint.shader = android.graphics.LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(QsConfig.applyAlpha(panelBase, topA), QsConfig.applyAlpha(panelBase, effPanelAlpha)),
                    floatArrayOf(0f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawRect(rect, bgPaint)
                bgPaint.shader = null
            } else {
                bgPaint.color = QsConfig.applyAlpha(panelBase, effPanelAlpha)
                canvas.drawRect(rect, bgPaint)
            }
        }
        canvas.restore()

        if (cfg.isOneUiStyle) {
            drawOneUiPreview(canvas, w, h, s, pal)
            return
        }
        if (cfg.isIosStyle && !previewQqs) {
            drawIosPreview(canvas, w, h, s, pal)
            return
        }

        val isSplitLand = previewLandscape && cfg.landscapeSplitShade
        val qsAreaW = if (isSplitLand) w * 0.50f else w
        val padH = (if (previewLandscape) cfg.outerPaddingH.coerceAtMost(16) else cfg.outerPaddingH) * s
        val padR = if (isSplitLand) 10f * s else padH
        var y = 16f * s
        val gapH = (if (previewLandscape) cfg.gapH.coerceAtMost(12) else cfg.gapH) * s
        val gapV = (if (previewLandscape) cfg.gapV.coerceAtMost(12) else cfg.gapV) * s
        val cols = cfg.effectiveColumns(previewLandscape)
        val usableW = (qsAreaW - padH - padR).coerceAtLeast(60f)
        val cellW = (usableW - gapH * (cols - 1)) / cols
        val rawTileW = (if (previewLandscape) cellW.coerceAtMost((if (isSplitLand) 88f else 74f) * s) else cellW) * (cfg.tileWidthPercent / 100f)
        val rowUnitH = if (previewQqs) {
            (if (previewLandscape) cfg.pillHeight.coerceAtMost(if (isSplitLand) 64 else 58) else cfg.pillHeight) * s
        } else if (cfg.tileSquareLock) {
            if (previewLandscape) rawTileW.coerceAtMost((if (isSplitLand) 74f else 64f) * s) else rawTileW
        } else {
            (if (previewLandscape) cfg.tileHeight.coerceAtMost(if (isSplitLand) 74 else 64) else cfg.tileHeight) * s
        }
        val tileW = if (previewLandscape && !previewQqs && cfg.tileSquareLock) minOf(rawTileW, rowUnitH) else rawTileW

        // Right half mock notifications when previewing Landscape Split-Shade
        if (isSplitLand) {
            val nL = qsAreaW + 14f * s
            val nR = w - padH
            var ny = 18f * s
            textPaint.color = secondaryText
            textPaint.textSize = 11.5f * s
            canvas.drawText("Notifications", nL, ny + 12f * s, textPaint)
            ny += 24f * s
            val notifs = listOf(
                "Messages" to "New chat message · now",
                "System UI" to "LSPosed module active",
                "Media" to "Ready on right half"
            )
            notifs.forEach { (app, body) ->
                val nh = 54f * s
                if (ny + nh > h - 10f * s) return@forEach
                rect.set(nL, ny, nR, ny + nh)
                cardPaint.color = inactiveSurface
                canvas.drawRoundRect(rect, 16f * s, 16f * s, cardPaint)
                textPaint.color = primaryText
                textPaint.textSize = 12f * s
                canvas.drawText(app, nL + 14f * s, ny + 22f * s, textPaint)
                subTextPaint.color = secondaryText
                subTextPaint.textSize = 10f * s
                canvas.drawText(body, nL + 14f * s, ny + 39f * s, subTextPaint)
                ny += nh + 10f * s
            }
        }

        accentPaint.color = accent
        textPaint.color = primaryText
        subTextPaint.color = secondaryText

        // Header (Full QS only)
        if (!previewQqs && cfg.showHeader) {
            val bs = (if (previewLandscape) cfg.headerBtnSize.coerceAtMost(34) else cfg.headerBtnSize) * s
            if (cfg.showHeaderDate || previewLandscape) {
                textPaint.textSize = (if (previewLandscape) 14 else cfg.headerDateSize) * s
                canvas.drawText("Tue, Dec 29", padH, y + bs * 0.65f, textPaint)
            }
            val br = (cfg.headerBtnRadius * s).coerceAtMost(bs / 2f)
            val headerIcons = listOf(BentoIcon.MORE, BentoIcon.SETTINGS, BentoIcon.EDIT)
            var bx = qsAreaW - padR - bs
            cardPaint.color = inactiveSurface
            headerIcons.forEach { bi ->
                rect.set(bx, y, bx + bs, y + bs)
                canvas.drawRoundRect(rect, br, br, cardPaint)
                drawIcon(canvas, bi, bx + bs / 2f, y + bs / 2f, bs * 0.45f, primaryText, inactiveSurface)
                bx -= (bs + 8f * s)
            }
            y += bs + cfg.headerBottomGap * s
        }

        val usePaged = !previewQqs && !previewLandscape && cfg.qsHorizontalPaging
        val pagedList = if (usePaged) BentoGridPacker.packPaged(resolveActiveItems(), cols, cfg.qsRowsPerPage.coerceIn(3, 7)) else emptyList()
        val packed = if (usePaged) pagedList.first() else BentoGridPacker.pack(resolveActiveItems(), cols)
        val rowHeights = computeRowHeights(packed, rowUnitH, gapV, s)
        val rowTops = FloatArray(packed.totalRows)
        var cy = 0f
        for (r in 0 until packed.totalRows) {
            rowTops[r] = cy
            cy += rowHeights[r] + if (r < packed.totalRows - 1) gapV else 0f
        }

        packed.placements.forEach { p ->
            val boxW = p.colSpan * cellW + (p.colSpan - 1) * gapH
            var boxH = (p.rowSpan - 1) * gapV
            for (rr in p.row until (p.row + p.rowSpan).coerceAtMost(packed.totalRows)) {
                boxH += rowHeights[rr]
            }
            val left = padH + p.col * (cellW + gapH)
            val top = y + if (p.row < packed.totalRows) rowTops[p.row] else 0f
            val item = p.item
            val st = item.style

            when {
                item.isMedia -> drawMediaBlock(
                    canvas, left, top, boxW, boxH, p.colSpan, p.rowSpan,
                    s,
                    if (st?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveBgHex, mediaSurface) else mediaSurface,
                    if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent,
                    primaryText, secondaryText, st
                )

                item.isSlider -> {
                    val isTallSingle = !previewQqs && p.colSpan == 1 && p.rowSpan >= 2
                    val actualW = if (isTallSingle) cellW * (cfg.sliderWidthPercent / 100f) else boxW
                    val offX = (boxW - actualW) / 2f
                    drawSliderBlock(
                        canvas, left + offX, top, actualW, boxH,
                        item.isVolume, p.colSpan, p.rowSpan,
                        s,
                        if (st?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveBgHex, trackColor) else trackColor,
                        if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent,
                        if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, activeIcon) else activeIcon,
                        if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, primaryText) else primaryText
                    )
                }

                item.isRinger -> {
                    val r = ((if (st != null && st.radiusDp >= 0) st.radiusDp else cfg.pillRadius) * s).coerceAtMost(minOf(boxW, boxH) / 2f)
                    rect.set(left, top, left + boxW, top + boxH)
                    cardPaint.color = if (st?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveBgHex, inactiveSurface) else inactiveSurface
                    canvas.drawRoundRect(rect, r, r, cardPaint)
                    val pad = (6f * s).coerceAtMost(minOf(boxW, boxH) * 0.14f)
                    val sw = (boxW - pad * 2f) / 3f
                    val sh = boxH - pad * 2f
                    val thumbL = left + pad + sw * 2f
                    rect.set(thumbL, top + pad, thumbL + sw, top + pad + sh)
                    accentPaint.color = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent
                    canvas.drawRoundRect(rect, (r - pad * 0.6f).coerceAtMost(minOf(sw, sh) / 2f), (r - pad * 0.6f).coerceAtMost(minOf(sw, sh) / 2f), accentPaint)
                    accentPaint.color = accent
                    val icons3 = arrayOf(BentoIcon.SILENT, BentoIcon.VIBRATE, BentoIcon.SOUND)
                    val isz = (minOf(sw, sh) * 0.48f).coerceAtLeast(12f * s)
                    val aIc = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, activeIcon) else activeIcon
                    val iIc = if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, primaryText) else primaryText
                    for (i in 0..2) {
                        val icx = left + pad + sw * i + sw / 2f
                        drawIcon(canvas, icons3[i], icx, top + boxH / 2f, isz, if (i == 2) aIc else iIc)
                    }
                }

                item.isAutoBrightness || item.isVolumeMute -> {
                    val isSingle = p.colSpan == 1 && p.rowSpan == 1
                    val actualW = if (isSingle && !previewQqs) tileW else boxW
                    val actualH = if (isSingle && !previewQqs && cfg.tileSquareLock) tileW else boxH
                    val offX = (boxW - actualW) / 2f
                    val offY = (boxH - actualH) / 2f
                    val r = ((if (st != null && st.radiusDp >= 0) st.radiusDp else cfg.tileRadius) * s).coerceAtMost(minOf(actualW, actualH) / 2f)
                    val active = item.isAutoBrightness
                    rect.set(left + offX, top + offY, left + offX + actualW, top + offY + actualH)
                    cardPaint.color = if (active) accent else inactiveSurface
                    canvas.drawRoundRect(rect, r, r, cardPaint)
                    val iconSz = ((if (st != null && st.iconSizeDp > 0) st.iconSizeDp else cfg.tileIconSize) * s).coerceAtMost(minOf(actualW, actualH) * 0.52f)
                    drawIcon(
                        canvas,
                        if (item.isAutoBrightness) BentoIcon.AUTO_BRIGHTNESS else BentoIcon.VOLUME_MUTE,
                        left + offX + actualW / 2f, top + offY + actualH / 2f,
                        iconSz, if (active) activeIcon else primaryText
                    )
                }

                else -> {
                    val isSingle = p.colSpan == 1 && p.rowSpan == 1
                    val actualW = if (isSingle && !previewQqs) tileW else boxW
                    val actualH = if (isSingle && !previewQqs && cfg.tileSquareLock) tileW else boxH
                    val offX = (boxW - actualW) / 2f
                    val offY = (boxH - actualH) / 2f
                    val active = isMockActive(item.id)
                    drawTileBlock(
                        canvas, item.id, left + offX, top + offY, actualW, actualH,
                        p.colSpan, p.rowSpan, active, s,
                        inactiveSurface, accent, activeIcon, primaryText, secondaryText, st
                    )
                }
            }
        }

        // Mock horizontal page indicator pills when portrait paging has multiple pages
        if (usePaged && pagedList.size > 1) {
            val dotCount = pagedList.size
            val dotH = 5.5f * s
            val actW = 16f * s
            val inactW = 5.5f * s
            val dotGap = 5.5f * s
            val totalW = actW + (dotCount - 1) * (inactW + dotGap)
            var dx = (qsAreaW - totalW) / 2f
            val dy = y + cy + 10f * s
            for (i in 0 until dotCount) {
                val dw = if (i == 0) actW else inactW
                cardPaint.color = if (i == 0) accent else Color.argb(95, Color.red(primaryText), Color.green(primaryText), Color.blue(primaryText))
                rect.set(dx, dy, dx + dw, dy + dotH)
                canvas.drawRoundRect(rect, 999f, 999f, cardPaint)
                dx += dw + dotGap
            }
        }
    }

    private fun drawMediaBlock(
        canvas: Canvas,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        cs: Int,
        rs: Int,
        s: Float,
        mediaSurface: Int,
        accent: Int,
        primaryText: Int,
        secondaryText: Int,
        styleOverride: com.qsstudio.app.config.TileStyle? = null
    ) {
        val cfg = config
        val r = (if (styleOverride != null && styleOverride.radiusDp >= 0) styleOverride.radiusDp * s
            else if (cs == 1 && rs == 1) cfg.tileRadius * s else cfg.mediaRadius * s)
            .coerceAtMost(minOf(w, h) / 2f)
        rect.set(left, top, left + w, top + h)
        cardPaint.color = mediaSurface
        canvas.drawRoundRect(rect, r, r, cardPaint)
        if (styleOverride != null && styleOverride.borderWidthDp > 0) {
            strokePaint.color = if (styleOverride.borderHex.isNotEmpty()) {
                QsConfig.parseColorSafe(styleOverride.borderHex, Color.argb(120, 255, 255, 255))
            } else Color.argb(120, 255, 255, 255)
            strokePaint.strokeWidth = (styleOverride.borderWidthDp * s).coerceAtLeast(1f)
            canvas.drawRoundRect(rect, r, r, strokePaint)
        }

        if (cs >= 2 && rs >= 2) {
            val style = cfg.mediaStyle
            val mp = cfg.mediaPadding.coerceIn(8, 22) * s
            val mockArtTop = Color.parseColor("#6E3A5E")
            val mockArtBot = Color.parseColor("#2A4B63")
            val activeIcon = QsConfig.parseColorSafe(cfg.activeIconColor, Color.parseColor("#0E1A22"))

            clipPath.reset()
            clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)

            val artGrad = android.graphics.LinearGradient(
                left, top, left + w, top + h,
                intArrayOf(Color.parseColor("#9C4D6F"), Color.parseColor("#4D5B8C"), Color.parseColor("#1D3342")),
                floatArrayOf(0f, 0.55f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )

            // 0) PIXEL SQUIGGLY: Exact custom design preview
            if (style == 0) {
                cardPaint.shader = artGrad
                canvas.drawRect(rect, cardPaint)
                cardPaint.shader = null

                val dimA = ((cfg.mediaArtDim / 100f) * 230f).toInt().coerceIn(0, 235)
                val edgeA = (dimA * 0.9f + 95).toInt().coerceAtMost(210)
                // Soft top scrim
                cardPaint.shader = android.graphics.LinearGradient(
                    0f, top, 0f, top + h * 0.42f,
                    intArrayOf(Color.argb(edgeA, 0, 0, 0), Color.TRANSPARENT),
                    floatArrayOf(0f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawRect(left, top, left + w, top + h * 0.44f, cardPaint)
                // Soft bottom scrim
                cardPaint.shader = android.graphics.LinearGradient(
                    0f, top + h * 0.62f, 0f, top + h,
                    intArrayOf(Color.TRANSPARENT, Color.argb((edgeA * 1.05f).toInt().coerceAtMost(220), 0, 0, 0)),
                    floatArrayOf(0f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawRect(left, top + h * 0.60f, left + w, top + h, cardPaint)
                cardPaint.shader = null

                // Top-left YouTube-style app badge
                rect.set(left + mp, top + mp + 2f * s, left + mp + 19f * s, top + mp + 16f * s)
                badgeBgPaint.color = Color.parseColor("#FF0000")
                canvas.drawRoundRect(rect, 4.5f * s, 4.5f * s, badgeBgPaint)
                drawIcon(canvas, BentoIcon.PLAY, rect.centerX(), rect.centerY(), 8.5f * s, Color.WHITE)

                // Top title + artist next to badge
                val tx = left + mp + 25f * s
                val maxTw = (left + w - tx - 26f * s).coerceAtLeast(16f)
                textPaint.textSize = 11.5f * s
                textPaint.color = Color.WHITE
                canvas.drawText(ellipsize("Midnight Echoes", textPaint, maxTw), tx, top + mp + 12f * s, textPaint)
                subTextPaint.textSize = 9.5f * s
                subTextPaint.color = Color.argb(220, 240, 245, 248)
                canvas.drawText(ellipsize("Saregama Music", subTextPaint, maxTw), tx, top + mp + 23f * s, subTextPaint)

                // Top-right output icon
                drawIcon(canvas, BentoIcon.PHONE_DEVICE, left + w - mp - 9f * s, top + mp + 11f * s, 14f * s, Color.WHITE)

                // Customizable floating Play/Pause pill matching MediaCardView
                val pillW = cfg.mediaPlayBtnWidth.coerceAtLeast(22) * s
                val pillH = cfg.mediaPlayBtnHeight.coerceAtLeast(20) * s
                val baseL = when (cfg.mediaPlayBtnPos) {
                    1, 4 -> left + (w - pillW) / 2f
                    2 -> left + 12f * s
                    5 -> left + w - pillW - 34f * s
                    else -> left + w - pillW - 12f * s
                }
                val baseT = when (cfg.mediaPlayBtnPos) {
                    3, 4 -> top + h - pillH - 38f * s
                    5 -> top + 10f * s
                    else -> top + (h - pillH) / 2f
                }
                val pillL = baseL + cfg.mediaPlayBtnOffsetX * s
                val pillT = baseT + cfg.mediaPlayBtnOffsetY * s
                val pillR = (cfg.mediaPlayBtnRadius * s).coerceAtMost(minOf(pillW, pillH) / 2f)
                rect.set(pillL, pillT, pillL + pillW, pillT + pillH)
                badgeBgPaint.color = Color.parseColor("#C95035")
                canvas.drawRoundRect(rect, pillR, pillR, badgeBgPaint)
                if (cfg.mediaPlayBtnBorderWidth > 0) {
                    val bCol = QsConfig.parseColorSafe(cfg.mediaPlayBtnBorderColor, Color.WHITE)
                    strokePaint.color = QsConfig.applyAlpha(bCol, cfg.mediaPlayBtnBorderAlpha)
                    strokePaint.strokeWidth = (cfg.mediaPlayBtnBorderWidth * s).coerceAtLeast(1f)
                    canvas.drawRoundRect(rect, pillR, pillR, strokePaint)
                }
                drawIcon(canvas, BentoIcon.PAUSE, rect.centerX(), rect.centerY(), (cfg.mediaPlayBtnIconSize * s).coerceAtMost(minOf(pillW, pillH) - 4f * s), Color.WHITE)

                // Bottom row: Prev | Wavy Squiggly Seek Bar | Next
                val by = top + h - mp - 6f * s
                drawIcon(canvas, BentoIcon.PREV, left + mp + 9f * s, by, 13f * s, Color.WHITE)
                drawIcon(canvas, BentoIcon.NEXT, left + w - mp - 9f * s, by, 13f * s, Color.WHITE)

                if (cfg.mediaShowSeekBar) {
                    val barL = left + mp + 24f * s
                    val barR = left + w - mp - 24f * s
                    val fx = barL + (barR - barL) * 0.68f
                    wavePaint.color = accent
                    wavePaint.strokeWidth = 2.4f * s
                    waveTrackPaint.strokeWidth = 2.2f * s
                    canvas.drawLine(fx, by, barR, by, waveTrackPaint)
                    wavePath.reset()
                    var wx = barL
                    wavePath.moveTo(wx, by)
                    while (wx <= fx) {
                        val wy = by + (2.4f * s) * kotlin.math.sin(((wx - barL) / (12f * s)) * 2f * Math.PI.toFloat())
                        wavePath.lineTo(wx, wy)
                        wx += 2f * s
                    }
                    canvas.drawPath(wavePath, wavePaint)
                    canvas.drawCircle(fx, by, 3.8f * s, accentPaint)
                }

                canvas.restore()
                return
            }

            when (style) {
                1 -> {
                    // Showcase: full vibrant artwork + smooth bottom gradient scrim
                    cardPaint.shader = artGrad
                    canvas.drawRect(rect, cardPaint)
                    cardPaint.shader = null
                    val dimA = ((cfg.mediaArtDim / 100f) * 230f).toInt().coerceIn(0, 235)
                    cardPaint.shader = android.graphics.LinearGradient(
                        0f, top, 0f, top + h,
                        intArrayOf(Color.argb((dimA * 0.12f).toInt(), 8, 14, 18), Color.argb((dimA * 0.9f + 60).toInt().coerceAtMost(240), 8, 14, 18)),
                        floatArrayOf(0f, 1f),
                        android.graphics.Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(rect, cardPaint)
                    cardPaint.shader = null
                    badgeBgPaint.color = Color.argb(120, 10, 18, 22)
                    canvas.drawCircle(left + w - mp - 11f * s, top + mp + 11f * s, 12f * s, badgeBgPaint)
                    drawIcon(canvas, BentoIcon.PHONE_DEVICE, left + w - mp - 11f * s, top + mp + 11f * s, 12f * s, primaryText)
                }
                2 -> {
                    // Split Banner: top 48% pure unobstructed art window, bottom solid deck
                    val bh = h * 0.48f
                    cardPaint.shader = artGrad
                    canvas.drawRect(left, top, left + w, top + bh, cardPaint)
                    cardPaint.shader = null
                    badgeBgPaint.color = Color.argb(120, 10, 18, 22)
                    canvas.drawCircle(left + w - mp - 10f * s, top + mp + 10f * s, 11f * s, badgeBgPaint)
                    drawIcon(canvas, BentoIcon.PHONE_DEVICE, left + w - mp - 10f * s, top + mp + 10f * s, 11f * s, primaryText)
                }
                3 -> {
                    // Minimal Glass: soft blurred tint + crisp square thumb top-left
                    cardPaint.color = Color.argb(150, 48, 60, 76)
                    canvas.drawRect(rect, cardPaint)
                    val tb = 44f * s
                    rect.set(left + mp, top + mp, left + mp + tb, top + mp + tb)
                    cardPaint.shader = artGrad
                    canvas.drawRoundRect(rect, 10f * s, 10f * s, cardPaint)
                    cardPaint.shader = null
                    drawIcon(canvas, BentoIcon.MUSIC, rect.centerX(), rect.centerY(), 18f * s, Color.WHITE)
                    drawIcon(canvas, BentoIcon.PHONE_DEVICE, left + w - mp - 10f * s, top + mp + 10f * s, 13f * s, primaryText)
                }
                4 -> {
                    // Vinyl Disc: sleek matte card + circular glossy disc left + text beside
                    val discR = 25f * s
                    val cx = left + mp + discR
                    val cy = top + mp + discR
                    cardPaint.shader = artGrad
                    canvas.drawCircle(cx, cy, discR, cardPaint)
                    cardPaint.shader = null
                    badgeBgPaint.color = Color.parseColor("#E60D161A")
                    canvas.drawCircle(cx, cy, 5.5f * s, badgeBgPaint)
                    drawIcon(canvas, BentoIcon.PHONE_DEVICE, left + w - mp - 10f * s, top + mp + 10f * s, 13f * s, primaryText)
                }
                else -> {
                    // Ambient Glow: dominant tinted card + rounded thumb beside text + pill Play
                    cardPaint.color = Color.argb(230, Color.red(mockArtTop), Color.green(mockArtBot), Color.blue(mockArtBot))
                    canvas.drawRect(rect, cardPaint)
                    val tb = 42f * s
                    rect.set(left + mp, top + mp, left + mp + tb, top + mp + tb)
                    cardPaint.shader = artGrad
                    canvas.drawRoundRect(rect, 9f * s, 9f * s, cardPaint)
                    cardPaint.shader = null
                    drawIcon(canvas, BentoIcon.MUSIC, rect.centerX(), rect.centerY(), 17f * s, Color.WHITE)
                    drawIcon(canvas, BentoIcon.PHONE_DEVICE, left + w - mp - 10f * s, top + mp + 10f * s, 13f * s, primaryText)
                }
            }
            val seekShift = if (cfg.mediaShowSeekBar) 18f * s else 0f
            if (style == 4 || style == 5) {
                val tx = left + mp + (if (style == 4) 56f else 48f) * s
                val maxTw = (left + w - tx - 26f * s).coerceAtLeast(16f)
                textPaint.textSize = 12f * s
                textPaint.color = primaryText
                canvas.drawText(ellipsize("Midnight Echoes", textPaint, maxTw), tx, top + mp + 21f * s, textPaint)
                subTextPaint.textSize = 10f * s
                subTextPaint.color = secondaryText
                canvas.drawText(ellipsize("Demo track", subTextPaint, maxTw), tx, top + mp + 34f * s, subTextPaint)
            } else {
                textPaint.textSize = 12.5f * s
                textPaint.color = primaryText
                canvas.drawText(ellipsize("Midnight Echoes", textPaint, w - mp * 2f), left + mp, top + h - mp - 26f * s - seekShift, textPaint)
                subTextPaint.textSize = 10f * s
                subTextPaint.color = secondaryText
                canvas.drawText(ellipsize("Demo track", subTextPaint, w - mp * 2f), left + mp, top + h - mp - 14f * s - seekShift, subTextPaint)
            }

            if (cfg.mediaShowSeekBar) {
                val barY = top + h - mp - 24f * s
                val barL = left + mp
                val barR = left + w - mp
                badgeBgPaint.color = Color.argb(80, 255, 255, 255)
                rect.set(barL, barY, barR, barY + 2.5f * s)
                canvas.drawRoundRect(rect, 999f, 999f, badgeBgPaint)
                val fillR = barL + (barR - barL) * 0.42f
                rect.set(barL, barY, fillR, barY + 2.5f * s)
                canvas.drawRoundRect(rect, 999f, 999f, accentPaint)
                canvas.drawCircle(fillR, barY + 1.25f * s, 3.8f * s, accentPaint)
            }

            val cy = top + h - mp - 6f * s
            drawIcon(canvas, BentoIcon.PREV, left + w * 0.22f, cy, 13f * s, primaryText)
            if (style == 5) {
                val pw = cfg.mediaPlayBtnWidth.coerceAtLeast(22) * s
                val ph = cfg.mediaPlayBtnHeight.coerceAtMost(24).coerceAtLeast(16) * s
                val pr = (cfg.mediaPlayBtnRadius * s).coerceAtMost(minOf(pw, ph) / 2f)
                rect.set(left + w * 0.50f - pw / 2f, cy - ph / 2f, left + w * 0.50f + pw / 2f, cy + ph / 2f)
                accentPaint.color = accent
                canvas.drawRoundRect(rect, pr, pr, accentPaint)
                if (cfg.mediaPlayBtnBorderWidth > 0) {
                    val bCol = QsConfig.parseColorSafe(cfg.mediaPlayBtnBorderColor, Color.WHITE)
                    strokePaint.color = QsConfig.applyAlpha(bCol, cfg.mediaPlayBtnBorderAlpha)
                    strokePaint.strokeWidth = (cfg.mediaPlayBtnBorderWidth * s).coerceAtLeast(1f)
                    canvas.drawRoundRect(rect, pr, pr, strokePaint)
                }
                drawIcon(canvas, BentoIcon.PAUSE, left + w * 0.50f, cy, (cfg.mediaPlayBtnIconSize * s).coerceAtMost(minOf(pw, ph) - 4f * s), activeIcon)
            } else {
                drawIcon(canvas, BentoIcon.PAUSE, left + w * 0.50f, cy, (cfg.mediaPlayBtnIconSize * s).coerceAtLeast(12f * s), primaryText)
            }
            drawIcon(canvas, BentoIcon.NEXT, left + w * 0.78f, cy, 13f * s, primaryText)
            canvas.restore()
        } else if (cs >= 2 && rs == 1) {
            val mp = 10f * s
            val badge = (h - mp * 2f).coerceIn(22f * s, 38f * s)
            rect.set(left + mp, top + (h - badge) / 2f, left + mp + badge, top + (h + badge) / 2f)
            badgeBgPaint.color = Color.argb(60, 255, 255, 255)
            canvas.drawRoundRect(rect, 8f * s, 8f * s, badgeBgPaint)
            drawIcon(canvas, BentoIcon.MUSIC, rect.centerX(), rect.centerY(), badge * 0.5f, primaryText)

            textPaint.textSize = 11.5f * s
            textPaint.color = primaryText
            val tx = rect.right + 8f * s
            val labelW = (w - (tx - left) - 34f * s).coerceAtLeast(16f)
            canvas.drawText(ellipsize("Media", textPaint, labelW), tx, top + h / 2f + 4f * s, textPaint)
            drawIcon(canvas, BentoIcon.PLAY, left + w - 18f * s, top + h / 2f, 16f * s, accent)
        } else {
            drawIcon(canvas, BentoIcon.MUSIC, left + w / 2f, top + h / 2f, (minOf(w, h) * 0.34f).coerceAtLeast(12f * s), primaryText)
        }
    }

    private val segRect = RectF()
    private val segRadii = FloatArray(8)

    private fun drawSliderBlock(
        canvas: Canvas,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        isVol: Boolean,
        cs: Int,
        rs: Int,
        s: Float,
        trackColor: Int,
        accent: Int,
        activeIcon: Int,
        primaryText: Int
    ) {
        val cfg = config
        val isHoriz = w > h * 1.25f
        val prog = if (isVol) 0.44f else 0.62f

        if (cfg.sliderStyle == 1) {
            val gap = 6f * s
            val thumb = 4f * s
            val innerR = 2f * s
            val outerR = (cfg.sliderRadius * s).coerceAtMost(minOf(w, h) / 3.333f).coerceAtLeast(innerR)
            val edgePad = 3f * s
            val baseSidePad = 1.5f * s
            val iconSz = (cfg.sliderIconSize * s).coerceAtMost(minOf(w, h) * 0.5f)
            accentPaint.color = accent
            cardPaint.color = trackColor
            if (isHoriz) {
                val minC = left + edgePad + thumb / 2f
                val maxC = (left + w - edgePad - thumb / 2f).coerceAtLeast(minC)
                val tc = minC + (maxC - minC) * prog
                val actR = (tc - thumb / 2f - gap).coerceAtLeast(left)
                val inactL = (tc + thumb / 2f + gap).coerceAtMost(left + w)
                if (actR > left + 1f) {
                    segRadii[0] = outerR; segRadii[1] = outerR; segRadii[2] = innerR; segRadii[3] = innerR
                    segRadii[4] = innerR; segRadii[5] = innerR; segRadii[6] = outerR; segRadii[7] = outerR
                    segRect.set(left, top, actR, top + h)
                    clipPath.reset(); clipPath.addRoundRect(segRect, segRadii, Path.Direction.CW)
                    canvas.drawPath(clipPath, accentPaint)
                }
                if (inactL < left + w - 1f) {
                    segRadii[0] = innerR; segRadii[1] = innerR; segRadii[2] = outerR; segRadii[3] = outerR
                    segRadii[4] = outerR; segRadii[5] = outerR; segRadii[6] = innerR; segRadii[7] = innerR
                    segRect.set(inactL, top, left + w, top + h)
                    clipPath.reset(); clipPath.addRoundRect(segRect, segRadii, Path.Direction.CW)
                    canvas.drawPath(clipPath, cardPaint)
                }
                val distEdge = minOf(tc - left, left + w - tc)
                val curveInset = if (distEdge < outerR) {
                    val dy = outerR - distEdge
                    outerR - kotlin.math.sqrt((outerR * outerR - dy * dy).coerceAtLeast(0f))
                } else 0f
                val ti = (baseSidePad + curveInset).coerceAtMost(h * 0.28f)
                segRect.set(tc - thumb / 2f, top + ti, tc + thumb / 2f, top + h - ti)
                canvas.drawRoundRect(segRect, thumb / 2f, thumb / 2f, accentPaint)
                drawIcon(canvas, if (isVol) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS, left + h / 2f, top + h / 2f, iconSz, activeIcon)
            } else {
                val minC = top + edgePad + thumb / 2f
                val maxC = (top + h - edgePad - thumb / 2f).coerceAtLeast(minC)
                val tc = minC + (maxC - minC) * (1f - prog)
                val inactB = (tc - thumb / 2f - gap).coerceAtLeast(top)
                val actT = (tc + thumb / 2f + gap).coerceAtMost(top + h)
                if (inactB > top + 1f) {
                    segRadii[0] = outerR; segRadii[1] = outerR; segRadii[2] = outerR; segRadii[3] = outerR
                    segRadii[4] = innerR; segRadii[5] = innerR; segRadii[6] = innerR; segRadii[7] = innerR
                    segRect.set(left, top, left + w, inactB)
                    clipPath.reset(); clipPath.addRoundRect(segRect, segRadii, Path.Direction.CW)
                    canvas.drawPath(clipPath, cardPaint)
                }
                if (actT < top + h - 1f) {
                    segRadii[0] = innerR; segRadii[1] = innerR; segRadii[2] = innerR; segRadii[3] = innerR
                    segRadii[4] = outerR; segRadii[5] = outerR; segRadii[6] = outerR; segRadii[7] = outerR
                    segRect.set(left, actT, left + w, top + h)
                    clipPath.reset(); clipPath.addRoundRect(segRect, segRadii, Path.Direction.CW)
                    canvas.drawPath(clipPath, accentPaint)
                }
                val distEdge = minOf(tc - top, top + h - tc)
                val curveInset = if (distEdge < outerR) {
                    val dy = outerR - distEdge
                    outerR - kotlin.math.sqrt((outerR * outerR - dy * dy).coerceAtLeast(0f))
                } else 0f
                val ti = (baseSidePad + curveInset).coerceAtMost(w * 0.28f)
                segRect.set(left + ti, tc - thumb / 2f, left + w - ti, tc + thumb / 2f)
                canvas.drawRoundRect(segRect, thumb / 2f, thumb / 2f, accentPaint)
                drawIcon(canvas, if (isVol) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS, left + w / 2f, top + h - (w / 2f).coerceAtMost(h * 0.28f), iconSz, activeIcon)
            }
            return
        }

        val r = (cfg.sliderRadius * s).coerceAtMost(minOf(w, h) / 2f)

        rect.set(left, top, left + w, top + h)
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        cardPaint.color = trackColor
        canvas.drawRect(rect, cardPaint)
        accentPaint.color = accent
        if (isHoriz) {
            canvas.drawRect(left, top, left + w * prog, top + h, accentPaint)
        } else {
            canvas.drawRect(left, top + h * (1f - prog), left + w, top + h, accentPaint)
        }
        val iconSz = (cfg.sliderIconSize * s).coerceAtMost(minOf(w, h) * 0.5f)
        val ix = if (isHoriz) left + (h / 2f).coerceAtMost(w * 0.25f) else left + w / 2f
        val iy = if (isHoriz) top + h / 2f else top + h - (w / 2f).coerceAtMost(h * 0.28f)
        val iconCol = if (prog >= 0.16f) activeIcon else primaryText
        drawIcon(canvas, if (isVol) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS, ix, iy, iconSz, iconCol)

        if (cs >= 4 || (cs >= 2 && rs >= 2)) {
            textPaint.textSize = 11f * s
            val pct = "${(prog * 100f).roundToInt()}%"
            val tw = textPaint.measureText(pct)
            val px = if (isHoriz) left + w - tw - 14f * s else left + (w - tw) / 2f
            val py = if (isHoriz) top + h / 2f + 4f * s else top + (h * 0.24f).coerceAtLeast(20f * s)
            val onFill = if (isHoriz) (left + w * prog) >= px + tw / 2f else (top + h * (1f - prog)) <= py
            textPaint.color = if (onFill) activeIcon else primaryText
            canvas.drawText(pct, px, py, textPaint)
        }
        canvas.restore()
    }

    private fun drawTileBlock(
        canvas: Canvas,
        spec: String,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        cs: Int,
        rs: Int,
        active: Boolean,
        s: Float,
        inactiveSurface: Int,
        accent: Int,
        activeIcon: Int,
        primaryText: Int,
        secondaryText: Int,
        style: com.qsstudio.app.config.TileStyle? = null
    ) {
        val cfg = config
        val bi = iconForSpec(spec)
        val label = if (style?.customLabel?.isNotEmpty() == true) style.customLabel else BentoItem.friendlyName(spec)
        val effAccent = if (style?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(style.activeBgHex, accent) else accent
        val effActiveIcon = if (style?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(style.activeIconHex, activeIcon) else activeIcon
        val baseInactive = if (style?.inactiveBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(style.inactiveBgHex, inactiveSurface) else inactiveSurface
        val effInactive = if (style != null && style.bgAlpha >= 0) QsConfig.applyAlpha(baseInactive, style.bgAlpha) else baseInactive
        val effActiveBg = if (style != null && style.bgAlpha >= 0) QsConfig.applyAlpha(effAccent, style.bgAlpha) else effAccent
        val effPrimary = if (style?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(style.inactiveIconHex, primaryText) else primaryText
        val effShowSingleLabel = when (style?.showLabel ?: -1) {
            1 -> true
            0 -> false
            else -> cfg.tileShowLabel
        }
        val effShowPillTitle = (style?.showLabel ?: -1) != 0
        val effShowSubtitle = when (style?.showSubtitle ?: -1) {
            1 -> true
            0 -> false
            else -> cfg.pillShowSubtitle
        }

        val pal = cfg.resolvePalette(context)
        val borderW = if (style != null && style.borderWidthDp > 0) (style.borderWidthDp * s).coerceAtLeast(1f) else 0f
        val borderCol = if (borderW > 0f) {
            if (style?.borderHex?.isNotEmpty() == true) QsConfig.parseColorSafe(style.borderHex, Color.argb(110, 255, 255, 255))
            else if (pal.isDark) Color.argb(95, 255, 255, 255) else Color.argb(72, 17, 28, 34)
        } else Color.TRANSPARENT

        if (cs == 1 && rs == 1) {
            val r = ((if (style != null && style.radiusDp >= 0) style.radiusDp else cfg.tileRadius) * s).coerceAtMost(minOf(w, h) / 2f)
            rect.set(left, top, left + w, top + h)
            val bg = if (active) effActiveBg else effInactive
            cardPaint.color = bg
            canvas.drawRoundRect(rect, r, r, cardPaint)
            if (borderW > 0f) {
                strokePaint.color = borderCol
                strokePaint.strokeWidth = borderW
                canvas.drawRoundRect(rect, r, r, strokePaint)
            }
            val iconSz = ((if (style != null && style.iconSizeDp > 0) style.iconSizeDp else cfg.tileIconSize) * s).coerceAtMost(minOf(w, h) * 0.56f)
            val iy = top + h / 2f - if (effShowSingleLabel) 5f * s else 0f
            drawIcon(canvas, bi, left + w / 2f, iy, iconSz, if (active) effActiveIcon else effPrimary, bg)
            if (effShowSingleLabel) {
                textPaint.textSize = (if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else 7.5f) * s
                textPaint.color = if (active) effActiveIcon else effPrimary
                val txt = ellipsize(label, textPaint, w - 10f * s)
                canvas.drawText(txt, left + (w - textPaint.measureText(txt)) / 2f, top + h - 8f * s, textPaint)
            }
            return
        }

        if (rs == 1 && cs >= 2) {
            val r = ((if (style != null && style.radiusDp >= 0) style.radiusDp else cfg.pillRadius) * s).coerceAtMost(minOf(w, h) / 2f)
            rect.set(left, top, left + w, top + h)
            cardPaint.color = effInactive
            canvas.drawRoundRect(rect, r, r, cardPaint)
            if (borderW > 0f) {
                strokePaint.color = borderCol
                strokePaint.strokeWidth = borderW
                canvas.drawRoundRect(rect, r, r, strokePaint)
            }

            val bs = ((if (style != null && style.badgeSizeDp > 0) style.badgeSizeDp else cfg.pillBadgeSize) * s).coerceAtMost(h - 10f * s)
            val bStart = left + ((h - bs) / 2f).coerceAtLeast(8f * s)
            val badgeBg = if (active) effActiveBg else pal.inactiveBadge
            badgeBgPaint.color = badgeBg
            canvas.drawCircle(bStart + bs / 2f, top + h / 2f, bs / 2f, badgeBgPaint)
            drawIcon(
                canvas, bi, bStart + bs / 2f, top + h / 2f,
                ((if (style != null && style.iconSizeDp > 0) style.iconSizeDp else cfg.pillIconSize) * s).coerceAtMost(bs * 0.62f),
                if (active) effActiveIcon else effPrimary,
                if (active) effActiveBg else pal.cutoutInactive
            )

            val tx = bStart + bs + 10f * s
            val maxTw = (left + w - tx - 10f * s).coerceAtLeast(16f)
            val sub = mockSubtitleFor(spec)
            val showSub = effShowSubtitle && sub.isNotEmpty()
            if (effShowPillTitle) {
                textPaint.textSize = (if (style != null && style.titleSizeSp > 0) style.titleSizeSp else cfg.pillTitleSize) * s
                textPaint.color = effPrimary
                canvas.drawText(ellipsize(label, textPaint, maxTw), tx, top + h / 2f + if (showSub) -2f * s else 4.5f * s, textPaint)
            }
            if (showSub) {
                subTextPaint.textSize = (if (style != null && style.subtitleSizeSp > 0) style.subtitleSizeSp else cfg.pillSubtitleSize) * s
                subTextPaint.color = secondaryText
                canvas.drawText(ellipsize(sub, subTextPaint, maxTw), tx, top + h / 2f + (if (effShowPillTitle) 13f else 4f) * s, subTextPaint)
            }
            return
        }

        // 1x2 vertical pill or 2x2 large Bento control card
        val isBig = cs >= 2 && rs >= 2
        val r = ((if (style != null && style.radiusDp >= 0) style.radiusDp else if (isBig) cfg.mediaRadius else cfg.pillRadius) * s).coerceAtMost(minOf(w, h) / 2f)
        rect.set(left, top, left + w, top + h)
        cardPaint.color = effInactive
        canvas.drawRoundRect(rect, r, r, cardPaint)
        if (borderW > 0f) {
            strokePaint.color = borderCol
            strokePaint.strokeWidth = borderW
            canvas.drawRoundRect(rect, r, r, strokePaint)
        }

        val bs = ((if (style != null && style.badgeSizeDp > 0) style.badgeSizeDp.toFloat() else if (isBig) 44f else 38f) * s).coerceAtMost(minOf(w, h) - 14f * s)
        val pad = if (isBig) 14f * s else 8f * s
        val bx = if (isBig) left + pad else left + (w - bs) / 2f
        val by = top + pad
        badgeBgPaint.color = if (active) effActiveBg else pal.inactiveBadge
        canvas.drawCircle(bx + bs / 2f, by + bs / 2f, bs / 2f, badgeBgPaint)
        val icSz = if (style != null && style.iconSizeDp > 0) (style.iconSizeDp * s).coerceAtMost(bs * 0.65f) else bs * 0.48f
        drawIcon(
            canvas, bi, bx + bs / 2f, by + bs / 2f, icSz,
            if (active) effActiveIcon else effPrimary,
            if (active) effActiveBg else pal.cutoutInactive
        )

        if (effShowPillTitle) {
            textPaint.textSize = (if (style != null && style.titleSizeSp > 0) style.titleSizeSp.toFloat() else if (isBig) 13.5f else 10f) * s
            textPaint.color = effPrimary
            val maxTw = w - pad * 2f
            val txt = ellipsize(label, textPaint, maxTw)
            val tx = if (isBig) left + pad else left + (w - textPaint.measureText(txt)) / 2f
            canvas.drawText(txt, tx, top + h - pad - if (isBig && effShowSubtitle) 12f * s else 2f * s, textPaint)
        }
        if (isBig && effShowSubtitle) {
            subTextPaint.textSize = (if (style != null && style.subtitleSizeSp > 0) style.subtitleSizeSp.toFloat() else 11f) * s
            subTextPaint.color = secondaryText
            canvas.drawText(if (active) "On" else "Off", left + pad, top + h - pad + 1f * s, subTextPaint)
        }
    }

    private fun resolveOneUiPreviewCards(): Pair<List<String>, List<String>> {
        val decoded = BentoItem.decodeList(config.qsLayoutJson)
        val cards = decoded.map { it.id }.filter { it.startsWith("oneui:") }.distinct()
            .ifEmpty { OneUiPanelView.ALL_CARDS }
        val toggles = decoded
            .filter { item ->
                val k = BentoItem.canonicalKey(item.id)
                !item.id.startsWith("oneui:") && !item.isWidget && k != "wifi" && k != "bt"
            }
            .map { it.id }
            .distinctBy { BentoItem.canonicalKey(it) }
            .ifEmpty { OneUiPanelView.DEFAULT_TOGGLES }
        return cards to toggles
    }

    private fun resolveOneUiCompactSpecs(): List<String> {
        val qqs = config.resolvedQqsLayout()
            .filter { item ->
                val k = BentoItem.canonicalKey(item.id)
                !item.isWidget && k != "wifi" && k != "bt"
            }
            .map { it.id }
        return (qqs + OneUiPanelView.DEFAULT_COMPACT_TOGGLES)
            .distinctBy { BentoItem.canonicalKey(it) }
            .take(4)
    }

    private fun computeOneUiDesiredHeightPx(wPx: Int): Int {
        val s = wPx / refWidthDp()
        val isSplitLand = previewLandscape && config.landscapeSplitShade
        if (previewQqs) {
            // 16 top + 64 pills + 10 gap + 128 card + 16 bottom
            return (236f * s).roundToInt().coerceAtLeast((110f * s).roundToInt())
        }
        val (cards, _) = resolveOneUiPreviewCards()
        fun cardH(id: String): Float = when (id) {
            OneUiPanelView.CARD_CONNECTIVITY -> 64f
            OneUiPanelView.CARD_TOGGLES -> 214f
            OneUiPanelView.CARD_MEDIA -> 82f
            OneUiPanelView.CARD_SLIDERS -> 114f
            else -> 48f
        }
        val gap = 11f
        val bodyH = if (previewLandscape && !isSplitLand && cards.size >= 2) {
            val left = cards.take(2).fold(0f) { acc, id -> acc + cardH(id) + gap }
            val right = cards.drop(2).fold(0f) { acc, id -> acc + cardH(id) + gap }
            maxOf(left, right)
        } else {
            cards.fold(0f) { acc, id -> acc + cardH(id) + gap }
        }
        return ((54f + bodyH + 16f) * s).roundToInt().coerceAtLeast((140f * s).roundToInt())
    }

    private fun drawOneUiPreview(
        canvas: Canvas,
        w: Float,
        h: Float,
        s: Float,
        pal: com.qsstudio.app.config.QsPalette
    ) {
        val dark = pal.isDark
        val accent = pal.accent
        val cardCol = com.qsstudio.app.config.OneUiSemanticColors.cardFill(dark)
        val circleOff = com.qsstudio.app.config.OneUiSemanticColors.inactiveTileFill(dark)
        val primary = com.qsstudio.app.config.OneUiSemanticColors.primaryText(dark)
        val secondary = com.qsstudio.app.config.OneUiSemanticColors.secondaryText(dark)
        val sliderTrack = com.qsstudio.app.config.OneUiSemanticColors.sliderTrack(dark)
        val sliderFill = com.qsstudio.app.config.OneUiSemanticColors.sliderFill(dark, accent)
        val onFillInk = if (QsConfig.isLightColor(sliderFill)) Color.parseColor("#1A1E24") else Color.WHITE

        val isSplitLand = previewLandscape && config.landscapeSplitShade
        val qsW = if (isSplitLand) w * 0.50f else w
        val padH = 16f * s
        val padR = if (isSplitLand) 10f * s else padH
        val gap = 11f * s
        val usableW = (qsW - padH - padR).coerceAtLeast(80f)

        // Mock notifications on right half when Split-Shade Landscape is enabled
        if (isSplitLand) {
            val nL = qsW + 14f * s
            val nR = w - padH
            var ny = 18f * s
            textPaint.color = secondary
            textPaint.textSize = 11f * s
            canvas.drawText("Notifications", nL, ny + 12f * s, textPaint)
            ny += 24f * s
            listOf("Messages" to "New chat · now", "System UI" to "One UI panel active").forEach { (app, body) ->
                val nh = 54f * s
                if (ny + nh > h - 10f * s) return@forEach
                rect.set(nL, ny, nR, ny + nh)
                cardPaint.color = cardCol
                canvas.drawRoundRect(rect, 18f * s, 18f * s, cardPaint)
                textPaint.color = primary; textPaint.textSize = 12f * s
                canvas.drawText(app, nL + 14f * s, ny + 22f * s, textPaint)
                subTextPaint.color = secondary; subTextPaint.textSize = 10f * s
                canvas.drawText(body, nL + 14f * s, ny + 39f * s, subTextPaint)
                ny += nh + 10f * s
            }
        }

        fun drawStadiumPill(x: Float, y: Float, pw: Float, ph: Float, icon: BentoIcon, title: String, sub: String, on: Boolean) {
            rect.set(x, y, x + pw, y + ph)
            cardPaint.color = cardCol
            canvas.drawRoundRect(rect, ph * 0.5f, ph * 0.5f, cardPaint)
            val bSz = ph * 0.68f
            val bCx = x + ph * 0.5f
            val bCy = y + ph * 0.5f
            badgeBgPaint.color = if (on) accent else circleOff
            canvas.drawCircle(bCx, bCy, bSz * 0.5f, badgeBgPaint)
            drawIcon(canvas, icon, bCx, bCy, bSz * 0.48f, if (on) Color.WHITE else primary)
            val tx = bCx + bSz * 0.5f + 9f * s
            val maxTw = (x + pw - tx - 10f * s).coerceAtLeast(16f)
            textPaint.color = primary; textPaint.textSize = 12f * s
            canvas.drawText(ellipsize(title, textPaint, maxTw), tx, y + ph * 0.45f, textPaint)
            subTextPaint.color = secondary; subTextPaint.textSize = 10f * s
            canvas.drawText(ellipsize(sub, subTextPaint, maxTw), tx, y + ph * 0.72f, subTextPaint)
        }

        fun drawSliderRow(x: Float, y: Float, rw: Float, rh: Float, prog: Float, icon: BentoIcon, subIcon: BentoIcon, subActive: Boolean) {
            val subSz = rh * 0.82f
            val slW = (rw - subSz - 8f * s).coerceAtLeast(40f)
            val r = rh * 0.5f
            rect.set(x, y, x + slW, y + rh)
            cardPaint.color = sliderTrack
            canvas.drawRoundRect(rect, r, r, cardPaint)
            val fillW = (rh + (slW - rh) * prog).coerceIn(rh, slW)
            rect.set(x, y, x + fillW, y + rh)
            cardPaint.color = sliderFill
            canvas.drawRoundRect(rect, r, r, cardPaint)
            drawIcon(canvas, icon, x + r, y + r, rh * 0.46f, onFillInk)
            val subCx = x + slW + 8f * s + subSz * 0.5f
            badgeBgPaint.color = if (subActive) accent else circleOff
            canvas.drawCircle(subCx, y + r, subSz * 0.5f, badgeBgPaint)
            drawIcon(canvas, subIcon, subCx, y + r, subSz * 0.5f, if (subActive) Color.WHITE else primary)
        }

        if (previewQqs) {
            var y = 16f * s
            val pillH = 64f * s
            val halfW = (usableW - 10f * s) * 0.5f
            drawStadiumPill(padH, y, halfW, pillH, BentoIcon.WIFI, "Wi-Fi", "Connected", true)
            drawStadiumPill(padH + halfW + 10f * s, y, halfW, pillH, BentoIcon.BLUETOOTH, "Bluetooth", "On", true)
            y += pillH + 10f * s

            val cardH = 128f * s
            rect.set(padH, y, padH + usableW, y + cardH)
            cardPaint.color = cardCol
            canvas.drawRoundRect(rect, 28f * s, 28f * s, cardPaint)

            val specs = resolveOneUiCompactSpecs()
            val cSz = 48f * s
            val step = (usableW - 24f * s) / 4f
            specs.forEachIndexed { i, sp ->
                val cx = padH + 12f * s + step * i + step * 0.5f
                val cy = y + 14f * s + cSz * 0.5f
                val on = isMockActive(sp) || i == 0
                badgeBgPaint.color = if (on) com.qsstudio.app.config.OneUiSemanticColors.activeCircleColor(sp, accent) else circleOff
                canvas.drawCircle(cx, cy, cSz * 0.5f, badgeBgPaint)
                drawIcon(canvas, iconForSpec(sp), cx, cy, cSz * 0.46f, if (on) Color.WHITE else primary)
            }
            drawSliderRow(padH + 12f * s, y + 74f * s, usableW - 24f * s, 42f * s, 0.72f, BentoIcon.BRIGHTNESS, BentoIcon.AUTO_BRIGHTNESS, true)
            return
        }

        // Full One UI Preview
        var topY = 14f * s
        if (config.showHeaderDate) {
            textPaint.color = primary; textPaint.textSize = 13f * s
            canvas.drawText("10:30 · Fri, Jan 1", padH, topY + 18f * s, textPaint)
        }
        val icSz = 16f * s
        val iy = topY + 15f * s
        drawIcon(canvas, BentoIcon.SETTINGS, qsW - padR - 14f * s, iy, icSz, primary)
        drawIcon(canvas, BentoIcon.EDIT, qsW - padR - 46f * s, iy, icSz, primary)
        topY += 34f * s

        val (cards, toggles) = resolveOneUiPreviewCards()

        fun drawCardAt(cardId: String, x: Float, y: Float, cw: Float): Float {
            return when (cardId) {
                OneUiPanelView.CARD_CONNECTIVITY -> {
                    val ph = 64f * s
                    val hw = (cw - 10f * s) * 0.5f
                    drawStadiumPill(x, y, hw, ph, BentoIcon.WIFI, "Wi-Fi", "Connected", true)
                    drawStadiumPill(x + hw + 10f * s, y, hw, ph, BentoIcon.BLUETOOTH, "Bluetooth", "On", true)
                    ph
                }
                OneUiPanelView.CARD_TOGGLES -> {
                    val ch = 214f * s
                    rect.set(x, y, x + cw, y + ch)
                    cardPaint.color = cardCol
                    canvas.drawRoundRect(rect, 28f * s, 28f * s, cardPaint)
                    val shown = toggles.take(12)
                    val colW = (cw - 16f * s) / 4f
                    val rowH = (ch - 20f * s) / 3f
                    val cSz = minOf(46f * s, colW * 0.72f)
                    shown.forEachIndexed { i, sp ->
                        val col = i % 4
                        val row = i / 4
                        val cx = x + 8f * s + col * colW + colW * 0.5f
                        val cy = y + 12f * s + row * rowH + cSz * 0.5f
                        val on = isMockActive(sp) || i == 0 || i == 1 || i == 4
                        badgeBgPaint.color = if (on) com.qsstudio.app.config.OneUiSemanticColors.activeCircleColor(sp, accent) else circleOff
                        canvas.drawCircle(cx, cy, cSz * 0.5f, badgeBgPaint)
                        drawIcon(canvas, iconForSpec(sp), cx, cy, cSz * 0.46f, if (on) Color.WHITE else primary)
                        subTextPaint.color = primary; subTextPaint.textSize = 9.2f * s
                        val lbl = ellipsize(if (sp == "sound") "Sound" else BentoItem.friendlyName(sp), subTextPaint, colW - 4f * s)
                        canvas.drawText(lbl, cx - subTextPaint.measureText(lbl) * 0.5f, cy + cSz * 0.5f + 12f * s, subTextPaint)
                    }
                    ch
                }
                OneUiPanelView.CARD_MEDIA -> {
                    val ch = 82f * s
                    rect.set(x, y, x + cw, y + ch)
                    cardPaint.color = cardCol
                    canvas.drawRoundRect(rect, 28f * s, 28f * s, cardPaint)
                    val art = 52f * s
                    rect.set(x + 14f * s, y + (ch - art) * 0.5f, x + 14f * s + art, y + (ch + art) * 0.5f)
                    badgeBgPaint.color = Color.parseColor("#4B5B78")
                    canvas.drawRoundRect(rect, 12f * s, 12f * s, badgeBgPaint)
                    drawIcon(canvas, BentoIcon.MUSIC, rect.centerX(), rect.centerY(), 20f * s, Color.WHITE)
                    val tx = rect.right + 11f * s
                    textPaint.color = primary; textPaint.textSize = 12f * s
                    canvas.drawText(ellipsize("Midnight Echoes", textPaint, cw - art - 92f * s), tx, y + 28f * s, textPaint)
                    subTextPaint.color = secondary; subTextPaint.textSize = 10f * s
                    canvas.drawText("Artist", tx, y + 42f * s, subTextPaint)
                    // Media output pill
                    rect.set(x + cw - 76f * s, y + 16f * s, x + cw - 12f * s, y + 36f * s)
                    badgeBgPaint.color = circleOff
                    canvas.drawRoundRect(rect, 999f, 999f, badgeBgPaint)
                    subTextPaint.color = primary; subTextPaint.textSize = 8.5f * s
                    canvas.drawText("Output", rect.centerX() - 14f * s, rect.centerY() + 3f * s, subTextPaint)
                    // Controls + scrubber
                    val cy = y + ch - 20f * s
                    drawIcon(canvas, BentoIcon.PREV, tx + 8f * s, cy, 13f * s, primary)
                    drawIcon(canvas, BentoIcon.PAUSE, tx + 32f * s, cy, 15f * s, primary)
                    drawIcon(canvas, BentoIcon.NEXT, tx + 56f * s, cy, 13f * s, primary)
                    val barL = tx + 74f * s
                    val barR = x + cw - 14f * s
                    if (barR > barL + 12f * s) {
                        badgeBgPaint.color = sliderTrack
                        rect.set(barL, cy - 1.5f * s, barR, cy + 1.5f * s)
                        canvas.drawRoundRect(rect, 999f, 999f, badgeBgPaint)
                        badgeBgPaint.color = primary
                        rect.set(barL, cy - 1.5f * s, barL + (barR - barL) * 0.55f, cy + 1.5f * s)
                        canvas.drawRoundRect(rect, 999f, 999f, badgeBgPaint)
                    }
                    ch
                }
                OneUiPanelView.CARD_SLIDERS -> {
                    val ch = 114f * s
                    rect.set(x, y, x + cw, y + ch)
                    cardPaint.color = cardCol
                    canvas.drawRoundRect(rect, 28f * s, 28f * s, cardPaint)
                    drawSliderRow(x + 12f * s, y + 12f * s, cw - 24f * s, 40f * s, 0.78f, BentoIcon.BRIGHTNESS, BentoIcon.AUTO_BRIGHTNESS, true)
                    drawSliderRow(x + 12f * s, y + 62f * s, cw - 24f * s, 40f * s, 0.45f, BentoIcon.VOLUME, BentoIcon.VOLUME, false)
                    ch
                }
                else -> {
                    val ph = 48f * s
                    val hw = (cw - 10f * s) * 0.5f
                    fun drawUtil(ux: Float, icon: BentoIcon, lbl: String) {
                        rect.set(ux, y, ux + hw, y + ph)
                        cardPaint.color = cardCol
                        canvas.drawRoundRect(rect, ph * 0.5f, ph * 0.5f, cardPaint)
                        drawIcon(canvas, icon, ux + hw * 0.24f, y + ph * 0.5f, 16f * s, primary)
                        textPaint.color = primary; textPaint.textSize = 11f * s
                        canvas.drawText(lbl, ux + hw * 0.35f, y + ph * 0.5f + 4f * s, textPaint)
                    }
                    drawUtil(x, BentoIcon.HOME_CONTROLS, "Device Control")
                    drawUtil(x + hw + 10f * s, BentoIcon.CAST, "Smart View")
                    ph
                }
            }
        }

        if (previewLandscape && !isSplitLand && cards.size >= 2) {
            val colW = (usableW - gap) * 0.5f
            var ly = topY
            cards.take(2).forEach { id -> ly += drawCardAt(id, padH, ly, colW) + gap }
            var ry = topY
            cards.drop(2).forEach { id -> ry += drawCardAt(id, padH + colW + gap, ry, colW) + gap }
        } else {
            var cy = topY
            cards.forEach { id -> cy += drawCardAt(id, padH, cy, usableW) + gap }
        }
    }

    private fun computeIosDesiredHeightPx(wPx: Int): Int {
        val s = wPx / refWidthDp()
        val cfg = config
        val isSplitLand = previewLandscape && cfg.landscapeSplitShade
        val qsW = if (isSplitLand) wPx * 0.50f else wPx.toFloat()
        val padH = (if (previewLandscape) 16f else 24f) * s
        val padR = if (isSplitLand) 10f * s else padH
        val gap = (if (previewLandscape) 10f else 15f) * s
        val cols = cfg.effectiveColumns(previewLandscape)
        val usableW = (qsW - padH - padR).coerceAtLeast(80f)
        val cellW = (usableW - gap * (cols - 1)) / cols
        val packed = BentoGridPacker.pack(resolveActiveItems(), cols)
        val rows = packed.totalRows.coerceAtLeast(4)
        val headerH = if (!previewLandscape) 46f * s else 14f * s
        val gridH = rows * cellW + (rows - 1) * gap
        return (16f * s + headerH + gridH + 22f * s).roundToInt().coerceAtLeast((160f * s).roundToInt())
    }

    private fun drawIosPreview(
        canvas: Canvas,
        w: Float,
        h: Float,
        s: Float,
        pal: com.qsstudio.app.config.QsPalette
    ) {
        val cfg = config
        val dark = pal.isDark
        val tinted = cfg.isGlassTinted
        val tokens = com.qsstudio.app.config.ThemePresets.Ios26
        val isSplitLand = previewLandscape && cfg.landscapeSplitShade
        val qsW = if (isSplitLand) w * 0.50f else w
        val padH = (if (previewLandscape) 16f else 24f) * s
        val padR = if (isSplitLand) 10f * s else padH
        val gap = (if (previewLandscape) 10f else 15f) * s
        val cols = cfg.effectiveColumns(previewLandscape)
        val usableW = (qsW - padH - padR).coerceAtLeast(80f)
        val cellW = (usableW - gap * (cols - 1)) / cols
        val inactiveFill = com.qsstudio.app.config.IosSemanticColors.inactiveTileFill(dark, tinted)
        val inactiveBadge = com.qsstudio.app.config.IosSemanticColors.inactiveBadge(dark, tinted)
        val inactiveIcon = com.qsstudio.app.config.IosSemanticColors.inactiveIcon(dark)
        val primary = pal.primaryText
        val secondary = pal.secondaryText

        fun drawGlassBox(l: Float, t: Float, r: Float, b: Float, rad: Float, fill: Int, smoothing: Float = 0.6f) {
            buildSquirclePath(clipPath, l, t, r, b, rad.coerceAtMost(minOf(r - l, b - t) * 0.5f), smoothing)
            cardPaint.color = fill
            canvas.drawPath(clipPath, cardPaint)
            cardPaint.shader = android.graphics.LinearGradient(
                l, t, l, b,
                intArrayOf(
                    Color.argb(if (dark) 30 else 72, 255, 255, 255),
                    Color.argb(6, 255, 255, 255),
                    Color.argb(if (dark) 16 else 32, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.52f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawPath(clipPath, cardPaint)
            cardPaint.shader = null
            drawGlassRim(canvas, clipPath, l, t, r, b, tokens, (s * 0.85f).coerceAtLeast(0.75f), dark)
        }

        if (isSplitLand) {
            val nL = qsW + 14f * s
            val nR = w - padH
            var ny = 18f * s
            textPaint.color = secondary; textPaint.textSize = 11f * s
            canvas.drawText("Notifications", nL, ny + 12f * s, textPaint)
            ny += 24f * s
            listOf("Messages" to "New chat · now", "System UI" to "iOS Control active").forEach { (app, body) ->
                val nh = 52f * s
                if (ny + nh > h - 10f * s) return@forEach
                drawGlassBox(nL, ny, nR, ny + nh, 18f * s, inactiveFill)
                textPaint.color = primary; textPaint.textSize = 12f * s
                canvas.drawText(app, nL + 14f * s, ny + 22f * s, textPaint)
                subTextPaint.color = secondary; subTextPaint.textSize = 10f * s
                canvas.drawText(body, nL + 14f * s, ny + 38f * s, subTextPaint)
                ny += nh + 10f * s
            }
        }

        var y = 16f * s
        if (!previewLandscape) {
            val btnSz = 34f * s
            // Top-left '+' button
            drawGlassBox(padH, y, padH + btnSz, y + btnSz, btnSz * 0.5f, inactiveFill, 0f)
            strokePaint.color = primary; strokePaint.strokeWidth = 1.8f * s
            val pcx = padH + btnSz * 0.5f; val pcy = y + btnSz * 0.5f; val pr = 6.5f * s
            canvas.drawLine(pcx - pr, pcy, pcx + pr, pcy, strokePaint)
            canvas.drawLine(pcx, pcy - pr, pcx, pcy + pr, strokePaint)
            // Top-right Power button
            val rx = qsW - padR - btnSz
            drawGlassBox(rx, y, rx + btnSz, y + btnSz, btnSz * 0.5f, inactiveFill, 0f)
            val qcx = rx + btnSz * 0.5f
            rect.set(qcx - 5.5f * s, pcy - 5f * s, qcx + 5.5f * s, pcy + 6f * s)
            canvas.drawArc(rect, -55f, 290f, false, strokePaint)
            canvas.drawLine(qcx, pcy - 6.8f * s, qcx, pcy - 0.5f * s, strokePaint)
            y += btnSz + 12f * s
        }

        val packed = BentoGridPacker.pack(resolveActiveItems(), cols)
        packed.placements.forEach { p ->
            val bx = padH + p.col * (cellW + gap)
            val by = y + p.row * (cellW + gap)
            val bw = p.colSpan * cellW + (p.colSpan - 1) * gap
            val bh = p.rowSpan * cellW + (p.rowSpan - 1) * gap
            val item = p.item
            when {
                item.isConnectivity -> {
                    drawGlassBox(bx, by, bx + bw, by + bh, cellW * 0.5f, inactiveFill)
                    val sc = minOf(bw, bh) / 160f
                    fun drawSubCircle(x0: Float, y0: Float, sz: Float, spec: String, bi: BentoIcon, on: Boolean) {
                        val cx = bx + (x0 + sz * 0.5f) * sc
                        val cy = by + (y0 + sz * 0.5f) * sc
                        val sem = com.qsstudio.app.config.IosSemanticColors.activeFor(spec)
                        badgeBgPaint.color = if (on) sem.fill else inactiveBadge
                        canvas.drawCircle(cx, cy, sz * 0.5f * sc, badgeBgPaint)
                        drawIcon(canvas, bi, cx, cy, sz * 0.48f * sc, if (on) sem.icon else inactiveIcon)
                    }
                    drawSubCircle(14f, 14f, 58f, "airplane", BentoIcon.AIRPLANE, false)
                    drawSubCircle(88f, 14f, 58f, "quickshare", BentoIcon.QUICK_SHARE, true)
                    drawSubCircle(14f, 88f, 58f, "wifi", BentoIcon.WIFI, true)
                    drawSubCircle(88f, 88f, 26f, "bt", BentoIcon.BLUETOOTH, true)
                    drawSubCircle(120f, 88f, 26f, "cell", BentoIcon.CELL, true)
                    drawSubCircle(88f, 120f, 26f, "hotspot", BentoIcon.HOTSPOT, false)
                    drawSubCircle(120f, 120f, 26f, "saver", BentoIcon.DATA_SAVER, false)
                }
                item.isMedia -> {
                    drawGlassBox(bx, by, bx + bw, by + bh, cellW * 0.5f, inactiveFill)
                    val pad = 13f * s
                    val art = (minOf(bw, bh) * 0.30f).coerceAtLeast(32f * s)
                    rect.set(bx + pad, by + pad, bx + pad + art, by + pad + art)
                    badgeBgPaint.color = Color.parseColor("#5B4D8A")
                    canvas.drawRoundRect(rect, 9f * s, 9f * s, badgeBgPaint)
                    drawIcon(canvas, BentoIcon.MUSIC, rect.centerX(), rect.centerY(), art * 0.46f, Color.WHITE)
                    // Top-right AirPlay circle
                    val obR = 12f * s
                    badgeBgPaint.color = inactiveBadge
                    canvas.drawCircle(bx + bw - pad - obR, by + pad + obR, obR, badgeBgPaint)
                    drawIcon(canvas, BentoIcon.PHONE_DEVICE, bx + bw - pad - obR, by + pad + obR, 12f * s, primary)
                    // Middle full-width title + artist
                    val textY = by + bh * 0.62f
                    textPaint.color = primary; textPaint.textSize = 11.5f * s
                    canvas.drawText(ellipsize("Midnight Echoes", textPaint, bw - pad * 2f), bx + pad, textY, textPaint)
                    subTextPaint.color = secondary; subTextPaint.textSize = 9.5f * s
                    canvas.drawText("Artist", bx + pad, textY + 12f * s, subTextPaint)
                    // Bottom evenly weighted transport
                    val cy = by + bh - pad - 8f * s
                    drawIcon(canvas, BentoIcon.PREV, bx + bw * 0.22f, cy, 13f * s, primary)
                    drawIcon(canvas, BentoIcon.PAUSE, bx + bw * 0.50f, cy, 17f * s, primary)
                    drawIcon(canvas, BentoIcon.NEXT, bx + bw * 0.78f, cy, 13f * s, primary)
                }
                item.isSlider -> {
                    val track = com.qsstudio.app.config.IosSemanticColors.sliderTrackFill(dark, tinted)
                    val fill = com.qsstudio.app.config.IosSemanticColors.sliderActiveFill(dark)
                    val rad = minOf(bw, bh) * 0.5f
                    val prog = if (item.isVolume) 0.52f else 0.74f
                    buildSquirclePath(clipPath, bx, by, bx + bw, by + bh, rad, 0.6f)
                    canvas.save()
                    canvas.clipPath(clipPath)
                    cardPaint.color = track
                    canvas.drawRect(bx, by, bx + bw, by + bh, cardPaint)
                    cardPaint.color = fill
                    canvas.drawRect(bx, by + bh * (1f - prog), bx + bw, by + bh, cardPaint)
                    canvas.restore()
                    drawGlassRim(canvas, clipPath, bx, by, bx + bw, by + bh, tokens, (s * 0.85f).coerceAtLeast(0.75f), dark)
                    drawIcon(
                        canvas,
                        if (item.isVolume) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS,
                        bx + bw * 0.5f,
                        by + bh - minOf(bw, bh) * 0.42f,
                        20f * s,
                        com.qsstudio.app.config.IosControlSpec.COLOR_SLIDER_DARK_ICON
                    )
                }
                p.rowSpan == 1 && p.colSpan >= 2 -> {
                    val active = isMockActive(item.id)
                    val sem = com.qsstudio.app.config.IosSemanticColors.activeFor(item.id)
                    val fill = if (active) com.qsstudio.app.config.IosSemanticColors.activePillWhite() else inactiveFill
                    drawGlassBox(bx, by, bx + bw, by + bh, bh * 0.5f, fill)
                    val bSz = bh * 0.64f
                    val bCx = bx + bh * 0.5f; val bCy = by + bh * 0.5f
                    badgeBgPaint.color = if (active) sem.icon else inactiveBadge
                    canvas.drawCircle(bCx, bCy, bSz * 0.5f, badgeBgPaint)
                    drawIcon(canvas, iconForSpec(item.id), bCx, bCy, bSz * 0.48f, if (active) Color.WHITE else inactiveIcon)
                    val tx = bCx + bSz * 0.5f + 9f * s
                    textPaint.color = if (active) com.qsstudio.app.config.IosSemanticColors.darkInk() else primary
                    textPaint.textSize = 11.5f * s
                    canvas.drawText(ellipsize(BentoItem.friendlyName(item.id), textPaint, bx + bw - tx - 10f * s), tx, bCy + 4f * s, textPaint)
                }
                else -> {
                    val active = isMockActive(item.id)
                    val sem = com.qsstudio.app.config.IosSemanticColors.activeFor(item.id)
                    val fill = if (active) sem.fill else inactiveFill
                    val icCol = if (active) sem.icon else inactiveIcon
                    drawGlassBox(bx, by, bx + bw, by + bh, minOf(bw, bh) * 0.5f, fill, 0f)
                    drawIcon(canvas, iconForSpec(item.id), bx + bw * 0.5f, by + bh * 0.5f, minOf(bw, bh) * 0.36f, icCol)
                }
            }
        }
    }

    private fun isMockActive(spec: String): Boolean = when (spec.lowercase()) {
        "wifi", "internet", "bt", "bluetooth", "dark", "location", "cameratoggle", "mictoggle" -> true
        else -> spec.lowercase().contains("audioeffect") || spec.lowercase().contains("dolby")
    }

    private fun mockSubtitleFor(spec: String): String = when (spec.lowercase()) {
        "wifi" -> "Connected"
        "bt", "bluetooth" -> "On"
        "cell" -> "5G"
        else -> ""
    }

    private fun ellipsize(text: String, paint: TextPaint, maxW: Float): String =
        TextUtils.ellipsize(text, paint, maxW, TextUtils.TruncateAt.END).toString()

    private fun drawIcon(canvas: Canvas, bi: BentoIcon, cx: Float, cy: Float, size: Float, color: Int, cutoutColor: Int = 0) {
        val d = icon(bi)
        d.iconTint = color
        d.cutoutColor = cutoutColor
        val half = (size / 2f).toInt()
        d.setBounds(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
        d.draw(canvas)
    }
}
