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
        val dominantColor: Int,
        val vibrantColor: Int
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

        // Safe cropped thumbnail bitmap (capped to 320px max side for crisp edge-to-edge art)
        val scale = (320f / maxOf(cw, ch)).coerceAtMost(1f)
        val tw = (cw * scale).roundToInt().coerceAtLeast(1)
        val th = (ch * scale).roundToInt().coerceAtLeast(1)
        val thumb = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        Canvas(thumb).drawBitmap(bmp, contentRect, Rect(0, 0, tw, th), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

        // Silky-smooth soft backdrop via bilinear downscale (no RenderScript!)
        val tiny = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        Canvas(tiny).drawBitmap(bmp, contentRect, Rect(0, 0, 20, 20), Paint(Paint.FILTER_BITMAP_FLAG))

        val domColor = extractDominantColor(tiny, fallbackColor)
        val vibColor = extractVibrantColor(tiny, Color.parseColor("#C95035"))

        val result = ProcessedArt(contentRect, thumb, tiny, domColor, vibColor)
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

        val maxTopBot = (h * 0.32f).toInt()
        val maxSide = (w * 0.24f).toInt()

        fun isRowDark(y: Int): Boolean {
            var brightCount = 0
            val samples = 11
            for (i in 1..samples) {
                val x = (w * i) / (samples + 1)
                val p = bmp.getPixel(x, y)
                val lum = (Color.red(p) * 0.299 + Color.green(p) * 0.587 + Color.blue(p) * 0.114)
                if (lum > 30.0) {
                    brightCount++
                    if (brightCount >= 2) return false
                }
            }
            return true
        }

        fun isColDark(x: Int): Boolean {
            var brightCount = 0
            val samples = 11
            for (i in 1..samples) {
                val y = (h * i) / (samples + 1)
                val p = bmp.getPixel(x, y)
                val lum = (Color.red(p) * 0.299 + Color.green(p) * 0.587 + Color.blue(p) * 0.114)
                if (lum > 30.0) {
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
        return if (finalW >= w * 0.52f && finalH >= h * 0.36f) {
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
                val sat = maxOf(r, g, b) - minOf(r, g, b)
                val weight = 1 + (sat / 18)
                rSum += r * weight
                gSum += g * weight
                bSum += b * weight
                weightSum += weight
            }
        }
        if (weightSum <= 0L) return fallback
        val hsv = FloatArray(3)
        Color.RGBToHSV(
            (rSum / weightSum).toInt().coerceIn(0, 255),
            (gSum / weightSum).toInt().coerceIn(0, 255),
            (bSum / weightSum).toInt().coerceIn(0, 255),
            hsv
        )
        hsv[1] = (hsv[1] * 0.9f).coerceIn(0.18f, 0.72f)
        hsv[2] = hsv[2].coerceIn(0.22f, 0.48f)
        return Color.HSVToColor(hsv)
    }

    /** Picks a rich, punchy button accent color from the artwork (for floating Play/Pause pill). */
    private fun extractVibrantColor(tiny: Bitmap, fallback: Int): Int {
        val hsv = FloatArray(3)
        var bestScore = -1f
        var bestColor = fallback
        for (y in 1 until tiny.height - 1) {
            for (x in 1 until tiny.width - 1) {
                val p = tiny.getPixel(x, y)
                Color.colorToHSV(p, hsv)
                val sat = hsv[1]
                val valB = hsv[2]
                if (valB < 0.28f || valB > 0.92f) continue
                val score = sat * 1.4f + (1f - kotlin.math.abs(valB - 0.62f)) * 0.5f
                if (score > bestScore && sat > 0.25f) {
                    bestScore = score
                    bestColor = p
                }
            }
        }
        if (bestScore < 0f) return fallback
        Color.colorToHSV(bestColor, hsv)
        hsv[1] = hsv[1].coerceIn(0.55f, 0.85f)
        hsv[2] = hsv[2].coerceIn(0.58f, 0.78f)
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
