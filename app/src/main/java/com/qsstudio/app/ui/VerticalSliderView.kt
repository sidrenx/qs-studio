package com.qsstudio.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import com.qsstudio.app.config.IosControlSpec
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Adaptive AxionOS / iOS-style capsule slider (Volume & Brightness).
 * Automatically adapts to ANY Bento size:
 * - 1x2 / 2x2 (height >= width): Vertical capsule slider (drag up/down)
 * - 2x1 / 4x1 (width > height): Horizontal capsule slider (drag left/right)
 * - 1x1 (nearly square): Compact vertical fill + icon tap action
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
                if (value) applyIosShadow(this, IosControlSpec.SHADOW_IDLE_ELEV_DP)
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
    var iosDark: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var iosTinted: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var oneUiStyle: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var oneUiDark: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var oneUiAccentColor: Int = Color.parseColor("#0381FE")
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var showOneUiPercent: Boolean = true
    var oneUiUseAccentFill: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var oneUiOpticalMode: Int = 1 // 0=Classic, 1=Borderless 9.0, 2=Mirror 9.5
        set(value) {
            if (field != value) {
                field = value
                lastOneUiOptMode = -1
                invalidate()
            }
        }
    var onProgressChange: ((Float, Boolean) -> Unit)? = null
    var onProgressCommit: ((Float) -> Unit)? = null
    var onIconTap: (() -> Unit)? = null
    var onIosLongPress: (() -> Unit)? = null
    var onOneUiLongPress: (() -> Unit)? = null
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
    private val muteIconDrawable by lazy { BentoIconDrawable(BentoIcon.VOLUME_MUTE, iconColorOnFill, density = density) }
    private val iosSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastIosDrawW = -1f
    private var lastIosDrawH = -1f
    private var lastIosDrawDark = true
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var downX = 0f
    private var downY = 0f
    private var dragStartProg = 0f
    private var iconBounceScale = 1f
    private var bounceAnim: ValueAnimator? = null
    private var lastEdgeBounce = 0
    private var dragging = false
    private var axisRejected = false
    private var lastHapticStep = -1
    private val iosHandler = Handler(Looper.getMainLooper())
    private var iosLongFired = false
    private var overStretchPx = 0f
    private var stretchStartSx = 1f
    private var stretchStartSy = 1f
    private var stretchStartTx = 0f
    private var stretchStartTy = 0f
    private val oneUiSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oneUiRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val oneUiDepthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private var lastOneUiW = -1f
    private var lastOneUiH = -1f
    private var lastOneUiDark = true
    private var lastOneUiOptMode = -1
    private val stretchSpring = BentoMotion.SpringRunner(
        stiffness = 380f,
        dampingRatio = 0.72f,
        valueThreshold = 0.002f,
        velocityThreshold = 0.02f,
        onUpdate = { f ->
            scaleX = stretchStartSx + (1f - stretchStartSx) * f
            scaleY = stretchStartSy + (1f - stretchStartSy) * f
            translationX = stretchStartTx * (1f - f)
            translationY = stretchStartTy * (1f - f)
        }
    )
    private val iosRimMatrix = Matrix()
    private val iosSpeakerPath = Path()
    private val iosWaveRect = RectF()
    private val iosSpeakerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iosPath = Path()
    private val iosFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iosTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iosRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val iosWavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val iosPreSwellRunnable = Runnable {
        if (iosStyle && !dragging && !iosLongFired) {
            applyIosShadow(this, IosControlSpec.SHADOW_PRESSED_ELEV_DP, 76)
            animate().cancel()
            animate().scaleX(1.045f).scaleY(1.022f).setDuration(150L).start()
        }
    }

    private fun triggerEndpointBounce() {
        bounceAnim?.cancel()
        bounceAnim = ValueAnimator.ofFloat(1.18f, 1f).apply {
            duration = 210L
            interpolator = OvershootInterpolator(2.2f)
            addUpdateListener { va ->
                iconBounceScale = va.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private val iosLongRunnable = Runnable {
        if (iosStyle && !dragging) {
            iosLongFired = true
            if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
            animate().cancel()
            animate().scaleX(1.06f).scaleY(1.03f).setDuration(140L).start()
            onIosLongPress?.invoke()
        } else if (oneUiStyle && !dragging && onOneUiLongPress != null) {
            iosLongFired = true
            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
            animate().cancel()
            animate().scaleX(0.96f).scaleY(0.96f).setDuration(120L).start()
            onOneUiLongPress?.invoke()
        }
    }

    private val isHorizontal: Boolean get() = width > height * 1.25f
    val isHorizontalSlider: Boolean get() = isHorizontal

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

        if (oneUiStyle) {
            drawOneUiSlider(canvas, w, h, iconSize, half)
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
        canvas.drawRect(rect, trackPaint)

        if (isHorizontal) {
            val fillRight = w * progress
            if (fillRight > 0f) canvas.drawRect(0f, 0f, fillRight, h, fillPaint)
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
            val fillTop = h * (1f - progress)
            if (fillTop < h) canvas.drawRect(0f, fillTop, w, h, fillPaint)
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

    /** iOS 18–26 Liquid Glass capsule slider with optical sheen, Light/Dark awareness & dynamic glyphs. */
    private fun drawIosSlider(canvas: Canvas, w: Float, h: Float, iconSize: Float, half: Int) {
        val strokeW = 1f * density
        val inset = strokeW * 0.5f
        if (w != lastIosDrawW || h != lastIosDrawH || iosDark != lastIosDrawDark) {
            lastIosDrawW = w; lastIosDrawH = h; lastIosDrawDark = iosDark
            val r = (minOf(w, h) * 0.5f - inset).coerceAtLeast(0f)
            buildSquirclePath(iosPath, inset, inset, w - inset, h - inset, r, 0.6f)
            iosSheenPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.argb(if (iosDark) 30 else 64, 255, 255, 255),
                    Color.argb(6, 255, 255, 255),
                    Color.argb(if (iosDark) 14 else 28, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            val rimTop = if (iosDark) 97 else 244
            val rimMid = if (iosDark) 15 else 140
            val rimBot = if (iosDark) 46 else 198
            iosRimPaint.strokeWidth = if (iosDark) strokeW else 1.25f * density
            iosRimPaint.shader = LinearGradient(
                inset, inset, w - inset, h - inset,
                intArrayOf(
                    Color.argb(rimTop, 255, 255, 255),
                    Color.argb(rimMid, 255, 255, 255),
                    Color.argb(rimBot, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        canvas.save()
        canvas.clipPath(iosPath)
        iosTrackPaint.color = com.qsstudio.app.config.IosSemanticColors.sliderTrackFill(iosDark, iosTinted)
        iosFillPaint.color = com.qsstudio.app.config.IosSemanticColors.sliderActiveFill(iosDark)
        canvas.drawRect(0f, 0f, w, h, iosTrackPaint)
        canvas.drawRect(0f, 0f, w, h, iosSheenPaint)

        val p = progress.coerceIn(0f, 1f)
        val fillTop = if (isHorizontal) 0f else h * (1f - p)
        val fillRight = if (isHorizontal) w * p else w
        if (isHorizontal) {
            if (fillRight > 0f) canvas.drawRect(0f, 0f, fillRight.coerceAtMost(w), h, iosFillPaint)
        } else {
            if (fillTop < h) canvas.drawRect(0f, fillTop, w, h, iosFillPaint)
        }
        canvas.restore()

        iosRimPaint.shader?.let { sh ->
            iosRimMatrix.reset()
            iosRimMatrix.setRotate(IosTiltLighting.lightX * 28f + IosTiltLighting.lightY * 12f, w * 0.5f, h * 0.5f)
            iosRimMatrix.postTranslate(IosTiltLighting.lightX * w * 0.12f, IosTiltLighting.lightY * h * 0.12f)
            sh.setLocalMatrix(iosRimMatrix)
        }
        if (!iosDark) {
            val prevSh = iosRimPaint.shader
            val prevW = iosRimPaint.strokeWidth
            iosRimPaint.shader = null
            iosRimPaint.strokeWidth = 2.0f * density
            iosRimPaint.color = Color.argb(26, 20, 26, 36)
            canvas.drawPath(iosPath, iosRimPaint)
            iosRimPaint.shader = prevSh
            iosRimPaint.strokeWidth = prevW
        }
        canvas.drawPath(iosPath, iosRimPaint)

        val cx = if (isHorizontal) (h / 2f).coerceIn(iconSize / 2f, w / 2f) else w / 2f
        val cy = if (isHorizontal) h / 2f else (h - 20f * density - iconSize / 2f).coerceIn(iconSize / 2f, h - iconSize / 2f)
        val coveredByFill = if (isHorizontal) fillRight >= cx else fillTop <= cy
        val iconCol = if (coveredByFill) {
            IosControlSpec.COLOR_SLIDER_DARK_ICON
        } else {
            if (iosDark) Color.argb(232, 255, 255, 255) else IosControlSpec.COLOR_DARK_INK
        }

        if (iosIsVolume) {
            canvas.save()
            if (iconBounceScale != 1f) canvas.scale(iconBounceScale, iconBounceScale, cx, cy)
            drawIosDynamicVolumeGlyph(canvas, cx, cy, iconSize, p, iconCol)
            canvas.restore()
            return
        }

        val activeDr = iconDrawable
        activeDr.iconTint = iconCol
        activeDr.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())

        if (iosIsBrightness) {
            canvas.save()
            val sunScale = (0.88f + 0.16f * p) * iconBounceScale
            canvas.translate(cx, cy)
            canvas.rotate(p * 65f)
            canvas.scale(sunScale, sunScale)
            canvas.translate(-cx, -cy)
            activeDr.draw(canvas)
            canvas.restore()
        } else if (iconBounceScale != 1f) {
            canvas.save()
            canvas.scale(iconBounceScale, iconBounceScale, cx, cy)
            activeDr.draw(canvas)
            canvas.restore()
        } else {
            activeDr.draw(canvas)
        }
    }

    /** Authentic iOS Control Center volume icon: progressive 0 -> 1 -> 2 -> 3 curved sound waves. */
    private fun drawIosDynamicVolumeGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, p: Float, tint: Int) {
        val u = size / 24f
        canvas.save()
        canvas.translate(cx - 12f * u, cy - 12f * u)
        canvas.scale(u, u)

        iosSpeakerFillPaint.color = tint
        iosSpeakerPath.reset()
        iosSpeakerPath.moveTo(3.2f, 9.2f)
        iosSpeakerPath.lineTo(6.8f, 9.2f)
        iosSpeakerPath.lineTo(11.0f, 5.4f)
        iosSpeakerPath.lineTo(11.0f, 18.6f)
        iosSpeakerPath.lineTo(6.8f, 14.8f)
        iosSpeakerPath.lineTo(3.2f, 14.8f)
        iosSpeakerPath.close()
        canvas.drawPath(iosSpeakerPath, iosSpeakerFillPaint)

        val baseA = Color.alpha(tint)
        iosWavePaint.strokeWidth = 1.85f
        if (p <= 0.02f) {
            iosWavePaint.color = tint
            canvas.drawLine(14.5f, 9.2f, 19.8f, 14.5f, iosWavePaint)
            canvas.drawLine(19.8f, 9.2f, 14.5f, 14.5f, iosWavePaint)
        } else {
            val w1 = ((p - 0.02f) / 0.16f).coerceIn(0f, 1f)
            val w2 = ((p - 0.32f) / 0.20f).coerceIn(0f, 1f)
            val w3 = ((p - 0.64f) / 0.22f).coerceIn(0f, 1f)
            val waves = floatArrayOf(w1, w2, w3)
            val radii = floatArrayOf(3.2f, 6.0f, 8.8f)
            for (i in 0..2) {
                val f = waves[i]
                if (f > 0.02f) {
                    iosWavePaint.color = Color.argb((baseA * f).roundToInt().coerceIn(0, 255), Color.red(tint), Color.green(tint), Color.blue(tint))
                    val r = radii[i]
                    iosWaveRect.set(11.6f - r, 12f - r, 11.6f + r, 12f + r)
                    canvas.drawArc(iosWaveRect, -48f, 96f, false, iosWavePaint)
                }
            }
        }
        canvas.restore()
    }

    /**
     * Samsung One UI 8.5 / 9.0 adaptive slider:
     * - C2 continuous squircle track with 1px anti-bleed outline stroke
     * - Crisp bright/accent active fill bar
     * - QuickStar 10.0 embedded numerical % readout (tabular numerals, auto contrast)
     */
    private fun drawOneUiGlyph(canvas: Canvas, cx: Float, cy: Float, iconSize: Float, half: Int, iconCol: Int) {
        if (iconSizePx <= 1f) return
        val p = progress.coerceIn(0f, 1f)
        if (icon == BentoIcon.VOLUME) {
            canvas.save()
            if (iconBounceScale != 1f) canvas.scale(iconBounceScale, iconBounceScale, cx, cy)
            drawIosDynamicVolumeGlyph(canvas, cx, cy, iconSize, p, iconCol)
            canvas.restore()
            return
        }
        iconDrawable.iconTint = iconCol
        iconDrawable.setBounds(
            cx.roundToInt() - half, cy.roundToInt() - half,
            cx.roundToInt() + half, cy.roundToInt() + half
        )
        if (icon == BentoIcon.BRIGHTNESS) {
            canvas.save()
            val sunScale = (0.88f + 0.16f * p) * iconBounceScale
            canvas.translate(cx, cy)
            canvas.rotate(p * 68f)
            canvas.scale(sunScale, sunScale)
            canvas.translate(-cx, -cy)
            iconDrawable.draw(canvas)
            canvas.restore()
        } else if (iconBounceScale != 1f) {
            canvas.save()
            canvas.scale(iconBounceScale, iconBounceScale, cx, cy)
            iconDrawable.draw(canvas)
            canvas.restore()
        } else {
            iconDrawable.draw(canvas)
        }
    }

    private fun drawOneUiSlider(canvas: Canvas, w: Float, h: Float, iconSize: Float, half: Int) {
        val rimInset = if (oneUiOpticalMode == 2) (if (oneUiDark) 0.55f else 0.65f) * density else 0f
        val l = rimInset
        val t = rimInset
        val right = w - rimInset
        val bot = h - rimInset
        val effW = (right - l).coerceAtLeast(1f)
        val effH = (bot - t).coerceAtLeast(1f)
        val maxR = minOf(effW, effH) * 0.5f
        val r = cornerRadiusPx.coerceIn(0f, maxR)

        if (w != lastOneUiW || h != lastOneUiH || oneUiDark != lastOneUiDark || oneUiOpticalMode != lastOneUiOptMode) {
            lastOneUiW = w
            lastOneUiH = h
            lastOneUiDark = oneUiDark
            lastOneUiOptMode = oneUiOpticalMode
            iosPath.reset()
            iosPath.addRoundRect(l, t, right, bot, r, r, Path.Direction.CW)
            when (oneUiOpticalMode) {
                2 -> {
                    oneUiSheenPaint.shader = LinearGradient(
                        l, t, right * 0.85f + l * 0.15f, bot,
                        intArrayOf(
                            Color.argb(if (oneUiDark) 36 else 74, 255, 255, 255),
                            Color.argb(if (oneUiDark) 6 else 14, 255, 255, 255),
                            Color.argb(if (oneUiDark) 16 else 32, 255, 255, 255)
                        ),
                        floatArrayOf(0f, 0.48f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    oneUiRimPaint.strokeWidth = (if (oneUiDark) 1.05f else 1.25f) * density
                    oneUiRimPaint.shader = LinearGradient(
                        l, t, right, bot,
                        intArrayOf(
                            Color.argb(if (oneUiDark) 128 else 242, 255, 255, 255),
                            Color.argb(if (oneUiDark) 20 else 108, 255, 255, 255),
                            Color.argb(if (oneUiDark) 56 else 188, 255, 255, 255)
                        ),
                        floatArrayOf(0f, 0.48f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                1 -> {
                    oneUiSheenPaint.shader = LinearGradient(
                        l, t, l, bot,
                        intArrayOf(
                            Color.argb(if (oneUiDark) 14 else 38, 255, 255, 255),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.55f),
                        Shader.TileMode.CLAMP
                    )
                    oneUiRimPaint.shader = null
                }
                else -> {
                    oneUiSheenPaint.shader = null
                    oneUiRimPaint.shader = null
                }
            }
        }

        val trackCol = com.qsstudio.app.config.OneUiSemanticColors.sliderTrack(oneUiDark, oneUiOpticalMode)
        val fillCol = com.qsstudio.app.config.OneUiSemanticColors.sliderFill(oneUiDark, oneUiAccentColor, oneUiUseAccentFill)
        val fillLight = com.qsstudio.app.config.QsConfig.isLightColor(fillCol)
        val onFillInk = if (fillLight) Color.parseColor("#161B22") else Color.WHITE
        val onTrackInk = com.qsstudio.app.config.OneUiSemanticColors.inactiveIcon(oneUiDark)

        canvas.save()
        canvas.clipPath(iosPath)
        iosTrackPaint.color = trackCol
        iosFillPaint.color = fillCol
        canvas.drawRect(0f, 0f, w, h, iosTrackPaint)
        if (oneUiSheenPaint.shader != null) {
            canvas.drawRect(0f, 0f, w, h, oneUiSheenPaint)
        }

        if (isHorizontal) {
            val minPillW = effH.coerceAtMost(effW)
            val fillRight = (l + minPillW + (effW - minPillW) * progress.coerceIn(0f, 1f)).coerceIn(l, right)
            if (progress > 0.005f) {
                segRect.set(l, t, fillRight, bot)
                canvas.drawRoundRect(segRect, r, r, iosFillPaint)
                if (!oneUiDark && !oneUiUseAccentFill) {
                    iosRimPaint.shader = null
                    iosRimPaint.strokeWidth = 0.9f * density
                    iosRimPaint.color = Color.argb(32, 20, 30, 46)
                    canvas.drawRoundRect(segRect, r, r, iosRimPaint)
                }
            }
            val iconCx = (l + effH * 0.5f).coerceIn(iconSize * 0.5f + 8f * density, w * 0.5f)
            val iconCy = h * 0.5f
            val iconCol = if (progress > 0.02f) onFillInk else onTrackInk
            drawOneUiGlyph(canvas, iconCx, iconCy, iconSize, half, iconCol)

            if (showOneUiPercent && w >= 120f * density) {
                val pct = "${(progress * 100f).roundToInt()}%"
                textPaint.textSize = 11.5f * density
                textPaint.isFakeBoldText = false
                textPaint.fontFeatureSettings = "tnum"
                val textW = textPaint.measureText(pct)
                val placeInsideFill = fillRight >= iconCx + half + textW + 26f * density
                val tx = if (placeInsideFill) {
                    (fillRight - 14f * density - textW * 0.5f)
                } else {
                    (right - 16f * density - textW * 0.5f)
                }
                val baseInk = if (placeInsideFill) onFillInk else onTrackInk
                textPaint.color = Color.argb(185, Color.red(baseInk), Color.green(baseInk), Color.blue(baseInk))
                val baseline = iconCy - (textPaint.descent() + textPaint.ascent()) * 0.5f
                canvas.drawText(pct, tx, baseline, textPaint)
            }
        } else {
            val minPillH = effW.coerceAtMost(effH)
            val fillH = (minPillH + (effH - minPillH) * progress.coerceIn(0f, 1f)).coerceIn(0f, effH)
            val fillTop = bot - fillH
            if (progress > 0.005f) {
                segRect.set(l, fillTop, right, bot)
                canvas.drawRoundRect(segRect, r, r, iosFillPaint)
                if (!oneUiDark && !oneUiUseAccentFill) {
                    iosRimPaint.shader = null
                    iosRimPaint.strokeWidth = 0.9f * density
                    iosRimPaint.color = Color.argb(32, 20, 30, 46)
                    canvas.drawRoundRect(segRect, r, r, iosRimPaint)
                }
            }
            val iconCx = w * 0.5f
            val iconCy = (bot - effW * 0.5f).coerceIn(iconSize * 0.5f + 6f * density, h - iconSize * 0.5f - 6f * density)
            val iconCol = if (progress > 0.02f) onFillInk else onTrackInk
            drawOneUiGlyph(canvas, iconCx, iconCy, iconSize, half, iconCol)

            if (showOneUiPercent && h >= 110f * density) {
                val pct = "${(progress * 100f).roundToInt()}%"
                textPaint.textSize = 11f * density
                textPaint.isFakeBoldText = false
                textPaint.fontFeatureSettings = "tnum"
                val ty = 22f * density
                val baseInk = if (fillTop <= ty) onFillInk else onTrackInk
                textPaint.color = Color.argb(185, Color.red(baseInk), Color.green(baseInk), Color.blue(baseInk))
                canvas.drawText(pct, iconCx, ty, textPaint)
            }
        }
        canvas.restore()

        if (oneUiOpticalMode == 2 && oneUiRimPaint.shader != null) {
            oneUiDepthPaint.strokeWidth = (if (oneUiDark) 1.5f else 1.85f) * density
            oneUiDepthPaint.color = if (oneUiDark) Color.argb(26, 0, 0, 0) else Color.argb(22, 20, 28, 40)
            canvas.drawPath(iosPath, oneUiDepthPaint)
            canvas.drawPath(iosPath, oneUiRimPaint)
        }
    }

    /** AxionOS 2.8 M3 Expressive slider tokens. */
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
                stretchSpring.cancel()
                downX = event.x
                downY = event.y
                dragStartProg = progress
                lastEdgeBounce = 0
                dragging = false
                axisRejected = false
                isUserDragging = false
                iosLongFired = false
                if (iosStyle) {
                    iosHandler.removeCallbacks(iosPreSwellRunnable)
                    iosHandler.removeCallbacks(iosLongRunnable)
                    iosHandler.postDelayed(iosPreSwellRunnable, 145L)
                    iosHandler.postDelayed(iosLongRunnable, IosControlSpec.LONG_PRESS_MORPH_MS)
                } else if (oneUiStyle && onOneUiLongPress != null) {
                    iosHandler.removeCallbacks(iosLongRunnable)
                    iosHandler.postDelayed(iosLongRunnable, 410L)
                }
                if (!accidentalTouchGuard || !isHorizontal) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (!accidentalTouchGuard) {
                    isUserDragging = true
                    animate().cancel()
                    animate().scaleX(if (iosStyle) 1.03f else 0.97f).scaleY(if (iosStyle) 1.015f else 0.985f).setDuration(70L).start()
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
                        iosHandler.removeCallbacks(iosPreSwellRunnable)
                        iosHandler.removeCallbacks(iosLongRunnable)
                            parent?.requestDisallowInterceptTouchEvent(false)
                            return false
                        }
                        if (along > touchSlop * 1.15f && along > perp * 1.2f) {
                            dragging = true
                        isUserDragging = true
                        downX = event.x
                        downY = event.y
                        dragStartProg = progress
                        iosHandler.removeCallbacks(iosPreSwellRunnable)
                        iosHandler.removeCallbacks(iosLongRunnable)
                        animate().cancel()
                        if (iosStyle) {
                            applyIosShadow(this, IosControlSpec.SHADOW_PRESSED_ELEV_DP, 72)
                            animate().scaleX(1.035f).scaleY(1.015f).setDuration(110L).start()
                            if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                        } else if (oneUiStyle) {
                            animate().scaleX(1.018f).scaleY(1.018f).setDuration(90L).start()
                            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                        } else {
                            animate().scaleX(0.97f).scaleY(0.985f).setDuration(70L).start()
                            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                        }
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    } else if ((if (isHorizontal) dx else dy) > touchSlop) {
                        dragging = true
                        isUserDragging = true
                        iosHandler.removeCallbacks(iosLongRunnable)
                    }
                }
                if (dragging) updateFromTouch(event.x, event.y, true)
                return true
            }
            MotionEvent.ACTION_UP -> {
                iosHandler.removeCallbacks(iosPreSwellRunnable)
                iosHandler.removeCallbacks(iosLongRunnable)
                animate().cancel()
                if (iosStyle) {
                    applyIosShadow(this, IosControlSpec.SHADOW_IDLE_ELEV_DP)
                    if (!dragging) {
                        animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).setDuration(220L).start()
                    }
                } else if (oneUiStyle) {
                    if (!dragging) {
                        animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).setDuration(200L).start()
                    }
                } else {
                    animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).setDuration(200L).start()
                }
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
                    } else if (oneUiStyle) {
                        settleOverStretch()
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
                iosHandler.removeCallbacks(iosPreSwellRunnable)
                iosHandler.removeCallbacks(iosLongRunnable)
                animate().cancel()
                if (iosStyle) {
                    applyIosShadow(this, IosControlSpec.SHADOW_IDLE_ELEV_DP)
                    settleOverStretch()
                } else if (oneUiStyle) {
                    settleOverStretch()
                } else {
                    animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).setDuration(150L).start()
                }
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
        val rawP = if (iosStyle || (oneUiStyle && dragging)) {
            if (isHorizontal) {
                dragStartProg + (x - downX) / width.toFloat().coerceAtLeast(1f)
            } else {
                dragStartProg + (downY - y) / height.toFloat().coerceAtLeast(1f)
            }
        } else if (isHorizontal) {
            x / width.toFloat().coerceAtLeast(1f)
        } else {
            1f - y / height.toFloat().coerceAtLeast(1f)
        }
        val p = rawP.coerceIn(0f, 1f)
        if (iosStyle && !isHorizontal && height > 0 && width > 0) {
            val maxStretch = 10f * density
            overStretchPx = when {
                rawP > 1f -> ((rawP - 1f) * height * 0.30f).coerceAtMost(maxStretch)
                rawP < 0f -> -((-rawP) * height * 0.30f).coerceAtMost(maxStretch)
                else -> 0f
            }
            val frac = (abs(overStretchPx) / maxStretch).coerceIn(0f, 1f)
            scaleY = 1f + (abs(overStretchPx) / height.toFloat()).coerceAtMost(0.065f)
            scaleX = (1f - (2f * density * frac) / width.toFloat()).coerceAtLeast(0.95f)
            translationY = -overStretchPx * 0.35f
        } else if (oneUiStyle && dragging && height > 0 && width > 0) {
            if (isHorizontal) {
                val maxStretch = 8f * density
                overStretchPx = when {
                    rawP > 1f -> ((rawP - 1f) * width * 0.28f).coerceAtMost(maxStretch)
                    rawP < 0f -> -((-rawP) * width * 0.28f).coerceAtMost(maxStretch)
                    else -> 0f
                }
                val frac = (abs(overStretchPx) / maxStretch).coerceIn(0f, 1f)
                scaleX = 1f + (abs(overStretchPx) / width.toFloat()).coerceAtMost(0.045f)
                scaleY = (1f - (1.8f * density * frac) / height.toFloat()).coerceAtLeast(0.96f)
                translationX = overStretchPx * 0.30f
                translationY = 0f
            } else {
                val maxStretch = 9f * density
                overStretchPx = when {
                    rawP > 1f -> ((rawP - 1f) * height * 0.28f).coerceAtMost(maxStretch)
                    rawP < 0f -> -((-rawP) * height * 0.28f).coerceAtMost(maxStretch)
                    else -> 0f
                }
                val frac = (abs(overStretchPx) / maxStretch).coerceIn(0f, 1f)
                scaleY = 1f + (abs(overStretchPx) / height.toFloat()).coerceAtMost(0.055f)
                scaleX = (1f - (2f * density * frac) / width.toFloat()).coerceAtLeast(0.955f)
                translationY = -overStretchPx * 0.32f
                translationX = 0f
            }
        }
        progress = p
        if (iosStyle || oneUiStyle) {
            if (p <= 0.005f && lastEdgeBounce != -1) {
                lastEdgeBounce = -1
                triggerEndpointBounce()
            } else if (p >= 0.995f && lastEdgeBounce != 1) {
                lastEdgeBounce = 1
                triggerEndpointBounce()
            } else if (p in 0.04f..0.96f) {
                lastEdgeBounce = 0
            }
        }
        onProgressChange?.invoke(p, fromUser)

        if (hapticsEnabled) {
            val step = (p * 10f).toInt()
            if (iosStyle) {
                if (step != lastHapticStep) {
                    if (step == 0 || step == 10) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.rigid)
                    else BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                }
            } else if (oneUiStyle && step != lastHapticStep) {
                if (step == 0 || step == 10) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                else BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
            } else if (step != lastHapticStep && (step == 0 || step == 10)) {
                BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
            } else if (step != lastHapticStep && step == 5) {
                BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
            }
            lastHapticStep = step
        }
    }

    private fun settleOverStretch() {
        stretchSpring.cancel()
        if (abs(overStretchPx) < 0.2f && scaleX == 1f && scaleY == 1f && translationX == 0f && translationY == 0f) {
            overStretchPx = 0f
            return
        }
        stretchStartSx = scaleX
        stretchStartSy = scaleY
        stretchStartTx = translationX
        stretchStartTy = translationY
        overStretchPx = 0f
        stretchSpring.snapTo(0f)
        stretchSpring.setTarget(1f)
    }

    override fun onDetachedFromWindow() {
        iosHandler.removeCallbacks(iosPreSwellRunnable)
        iosHandler.removeCallbacks(iosLongRunnable)
        stretchSpring.cancel()
        bounceAnim?.cancel()
        super.onDetachedFromWindow()
    }
}
