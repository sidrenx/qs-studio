package com.qsstudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Pure Canvas-drawn vector icons so SystemUI never hits cross-classloader
 * Resources.NotFoundException, scaling crisply to any icon size and DPI.
 * Every common Android / PixelOS / custom tile has its own distinct, clear icon.
 */
enum class BentoIcon {
    WIFI, BLUETOOTH, CELL, NETWORK_MODE, FLASHLIGHT, AIRPLANE, ROTATION, DARK_MODE, DND,
    HOTSPOT, LOCATION, BATTERY, SCREEN_RECORD, NIGHT_LIGHT, EXTRA_DIM,
    CAST, QUICK_SHARE, ALARM, AUTO_BRIGHTNESS, CAMERA, MIC,
    SOUND, MESSAGE_ENHANCE, SONG_SEARCH, DATA_SAVER, SYNC, HOME_CONTROLS, WALLET,
    VOLUME, VOLUME_MUTE, BRIGHTNESS, MUSIC, PHONE_DEVICE, PREV, PLAY, PAUSE, NEXT,
    VIBRATE, SILENT, EXPAND,
    EDIT, SETTINGS, MORE, QR, DOLBY, NFC, GRID
}

fun iconForSpec(spec: String): BentoIcon {
    val s = spec.lowercase().trim()
    val cls = if (s.startsWith("custom(")) s.substringAfterLast(".").removeSuffix(")") else s
    return when {
        s == "wifi" || s == "internet" -> BentoIcon.WIFI
        s == "bt" || s.contains("bluetooth") -> BentoIcon.BLUETOOTH
        s.contains("networkswitcher") || s.contains("networkmode") || s.contains("network_mode") -> BentoIcon.NETWORK_MODE
        s == "cell" || s.contains("mobile_data") -> BentoIcon.CELL
        cls.contains("vqe") || cls.contains("enhance") || cls.contains("message") -> BentoIcon.MESSAGE_ENHANCE
        cls.contains("soundsearch") || cls.contains("songsearch") -> BentoIcon.SONG_SEARCH
        cls.contains("sharing") || cls.contains("nearby") || cls.contains("quickshare") -> BentoIcon.QUICK_SHARE
        cls.contains("dolby") || cls.contains("spatial") || cls.contains("audioeffect") -> BentoIcon.DOLBY
        s == "saver" || s == "datasaver" || cls.contains("datasaver") -> BentoIcon.DATA_SAVER
        s == "sync" || cls.contains("sync") -> BentoIcon.SYNC
        s == "controls" || s == "devicecontrols" || cls.contains("devicecontrols") -> BentoIcon.HOME_CONTROLS
        s == "wallet" || cls.contains("wallet") -> BentoIcon.WALLET
        s == "flashlight" || s == "torch" || cls.contains("flashlight") || cls.contains("torch") -> BentoIcon.FLASHLIGHT
        s == "airplane" || s == "aeroplane" || cls.contains("airplane") -> BentoIcon.AIRPLANE
        s == "rotation" || cls.contains("rotat") -> BentoIcon.ROTATION
        s == "dark" || s == "inversion" || cls.contains("darkmode") || cls.contains("inversion") -> BentoIcon.DARK_MODE
        s == "dnd" || s == "modes" || s == "zen" || cls.contains("dnd") || cls.contains("zen") -> BentoIcon.DND
        s == "hotspot" || cls.contains("hotspot") || cls.contains("tether") -> BentoIcon.HOTSPOT
        s == "location" || cls.contains("location") -> BentoIcon.LOCATION
        s == "battery" || cls.contains("battery") -> BentoIcon.BATTERY
        s == "screenrecord" || s == "screen_record" || cls.contains("screenrecord") -> BentoIcon.SCREEN_RECORD
        s == "night" || s == "night_display" || cls.contains("nightlight") || cls.contains("nightdisplay") -> BentoIcon.NIGHT_LIGHT
        s == "reduce_brightness" || cls.contains("extradim") || cls.contains("reduce_brightness") -> BentoIcon.EXTRA_DIM
        s == "cast" || cls.contains("cast") -> BentoIcon.CAST
        s == "alarm" || cls.contains("alarm") -> BentoIcon.ALARM
        s == "auto_brightness" || cls.contains("autobrightness") -> BentoIcon.AUTO_BRIGHTNESS
        s == "cameratoggle" || s == "camera" || cls.contains("cameratoggle") -> BentoIcon.CAMERA
        s == "mictoggle" || s == "mic" || cls.contains("mictoggle") -> BentoIcon.MIC
        s == "sound" || s == "ringer" || cls.contains("ringer") -> BentoIcon.SOUND
        s == "qr" || s == "qr_code_scanner" || cls.contains("qrcode") || cls.contains("qrscanner") -> BentoIcon.QR
        s == "nfc" || cls.contains("nfc") -> BentoIcon.NFC
        else -> BentoIcon.GRID
    }
}

