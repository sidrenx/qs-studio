package com.qsstudio.app.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.sqrt
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator

/**
 * Shared spring-bounce click motion and crisp Android 12–17 haptic feedback helpers.
 * Includes AxionOS 2.8 AxPressFeedbackHelper area-interpolated press physics
 * (0.92f for 42dp² icons up to 0.98f for 328x220dp cards).
 * Zero external dependencies — runs smoothly at 120Hz inside SystemUI.
 */
object BentoMotion {

    private val pressInterpolator = DecelerateInterpolator(1.8f)
    private val releaseInterpolator = OvershootInterpolator(2.6f)
    private val axPressInterpolator = PathInterpolator(0.0f, 0.0f, 0.1f, 1.0f)
    private val axReleaseInterpolator = OvershootInterpolator(1.35f)
    private val popInterpolator = OvershootInterpolator(3.0f)
    /** Material 3 Expressive emphasized decelerate curve for spatial glides, reflow & page snapping. */
    val emphasizedDecel = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)
    /** Material 3 Expressive emphasized accelerate curve for crisp dismiss transitions. */
    val emphasizedAccel = PathInterpolator(0.3f, 0.0f, 0.8f, 0.15f)
    /** Soft spatial settle curve for drag-drop & resize morphing. */
    val spatialSpring = PathInterpolator(0.2f, 0.0f, 0.0f, 1.0f)
    @Volatile private var cachedVibrator: Vibrator? = null

    private const val AX_MIN_END_DP = 42.0f
    private const val AX_MAX_END_W_DP = 328.0f
    private const val AX_MAX_END_H_DP = 220.0f
    const val AX_MIN_SCALE = 0.92f
    const val AX_MAX_SCALE = 0.98f

    enum class HapticKind {
        TAP,
        TOGGLE_ON,
        TOGGLE_OFF,
        LONG_PRESS,
        TICK
    }

    /** iOS 18–26 haptic vocabulary mapped to Android HapticFeedbackConstants. */
    enum class IosHapticKind {
        light, medium, rigid, selection
    }

    /**
     * iOS Liquid Glass press physics: touch-down scales UP (default 1.05x) with spring-like
     * stiffness 500 / damping 0.8, release settles with stiffness 380 / damping 0.72.
     */
    fun attachIosPress(
        view: View,
        pressScale: Float = 1.05f,
        hapticsEnabled: () -> Boolean = { true },
        onDownHaptic: IosHapticKind? = IosHapticKind.light,
        onPressPoint: ((Float, Float) -> Unit)? = null,
        onPressStateChanged: ((Boolean) -> Unit)? = null
    ) {
        val downInterp = PathInterpolator(0.20f, 0.90f, 0.25f, 1f)
        val releaseInterp = OvershootInterpolator(2.1f)
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(pressScale)
                        .scaleY(pressScale)
                        .setDuration(135L)
                        .setInterpolator(downInterp)
                        .start()
                    onPressPoint?.invoke(event.x, event.y)
                    onPressStateChanged?.invoke(true)
                    if (onDownHaptic != null && hapticsEnabled()) performIosHaptic(v, onDownHaptic)
                }
                MotionEvent.ACTION_MOVE -> {
                    onPressPoint?.invoke(event.x, event.y)
                }
                MotionEvent.ACTION_UP -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(290L)
                        .setInterpolator(releaseInterp)
                        .start()
                    onPressStateChanged?.invoke(false)
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(200L)
                        .setInterpolator(downInterp)
                        .start()
                    onPressStateChanged?.invoke(false)
                }
            }
            false
        }
    }

    /** Crisp iOS Taptic-Engine haptic vocabulary mapped to Android 12–17 linear motor constants. */
    fun performIosHaptic(view: View, kind: IosHapticKind) {
        val flag = HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
        val constant = when (kind) {
            IosHapticKind.light -> if (Build.VERSION.SDK_INT >= 30) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.CONTEXT_CLICK
            }
            IosHapticKind.medium -> HapticFeedbackConstants.LONG_PRESS
            IosHapticKind.rigid -> if (Build.VERSION.SDK_INT >= 30) {
                HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
            } else {
                HapticFeedbackConstants.CONTEXT_CLICK
            }
            IosHapticKind.selection -> if (Build.VERSION.SDK_INT >= 34) {
                HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
        }
        val ok = runCatching { view.performHapticFeedback(constant, flag) }.getOrDefault(false)
        if (!ok) {
            val mapped = when (kind) {
                IosHapticKind.light -> HapticKind.TICK
                IosHapticKind.medium -> HapticKind.LONG_PRESS
                IosHapticKind.rigid -> HapticKind.TOGGLE_ON
                IosHapticKind.selection -> HapticKind.TICK
            }
            vibrateEffect(view.context, mapped)
        }
    }

    /** Matches AxionOS 2.8 AxPressFeedbackHelper.computeScaleRatio(). */
    fun computeAreaScale(view: View): Float {
        val d = view.resources.displayMetrics.density.coerceAtLeast(1f)
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0f || h <= 0f) return AX_MIN_SCALE
        val minArea = (AX_MIN_END_DP * d) * (AX_MIN_END_DP * d)
        val maxArea = (AX_MAX_END_W_DP * d) * (AX_MAX_END_H_DP * d)
        val area = w * h
        if (area <= minArea) return AX_MIN_SCALE
        if (area >= maxArea) return AX_MAX_SCALE
        val norm = (area - minArea) / (maxArea - minArea)
        return AX_MIN_SCALE + (AX_MAX_SCALE - AX_MIN_SCALE) * axPressInterpolator.getInterpolation(norm)
    }

    /**
     * Attaches AxionOS 2.8 area-aware press scale (or falls back to fixed scale when disabled)
     * without intercepting clicks, long-clicks, or RippleDrawable touch states.
     */
    fun attachAxionPress(
        view: View,
        fallbackScale: Float = 0.92f,
        useAreaScale: () -> Boolean = { true },
        hapticsEnabled: () -> Boolean = { true },
        onDownHaptic: HapticKind = HapticKind.TICK
    ) {
        view.setOnTouchListener { v, event ->
            val areaMode = useAreaScale()
            val target = if (areaMode) computeAreaScale(v) else fallbackScale
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(target)
                        .scaleY(target)
                        .setDuration(if (areaMode) 95L else 75L)
                        .setInterpolator(if (areaMode) axPressInterpolator else pressInterpolator)
                        .start()
                    if (hapticsEnabled()) {
                        performHaptic(v, onDownHaptic)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.animate().cancel()
                    if (areaMode && v.scaleX > target + 0.015f) {
                        v.animate()
                            .scaleX(target)
                            .scaleY(target)
                            .setDuration(42L)
                            .setInterpolator(axPressInterpolator)
                            .withEndAction {
                                v.animate()
                                    .scaleX(1f)
                                    .scaleY(1f)
                                    .setDuration(210L)
                                    .setInterpolator(axReleaseInterpolator)
                                    .start()
                            }
                            .start()
                    } else {
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(if (areaMode) 210L else 220L)
                            .setInterpolator(if (areaMode) axReleaseInterpolator else releaseInterpolator)
                            .start()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(140L)
                        .setInterpolator(if (areaMode) axPressInterpolator else pressInterpolator)
                        .start()
                }
            }
            false
        }
    }

    /**
     * Attaches a springy press-down / bounce-back scale animation to any clickable View
     * without intercepting clicks, long-clicks, or RippleDrawable touch states.
     */
    fun attachSpringPress(
        view: View,
        pressScale: Float = 0.92f,
        hapticsEnabled: () -> Boolean = { true },
        onDownHaptic: HapticKind = HapticKind.TICK
    ) {
        attachAxionPress(
            view = view,
            fallbackScale = pressScale,
            useAreaScale = { false },
            hapticsEnabled = hapticsEnabled,
            onDownHaptic = onDownHaptic
        )
    }

    /** Triggers a crisp click pop animation right after a tap/toggle event without snapping back down. */
    fun pulsePop(view: View, peakScale: Float = 1.045f) {
        view.animate().cancel()
        view.animate()
            .scaleX(peakScale)
            .scaleY(peakScale)
            .setDuration(90L)
            .setInterpolator(pressInterpolator)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(190L)
                    .setInterpolator(popInterpolator)
                    .start()
            }
            .start()
    }

    /**
     * Plays crisp single-shot tactile haptic feedback using HapticFeedbackConstants,
     * falling back to Vibrator.vibrate(VibrationEffect) only when the view feedback fails.
     */
    fun performHaptic(view: View, kind: HapticKind) {
        val flag = HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
        val constant = when (kind) {
            HapticKind.TOGGLE_ON -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
            HapticKind.TOGGLE_OFF -> HapticFeedbackConstants.VIRTUAL_KEY
            HapticKind.LONG_PRESS -> HapticFeedbackConstants.LONG_PRESS
            HapticKind.TICK -> HapticFeedbackConstants.CLOCK_TICK
            HapticKind.TAP -> if (Build.VERSION.SDK_INT >= 23) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.VIRTUAL_KEY
        }
        val ok = runCatching { view.performHapticFeedback(constant, flag) }.getOrDefault(false)
        if (!ok) {
            vibrateEffect(view.context, kind)
        }
    }

    private fun vibrateEffect(context: Context, kind: HapticKind) {
        runCatching {
            val vib = cachedVibrator ?: (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.applicationContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.applicationContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            })?.also { cachedVibrator = it } ?: return
            if (!vib.hasVibrator()) return
            val effect = when (kind) {
                HapticKind.TICK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                HapticKind.TOGGLE_ON -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                HapticKind.TOGGLE_OFF -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                HapticKind.LONG_PRESS -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
                HapticKind.TAP -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            }
            vib.vibrate(effect)
        }
    }

    /**
     * 120Hz Choreographer SpringRunner press/release physics for One UI 9 / 9.5 surfaces:
     * - Area-aware press compression (0.925f on small circles -> 0.968f on large cards)
     * - Velocity-preserving mid-flight retargeting on rapid taps
     * - Automatic detach cleanup so Choreographer callbacks never leak
     */
    fun attachOneUiSpringPress(
        view: View,
        pressedScale: Float? = null,
        pressStiffness: Float = 560f,
        pressDamping: Float = 0.86f,
        releaseStiffness: Float = 360f,
        releaseDamping: Float = 0.68f
    ) {
        val runner = SpringRunner(
            stiffness = pressStiffness,
            dampingRatio = pressDamping,
            valueThreshold = 0.0012f,
            velocityThreshold = 0.015f,
            onUpdate = { sc ->
                view.scaleX = sc
                view.scaleY = sc
            }
        )
        runner.snapTo(1f)
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                runner.snapTo(1f)
                v.scaleX = 1f
                v.scaleY = 1f
            }
        })
        view.setOnTouchListener { v, ev ->
            val downTarget = pressedScale ?: computeAreaScale(v).coerceIn(0.925f, 0.968f)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    runner.stiffness = pressStiffness
                    runner.dampingRatio = pressDamping
                    runner.setTarget(downTarget)
                }
                MotionEvent.ACTION_UP -> {
                    v.animate().cancel()
                    runner.stiffness = releaseStiffness
                    runner.dampingRatio = releaseDamping
                    runner.setTarget(1f)
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    runner.stiffness = 440f
                    runner.dampingRatio = 0.90f
                    runner.setTarget(1f)
                }
            }
            false
        }
    }

    /** Whisper-light haptic detent when crossing the 1-Swipe QQS <-> Full QS threshold. */
    fun performDetentHaptic(view: View, closing: Boolean = false) {
        val flag = HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
        val constant = if (Build.VERSION.SDK_INT >= 34) {
            if (closing) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            else HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        runCatching { view.performHapticFeedback(constant, flag) }
    }

    /**
     * Zero-dependency 120Hz VSYNC-locked damped harmonic spring solver (Choreographer).
     * Carries real swipe velocity, handles mid-flight retargeting cleanly, and uses
     * 2-substep semi-implicit Euler integration for stability at high stiffness.
     */
    class SpringRunner(
        var stiffness: Float = 380f,
        var dampingRatio: Float = 0.80f,
        private val valueThreshold: Float = 0.001f,
        private val velocityThreshold: Float = 0.01f,
        private val onUpdate: (Float) -> Unit,
        private val onEnd: (() -> Unit)? = null
    ) : Choreographer.FrameCallback {

        var value: Float = 0f
            private set
        var velocity: Float = 0f
            private set
        var target: Float = 0f
            private set
        var isRunning: Boolean = false
            private set

        private var lastFrameNs: Long = 0L

        fun snapTo(v: Float) {
            cancel()
            value = v
            target = v
            velocity = 0f
        }

        fun setTarget(newTarget: Float, initialVelocity: Float? = null) {
            target = newTarget
            if (initialVelocity != null) velocity = initialVelocity
            if (!isRunning) {
                isRunning = true
                lastFrameNs = 0L
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        fun impulse(velocityImpulse: Float, restTarget: Float = 0f) {
            target = restTarget
            velocity += velocityImpulse
            if (!isRunning) {
                isRunning = true
                lastFrameNs = 0L
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        fun cancel() {
            if (isRunning) {
                isRunning = false
                Choreographer.getInstance().removeFrameCallback(this)
            }
            lastFrameNs = 0L
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning) return
            val dt = if (lastFrameNs == 0L) {
                1f / 120f
            } else {
                ((frameTimeNanos - lastFrameNs) * 1e-9f).coerceIn(0.001f, 0.032f)
            }
            lastFrameNs = frameTimeNanos

            val k = stiffness.coerceIn(40f, 1800f)
            val c = 2f * dampingRatio.coerceIn(0.25f, 1.5f) * sqrt(k)
            val subDt = dt * 0.5f

            // 2-substep semi-implicit Euler for unconditionally crisp 60–120Hz stability
            for (step in 0 until 2) {
                val force = k * (target - value) - c * velocity
                velocity += force * subDt
                value += velocity * subDt
            }

            if (abs(target - value) <= valueThreshold && abs(velocity) <= velocityThreshold) {
                value = target
                velocity = 0f
                isRunning = false
                lastFrameNs = 0L
                onUpdate(value)
                onEnd?.invoke()
            } else {
                onUpdate(value)
                if (isRunning) {
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }
        }
    }
}
