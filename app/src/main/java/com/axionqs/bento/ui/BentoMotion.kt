package com.axionqs.bento.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * Shared spring-bounce click motion and crisp Android 12–17 haptic feedback helpers.
 * Zero external dependencies — runs smoothly at 120Hz inside SystemUI.
 */
object BentoMotion {

    private val pressInterpolator = DecelerateInterpolator(1.8f)
    private val releaseInterpolator = OvershootInterpolator(2.6f)

    enum class HapticKind {
        TAP,
        TOGGLE_ON,
        TOGGLE_OFF,
        LONG_PRESS,
        TICK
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
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(pressScale)
                        .scaleY(pressScale)
                        .setDuration(75L)
                        .setInterpolator(pressInterpolator)
                        .start()
                    if (hapticsEnabled()) {
                        performHaptic(v, onDownHaptic)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .setInterpolator(releaseInterpolator)
                        .start()
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(140L)
                        .setInterpolator(pressInterpolator)
                        .start()
                }
            }
            false // Never swallow touch so OnClick/OnLongClick/Ripple all work normally!
        }
    }

    /** Triggers a crisp click pop animation right after a tap/toggle event. */
    fun pulsePop(view: View, peakScale: Float = 1.05f) {
        view.animate().cancel()
        view.scaleX = 0.93f
        view.scaleY = 0.93f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(240L)
            .setInterpolator(OvershootInterpolator(3.0f))
            .start()
    }

    /**
     * Plays crisp tactile haptic feedback using HapticFeedbackConstants plus a
     * Vibrator.vibrate(VibrationEffect) fallback so ROM toggles never mute QS feel.
     */
    fun performHaptic(view: View, kind: HapticKind) {
        val flag = HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        val constant = when (kind) {
            HapticKind.TOGGLE_ON -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
            HapticKind.TOGGLE_OFF -> HapticFeedbackConstants.VIRTUAL_KEY
            HapticKind.LONG_PRESS -> HapticFeedbackConstants.LONG_PRESS
            HapticKind.TICK -> HapticFeedbackConstants.CLOCK_TICK
            HapticKind.TAP -> if (Build.VERSION.SDK_INT >= 23) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.VIRTUAL_KEY
        }
        val ok = runCatching { view.performHapticFeedback(constant, flag) }.getOrDefault(false)
        if (!ok || kind == HapticKind.TOGGLE_ON || kind == HapticKind.LONG_PRESS) {
            vibrateEffect(view.context, kind)
        }
    }

    private fun vibrateEffect(context: Context, kind: HapticKind) {
        runCatching {
            val vib: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator ?: return
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            }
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
}