class BentoIconDrawable(
    private val icon: BentoIcon,
    var iconTint: Int = Color.WHITE,
    private val strokeDp: Float = 1.85f,
    private val density: Float = 2.5f,
    var cutoutColor: Int = 0,
    var iosStyle: Boolean = false
) : Drawable() {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val path = Path()
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = minOf(b.width(), b.height()).toFloat()
        if (size <= 0f) return
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val u = size / 24f // 24x24 virtual viewport

        strokePaint.color = iconTint
        strokePaint.strokeWidth = strokeDp
        fillPaint.color = iconTint
        textPaint.color = iconTint

        val bgContrast = if (cutoutColor != 0) cutoutColor
        else if (Color.luminance(iconTint) > 0.5) Color.parseColor("#182227") else Color.parseColor("#B7DEFA")

        canvas.save()
        canvas.translate(cx - 12f * u, cy - 12f * u)
        canvas.scale(u, u)

        if (iosStyle && drawIosSymbol(canvas, bgContrast)) {
            canvas.restore()
            return
        }

        when (icon) {
            BentoIcon.WIFI -> {
                rect.set(2f, 5.5f, 22f, 25.5f)
                canvas.drawArc(rect, 225f, 90f, false, strokePaint)
                rect.set(5.5f, 9.2f, 18.5f, 22.2f)
                canvas.drawArc(rect, 225f, 90f, false, strokePaint)
                rect.set(9f, 12.8f, 15f, 18.8f)
                canvas.drawArc(rect, 225f, 90f, false, strokePaint)
                canvas.drawCircle(12f, 18.1f, 1.55f, fillPaint)
            }

            BentoIcon.BLUETOOTH -> {
                path.reset()
                path.moveTo(7.5f, 7.5f)
                path.lineTo(16.5f, 16.5f)
                path.lineTo(12f, 20.8f)
                path.lineTo(12f, 3.2f)
                path.lineTo(16.5f, 7.5f)
                path.lineTo(7.5f, 16.5f)
                canvas.drawPath(path, strokePaint)
            }

            BentoIcon.CELL -> {
                // Classic Android Mobile Data up/down arrows (distinct from Network Mode bars)
                path.reset()
                path.moveTo(8.5f, 18.5f); path.lineTo(8.5f, 6f)
                path.moveTo(5.2f, 9.3f); path.lineTo(8.5f, 5.8f); path.lineTo(11.8f, 9.3f)
                path.moveTo(15.5f, 5.5f); path.lineTo(15.5f, 18f)
                path.moveTo(12.2f, 14.7f); path.lineTo(15.5f, 18.2f); path.lineTo(18.8f, 14.7f)
                canvas.drawPath(path, strokePaint)
            }

            BentoIcon.NETWORK_MODE -> {
                // Signal bars + crisp "5G" badge for Network Switcher tile
                canvas.drawLine(4.5f, 19f, 4.5f, 15.2f, strokePaint)
                canvas.drawLine(9.0f, 19f, 9.0f, 12.6f, strokePaint)
                canvas.drawLine(13.5f, 19f, 13.5f, 9.5f, strokePaint)
                canvas.drawLine(18.0f, 19f, 18.0f, 5.2f, strokePaint)
                textPaint.textSize = 5.8f
                canvas.drawText("5G", 7.8f, 9.0f, textPaint)
            }

            BentoIcon.FLASHLIGHT -> {
                path.reset()
                path.moveTo(8f, 3f); path.lineTo(16f, 3f)
                path.lineTo(16f, 6.8f); path.lineTo(14.2f, 9.6f)
                path.lineTo(14.2f, 20.5f); path.lineTo(9.8f, 20.5f)
                path.lineTo(9.8f, 9.6f); path.lineTo(8f, 6.8f)
                path.close()
                canvas.drawPath(path, fillPaint)
                fillPaint.color = bgContrast
                canvas.drawCircle(12f, 12.8f, 1.15f, fillPaint)
            }

            BentoIcon.AIRPLANE -> {
                path.reset()
                path.moveTo(21f, 15.5f); path.lineTo(21f, 13.5f)
                path.lineTo(13.5f, 9f); path.lineTo(13.5f, 4f)
                path.quadTo(13.5f, 2f, 12f, 2f)
                path.quadTo(10.5f, 2f, 10.5f, 4f)
                path.lineTo(10.5f, 9f); path.lineTo(3f, 13.5f)
                path.lineTo(3f, 15.5f); path.lineTo(10.5f, 13f)
                path.lineTo(10.5f, 18.5f); path.lineTo(8.5f, 20f)
                path.lineTo(8.5f, 21.5f); path.lineTo(12f, 20.5f)
                path.lineTo(15.5f, 21.5f); path.lineTo(15.5f, 20f)
                path.lineTo(13.5f, 18.5f); path.lineTo(13.5f, 13f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }

            BentoIcon.ROTATION -> {
                // Curved screen rotation arrows (distinct from Mobile Data straight arrows!)
                rect.set(4.5f, 4.5f, 19.5f, 19.5f)
                canvas.drawArc(rect, 200f, 120f, false, strokePaint)
                path.reset()
                path.moveTo(15f, 3.8f); path.lineTo(17.8f, 6.2f); path.lineTo(14.5f, 7.6f)
                canvas.drawPath(path, strokePaint)
                canvas.drawArc(rect, 20f, 120f, false, strokePaint)
                path.reset()
                path.moveTo(9f, 20.2f); path.lineTo(6.2f, 17.8f); path.lineTo(9.5f, 16.4f)
                canvas.drawPath(path, strokePaint)
                rect.set(9.8f, 8.8f, 14.2f, 15.2f)
                canvas.drawRoundRect(rect, 1f, 1f, strokePaint)
            }

            BentoIcon.DARK_MODE -> {
                // Classic contrast half-filled circle
                canvas.drawCircle(12f, 12f, 7.6f, strokePaint)
                rect.set(4.4f, 4.4f, 19.6f, 19.6f)
                canvas.drawArc(rect, -90f, 180f, true, fillPaint)
            }

            BentoIcon.DND -> {
                canvas.drawCircle(12f, 12f, 7.8f, strokePaint)
                canvas.drawLine(8f, 12f, 16f, 12f, strokePaint)
            }

            BentoIcon.HOTSPOT -> {
                rect.set(3.5f, 3.5f, 20.5f, 20.5f)
                canvas.drawArc(rect, 135f, 270f, false, strokePaint)
                rect.set(7f, 7f, 17f, 17f)
                canvas.drawArc(rect, 135f, 270f, false, strokePaint)
                canvas.drawCircle(12f, 12f, 1.85f, fillPaint)
            }

            BentoIcon.LOCATION -> {
                path.reset()
                path.moveTo(12f, 21f)
                path.cubicTo(12f, 21f, 5.5f, 14.8f, 5.5f, 9.8f)
                path.cubicTo(5.5f, 6.0f, 8.4f, 3f, 12f, 3f)
                path.cubicTo(15.6f, 3f, 18.5f, 6.0f, 18.5f, 9.8f)
                path.cubicTo(18.5f, 14.8f, 12f, 21f, 12f, 21f)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(12f, 9.8f, 2.2f, fillPaint)
            }

            BentoIcon.BATTERY -> {
                // Battery Saver: filled battery body with crisp '+' cutout
                rect.set(3.5f, 7f, 18.5f, 17f)
                canvas.drawRoundRect(rect, 2f, 2f, fillPaint)
                canvas.drawLine(20.5f, 10.2f, 20.5f, 13.8f, strokePaint)
                val oldColor = strokePaint.color
                strokePaint.color = bgContrast
                canvas.drawLine(8.5f, 12f, 13.5f, 12f, strokePaint)
                canvas.drawLine(11f, 9.5f, 11f, 14.5f, strokePaint)
                strokePaint.color = oldColor
            }

            BentoIcon.SCREEN_RECORD -> {
                canvas.drawCircle(12f, 12f, 8f, strokePaint)
                canvas.drawCircle(12f, 12f, 4.1f, fillPaint)
            }

            BentoIcon.NIGHT_LIGHT -> {
                path.reset()
                path.moveTo(16.5f, 14.5f)
                path.cubicTo(12.2f, 14.5f, 9.5f, 11.4f, 9.5f, 7.5f)
                path.cubicTo(9.5f, 6.2f, 9.8f, 5f, 10.4f, 4f)
                path.cubicTo(6.6f, 4.9f, 4f, 8.3f, 4f, 12.2f)
                path.cubicTo(4f, 16.9f, 7.8f, 20.5f, 12.4f, 20.5f)
                path.cubicTo(16f, 20.5f, 19.2f, 18.2f, 20.2f, 14.8f)
                path.cubicTo(19f, 14.6f, 17.8f, 14.5f, 16.5f, 14.5f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }

            BentoIcon.EXTRA_DIM -> {
                // Distinct low-brightness dimmed sun (small core + short dotted rays)
                canvas.drawCircle(12f, 12f, 3.2f, fillPaint)
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val px = (12f + 7.4f * Math.cos(rad)).toFloat()
                    val py = (12f + 7.4f * Math.sin(rad)).toFloat()
                    canvas.drawCircle(px, py, 1.05f, fillPaint)
                }
            }

            BentoIcon.CAST -> {
                rect.set(3f, 5f, 21f, 18f)
                canvas.drawRoundRect(rect, 2f, 2f, strokePaint)
                rect.set(1f, 12f, 13f, 24f)
                canvas.drawArc(rect, 270f, 90f, false, strokePaint)
                rect.set(3f, 14f, 10f, 21f)
                canvas.drawArc(rect, 270f, 90f, false, strokePaint)
            }

            BentoIcon.QUICK_SHARE -> {
                // Android Quick Share opposing arcs in circle
                canvas.drawCircle(12f, 12f, 8.2f, strokePaint)
                path.reset()
                path.moveTo(8f, 10f); path.lineTo(15.5f, 10f); path.lineTo(13.2f, 7.6f)
                path.moveTo(16f, 14f); path.lineTo(8.5f, 14f); path.lineTo(10.8f, 16.4f)
                canvas.drawPath(path, strokePaint)
            }

            BentoIcon.DATA_SAVER -> {
                // Broken ring with inner '+' (Android Data Saver icon)
                rect.set(4.5f, 4.5f, 19.5f, 19.5f)
                canvas.drawArc(rect, -60f, 210f, false, strokePaint)
                canvas.drawArc(rect, 175f, 100f, false, strokePaint)
                canvas.drawLine(12f, 8.8f, 12f, 15.2f, strokePaint)
                canvas.drawLine(8.8f, 12f, 15.2f, 12f, strokePaint)
            }

            BentoIcon.SYNC -> {
                rect.set(4.8f, 4.8f, 19.2f, 19.2f)
                canvas.drawArc(rect, 200f, 135f, false, strokePaint)
                path.reset()
                path.moveTo(16.8f, 4.4f); path.lineTo(18.6f, 7.6f); path.lineTo(15f, 7.8f)
                canvas.drawPath(path, strokePaint)
                canvas.drawArc(rect, 20f, 135f, false, strokePaint)
                path.reset()
                path.moveTo(7.2f, 19.6f); path.lineTo(5.4f, 16.4f); path.lineTo(9f, 16.2f)
                canvas.drawPath(path, strokePaint)
            }

            BentoIcon.HOME_CONTROLS -> {
                path.reset()
                path.moveTo(4f, 11.5f); path.lineTo(12f, 4.5f); path.lineTo(20f, 11.5f)
                path.lineTo(18f, 11.5f); path.lineTo(18f, 19.5f); path.lineTo(6f, 19.5f)
                path.lineTo(6f, 11.5f); path.close()
                canvas.drawPath(path, fillPaint)
            }

            BentoIcon.WALLET -> {
                rect.set(3.5f, 6f, 20.5f, 18.5f)
                canvas.drawRoundRect(rect, 2.2f, 2.2f, strokePaint)
                canvas.drawLine(3.8f, 10f, 20.2f, 10f, strokePaint)
                canvas.drawCircle(16.5f, 14f, 1.25f, fillPaint)
            }

            BentoIcon.ALARM -> {
                canvas.drawCircle(12f, 13f, 6.8f, strokePaint)
                canvas.drawLine(12f, 9.2f, 12f, 13f, strokePaint)
                canvas.drawLine(12f, 13f, 14.8f, 15f, strokePaint)
                canvas.drawLine(4.8f, 6.2f, 8f, 3.8f, strokePaint)
                canvas.drawLine(19.2f, 6.2f, 16f, 3.8f, strokePaint)
            }

            BentoIcon.BRIGHTNESS -> {
                canvas.drawCircle(12f, 12f, 3.7f, strokePaint)
                rect.set(8.3f, 8.3f, 15.7f, 15.7f)
                canvas.drawArc(rect, -90f, 180f, true, fillPaint)
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val sx = (12f + 6.3f * Math.cos(rad)).toFloat()
                    val sy = (12f + 6.3f * Math.sin(rad)).toFloat()
                    val ex = (12f + 8.7f * Math.cos(rad)).toFloat()
                    val ey = (12f + 8.7f * Math.sin(rad)).toFloat()
                    canvas.drawLine(sx, sy, ex, ey, strokePaint)
                }
            }

            BentoIcon.AUTO_BRIGHTNESS -> {
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val sx = (12f + 6.8f * Math.cos(rad)).toFloat()
                    val sy = (12f + 6.8f * Math.sin(rad)).toFloat()
                    val ex = (12f + 9f * Math.cos(rad)).toFloat()
                    val ey = (12f + 9f * Math.sin(rad)).toFloat()
                    canvas.drawLine(sx, sy, ex, ey, strokePaint)
                }
                canvas.drawCircle(12f, 12f, 5f, strokePaint)
                textPaint.textSize = 7.2f
                canvas.drawText("A", 12f, 14.6f, textPaint)
            }

            BentoIcon.CAMERA -> {
                rect.set(3f, 7f, 21f, 19f)
                canvas.drawRoundRect(rect, 2.5f, 2.5f, strokePaint)
                canvas.drawCircle(12f, 13f, 3.2f, strokePaint)
                canvas.drawLine(8.5f, 7f, 10f, 4.8f, strokePaint)
                canvas.drawLine(14f, 4.8f, 15.5f, 7f, strokePaint)
            }

            BentoIcon.MIC -> {
                rect.set(9f, 3.5f, 15f, 13.2f)
                canvas.drawRoundRect(rect, 3f, 3f, strokePaint)
                rect.set(6f, 8f, 18f, 16.8f)
                canvas.drawArc(rect, 0f, 180f, false, strokePaint)
                canvas.drawLine(12f, 16.8f, 12f, 20.5f, strokePaint)
            }

            BentoIcon.MESSAGE_ENHANCE -> {
                // Speech bubble with sparkle (matches PixelOS Message Enhancer icon!)
                path.reset()
                path.moveTo(4.5f, 5.5f); path.lineTo(19.5f, 5.5f)
                path.lineTo(19.5f, 15.5f); path.lineTo(9.5f, 15.5f)
                path.lineTo(5f, 19.5f); path.lineTo(5f, 15.5f)
                path.lineTo(4.5f, 15.5f); path.close()
                canvas.drawPath(path, strokePaint)
                // Sparkle star inside bubble
                canvas.drawLine(12f, 8f, 12f, 13f, strokePaint)
                canvas.drawLine(9.5f, 10.5f, 14.5f, 10.5f, strokePaint)
            }

            BentoIcon.SONG_SEARCH -> {
                // Sound wave + music note feel (distinct from Media Player)
                canvas.drawLine(5.5f, 10f, 5.5f, 14f, strokePaint)
                canvas.drawLine(9.5f, 6.5f, 9.5f, 17.5f, strokePaint)
                canvas.drawLine(13.5f, 9f, 13.5f, 15f, strokePaint)
                canvas.drawLine(17.5f, 5f, 17.5f, 19f, strokePaint)
            }

            BentoIcon.VOLUME -> {
                // Classic speaker + sound waves (distinct from Media Player music note!)
                path.reset()
                path.moveTo(4f, 9.2f); path.lineTo(7.8f, 9.2f)
                path.lineTo(12.2f, 5.5f); path.lineTo(12.2f, 18.5f)
                path.lineTo(7.8f, 14.8f); path.lineTo(4f, 14.8f)
                path.close()
                canvas.drawPath(path, fillPaint)
                rect.set(11.5f, 8.2f, 16.5f, 15.8f)
                canvas.drawArc(rect, -55f, 110f, false, strokePaint)
                rect.set(11.8f, 5.4f, 19.8f, 18.6f)
                canvas.drawArc(rect, -55f, 110f, false, strokePaint)
            }

            BentoIcon.MUSIC -> {
                // Classic music note for Media Player widget
                canvas.drawCircle(9f, 17.2f, 3.1f, fillPaint)
                canvas.drawLine(11.6f, 17.2f, 11.6f, 5.5f, strokePaint)
                path.reset()
                path.moveTo(11.6f, 5.5f)
                path.lineTo(18f, 7.4f)
                path.lineTo(18f, 10.4f)
                path.lineTo(11.6f, 8.7f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }

            BentoIcon.VOLUME_MUTE -> {
                path.reset()
                path.moveTo(4f, 9.2f); path.lineTo(7.8f, 9.2f)
                path.lineTo(12.2f, 5.5f); path.lineTo(12.2f, 18.5f)
                path.lineTo(7.8f, 14.8f); path.lineTo(4f, 14.8f)
                path.close()
                canvas.drawPath(path, fillPaint)
                canvas.drawLine(15.2f, 9.5f, 20.2f, 14.5f, strokePaint)
                canvas.drawLine(20.2f, 9.5f, 15.2f, 14.5f, strokePaint)
            }

            BentoIcon.VIBRATE -> {
                rect.set(8.2f, 4.5f, 15.8f, 19.5f)
                canvas.drawRoundRect(rect, 1.8f, 1.8f, strokePaint)
                path.reset()
                path.moveTo(5.2f, 8.2f); path.lineTo(3.6f, 10.6f); path.lineTo(5.2f, 13.0f); path.lineTo(3.6f, 15.4f)
                path.moveTo(18.8f, 8.2f); path.lineTo(20.4f, 10.6f); path.lineTo(18.8f, 13.0f); path.lineTo(20.4f, 15.4f)
                canvas.drawPath(path, strokePaint)
            }

            BentoIcon.SILENT -> {
                path.reset()
                path.moveTo(6.5f, 15.8f)
                path.lineTo(6.5f, 11.2f)
                path.cubicTo(6.5f, 7.8f, 8.8f, 5.4f, 12f, 5.4f)
                path.cubicTo(15.2f, 5.4f, 17.5f, 7.8f, 17.5f, 11.2f)
                path.lineTo(17.5f, 15.8f)
                path.lineTo(19.2f, 17.4f)
                path.lineTo(4.8f, 17.4f)
                path.close()
                canvas.drawPath(path, strokePaint)
                rect.set(9.8f, 16.4f, 14.2f, 20.6f)
                canvas.drawArc(rect, 0f, 180f, false, strokePaint)
                canvas.drawLine(4.5f, 4.5f, 19.5f, 19.5f, strokePaint)
            }

            BentoIcon.EXPAND -> {
                path.reset()
                path.moveTo(14.5f, 5f); path.lineTo(19f, 5f); path.lineTo(19f, 9.5f)
                path.moveTo(19f, 5f); path.lineTo(13.5f, 10.5f)
                path.moveTo(9.5f, 19f); path.lineTo(5f, 19f); path.lineTo(5f, 14.5f)
                path.moveTo(5f, 19f); path.lineTo(10.5f, 13.5f)
                canvas.drawPath(path, strokePaint)
            }

            BentoIcon.SOUND -> {
                // Distinct bell icon for Sound/Ringer tile
                path.reset()
                path.moveTo(6.5f, 15.8f)
                path.lineTo(6.5f, 11.2f)
                path.cubicTo(6.5f, 7.8f, 8.8f, 5.4f, 12f, 5.4f)
                path.cubicTo(15.2f, 5.4f, 17.5f, 7.8f, 17.5f, 11.2f)
                path.lineTo(17.5f, 15.8f)
                path.lineTo(19.2f, 17.4f)
                path.lineTo(4.8f, 17.4f)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(12f, 4.1f, 1.05f, fillPaint)
                rect.set(9.8f, 16.4f, 14.2f, 20.6f)
                canvas.drawArc(rect, 0f, 180f, false, strokePaint)
            }

            BentoIcon.DOLBY -> {
                path.reset()
                path.moveTo(3f, 7f); path.lineTo(6f, 7f)
                rect.set(2.5f, 7f, 11f, 17f)
                path.arcTo(rect, -90f, 180f, false)
                path.lineTo(3f, 17f); path.close()
                canvas.drawPath(path, fillPaint)

                path.reset()
                path.moveTo(21f, 7f); path.lineTo(18f, 7f)
                rect.set(13f, 7f, 21.5f, 17f)
                path.arcTo(rect, -90f, -180f, false)
                path.lineTo(21f, 17f); path.close()
                canvas.drawPath(path, fillPaint)
            }

            BentoIcon.PHONE_DEVICE -> {
                rect.set(6.5f, 3f, 17.5f, 21f)
                canvas.drawRoundRect(rect, 2.2f, 2.2f, strokePaint)
                canvas.drawCircle(12f, 17.8f, 1f, fillPaint)
            }

            BentoIcon.PREV -> {
                canvas.drawRect(5.5f, 6f, 7.6f, 18f, fillPaint)
                path.reset()
                path.moveTo(18f, 6f); path.lineTo(9f, 12f); path.lineTo(18f, 18f); path.close()
                canvas.drawPath(path, fillPaint)
            }

            BentoIcon.NEXT -> {
                canvas.drawRect(16.4f, 6f, 18.5f, 18f, fillPaint)
                path.reset()
                path.moveTo(6f, 6f); path.lineTo(15f, 12f); path.lineTo(6f, 18f); path.close()
                canvas.drawPath(path, fillPaint)
            }

            BentoIcon.PLAY -> {
                path.reset()
                path.moveTo(7.5f, 5f); path.lineTo(19f, 12f); path.lineTo(7.5f, 19f); path.close()
                canvas.drawPath(path, fillPaint)
            }

            BentoIcon.PAUSE -> {
                rect.set(6.5f, 5f, 10.5f, 19f)
                canvas.drawRoundRect(rect, 1.2f, 1.2f, fillPaint)
                rect.set(13.5f, 5f, 17.5f, 19f)
                canvas.drawRoundRect(rect, 1.2f, 1.2f, fillPaint)
            }

            BentoIcon.EDIT -> {
                path.reset()
                path.moveTo(4f, 20f); path.lineTo(5f, 15f)
                path.lineTo(16f, 4f); path.lineTo(20f, 8f)
                path.lineTo(9f, 19f); path.close()
                canvas.drawPath(path, fillPaint)
            }

            BentoIcon.SETTINGS -> {
                for (i in 0 until 8) {
                    canvas.save()
                    canvas.rotate(i * 45f, 12f, 12f)
                    rect.set(10.3f, 3.5f, 13.7f, 6.8f)
                    canvas.drawRoundRect(rect, 0.9f, 0.9f, fillPaint)
                    canvas.restore()
                }
                canvas.drawCircle(12f, 12f, 6.2f, fillPaint)
                fillPaint.color = bgContrast
                canvas.drawCircle(12f, 12f, 2.7f, fillPaint)
            }

            BentoIcon.MORE -> {
                canvas.drawCircle(12f, 5.5f, 1.9f, fillPaint)
                canvas.drawCircle(12f, 12f, 1.9f, fillPaint)
                canvas.drawCircle(12f, 18.5f, 1.9f, fillPaint)
            }

            BentoIcon.QR -> {
                canvas.drawRect(4f, 4f, 10f, 10f, strokePaint)
                canvas.drawRect(14f, 4f, 20f, 10f, strokePaint)
                canvas.drawRect(4f, 14f, 10f, 20f, strokePaint)
                canvas.drawRect(14.5f, 14.5f, 17f, 17f, fillPaint)
                canvas.drawRect(18f, 18f, 20.5f, 20.5f, fillPaint)
            }

            BentoIcon.NFC -> {
                // Clean Samsung/Android NFC contactless rounded frame + bold 'N'
                rect.set(4.2f, 4.2f, 19.8f, 19.8f)
                canvas.drawRoundRect(rect, 3.6f, 3.6f, strokePaint)
                path.reset()
                path.moveTo(8.5f, 16.2f)
                path.lineTo(8.5f, 7.8f)
                path.lineTo(15.5f, 16.2f)
                path.lineTo(15.5f, 7.8f)
                canvas.drawPath(path, strokePaint)
            }

            BentoIcon.GRID -> {
                canvas.drawRect(4.5f, 4.5f, 10.5f, 10.5f, fillPaint)
                canvas.drawRect(13.5f, 4.5f, 19.5f, 10.5f, fillPaint)
                canvas.drawRect(4.5f, 13.5f, 10.5f, 19.5f, fillPaint)
                canvas.drawRect(13.5f, 13.5f, 19.5f, 19.5f, fillPaint)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        strokePaint.alpha = alpha
        fillPaint.alpha = alpha
        textPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        strokePaint.colorFilter = colorFilter
        fillPaint.colorFilter = colorFilter
        textPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private fun drawIosSymbol(canvas: Canvas, bgContrast: Int): Boolean {
        strokePaint.strokeWidth = 1.95f
        when (icon) {
            BentoIcon.ROTATION -> {
                rect.set(3.8f, 3.8f, 20.2f, 20.2f)
                canvas.drawArc(rect, -35f, 295f, false, strokePaint)
                path.reset()
                path.moveTo(16.6f, 4.4f); path.lineTo(19.4f, 6.9f); path.lineTo(15.6f, 8.2f)
                canvas.drawPath(path, strokePaint)
                rect.set(9.8f, 7.8f, 14.2f, 12.2f)
                canvas.drawArc(rect, 180f, 180f, false, strokePaint)
                rect.set(8.6f, 10.8f, 15.4f, 16.0f)
                canvas.drawRoundRect(rect, 1.5f, 1.5f, fillPaint)
                return true
            }
            BentoIcon.CAST -> {
                rect.set(3.4f, 5.2f, 15.8f, 14.8f)
                canvas.drawRoundRect(rect, 2.2f, 2.2f, strokePaint)
                rect.set(8.2f, 9.2f, 20.6f, 18.8f)
                val oldFill = fillPaint.color
                fillPaint.color = bgContrast
                canvas.drawRoundRect(rect, 2.2f, 2.2f, fillPaint)
                fillPaint.color = oldFill
                canvas.drawRoundRect(rect, 2.2f, 2.2f, strokePaint)
                return true
            }
            BentoIcon.DND -> {
                path.reset()
                path.moveTo(16.6f, 14.6f)
                path.cubicTo(12.0f, 14.6f, 9.2f, 11.4f, 9.2f, 7.3f)
                path.cubicTo(9.2f, 6.0f, 9.5f, 4.8f, 10.1f, 3.8f)
                path.cubicTo(6.3f, 4.8f, 3.8f, 8.2f, 3.8f, 12.3f)
                path.cubicTo(3.8f, 17.0f, 7.7f, 20.6f, 12.4f, 20.6f)
                path.cubicTo(16.2f, 20.6f, 19.4f, 18.1f, 20.4f, 14.7f)
                path.cubicTo(19.2f, 14.7f, 17.9f, 14.6f, 16.6f, 14.6f)
                path.close()
                canvas.drawPath(path, fillPaint)
                return true
            }
            BentoIcon.QUICK_SHARE -> {
                strokePaint.strokeWidth = 1.9f
                rect.set(3.2f, 3.8f, 20.8f, 21.4f)
                canvas.drawArc(rect, 130f, 280f, false, strokePaint)
                rect.set(6.4f, 7.0f, 17.6f, 18.2f)
                canvas.drawArc(rect, 132f, 276f, false, strokePaint)
                rect.set(9.5f, 10.1f, 14.5f, 15.1f)
                canvas.drawArc(rect, 135f, 270f, false, strokePaint)
                canvas.drawCircle(12f, 12.8f, 1.35f, fillPaint)
                return true
            }
            BentoIcon.FLASHLIGHT -> {
                rect.set(7.8f, 2.8f, 16.2f, 5.2f)
                canvas.drawRoundRect(rect, 1.1f, 1.1f, fillPaint)
                path.reset()
                path.moveTo(8.1f, 6.2f); path.lineTo(15.9f, 6.2f)
                path.lineTo(14.3f, 9.4f); path.lineTo(14.3f, 20.0f)
                path.quadTo(14.3f, 21.4f, 12.9f, 21.4f)
                path.lineTo(11.1f, 21.4f)
                path.quadTo(9.7f, 21.4f, 9.7f, 20.0f)
                path.lineTo(9.7f, 9.4f); path.close()
                canvas.drawPath(path, fillPaint)
                val oldFill = fillPaint.color
                fillPaint.color = bgContrast
                rect.set(10.8f, 11.4f, 13.2f, 15.4f)
                canvas.drawRoundRect(rect, 1.2f, 1.2f, fillPaint)
                fillPaint.color = oldFill
                canvas.drawCircle(12f, 12.5f, 0.72f, fillPaint)
                return true
            }
            BentoIcon.SCREEN_RECORD -> {
                strokePaint.strokeWidth = 1.65f
                canvas.drawCircle(12f, 12f, 8.6f, strokePaint)
                canvas.drawCircle(12f, 12f, 5.1f, fillPaint)
                return true
            }
            BentoIcon.BATTERY -> {
                strokePaint.strokeWidth = 1.65f
                rect.set(2.8f, 7.2f, 18.6f, 16.8f)
                canvas.drawRoundRect(rect, 2.8f, 2.8f, strokePaint)
                rect.set(20.1f, 10.2f, 21.6f, 13.8f)
                canvas.drawRoundRect(rect, 0.8f, 0.8f, fillPaint)
                rect.set(5.0f, 9.4f, 11.2f, 14.6f)
                canvas.drawRoundRect(rect, 1.2f, 1.2f, fillPaint)
                return true
            }
            BentoIcon.NIGHT_LIGHT -> {
                canvas.drawCircle(11.6f, 12.4f, 4.0f, fillPaint)
                strokePaint.strokeWidth = 1.75f
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val sx = (11.6f + 6.4f * Math.cos(rad)).toFloat()
                    val sy = (12.4f + 6.4f * Math.sin(rad)).toFloat()
                    val ex = (11.6f + 8.6f * Math.cos(rad)).toFloat()
                    val ey = (12.4f + 8.6f * Math.sin(rad)).toFloat()
                    canvas.drawLine(sx, sy, ex, ey, strokePaint)
                }
                val oldFill = fillPaint.color
                fillPaint.color = bgContrast
                canvas.drawCircle(13.2f, 11.0f, 2.6f, fillPaint)
                fillPaint.color = oldFill
                return true
            }
            BentoIcon.ALARM -> {
                strokePaint.strokeWidth = 1.8f
                canvas.drawCircle(12f, 13f, 6.8f, strokePaint)
                canvas.drawLine(12f, 9.2f, 12f, 13f, strokePaint)
                canvas.drawLine(12f, 13f, 14.8f, 14.6f, strokePaint)
                rect.set(3.4f, 4.0f, 8.6f, 9.2f)
                canvas.drawArc(rect, 190f, 110f, false, strokePaint)
                rect.set(15.4f, 4.0f, 20.6f, 9.2f)
                canvas.drawArc(rect, 240f, 110f, false, strokePaint)
                canvas.drawLine(6.8f, 18.8f, 5.2f, 20.4f, strokePaint)
                canvas.drawLine(17.2f, 18.8f, 18.8f, 20.4f, strokePaint)
                return true
            }
            BentoIcon.CAMERA -> {
                path.reset()
                path.moveTo(8.2f, 6.8f); path.lineTo(9.4f, 4.8f); path.lineTo(14.6f, 4.8f); path.lineTo(15.8f, 6.8f)
                path.close()
                canvas.drawPath(path, fillPaint)
                rect.set(3.0f, 6.6f, 21.0f, 18.8f)
                canvas.drawRoundRect(rect, 3.2f, 3.2f, fillPaint)
                val oldFill = fillPaint.color
                fillPaint.color = bgContrast
                canvas.drawCircle(12f, 12.8f, 3.8f, fillPaint)
                fillPaint.color = oldFill
                canvas.drawCircle(12f, 12.8f, 2.3f, fillPaint)
                return true
            }
            BentoIcon.AIRPLANE -> {
                path.reset()
                path.moveTo(12f, 2.6f)
                path.quadTo(13.3f, 2.6f, 13.3f, 4.5f)
                path.lineTo(13.3f, 8.8f)
                path.lineTo(20.6f, 13.2f)
                path.lineTo(20.6f, 15.2f)
                path.lineTo(13.3f, 12.8f)
                path.lineTo(13.3f, 17.8f)
                path.lineTo(16.0f, 19.6f)
                path.lineTo(16.0f, 21.1f)
                path.lineTo(12f, 19.9f)
                path.lineTo(8.0f, 21.1f)
                path.lineTo(8.0f, 19.6f)
                path.lineTo(10.7f, 17.8f)
                path.lineTo(10.7f, 12.8f)
                path.lineTo(3.4f, 15.2f)
                path.lineTo(3.4f, 13.2f)
                path.lineTo(10.7f, 8.8f)
                path.lineTo(10.7f, 4.5f)
                path.quadTo(10.7f, 2.6f, 12f, 2.6f)
                path.close()
                canvas.drawPath(path, fillPaint)
                return true
            }
            BentoIcon.DARK_MODE -> {
                strokePaint.strokeWidth = 1.85f
                canvas.drawCircle(12f, 12f, 7.8f, strokePaint)
                rect.set(4.2f, 4.2f, 19.8f, 19.8f)
                canvas.drawArc(rect, 90f, 180f, true, fillPaint)
                return true
            }
            BentoIcon.PREV -> {
                // SF Symbols backward.fill: twin rounded left triangles
                val oldJoin = strokePaint.strokeJoin
                strokePaint.strokeWidth = 1.6f
                strokePaint.strokeJoin = Paint.Join.ROUND
                path.reset()
                path.moveTo(11.6f, 7.0f); path.lineTo(4.2f, 12.0f); path.lineTo(11.6f, 17.0f); path.close()
                canvas.drawPath(path, fillPaint); canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(19.8f, 7.0f); path.lineTo(12.4f, 12.0f); path.lineTo(19.8f, 17.0f); path.close()
                canvas.drawPath(path, fillPaint); canvas.drawPath(path, strokePaint)
                strokePaint.strokeJoin = oldJoin
                return true
            }
            BentoIcon.NEXT -> {
                // SF Symbols forward.fill: twin rounded right triangles
                val oldJoin = strokePaint.strokeJoin
                strokePaint.strokeWidth = 1.6f
                strokePaint.strokeJoin = Paint.Join.ROUND
                path.reset()
                path.moveTo(4.2f, 7.0f); path.lineTo(11.6f, 12.0f); path.lineTo(4.2f, 17.0f); path.close()
                canvas.drawPath(path, fillPaint); canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(12.4f, 7.0f); path.lineTo(19.8f, 12.0f); path.lineTo(12.4f, 17.0f); path.close()
                canvas.drawPath(path, fillPaint); canvas.drawPath(path, strokePaint)
                strokePaint.strokeJoin = oldJoin
                return true
            }
            BentoIcon.PLAY -> {
                // SF Symbols play.fill: soft rounded triangle
                val oldJoin = strokePaint.strokeJoin
                strokePaint.strokeWidth = 2.0f
                strokePaint.strokeJoin = Paint.Join.ROUND
                path.reset()
                path.moveTo(7.4f, 5.6f); path.lineTo(18.6f, 12.0f); path.lineTo(7.4f, 18.4f); path.close()
                canvas.drawPath(path, fillPaint); canvas.drawPath(path, strokePaint)
                strokePaint.strokeJoin = oldJoin
                return true
            }
            BentoIcon.PAUSE -> {
                // SF Symbols pause.fill: rounded twin capsules
                rect.set(6.2f, 5.0f, 10.4f, 19.0f)
                canvas.drawRoundRect(rect, 2.0f, 2.0f, fillPaint)
                rect.set(13.6f, 5.0f, 17.8f, 19.0f)
                canvas.drawRoundRect(rect, 2.0f, 2.0f, fillPaint)
                return true
            }
            else -> return false
        }
    }

    companion object {
        fun forContext(context: Context, icon: BentoIcon, tint: Int, iosStyle: Boolean = false): BentoIconDrawable =
            BentoIconDrawable(icon, tint, density = context.resources.displayMetrics.density, iosStyle = iosStyle)
    }
}
