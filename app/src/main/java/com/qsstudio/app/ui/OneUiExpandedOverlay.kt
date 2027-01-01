package com.qsstudio.app.ui

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.qsstudio.app.config.OneUiSemanticColors
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.config.ThemePresets
import com.qsstudio.app.hook.SystemUiBridge
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Samsung One UI 8.5 / 9.0 Contextual Depth Overlays:
 * 1) Brightness Contextual Menu (long-press Brightness > 400ms):
 *    - Frosted C2 squircle (r=32dp) + 1px anti-bleed border + live blur
 *    - Brightness slider with live % readout
 *    - Adaptive Brightness, Extra Dim, and Eye Comfort Shield (Night Light) switches
 * 2) Vertical 4-Stream Modular Volume Mixer (90° pivot on Volume long-press > 400ms):
 *    - 4 side-by-side vertical capsule sliders: Media, Ringtone, Notifications, System
 *    - Live numerical % readouts above each column + 0%/100% limit bump haptics
 *    - Quick Ringer Mode selector (Sound / Vibrate / Mute) + Audio Output pill
 */
object OneUiExpandedOverlay {

    private var activeRef: WeakReference<Dialog>? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun dismissActive() {
        runCatching { activeRef?.get()?.dismiss() }
        activeRef = null
    }

