package com.qsstudio.app.ui

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Full-screen iOS 18-26 Liquid Glass Flashlight Intensity Slider overlay.
 *
 * Measurements scaled proportionally from a 390dp reference width:
 *  - Capsule container: 130 x 320 dp, 38 dp G2 squircle, 4 dp transparent segment gaps
 *  - Header: 36 dp flashlight glyph + 18 sp SemiBold title + 13 sp Regular "Level X of Y"
 *  - Backdrop: #73000000 (45% dim) + cross-window blur (~72dp) on API 31+
 *  - Active segment: #F2FFFFFF (95%), Inactive segment: #29FFFFFF (16%)
 *  - Specular rim: 1.0 dp diagonal gradient (#FFFFFF 38% -> 6% -> 18%)
 *  - Touch: relative vertical drag, rubber-band over-stretch (+10dp H / -2dp W),
 *           120ms segment cross-fade, API 34+ segment/threshold haptics.
 */
object IosTorchOverlay {

    private var activeRef: WeakReference<Dialog>? = null

    fun dismissActive() {
        runCatching { activeRef?.get()?.dismiss() }
        activeRef = null
    }

    fun show(
        context: Context,
        maxLevel: Int,
        initialLevel: Int,
        isCurrentlyOn: () -> Boolean,
        onSetLevel: (Int) -> Unit,
        onSavePreferredPercent: (Int) -> Unit = {},
        hapticsEnabled: Boolean = true,
        useActivityWindow: Boolean = false,
        isDark: Boolean = true,
        tinted: Boolean = false,
        onDismiss: () -> Unit = {}
    ): Dialog? {
        dismissActive()

        val dm = context.resources.displayMetrics
        val d = dm.density
        val isLandscape = dm.widthPixels > dm.heightPixels
        val shortDp = (minOf(dm.widthPixels, dm.heightPixels) / d).coerceAtLeast(320f)
        val scale = if (isLandscape) {
            (shortDp / 520f).coerceIn(0.62f, 0.84f)
        } else {
            (shortDp / 390f).coerceIn(0.82f, 1.25f)
        }
        fun dp(v: Float): Float = v * d * scale
        fun dpI(v: Float): Int = dp(v).roundToInt()

        val safeMax = maxLevel.coerceAtLeast(1)
        val hasLevels = safeMax > 1
        var curLevel = if (isCurrentlyOn()) initialLevel.coerceIn(1, safeMax) else 0

        val candidates = if (useActivityWindow) {
            intArrayOf(WindowManager.LayoutParams.TYPE_APPLICATION)
        } else {
            intArrayOf(
                2009, // TYPE_KEYGUARD_DIALOG (floats over shade & lockscreen inside SystemUI)
                2020, // TYPE_VOLUME_OVERLAY
                2008, // TYPE_SYSTEM_DIALOG
                2038  // TYPE_APPLICATION_OVERLAY
            )
        }

        for (winType in candidates) {
            val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen).apply {
                requestWindowFeature(Window.FEATURE_NO_TITLE)
                setCanceledOnTouchOutside(true)
            }
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(if (isDark) 0.45f else 0.24f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply {
                            blurBehindRadius = (72f * d).roundToInt().coerceIn(48, 120)
                        }
                    }
                }
            }

            val primaryCol = if (isDark) Color.WHITE else com.qsstudio.app.config.IosSemanticColors.darkInk()
            val secondaryCol = if (isDark) Color.argb(166, 235, 235, 245) else Color.argb(166, 28, 28, 30)
            val rootOverlay = FrameLayout(context).apply {
                setBackgroundColor(
                    if (isDark) Color.parseColor("#73000000")
                    else Color.argb(74, 232, 237, 244)
                )
                isClickable = true
                isFocusable = true
            }

            val contentCol = LinearLayout(context).apply {
                orientation = if (isLandscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = false
                alpha = 0f
                scaleX = 0.80f
                scaleY = 0.80f
            }

            val iconDrawable = BentoIconDrawable.forContext(context, BentoIcon.FLASHLIGHT, primaryCol, iosStyle = true)
            val beamHalo = View(context).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(if (isDark) Color.argb(90, 255, 245, 200) else Color.argb(110, 255, 210, 90))
                }
                alpha = if (curLevel > 0) (curLevel.toFloat() / safeMax.toFloat()).coerceIn(0.25f, 1f) else 0f
            }
            val iconView = ImageView(context).apply {
                setImageDrawable(iconDrawable)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val iconWrap = FrameLayout(context).apply {
                addView(beamHalo, FrameLayout.LayoutParams(dpI(52f), dpI(52f), Gravity.CENTER))
                addView(iconView, FrameLayout.LayoutParams(dpI(36f), dpI(36f), Gravity.CENTER))
            }

            val titleTv = TextView(context).apply {
                text = "Torch"
                setTextColor(primaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) 16.5f else 18f * scale)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
            }

            fun subtitleFor(level: Int): String = when {
                !hasLevels -> if (level > 0) "On" else "Off"
                level <= 0 -> "Off"
                else -> "Level $level of $safeMax"
            }

            val subtitleTv = TextView(context).apply {
                text = subtitleFor(curLevel)
                setTextColor(secondaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) 12.5f else 13f * scale)
                gravity = Gravity.CENTER
            }

            val headerCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(iconWrap, LinearLayout.LayoutParams(dpI(52f), dpI(52f)))
                addView(titleTv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpI(8f) })
                addView(subtitleTv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dpI(4f)
                    if (!isLandscape) bottomMargin = dpI(32f)
                })
            }

            val dismissWithAnim: () -> Unit = {
                contentCol.animate()
                    .alpha(0f)
                    .scaleX(0.84f)
                    .scaleY(0.84f)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction { runCatching { dialog.dismiss() } }
                    .start()
                rootOverlay.animate()
                    .alpha(0f)
                    .setDuration(180L)
                    .start()
            }

            rootOverlay.setOnClickListener { dismissWithAnim() }

            val capsuleHost: View
            val capsuleLp: LinearLayout.LayoutParams
            if (hasLevels) {
                val capsuleView = SegmentedTorchCapsuleView(
                    context = context,
                    maxLevel = safeMax,
                    initialLevel = curLevel,
                    scaleFactor = scale,
                    isDark = isDark,
                    tinted = tinted,
                    hapticsEnabled = hapticsEnabled,
                    onLevelChange = { newLvl ->
                        curLevel = newLvl
                        subtitleTv.text = subtitleFor(newLvl)
                        val haloAlpha = if (newLvl > 0) (newLvl.toFloat() / safeMax.toFloat()).coerceIn(0.25f, 1f) else 0f
                        beamHalo.animate().alpha(haloAlpha).setDuration(140L).start()
                        onSetLevel(newLvl)
                        if (newLvl > 0) {
                            val pct = ((newLvl.toFloat() / safeMax.toFloat()) * 100f).roundToInt().coerceIn(10, 100)
                            onSavePreferredPercent(pct)
                        }
                    }
                )
                val maxAllowedH = (dm.heightPixels * 0.78f).roundToInt()
                val capsuleW = dpI(130f)
                val capsuleH = (dpI(320f) + dpI(20f)).coerceAtMost(maxAllowedH)
                capsuleHost = capsuleView
                capsuleLp = LinearLayout.LayoutParams(capsuleW, capsuleH)
            } else {
                val toggleView = BinaryTorchCapsuleView(
                    context = context,
                    initialOn = curLevel > 0,
                    scaleFactor = scale,
                    hapticsEnabled = hapticsEnabled,
                    onToggle = { on ->
                        curLevel = if (on) 1 else 0
                        subtitleTv.text = subtitleFor(curLevel)
                        onSetLevel(curLevel)
                    }
                )
                capsuleHost = toggleView
                capsuleLp = LinearLayout.LayoutParams(dpI(130f), dpI(130f))
            }

            if (isLandscape) {
                contentCol.addView(capsuleHost, capsuleLp)
                contentCol.addView(headerCol, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dpI(28f) })
            } else {
                contentCol.addView(headerCol, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
                contentCol.addView(capsuleHost, capsuleLp)
            }

            rootOverlay.addView(contentCol, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ))

            var cleaned = false
            val cleanupOnce = {
                if (!cleaned) {
                    cleaned = true
                    runCatching { onDismiss() }
                    if (activeRef?.get() === dialog) {
                        activeRef = null
                    }
                }
            }
            dialog.setOnDismissListener { cleanupOnce() }

            val ok = runCatching {
                dialog.setContentView(rootOverlay)
                if (!useActivityWindow) dialog.window?.setType(winType)
                dialog.show()
                true
            }.getOrDefault(false)

            if (ok) {
                activeRef = WeakReference(dialog)
                contentCol.post {
                    com.qsstudio.app.config.MicroLogger.log(
                        "POPUP",
                        "OPEN tag=IosTorch winType=$winType dark=$isDark maxLvl=$safeMax curLvl=$curLevel content=${contentCol.width}x${contentCol.height} screen=${dm.widthPixels}x${dm.heightPixels}"
                    )
                }
                contentCol.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(280L)
                    .setInterpolator(OvershootInterpolator(1.05f))
                    .start()
                return dialog
            } else {
                cleanupOnce()
            }
        }
        return null
    }

    /**
     * Segmented G2-squircle flashlight slider (130 x 320 dp, 38 dp radius, 4 dp transparent gaps).
     * Uses relative vertical dragging + rubber-band stretch + 120ms segment cross-fade.
     */
    private class SegmentedTorchCapsuleView(
        context: Context,
        private val maxLevel: Int,
        initialLevel: Int,
        private val scaleFactor: Float,
        private val isDark: Boolean,
        private val tinted: Boolean,
        private val hapticsEnabled: Boolean,
        private val onLevelChange: (Int) -> Unit
    ) : View(context) {

        private val d = context.resources.displayMetrics.density
        private fun dp(v: Float): Float = v * d * scaleFactor

        private val gapPx = dp(4f)
        private val baseCornerPx = dp(38f)
        private val maxStretchYPx = dp(10f)
        private val maxShrinkXPx = dp(2f)

        private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(242, 255, 255, 255) // #FFFFFF @ 95%
        }
        private val baseInactiveCol = com.qsstudio.app.config.IosSemanticColors.sliderTrackFill(isDark, tinted)
        private val baseInactiveAlpha = Color.alpha(baseInactiveCol).toFloat()
        private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = baseInactiveCol
        }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f).coerceAtLeast(1f)
        }

        private val clipPath = Path()
        private val segRect = RectF()
        private var currentLevel = initialLevel.coerceIn(0, maxLevel)
        // Per-segment cross-fade fraction (0f = inactive, 1f = active)
        private val segAlpha = FloatArray(maxLevel) { i -> if (i < currentLevel) 1f else 0f }
        private val segAnims = arrayOfNulls<ValueAnimator>(maxLevel)

        private var downY = 0f
        private var dragStartLevel = 0f
        private var stretchY = 0f
        private val stretchSpring = BentoMotion.SpringRunner(
            stiffness = 380f,
            dampingRatio = 0.72f,
            valueThreshold = 0.15f,
            velocityThreshold = 2f,
            onUpdate = { v ->
                stretchY = v
                invalidate()
            }
        )

        init {
            isClickable = true
            isFocusable = true
        }

        private fun capsuleBounds(): RectF {
            val baseH = dp(320f).coerceAtMost(height.toFloat() - maxStretchYPx * 2f).coerceAtLeast(dp(160f))
            val baseW = dp(130f).coerceAtMost(width.toFloat()).coerceAtLeast(dp(80f))
            val stretchFrac = (abs(stretchY) / maxStretchYPx).coerceIn(0f, 1f)
            val w = baseW - maxShrinkXPx * stretchFrac
            val h = baseH + abs(stretchY)
            val left = (width - w) * 0.5f
            val top = (height - h) * 0.5f - stretchY * 0.35f
            return RectF(left, top, left + w, top + h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val bounds = capsuleBounds()
            val w = bounds.width()
            val h = bounds.height()
            if (w <= 0f || h <= 0f) return

            val strokeW = rimPaint.strokeWidth
            val inset = strokeW * 0.5f
            val r = (baseCornerPx - inset).coerceIn(0f, minOf(w, h) * 0.5f)
            buildSquirclePath(clipPath, bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset, r, 0.6f)

            canvas.save()
            canvas.clipPath(clipPath)

            val totalGaps = (maxLevel - 1) * gapPx
            val segH = ((h - totalGaps) / maxLevel.toFloat()).coerceAtLeast(4f)

            // Draw segments bottom-to-top (index 0 = level 1 at bottom)
            for (i in 0 until maxLevel) {
                val segBottom = bounds.bottom - i * (segH + gapPx)
                val segTop = segBottom - segH
                segRect.set(bounds.left, segTop, bounds.right, segBottom)

                val f = segAlpha[i].coerceIn(0f, 1f)
                // Always draw inactive base layer, then fade active white fill on top
                inactivePaint.alpha = (baseInactiveAlpha * (1f - f * 0.5f)).roundToInt()
                canvas.drawRect(segRect, inactivePaint)
                if (f > 0.01f) {
                    activePaint.alpha = (242f * f).roundToInt()
                    canvas.drawRect(segRect, activePaint)
                }
            }

            canvas.restore()

            // Specular diagonal inner rim (#FFFFFF 38% -> 6% -> 18%)
            rimPaint.shader = LinearGradient(
                bounds.left, bounds.top, bounds.right, bounds.bottom,
                intArrayOf(
                    Color.argb(97, 255, 255, 255),
                    Color.argb(15, 255, 255, 255),
                    Color.argb(46, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(clipPath, rimPaint)
            rimPaint.shader = null
        }

        private fun setLevel(newLvl: Int, fromDrag: Boolean) {
            val clamped = newLvl.coerceIn(0, maxLevel)
            if (clamped == currentLevel) return
            currentLevel = clamped
            for (i in 0 until maxLevel) {
                val target = if (i < clamped) 1f else 0f
                if (abs(segAlpha[i] - target) > 0.01f) {
                    segAnims[i]?.cancel()
                    val start = segAlpha[i]
                    segAnims[i] = ValueAnimator.ofFloat(start, target).apply {
                        duration = 120L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener { va ->
                            segAlpha[i] = va.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            }
            if (hapticsEnabled && fromDrag) {
                val haptic = if (clamped == 0 || clamped == maxLevel) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
                    } else HapticFeedbackConstants.VIRTUAL_KEY
                } else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                    } else HapticFeedbackConstants.CLOCK_TICK
                }
                runCatching { performHapticFeedback(haptic) }
            }
            onLevelChange(clamped)
            invalidate()
        }

        private fun snapStretchBack() {
            stretchSpring.snapTo(stretchY)
            stretchSpring.setTarget(0f)
        }


        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    stretchSpring.cancel()
                    downY = event.y
                    dragStartLevel = currentLevel.toFloat()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val baseH = dp(320f).coerceAtLeast(160f)
                    val deltaY = downY - event.y // drag up = positive
                    val rawLevel = dragStartLevel + (deltaY / baseH) * maxLevel.toFloat()
                    val clampedLevel = rawLevel.roundToInt().coerceIn(0, maxLevel)
                    setLevel(clampedLevel, fromDrag = true)

                    // Rubber-band over-stretch above max or below 0
                    val over = when {
                        rawLevel > maxLevel -> (rawLevel - maxLevel) * (baseH / maxLevel.toFloat())
                        rawLevel < 0f -> rawLevel * (baseH / maxLevel.toFloat())
                        else -> 0f
                    }
                    val damped = (over * 0.22f).coerceIn(-maxStretchYPx, maxStretchYPx)
                    if (abs(damped - stretchY) > 0.2f) {
                        stretchY = damped
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    snapStretchBack()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDetachedFromWindow() {
            stretchSpring.cancel()
            segAnims.forEach { it?.cancel() }
            super.onDetachedFromWindow()
        }
    }

    /** Binary ON/OFF glass capsule used when device hardware maxLevel <= 1. */
    private class BinaryTorchCapsuleView(
        context: Context,
        initialOn: Boolean,
        private val scaleFactor: Float,
        private val hapticsEnabled: Boolean,
        private val onToggle: (Boolean) -> Unit
    ) : View(context) {
        private val d = context.resources.displayMetrics.density
        private fun dp(v: Float): Float = v * d * scaleFactor
        private var isOn = initialOn
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f).coerceAtLeast(1f)
        }
        private val path = Path()

        init {
            isClickable = true
            isFocusable = true
            setOnClickListener {
                isOn = !isOn
                if (hapticsEnabled) {
                    val h = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
                    } else HapticFeedbackConstants.VIRTUAL_KEY
                    runCatching { performHapticFeedback(h) }
                }
                onToggle(isOn)
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val inset = rimPaint.strokeWidth * 0.5f
            val r = (dp(38f) - inset).coerceAtLeast(0f).coerceAtMost(minOf(width, height) * 0.5f)
            buildSquirclePath(path, inset, inset, width - inset, height - inset, r, 0.6f)
            fillPaint.color = if (isOn) Color.argb(242, 255, 255, 255) else Color.argb(41, 255, 255, 255)
            canvas.drawPath(path, fillPaint)
            rimPaint.shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(
                    Color.argb(97, 255, 255, 255),
                    Color.argb(15, 255, 255, 255),
                    Color.argb(46, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, rimPaint)
            rimPaint.shader = null
        }
    }
}
