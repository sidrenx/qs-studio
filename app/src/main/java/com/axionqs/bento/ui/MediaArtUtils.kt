package com.axionqs.bento.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.roundToInt

/**
 * Lightweight pure-Canvas artwork helpers (zero RenderScript/AndroidX deps):
 *  - Detects & trims baked-in black letterbox/pillarbox bars from YouTube/Music thumbnails
 *  - Generates a soft blurred backdrop via tiny downscale/upscale
 *  - Extracts a muted dominant tint color for Ambient Glow style
 */
object MediaArtUtils {

    data class ProcessedArt(
        val contentRect: Rect,
        val croppedThumb: Bitmap,
        val softBackdrop: Bitmap,
        val dominantColor: Int
    )

    private var lastSourceId: Int = -1
    private var lastWidth: Int = -1
    private var lastHeight: Int = -1
    private var lastTrimEnabled: Boolean = true
    private var lastProcessed: ProcessedArt? = null

    fun process(bmp: Bitmap, trimLetterbox: Boolean, fallbackColor: Int = Color.parseColor("#1A2A33")): ProcessedArt {
        val id = System.identityHashCode(bmp)
        val gen = runCatching { bmp.generationId }.getOrDefault(id)
        val cached = lastProcessed
        if (cached != null && !cached.croppedThumb.isRecycled && !cached.softBackdrop.isRecycled &&
            lastSourceId == gen && lastWidth == bmp.width && lastHeight == bmp.height &&
            lastTrimEnabled == trimLetterbox
        ) {
            return cached
        }

        val contentRect = if (trimLetterbox) trimLetterboxRect(bmp) else Rect(0, 0, bmp.width, bmp.height)
        val cw = contentRect.width().coerceAtLeast(1)
        val ch = contentRect.height().coerceAtLeast(1)

        // Safe cropped thumbnail bitmap (capped to 256px max side for 120Hz memory efficiency)
        val scale = (256f / maxOf(cw, ch)).coerceAtMost(1f)
        val tw = (cw * scale).roundToInt().coerceAtLeast(1)
        val th = (ch * scale).roundToInt().coerceAtLeast(1)
        val thumb = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        Canvas(thumb).drawBitmap(bmp, contentRect, Rect(0, 0, tw, th), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

        // Silky-smooth soft backdrop via bilinear 2-step downscale (no RenderScript!)
        val tiny = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        Canvas(tiny).drawBitmap(bmp, contentRect, Rect(0, 0, 20, 20), Paint(Paint.FILTER_BITMAP_FLAG))

        val domColor = extractDominantColor(tiny, fallbackColor)

        val result = ProcessedArt(contentRect, thumb, tiny, domColor)
        lastSourceId = gen
        lastWidth = bmp.width
        lastHeight = bmp.height
        lastTrimEnabled = trimLetterbox
        lastProcessed = result
        return result
    }

    /** Detects near-black letterbox/pillarbox borders (common in YouTube / YT Music thumbs). */
    fun trimLetterboxRect(bmp: Bitmap): Rect {
        val w = bmp.width
        val h = bmp.height
        if (w < 16 || h < 16) return Rect(0, 0, w, h)

        val maxTopBot = (h * 0.28f).toInt()
        val maxSide = (w * 0.22f).toInt()

        fun isRowDark(y: Int): Boolean {
            var brightCount = 0
            val samples = 9
            for (i in 1..samples) {
                val x = (w * i) / (samples + 1)
                val p = bmp.getPixel(x, y)
                val lum = (Color.red(p) * 0.299 + Color.green(p) * 0.587 + Color.blue(p) * 0.114)
                if (lum > 24.0) {
                    brightCount++
                    if (brightCount >= 2) return false
                }
            }
            return true
        }

        fun isColDark(x: Int): Boolean {
            var brightCount = 0
            val samples = 9
            for (i in 1..samples) {
                val y = (h * i) / (samples + 1)
                val p = bmp.getPixel(x, y)
                val lum = (Color.red(p) * 0.299 + Color.green(p) * 0.587 + Color.blue(p) * 0.114)
                if (lum > 24.0) {
                    brightCount++
                    if (brightCount >= 2) return false
                }
            }
            return true
        }

        var top = 0
        while (top < maxTopBot && isRowDark(top)) top += 2
        var bottom = h - 1
        while (bottom > h - 1 - maxTopBot && isRowDark(bottom)) bottom -= 2

        var left = 0
        while (left < maxSide && isColDark(left)) left += 2
        var right = w - 1
        while (right > w - 1 - maxSide && isColDark(right)) right -= 2

        val finalW = right - left + 1
        val finalH = bottom - top + 1
        return if (finalW >= w * 0.55f && finalH >= h * 0.42f) {
            Rect(left.coerceIn(0, w - 1), top.coerceIn(0, h - 1), (right + 1).coerceIn(1, w), (bottom + 1).coerceIn(1, h))
        } else {
            Rect(0, 0, w, h)
        }
    }

    private fun extractDominantColor(tiny: Bitmap, fallback: Int): Int {
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var weightSum = 0L
        for (y in 2 until tiny.height - 2) {
            for (x in 2 until tiny.width - 2) {
                val p = tiny.getPixel(x, y)
                val r = Color.red(p)
                val g = Color.green(p)
                val b = Color.blue(p)
                val maxC = maxOf(r, g, b)
                val minC = minOf(r, g, b)
                val sat = maxC - minC
                val weight = 1 + (sat / 18)
                rSum += r * weight
                gSum += g * weight
                bSum += b * weight
                weightSum += weight
            }
        }
        if (weightSum <= 0L) return fallback
        val r = (rSum / weightSum).toInt().coerceIn(0, 255)
        val g = (gSum / weightSum).toInt().coerceIn(0, 255)
        val b = (bSum / weightSum).toInt().coerceIn(0, 255)
        // Darken softly so white text always stays super legible
        val hsv = FloatArray(3)
        Color.RGBToHSV(r, g, b, hsv)
        hsv[1] = (hsv[1] * 0.9f).coerceIn(0.18f, 0.72f)
        hsv[2] = hsv[2].coerceIn(0.22f, 0.48f)
        return Color.HSVToColor(hsv)
    }

    fun computeCenterCropSrc(srcW: Int, srcH: Int, dstW: Float, dstH: Float, baseRect: Rect? = null): Rect {
        val bx = baseRect?.left ?: 0
        val by = baseRect?.top ?: 0
        val bw = baseRect?.width()?.coerceAtLeast(1) ?: srcW.coerceAtLeast(1)
        val bh = baseRect?.height()?.coerceAtLeast(1) ?: srcH.coerceAtLeast(1)
        val viewRatio = dstW / dstH.coerceAtLeast(1f)
        val bmpRatio = bw.toFloat() / bh.toFloat()
        return if (bmpRatio > viewRatio) {
            val cropW = (bh * viewRatio).toInt().coerceAtLeast(1)
            val left = bx + (bw - cropW) / 2
            Rect(left, by, left + cropW, by + bh)
        } else {
            val cropH = (bw / viewRatio).toInt().coerceAtLeast(1)
            val top = by + (bh - cropH) / 2
            Rect(bx, top, bx + bw, top + cropH)
        }
    }
}