    private fun captureScreenRect(anchor: View?): Rect? {
        if (anchor == null || !anchor.isAttachedToWindow || anchor.width <= 0 || anchor.height <= 0) return null
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + anchor.width, loc[1] + anchor.height)
    }

    private fun showCardDialog(
        context: Context,
        anchorRect: Rect?,
        cardBuilder: (dismissWithAnim: () -> Unit) -> View
    ): Dialog? {
        dismissActive()
        val d = context.resources.displayMetrics.density
        val candidates = intArrayOf(2009, 2020, 2008, 2038)

        for (winType in candidates) {
            val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen).apply {
                requestWindowFeature(Window.FEATURE_NO_TITLE)
                setCanceledOnTouchOutside(true)
            }
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.42f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply {
                            blurBehindRadius = (48f * d).roundToInt().coerceIn(32, 96)
                        }
                    }
                }
            }

            val rootOverlay = FrameLayout(context).apply {
                setBackgroundColor(Color.argb(105, 0, 0, 0))
                alpha = 0f
                isClickable = true
                isFocusable = true
            }

            var cardRef: View? = null
            var startTx = 0f
            var startTy = 0f
            var startSx = 0.80f
            var startSy = 0.80f
            var dismissing = false

            val dismissWithAnim: () -> Unit = {
                if (!dismissing) {
                    dismissing = true
                    val mv = cardRef
                    if (mv != null) {
                        mv.animate().cancel()
                        mv.animate()
                            .translationX(startTx)
                            .translationY(startTy)
                            .scaleX(startSx)
                            .scaleY(startSy)
                            .alpha(0f)
                            .setDuration(200L)
                            .setInterpolator(DecelerateInterpolator(1.6f))
                            .withEndAction { runCatching { dialog.dismiss() } }
                            .start()
                    } else {
                        runCatching { dialog.dismiss() }
                    }
                    rootOverlay.animate().alpha(0f).setDuration(200L).start()
                }
            }

            val card = cardBuilder(dismissWithAnim)
            cardRef = card
            rootOverlay.addView(
                card,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )

            var downY = 0f
            var swiping = false
            val dismissPx = 40f * d
            rootOverlay.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downY = ev.rawY; swiping = false; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = ev.rawY - downY
                        if (dy > 10f * d) {
                            swiping = true
                            card.translationY = dy * 0.65f
                            rootOverlay.alpha = (1f - dy / (dismissPx * 3.5f)).coerceIn(0.35f, 1f)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dy = ev.rawY - downY
                        if ((swiping && dy >= dismissPx) || (!swiping && abs(dy) < 12f * d)) {
                            dismissWithAnim()
                        } else {
                            card.animate().translationY(0f).setDuration(180L).start()
                            rootOverlay.animate().alpha(1f).setDuration(180L).start()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        card.animate().translationY(0f).setDuration(180L).start()
                        rootOverlay.animate().alpha(1f).setDuration(180L).start()
                        true
                    }
                    else -> false
                }
            }

            dialog.setOnDismissListener {
                if (activeRef?.get() === dialog) activeRef = null
            }

            val ok = runCatching {
                dialog.setContentView(rootOverlay)
                dialog.window?.setType(winType)
                dialog.show()
                true
            }.getOrDefault(false)

            if (ok) {
                activeRef = WeakReference(dialog)
                card.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        if (card.viewTreeObserver.isAlive) card.viewTreeObserver.removeOnPreDrawListener(this)
                        if (anchorRect != null && card.width > 0 && card.height > 0) {
                            val loc = IntArray(2)
                            card.getLocationOnScreen(loc)
                            startTx = anchorRect.exactCenterX() - (loc[0] + card.width * 0.5f)
                            startTy = anchorRect.exactCenterY() - (loc[1] + card.height * 0.5f)
                            startSx = (anchorRect.width().toFloat() / card.width.toFloat()).coerceIn(0.45f, 1.0f)
                            startSy = (anchorRect.height().toFloat() / card.height.toFloat()).coerceIn(0.45f, 1.0f)
                        } else {
                            startTx = 0f; startTy = 18f * d; startSx = 0.84f; startSy = 0.84f
                        }
                        card.translationX = startTx
                        card.translationY = startTy
                        card.scaleX = startSx
                        card.scaleY = startSy
                        card.alpha = 0.55f

                        rootOverlay.animate().alpha(1f).setDuration(220L).start()
                        // One UI Spring-Mass-Damper rebound (zeta ~ 0.65, 280ms rise + settle)
                        card.animate()
                            .translationX(0f)
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setDuration(300L)
                            .setInterpolator(OvershootInterpolator(1.15f))
                            .start()
                        return true
                    }
                })
                return dialog
            }
        }
        return null
    }

    /**
     * One UI 8.5 / 9.0 Dedicated Brightness Contextual Menu (bypasses Settings app).
     */
    fun showBrightnessMenu(
        context: Context,
        bridge: SystemUiBridge,
        anchorView: View?,
        isDark: Boolean,
        accentColor: Int,
        hapticsEnabled: Boolean = true,
        onChanged: () -> Unit = {}
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val isLand = dm.widthPixels > dm.heightPixels
        fun dp(v: Float): Int = (v * d).roundToInt()
        fun dpF(v: Float): Float = v * d

        val tokens = ThemePresets.OneUi85
        val anchorRect = captureScreenRect(anchorView)
        val primaryTxt = OneUiSemanticColors.primaryText(isDark)
        val secondaryTxt = OneUiSemanticColors.secondaryText(isDark)
        val cardFill = if (isDark) Color.argb(232, 26, 30, 36) else Color.argb(242, 246, 248, 252)
        val cardW = if (isLand) {
            (dm.widthPixels * 0.66f).roundToInt().coerceAtMost(dp(480f))
        } else {
            (dm.widthPixels * 0.90f).roundToInt().coerceAtMost(dp(384f))
        }
        val innerW = cardW - dp(36f)

        showCardDialog(context, anchorRect) { dismissWithAnim ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = IosGlassDrawable(cardFill, dpF(32f), 0.6f, tokens, d)
                setPadding(dp(18f), dp(18f), dp(18f), dp(16f))
                isClickable = true
                applyIosShadow(this, 20f, 96)
            }

            // Header row: Brightness title + Settings shortcut
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), 0, dp(2f), dp(14f))
            }
            hdr.addView(
                ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.BRIGHTNESS, accentColor))
                },
                LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(10f) }
            )
            hdr.addView(TextView(context).apply {
                text = "Brightness"
                setTextColor(primaryTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            hdr.addView(TextView(context).apply {
                text = "Settings"
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                setOnClickListener {
                    dismissWithAnim()
                    mainHandler.postDelayed({ bridge.openTileSettings("auto_brightness") }, 120L)
                }
            })
            card.addView(hdr, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))

            // Live horizontal One UI slider with % readout
            val slider = VerticalSliderView(context, BentoIcon.BRIGHTNESS).apply {
                oneUiStyle = true
                oneUiDark = isDark
                oneUiAccentColor = accentColor
                showOneUiPercent = true
                cornerRadiusPx = dpF(28f)
                this.hapticsEnabled = hapticsEnabled
                accidentalTouchGuard = false
                progress = bridge.getBrightnessProgress()
                onProgressChange = { p, fromUser ->
                    if (fromUser) {
                        bridge.setBrightnessProgress(p, forceWrite = false)
                        onChanged()
                    }
                }
                onProgressCommit = { p ->
                    bridge.setBrightnessProgress(p, forceWrite = true)
                    onChanged()
                }
            }
            card.addView(slider, LinearLayout.LayoutParams(innerW, dp(56f)).apply { bottomMargin = dp(14f) })

            fun addSwitchRow(
                title: String,
                subtitle: String,
                isChecked: () -> Boolean,
                onToggle: () -> Unit,
                dividerAbove: Boolean
            ): () -> Unit {
                if (dividerAbove) {
                    val div = View(context).apply { setBackgroundColor(OneUiSemanticColors.antiBleedStroke(isDark)) }
                    card.addView(div, LinearLayout.LayoutParams(innerW, (0.6f * d).roundToInt().coerceAtLeast(1)))
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4f), dp(12f), dp(2f), dp(12f))
                }
                val txtCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                txtCol.addView(TextView(context).apply {
                    text = title
                    setTextColor(primaryTxt)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                })
                txtCol.addView(TextView(context).apply {
                    text = subtitle
                    setTextColor(secondaryTxt)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2f), 0, 0)
                })
                val sw = OneUiToggleSwitch(context, accentColor, isDark).apply {
                    setChecked(isChecked(), animate = false)
                }
                val perform = {
                    onToggle()
                    if (hapticsEnabled) BentoMotion.performHaptic(row, BentoMotion.HapticKind.TOGGLE_ON)
                    sw.setChecked(isChecked(), animate = true)
                    onChanged()
                    mainHandler.postDelayed({
                        sw.setChecked(isChecked(), animate = true)
                        slider.progress = bridge.getBrightnessProgress()
                        onChanged()
                    }, 180L)
                }
                sw.setOnClickListener { perform() }
                row.setOnClickListener { perform() }
                row.addView(txtCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12f) })
                row.addView(sw, LinearLayout.LayoutParams(dp(48f), dp(28f)))
                card.addView(row, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))
                return { sw.setChecked(isChecked(), animate = true) }
            }

            addSwitchRow(
                title = "Adaptive brightness",
                subtitle = "Auto-adjust based on ambient light",
                isChecked = { bridge.isAutoBrightnessEnabled() },
                onToggle = { bridge.toggleAutoBrightness() },
                dividerAbove = false
            )
            addSwitchRow(
                title = "Extra dim",
                subtitle = "Dim display beyond minimum slider limit",
                isChecked = { bridge.readTileState("reduce_brightness").active },
                onToggle = { bridge.toggleTileDirect("reduce_brightness") },
                dividerAbove = true
            )
            addSwitchRow(
                title = "Eye comfort shield",
                subtitle = "Filter blue light with warmer tones",
                isChecked = { bridge.readTileState("night").active },
                onToggle = { bridge.toggleTileDirect("night") },
                dividerAbove = true
            )

            card
        }
    }

    /**
     * One UI 8.5 / 9.0 90° Pivoted Vertical 4-Stream Volume Mixer
     * (Media, Ringtone, Notifications, System) + Ringer Mode strip.
     */
    fun showVolumeMixer(
        context: Context,
        bridge: SystemUiBridge,
        anchorView: View?,
        isDark: Boolean,
        accentColor: Int,
        hapticsEnabled: Boolean = true,
        onChanged: () -> Unit = {}
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val isLand = dm.widthPixels > dm.heightPixels
        fun dp(v: Float): Int = (v * d).roundToInt()
        fun dpF(v: Float): Float = v * d

        val tokens = ThemePresets.OneUi85
        val anchorRect = captureScreenRect(anchorView)
        val primaryTxt = OneUiSemanticColors.primaryText(isDark)
        val secondaryTxt = OneUiSemanticColors.secondaryText(isDark)
        val cardFill = if (isDark) Color.argb(232, 26, 30, 36) else Color.argb(242, 246, 248, 252)
        val cardW = if (isLand) {
            (dm.widthPixels * 0.72f).roundToInt().coerceAtMost(dp(520f))
        } else {
            (dm.widthPixels * 0.90f).roundToInt().coerceAtMost(dp(384f))
        }
        val innerW = cardW - dp(36f)

        data class StreamDef(val streamType: Int, val label: String, val icon: BentoIcon)
        val streams = listOf(
            StreamDef(AudioManager.STREAM_MUSIC, "Media", BentoIcon.MUSIC),
            StreamDef(AudioManager.STREAM_RING, "Ringtone", BentoIcon.SOUND),
            StreamDef(AudioManager.STREAM_NOTIFICATION, "Notif.", BentoIcon.DND),
            StreamDef(AudioManager.STREAM_SYSTEM, "System", BentoIcon.SETTINGS)
        )

        showCardDialog(context, anchorRect) { dismissWithAnim ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = IosGlassDrawable(cardFill, dpF(32f), 0.6f, tokens, d)
                setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
                isClickable = true
                applyIosShadow(this, 20f, 96)
            }

            // Header
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), 0, dp(2f), dp(if (isLand) 10f else 14f))
            }
            hdr.addView(
                ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.VOLUME, accentColor))
                },
                LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(10f) }
            )
            hdr.addView(TextView(context).apply {
                text = "Volume"
                setTextColor(primaryTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            hdr.addView(TextView(context).apply {
                text = "Media output"
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                setOnClickListener {
                    dismissWithAnim()
                    mainHandler.postDelayed({ bridge.openMediaOutput() }, 120L)
                }
            })
            card.addView(hdr, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))

            // 4 vertical capsule sliders side-by-side
            val colsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val sliderH = dp(if (isLand) 136f else 188f)
            val sliderW = ((innerW - dp(36f)) / 4).coerceIn(dp(48f), dp(64f))

            streams.forEachIndexed { idx, sDef ->
                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                val initP = bridge.getStreamVolumeProgress(sDef.streamType)
                val pctTv = TextView(context).apply {
                    text = "${(initP * 100f).roundToInt()}%"
                    setTextColor(secondaryTxt)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    fontFeatureSettings = "tnum"
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, dp(6f))
                }
                col.addView(pctTv)

                val vSlider = VerticalSliderView(context, sDef.icon).apply {
                    oneUiStyle = true
                    oneUiDark = isDark
                    oneUiAccentColor = accentColor
                    showOneUiPercent = false // shown cleanly above each column
                    cornerRadiusPx = dpF(28f)
                    this.hapticsEnabled = hapticsEnabled
                    accidentalTouchGuard = false
                    progress = initP
                    onProgressChange = { p, fromUser ->
                        pctTv.text = "${(p * 100f).roundToInt()}%"
                        if (fromUser) {
                            bridge.setStreamVolumeProgress(sDef.streamType, p)
                            onChanged()
                        }
                    }
                    onProgressCommit = { p ->
                        bridge.setStreamVolumeProgress(sDef.streamType, p)
                        onChanged()
                    }
                }
                col.addView(vSlider, LinearLayout.LayoutParams(sliderW, sliderH))

                col.addView(TextView(context).apply {
                    text = sDef.label
                    setTextColor(primaryTxt)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(0, dp(8f), 0, 0)
                })

                colsRow.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < streams.lastIndex) marginEnd = dp(8f)
                })
            }
            card.addView(colsRow, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))

            // Bottom 3-way Ringer Mode pill (Silent / Vibrate / Sound)
            val ringer = RingerSliderView(context).apply {
                surfaceColor = OneUiSemanticColors.inactiveTileFill(isDark)
                activeColor = accentColor
                activeIconColor = if (QsConfig.isLightColor(accentColor)) Color.parseColor("#11161C") else Color.WHITE
                inactiveIconColor = primaryTxt
                cornerRadiusPx = dpF(24f)
                this.hapticsEnabled = hapticsEnabled
                accidentalTouchGuard = false
                setModeImmediate(bridge.getRingerModeIndex())
                onModeSelected = { idx ->
                    bridge.setRingerModeIndex(idx)
                    onChanged()
                }
            }
            card.addView(ringer, LinearLayout.LayoutParams(innerW, dp(48f)).apply { topMargin = dp(14f) })

            card
        }
    }

    /** Lightweight One UI pill toggle switch (zero AndroidX deps). */
    private class OneUiToggleSwitch(
        context: Context,
        private val activeColor: Int,
        private val isDark: Boolean
    ) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val rect = RectF()
        private var checked = false
        private var frac = 0f
        private var anim: ValueAnimator? = null

        fun setChecked(value: Boolean, animate: Boolean) {
            if (checked == value && !animate) {
                frac = if (value) 1f else 0f
                invalidate()
                return
            }
            checked = value
            anim?.cancel()
            val target = if (value) 1f else 0f
            if (animate) {
                val start = frac
                anim = ValueAnimator.ofFloat(start, target).apply {
                    duration = 190L
                    interpolator = DecelerateInterpolator(1.5f)
                    addUpdateListener {
                        frac = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            } else {
                frac = target
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val offTrack = if (isDark) Color.argb(120, 110, 118, 128) else Color.argb(110, 130, 140, 152)
            val a = (Color.alpha(offTrack) + (Color.alpha(activeColor) - Color.alpha(offTrack)) * frac).roundToInt()
            val r = (Color.red(offTrack) + (Color.red(activeColor) - Color.red(offTrack)) * frac).roundToInt()
            val g = (Color.green(offTrack) + (Color.green(activeColor) - Color.green(offTrack)) * frac).roundToInt()
            val b = (Color.blue(offTrack) + (Color.blue(activeColor) - Color.blue(offTrack)) * frac).roundToInt()
            trackPaint.color = Color.argb(a, r, g, b)
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, h * 0.5f, h * 0.5f, trackPaint)

            val pad = 3f * d
            val thumbR = (h * 0.5f - pad).coerceAtLeast(4f)
            val cx = pad + thumbR + (w - 2f * (pad + thumbR)) * frac
            canvas.drawCircle(cx, h * 0.5f, thumbR, thumbPaint)
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            super.onDetachedFromWindow()
        }
    }
}
