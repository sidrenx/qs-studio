package com.qsstudio.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 120Hz Zero-GC Multi-Harmonic Album-Art Waveform Visualizer & Seekbar for One UI 9 / 9.5:
 * - Zero allocations inside onDraw() (Paths & LinearGradients cached by bounds + palette)
 * - 3-harmonic organic wave with raised-sine edge taper + soft ambient glow + under-wave gradient
 * - Smooth damped play <-> pause amplitude decay with continuous phase integration (no snap)
 * - Automatically halts animation invalidation when paused/flat or detached (zero idle CPU)
 */
class OneUiWaveformBar(
    context: Context,
    private val dark: Boolean,
    initialAccent: Int,
    val compactMode: Boolean = false,
    private val interactive: Boolean = true
) : View(context) {

    private val d = context.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var downX = 0f
    private var downY = 0f
    private var axisRejected = false
    private var lastHapticStep = -1

    var hapticsEnabled: Boolean = true
    var isDragging: Boolean = false
        private set

    var onProgressPreview: ((Float) -> Unit)? = null
    var onSeek: ((Float) -> Unit)? = null

    var accentColor: Int = initialAccent
        set(value) {
            if (field != value) {
                field = value
                cachedAccent = 0 // force cached shader rebuild
                invalidate()
            }
        }

    private var secondaryColor: Int = initialAccent

    fun setPalette(vibrant: Int, dominant: Int) {
        if (accentColor != vibrant || secondaryColor != dominant) {
            accentColor = vibrant
            secondaryColor = dominant
            cachedAccent = 0
            invalidate()
        }
    }

    var progress: Float = 0f
        set(value) {
            val c = value.coerceIn(0f, 1f)
            if (field != c) {
                field = c
                invalidate()
            }
        }

    private var ampFactor: Float = 0f
    private var ampAnim: ValueAnimator? = null
    private var phase: Float = 0.8f
    private var lastFrameMs: Long = 0L

    var isPlaying: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                animateAmplitude(if (value) 1f else 0f)
            }
        }

    private fun animateAmplitude(target: Float) {
        ampAnim?.cancel()
        if (!isAttachedToWindow) {
            ampFactor = target
            invalidate()
            return
        }
        val start = ampFactor
        ampAnim = ValueAnimator.ofFloat(start, target).apply {
            duration = if (target > start) 320L else 380L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { va ->
                ampFactor = va.animatedValue as Float
                invalidate()
            }
            start()
        }
        if (target > 0.01f) {
            lastFrameMs = SystemClock.uptimeMillis()
            postInvalidateOnAnimation()
        }
    }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = (if (compactMode) 1.8f else 2.6f) * d
    }
    private val waveFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val waveGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = (if (compactMode) 3.4f else 5.2f) * d
    }
    private val waveStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = (if (compactMode) 1.65f else 2.25f) * d
    }
    private val thumbHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbCorePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val wavePath = Path()
    private val fillPath = Path()

    private var cachedW = -1f
    private var cachedH = -1f
    private var cachedAccent = 0
    private var cachedSecondary = 0

    private fun ensureShaders(w: Float, h: Float, baseY: Float, maxAmp: Float) {
        if (w == cachedW && h == cachedH && accentColor == cachedAccent && secondaryColor == cachedSecondary) {
            return
        }
        cachedW = w
        cachedH = h
        cachedAccent = accentColor
        cachedSecondary = secondaryColor

        val rA = Color.red(accentColor)
        val gA = Color.green(accentColor)
        val bA = Color.blue(accentColor)
        val rS = Color.red(secondaryColor)
        val gS = Color.green(secondaryColor)
        val bS = Color.blue(secondaryColor)

        val topFill = Color.argb(if (compactMode) 132 else 172, rA, gA, bA)
        val botFill = Color.argb(12, rS, gS, bS)
        waveFillPaint.shader = LinearGradient(
            0f, (baseY - maxAmp).coerceAtLeast(0f),
            0f, baseY,
            topFill, botFill,
            Shader.TileMode.CLAMP
        )

        val strokeStart = if (dark) {
            Color.argb(242, ((rA + 255) / 2), ((gA + 255) / 2), ((bA + 255) / 2))
        } else {
            Color.argb(242, rA, gA, bA)
        }
        val strokeEnd = if (dark) Color.argb(248, 255, 255, 255) else Color.argb(240, rS, gS, bS)
        waveStrokePaint.shader = LinearGradient(
            0f, 0f, w, 0f,
            strokeStart, strokeEnd,
            Shader.TileMode.CLAMP
        )
        waveGlowPaint.color = Color.argb(if (compactMode) 56 else 72, rA, gA, bA)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val pad = (if (compactMode) 2f else 5.5f) * d
        val usable = (w - pad * 2f).coerceAtLeast(1f)
        val baseY = h * (if (compactMode) 0.78f else 0.72f)
        val maxAmp = (h * (if (compactMode) 0.56f else 0.48f)).coerceAtLeast(3f * d)
        val fx = pad + usable * progress

        ensureShaders(w, h, baseY, maxAmp)

        // Advance phase continuously without jump on pause/resume
        val now = SystemClock.uptimeMillis()
        if (ampFactor > 0.008f) {
            val dtSec = if (lastFrameMs > 0L) ((now - lastFrameMs).coerceIn(0L, 48L) / 1000f) else 0.008f
            phase = (phase + dtSec * 3.8f * (0.28f + 0.72f * ampFactor)) % (200f * PI.toFloat())
        }
        lastFrameMs = now

        // Unplayed track
        trackPaint.color = if (dark) Color.argb(60, 255, 255, 255) else Color.argb(48, 24, 28, 36)
        canvas.drawLine(fx, baseY, pad + usable, baseY, trackPaint)

        // Active multi-harmonic waveform
        if (fx > pad + 1.5f) {
            val activeLen = (fx - pad).coerceAtLeast(1f)
            val stepPx = (if (compactMode) 2.2f else 2.5f) * d
            val liveAmp = maxAmp * (0.12f + 0.88f * ampFactor)

            wavePath.reset()
            fillPath.reset()
            fillPath.moveTo(pad, baseY)

            var x = pad
            var first = true
            val twoPi = 2f * PI.toFloat()
            while (x <= fx) {
                val u = ((x - pad) / usable).coerceIn(0f, 1f)
                val localU = ((x - pad) / activeLen).coerceIn(0f, 1f)
                // Raised-sine edge taper so wave rises smoothly from start and tucks into the thumb
                val edgeEnv = sin(localU * PI.toFloat()).coerceIn(0f, 1f)
                val smoothEnv = edgeEnv * edgeEnv * (3f - 2f * edgeEnv)

                val h1 = sin(u * 13.5f - phase)
                val h2 = sin(u * 23.0f - phase * 1.48f + 1.1f) * 0.45f
                val h3 = sin(u * 36.5f - phase * 2.12f + 2.3f) * 0.20f
                val combined = ((h1 + h2 + h3) / 1.65f) * 0.5f + 0.5f
                val peak = (0.18f + 0.82f * combined.coerceIn(0f, 1f)) * smoothEnv
                val y = baseY - (liveAmp * peak)

                if (first) {
                    wavePath.moveTo(x, y)
                    fillPath.lineTo(x, y)
                    first = false
                } else {
                    wavePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
                x += stepPx
            }
            wavePath.lineTo(fx, baseY)
            fillPath.lineTo(fx, baseY)
            fillPath.close()

            if (ampFactor > 0.04f) {
                canvas.drawPath(fillPath, waveFillPaint)
                canvas.drawPath(wavePath, waveGlowPaint)
            }
            canvas.drawPath(wavePath, waveStrokePaint)

            if ((isPlaying || ampFactor > 0.01f) && isAttachedToWindow && isShown) {
                postInvalidateOnAnimation()
            }
        }

        // Glowing scrubber thumb (compact bar uses a tiny luminous tip dot)
        if (compactMode) {
            if (progress > 0.005f) {
                thumbHaloPaint.color = accentColor
                canvas.drawCircle(fx, baseY, 2.2f * d, thumbHaloPaint)
            }
        } else {
            val outerR = (if (isDragging) 6.0f else 4.4f) * d
            val innerR = (if (isDragging) 2.8f else 2.1f) * d
            thumbHaloPaint.color = Color.argb(if (isDragging) 110 else 64, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            canvas.drawCircle(fx, baseY, outerR * 1.45f, thumbHaloPaint)
            thumbHaloPaint.color = accentColor
            canvas.drawCircle(fx, baseY, outerR, thumbHaloPaint)
            thumbCorePaint.color = Color.WHITE
            canvas.drawCircle(fx, baseY, innerR, thumbCorePaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive) return false
        val pad = 5.5f * d
        val usable = (width - pad * 2f).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                isDragging = false
                axisRejected = false
                lastHapticStep = (progress * 12f).toInt()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (axisRejected) return false
                if (!isDragging) {
                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)
                    if (dy > slop && dy > dx * 1.15f) {
                        axisRejected = true
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                    if (dx > slop * 0.85f && dx >= dy * 1.1f) {
                        isDragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                if (isDragging) {
                    val next = ((event.x - pad) / usable).coerceIn(0f, 1f)
                    progress = next
                    onProgressPreview?.invoke(next)
                    if (hapticsEnabled) {
                        val step = (next * 12f).toInt()
                        if (step != lastHapticStep) {
                            lastHapticStep = step
                            BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (isDragging || (!axisRejected && abs(event.x - downX) <= slop && abs(event.y - downY) <= slop)) {
                    val next = ((event.x - pad) / usable).coerceIn(0f, 1f)
                    progress = next
                    onProgressPreview?.invoke(next)
                    onSeek?.invoke(next)
                    if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                }
                isDragging = false
                axisRejected = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                axisRejected = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrameMs = SystemClock.uptimeMillis()
        if (isPlaying) {
            ampFactor = 1f
            postInvalidateOnAnimation()
        }
    }

    override fun onDetachedFromWindow() {
        ampAnim?.cancel()
        ampAnim = null
        super.onDetachedFromWindow()
    }
}
