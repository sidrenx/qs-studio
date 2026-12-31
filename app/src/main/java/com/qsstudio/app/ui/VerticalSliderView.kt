package com.qsstudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.LinearGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Adaptive AxionOS / iOS-style capsule slider (Volume & Brightness).
 * Automatically adapts to ANY Bento size:
 *   - 1x2 / 2x2 (height >= width): Vertical capsule slider (drag up/down)
 *   - 2x1 / 4x1 (width > height):  Horizontal capsule slider (drag left/right)
 *   - 1x1 (nearly square):         Compact vertical fill + icon tap action
 */
class VerticalSliderView(
    context: Context,
    private val icon: BentoIcon
) : View(context) {

    var progress: Float = 0.45f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var cornerRadiusPx: Float = 999f
        set(value) {
            field = value
            invalidate()
        }

    var trackColor: Int = Color.parseColor("#E010171B")
        set(value) {
            field = value
            trackPaint.color = value
            invalidate()
        }

    var fillColor: Int = Color.parseColor("#B7DEFA")
        set(value) {
            field = value
            fillPaint.color = value
            invalidate()
        }

    var iconColorOnFill: Int = Color.parseColor("#0E1A22")
        set(value) {
            field = value
            invalidate()
        }

    var iconColorOnTrack: Int = Color.parseColor("#E8F2F7")
        set(value) {
            field = value
            invalidate()
        }

    var iconSizePx: Float = 22f * context.resources.displayMetrics.density
        set(value) {
            field = value
            invalidate()
        }

    var hapticsEnabled: Boolean = true
    var accidentalTouchGuard: Boolean = true
    var showPercentOnLarge: Boolean = false
    var sliderStyle: Int = 0 // 0=Capsule (Platform), 1=M3 Expressive (Axion 2.8)
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var iosStyle: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var iosIsBrightness: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var iosIsVolume: Boolean = false
    var onProgressChange: ((Float, Boolean) -> Unit)? = null
    var onProgressCommit: ((Float) -> Unit)? = null
    var onIconTap: (() -> Unit)? = null
    var onIosLongPress: (() -> Unit)? = null
    var isUserDragging: Boolean = false
        private set

    private val density = context.resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = trackColor }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 13f * density
    }
    private val clipPath = Path()
    private val rect = RectF()
    private val segRect = RectF()
    private val radii = FloatArray(8)
    private val iconDrawable = BentoIconDrawable(icon, iconColorOnFill, density = density)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var axisRejected = false
    private var lastHapticStep = -1
    private val iosHandler = Handler(Looper.getMainLooper())
    private var iosLongFired = false
    private var overStretchPx = 0f
    private val iosPath = Path()
    private val iosFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iosTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iosRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val iosWavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val iosLongRunnable = Runnable {
        if (iosStyle && !dragging) {
            iosLongFired = true
            if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
            animate().cancel()
            animate().scaleX(1.06f).scaleY(1.02f).setDuration(160L).start()
            onIosLongPress?.invoke()
        }
    }

    private val isHorizontal: Boolean get() = width > height * 1.25f

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val iconSize = iconSizePx.coerceIn(12f, minOf(w, h) * 0.58f)
        val half = (iconSize / 2f).toInt()

        if (iosStyle) {
            drawIosSlider(canvas, w, h, iconSize, half)
            return
        }

        if (sliderStyle == 1) {
            drawExpressiveSlider(canvas, w, h, iconSize, half)
            return
        }

        val maxR = minOf(w, h) / 2f
        val r = cornerRadiusPx.coerceIn(0f, maxR)

        rect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        // Track
        canvas.drawRect(rect, trackPaint)

        if (isHorizontal) {
            // Left-anchored horizontal fill bar (for 2x1 and 4x1 sliders)
            val fillRight = w * progress
            if (fillRight > 0f) {
                canvas.drawRect(0f, 0f, fillRight, h, fillPaint)
            }
            val iconCenterX = (h / 2f).coerceIn(iconSize / 2f, w / 2f)
            val iconCenterY = h / 2f
            iconDrawable.iconTint = if (fillRight >= iconCenterX) iconColorOnFill else iconColorOnTrack
            iconDrawable.setBounds(
                iconCenterX.toInt() - half, iconCenterY.toInt() - half,
                iconCenterX.toInt() + half, iconCenterY.toInt() + half
            )
            iconDrawable.draw(canvas)

            if (showPercentOnLarge) {
                val pct = "${(progress * 100f).roundToInt()}%"
                val tx = w - h * 0.55f
                textPaint.color = if (fillRight >= tx) iconColorOnFill else iconColorOnTrack
                canvas.drawText(pct, tx, iconCenterY + textPaint.textSize * 0.35f, textPaint)
            }
        } else {
            // Bottom-anchored vertical fill bar (for 1x2, 2x2, and 1x1)
            val fillTop = h * (1f - progress)
            if (fillTop < h) {
                canvas.drawRect(0f, fillTop, w, h, fillPaint)
            }
            val isSmallSquare = abs(w - h) < minOf(w, h) * 0.2f && !showPercentOnLarge
            val iconCenterX = w / 2f
            val iconCenterY = if (isSmallSquare) {
                h / 2f
            } else {
                val iconBottomMargin = (minOf(w, h) - iconSize) / 2f
                (h - iconBottomMargin - iconSize / 2f).coerceIn(iconSize / 2f, h - iconSize / 2f)
            }
            iconDrawable.iconTint = if (fillTop <= iconCenterY) iconColorOnFill else iconColorOnTrack
            iconDrawable.setBounds(
                iconCenterX.toInt() - half, iconCenterY.toInt() - half,
                iconCenterX.toInt() + half, iconCenterY.toInt() + half
            )
            iconDrawable.draw(canvas)

            if (showPercentOnLarge) {
                val pct = "${(progress * 100f).roundToInt()}%"
                val ty = (h * 0.24f).coerceAtLeast(textPaint.textSize + 8f)
                textPaint.color = if (fillTop <= ty) iconColorOnFill else iconColorOnTrack
                canvas.drawText(pct, iconCenterX, ty, textPaint)
            }
        }

        canvas.restore()
    }

    /** iOS 18–26 Liquid Glass capsule slider (white 16% track, white 92% fill). */
    private fun drawIosSlider(canvas: Canvas, w: Float, h: Float, iconSize: Float, half: Int) {
        val r = minOf(w, h) / 2f
        iosPath.reset()
        iosPath.addRoundRect(RectF(0f, 0f, w, h), r, r, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(iosPath)
        iosTrackPaint.color = Color.argb(41, 255, 255, 255) // #FFFFFF 16%
        iosFillPaint.color = Color.argb(235, 255, 255, 255) // #FFFFFF 92%
        canvas.drawRect(0f, 0f, w, h, iosTrackPaint)

        val fillTop: Float
        val fillBottom: Float
        if (isHorizontal) {
            val fillRight = w * progress.coerceIn(0f, 1f) + (overStretchPx.coerceAtMost(0f) * -0.2f)
            if (fillRight > 0f) canvas.drawRect(0f, 0f, fillRight.coerceAtMost(w), h, iosFillPaint)
            fillTop = 0f
            fillBottom = fillRight
        } else {
            fillTop = h * (1f - progress.coerceIn(0f, 1f)) - overStretchPx.coerceAtLeast(0f)
            fillBottom = h + if (overStretchPx < 0f) -overStretchPx * 0.1f else 0f
            if (fillTop < fillBottom) {
                canvas.drawRect(0f, fillTop, w, fillBottom, iosFillPaint)
            }
        }
        canvas.restore()

        // Subtle inner rim
        iosRimPaint.strokeWidth = 1f * density
        iosRimPaint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(Color.argb(97, 255, 255, 255), Color.argb(15, 255, 255, 255), Color.argb(46, 255, 255, 255)),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(iosPath, iosRimPaint)
        iosRimPaint.shader = null

        val iconCol = if (progress > 0.28f) Color.parseColor("#3A3A3C") else Color.argb(217, 255, 255, 255)
        iconDrawable.iconTint = iconCol

        if (isHorizontal) {
            val cx = (h / 2f).coerceIn(iconSize / 2f, w / 2f)
            val cy = h / 2f
            iconDrawable.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
            iconDrawable.draw(canvas)
        } else {
            val cx = w / 2f
            // 20dp above bottom edge for the 24dp icon
            val cy = (h - 20f * density - iconSize / 2f).coerceIn(iconSize / 2f, h - iconSize / 2f)
            iconDrawable.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
            iconDrawable.draw(canvas)

            if (iosIsBrightness) {
                // Animated sun rays around brightness glyph
                val phase = (SystemClock.uptimeMillis() % 2400L) / 2400f * 2f * kotlin.math.PI.toFloat()
                val pulse = 0.5f + 0.5f * kotlin.math.sin(phase)
                iosWavePaint.color = Color.argb((170 + 60 * pulse).toInt(), if (progress > 0.28f) 58 else 255, if (progress > 0.28f) 58 else 255, if (progress > 0.28f) 60 else 255)
                iosWavePaint.strokeWidth = 1.7f * density
                val r0 = iconSize * 0.62f
                val r1 = iconSize * (0.78f + 0.08f * pulse)
                for (i in 0 until 8) {
                    val a = i * (Math.PI / 4.0) + 0.2
                    val ca = kotlin.math.cos(a).toFloat()
                    val sa = kotlin.math.sin(a).toFloat()
                    canvas.drawLine(cx + ca * r0, cy + sa * r0, cx + ca * r1, cy + sa * r1, iosWavePaint)
                }
                if (isShown) postInvalidateOnAnimation()
            } else if (iosIsVolume) {
                // 0–3 speaker waves driven by progress
                val waves = when {
                    progress <= 0.02f -> 0
                    progress < 0.34f -> 1
                    progress < 0.67f -> 2
                    else -> 3
                }
                iosWavePaint.color = if (progress > 0.28f) Color.parseColor("#3A3A3C") else Color.argb(217, 255, 255, 255)
                iosWavePaint.strokeWidth = 1.8f * density
                val startX = cx + iconSize * 0.42f
                for (i in 0 until waves) {
                    val rr = iconSize * (0.30f + i * 0.22f)
                    val rectW = android.graphics.RectF(startX - rr * 0.2f, cy - rr, startX + rr * 1.1f, cy + rr)
                    canvas.drawArc(rectW, -42f, 84f, false, iosWavePaint)
                }
            }
        }

        // Over-stretch indicator rim highlight
        if (kotlin.math.abs(overStretchPx) > 0.5f) {
            iosFillPaint.color = Color.argb(120, 255, 255, 255)
            val pad = 2f * density
            canvas.drawRoundRect(RectF(pad, pad, w - pad, h - pad), r, r, iosRimPaint.apply {
                color = Color.argb(120, 255, 255, 255)
                shader = null
                strokeWidth = 2f * density
            })
        }
    }

    /**
     * AxionOS 2.8 M3 Expressive slider tokens (AxQsTokens.Slider):
     *   TrackHeight=64dp, ThumbWidth=4dp, ThumbTrackGap=6dp, InsideCorner=2dp, CornerDivisor=3.333f.
     */
    private fun drawExpressiveSlider(canvas: Canvas, w: Float, h: Float, iconSize: Float, half: Int) {
        val gap = 6f * density
        val thumbThick = 4f * density
        val innerR = 2f * density
        val outerR = cornerRadiusPx.coerceAtMost(minOf(w, h) / 3.333f).coerceAtLeast(innerR)
        val edgePad = 3f * density
        val baseSidePad = 1.5f * density

        if (isHorizontal) {
            val minC = edgePad + thumbThick / 2f
            val maxC = (w - edgePad - thumbThick / 2f).coerceAtLeast(minC)
            val thumbCenter = minC + (maxC - minC) * progress
            val actRight = (thumbCenter - thumbThick / 2f - gap).coerceAtLeast(0f)
            val inactLeft = (thumbCenter + thumbThick / 2f + gap).coerceAtMost(w)

            if (actRight > 1f) {
                radii[0] = outerR; radii[1] = outerR; radii[2] = innerR; radii[3] = innerR
                radii[4] = innerR; radii[5] = innerR; radii[6] = outerR; radii[7] = outerR
                segRect.set(0f, 0f, actRight, h)
                clipPath.reset(); clipPath.addRoundRect(segRect, radii, Path.Direction.CW)
                canvas.drawPath(clipPath, fillPaint)
            }
            if (inactLeft < w - 1f) {
                radii[0] = innerR; radii[1] = innerR; radii[2] = outerR; radii[3] = outerR
                radii[4] = outerR; radii[5] = outerR; radii[6] = innerR; radii[7] = innerR
                segRect.set(inactLeft, 0f, w, h)
                clipPath.reset(); clipPath.addRoundRect(segRect, radii, Path.Direction.CW)
                canvas.drawPath(clipPath, trackPaint)
            }
            val distEdge = minOf(thumbCenter, w - thumbCenter)
            val curveInset = if (distEdge < outerR) {
                val dy = outerR - distEdge
                outerR - kotlin.math.sqrt((outerR * outerR - dy * dy).coerceAtLeast(0f))
            } else 0f
            val thumbInset = (baseSidePad + curveInset).coerceAtMost(h * 0.28f)
            segRect.set(thumbCenter - thumbThick / 2f, thumbInset, thumbCenter + thumbThick / 2f, h - thumbInset)
            canvas.drawRoundRect(segRect, thumbThick / 2f, thumbThick / 2f, fillPaint)

            val showOnActive = actRight >= iconSize + 14f * density
            val iconCx = if (showOnActive) (h / 2f).coerceIn(iconSize / 2f + 6f, (actRight - iconSize / 2f - 4f).coerceAtLeast(iconSize / 2f + 6f))
            else (w - h / 2f).coerceIn(inactLeft + iconSize / 2f + 4f, w - iconSize / 2f - 6f)
            iconDrawable.iconTint = if (showOnActive) iconColorOnFill else iconColorOnTrack
            iconDrawable.setBounds(iconCx.toInt() - half, (h / 2f).toInt() - half, iconCx.toInt() + half, (h / 2f).toInt() + half)
            iconDrawable.draw(canvas)
        } else {
            val minC = edgePad + thumbThick / 2f
            val maxC = (h - edgePad - thumbThick / 2f).coerceAtLeast(minC)
            val thumbCenter = minC + (maxC - minC) * (1f - progress)
            val inactBottom = (thumbCenter - thumbThick / 2f - gap).coerceAtLeast(0f)
            val actTop = (thumbCenter + thumbThick / 2f + gap).coerceAtMost(h)

            if (inactBottom > 1f) {
                radii[0] = outerR; radii[1] = outerR; radii[2] = outerR; radii[3] = outerR
                radii[4] = innerR; radii[5] = innerR; radii[6] = innerR; radii[7] = innerR
                segRect.set(0f, 0f, w, inactBottom)
                clipPath.reset(); clipPath.addRoundRect(segRect, radii, Path.Direction.CW)
                canvas.drawPath(clipPath, trackPaint)
            }
            if (actTop < h - 1f) {
                radii[0] = innerR; radii[1] = innerR; radii[2] = innerR; radii[3] = innerR
                radii[4] = outerR; radii[5] = outerR; radii[6] = outerR; radii[7] = outerR
                segRect.set(0f, actTop, w, h)
                clipPath.reset(); clipPath.addRoundRect(segRect, radii, Path.Direction.CW)
                canvas.drawPath(clipPath, fillPaint)
            }
            val distEdge = minOf(thumbCenter, h - thumbCenter)
            val curveInset = if (distEdge < outerR) {
                val dy = outerR - distEdge
                outerR - kotlin.math.sqrt((outerR * outerR - dy * dy).coerceAtLeast(0f))
            } else 0f
            val thumbInset = (baseSidePad + curveInset).coerceAtMost(w * 0.28f)
            segRect.set(thumbInset, thumbCenter - thumbThick / 2f, w - thumbInset, thumbCenter + thumbThick / 2f)
            canvas.drawRoundRect(segRect, thumbThick / 2f, thumbThick / 2f, fillPaint)

            val iconCx = w / 2f
            val activeSpace = h - actTop
            val showOnActive = activeSpace >= iconSize + 14f * density
            val iconCy = if (showOnActive) {
                (h - (minOf(w, h) - iconSize) / 2f - iconSize / 2f).coerceIn(actTop + iconSize / 2f + 2f, h - iconSize / 2f - 4f)
            } else {
                (inactBottom / 2f).coerceIn(iconSize / 2f + 6f, (inactBottom - iconSize / 2f - 2f).coerceAtLeast(iconSize / 2f + 6f))
            }
            iconDrawable.iconTint = if (showOnActive) iconColorOnFill else iconColorOnTrack
            iconDrawable.setBounds(iconCx.toInt() - half, iconCy.toInt() - half, iconCx.toInt() + half, iconCy.toInt() + half)
            iconDrawable.draw(canvas)

            if (showPercentOnLarge && inactBottom > textPaint.textSize + 14f * density) {
                val pct = "${(progress * 100f).roundToInt()}%"
                textPaint.color = iconColorOnTrack
                canvas.drawText(pct, iconCx, (h * 0.18f).coerceIn(textPaint.textSize + 8f, inactBottom - 8f), textPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragging = false
                axisRejected = false
                isUserDragging = false
                iosLongFired = false
                if (iosStyle) {
                    iosHandler.removeCallbacks(iosLongRunnable)
                    iosHandler.postDelayed(iosLongRunnable, 430L)
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                if (!accidentalTouchGuard) {
                    isUserDragging = true
                    animate().cancel()
                    animate().scaleX(0.97f).scaleY(0.985f).setDuration(70L).start()
                    if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (axisRejected) return false
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                if (!dragging) {
                    if (accidentalTouchGuard) {
                        val along = if (isHorizontal) dx else dy
                        val perp = if (isHorizontal) dy else dx
                        if (perp > touchSlop * 1.05f && perp > along * 1.1f) {
                            axisRejected = true
                            parent?.requestDisallowInterceptTouchEvent(false)
                            return false
                        }
                        if (along > touchSlop * 1.2f && along > perp * 1.25f) {
                            dragging = true
                            isUserDragging = true
                            if (iosStyle) iosHandler.removeCallbacks(iosLongRunnable)
                            animate().cancel()
                            animate().scaleX(0.97f).scaleY(0.985f).setDuration(70L).start()
                            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    } else if ((if (isHorizontal) dx else dy) > touchSlop) {
                        dragging = true
                        isUserDragging = true
                    }
                }
                if (dragging) updateFromTouch(event.x, event.y, true)
                return true
            }
            MotionEvent.ACTION_UP -> {
                iosHandler.removeCallbacks(iosLongRunnable)
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
                if (iosLongFired) {
                    dragging = false
                    axisRejected = false
                    isUserDragging = false
                    iosLongFired = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                if (dragging) {
                    updateFromTouch(event.x, event.y, true)
                    if (iosStyle) {
                        settleOverStretch()
                        if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                    }
                    onProgressCommit?.invoke(progress)
                } else if (!axisRejected) {
                    val onIconZone = if (isHorizontal) {
                        event.x <= height.coerceAtMost((width * 0.30f).toInt())
                    } else {
                        val iconZoneH = minOf(width.toFloat(), height * 0.24f).coerceAtLeast(iconSizePx * 1.4f)
                        event.y >= height - iconZoneH
                    }
                    if (onIconZone && onIconTap != null) {
                        onIconTap?.invoke()
                        if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    } else if (!accidentalTouchGuard) {
                        updateFromTouch(event.x, event.y, true)
                        onProgressCommit?.invoke(progress)
                    }
                }
                dragging = false
                axisRejected = false
                isUserDragging = false
                lastHapticStep = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                iosHandler.removeCallbacks(iosLongRunnable)
                if (iosStyle) settleOverStretch()
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                dragging = false
                axisRejected = false
                isUserDragging = false
                lastHapticStep = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float, y: Float, fromUser: Boolean) {
        val rawP = if (isHorizontal) {
            x / width.toFloat().coerceAtLeast(1f)
        } else {
            1f - y / height.toFloat().coerceAtLeast(1f)
        }
        val p = rawP.coerceIn(0f, 1f)
        if (iosStyle) {
            overStretchPx = when {
                rawP > 1f -> ((rawP - 1f) * height * 0.35f).coerceAtMost(10f * density)
                rawP < 0f -> -((-rawP) * height * 0.12f).coerceAtMost(2f * density)
                else -> 0f
            }
            if (overStretchPx < 0f) scaleX = (1f + overStretchPx / width.coerceAtLeast(1).toFloat()).coerceAtLeast(0.94f)
            invalidate()
        }
        progress = p
        onProgressChange?.invoke(p, fromUser)

        if (hapticsEnabled) {
            val step = (p * 10f).toInt()
            if (iosStyle) {
                if (step != lastHapticStep) {
                    if (step == 0 || step == 10) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.rigid)
                    else BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                }
            } else if (step != lastHapticStep && (step == 0 || step == 10)) {
                BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
            } else if (step != lastHapticStep && step == 5) {
                BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
            }
            lastHapticStep = step
        }
    }

    private fun settleOverStretch() {
        if (overStretchPx == 0f) {
            scaleX = 1f
            return
        }
        val start = overStretchPx
        android.animation.ValueAnimator.ofFloat(start, 0f).apply {
            duration = 340L
            interpolator = android.view.animation.OvershootInterpolator(2.8f)
            addUpdateListener { va ->
                overStretchPx = va.animatedValue as Float
                scaleX = 1f
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        iosHandler.removeCallbacks(iosLongRunnable)
        super.onDetachedFromWindow()
    }
}
