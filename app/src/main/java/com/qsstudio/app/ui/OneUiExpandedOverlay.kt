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

    private fun overlayCardFill(isDark: Boolean, layoutStyle: Int, surfaceMode: Int): Int {
        val base = OneUiSemanticColors.cardFill(isDark, surfaceMode, layoutStyle)
        val minAlpha = when (surfaceMode) {
            2 -> if (isDark) 246 else 252
            1 -> if (isDark) 224 else 242
            else -> if (layoutStyle == 2) {
                if (isDark) 196 else 232
            } else {
                if (isDark) 210 else 238
            }
        }
        return Color.argb(maxOf(Color.alpha(base), minAlpha), Color.red(base), Color.green(base), Color.blue(base))
    }

    private fun makeCardSurface(
        fill: Int,
        radiusPx: Float,
        isDark: Boolean,
        d: Float,
        layoutStyle: Int = 1,
        surfaceMode: Int = 0
    ): OneUiGlassDrawable = OneUiGlassDrawable(
        fillColor = fill,
        radiusPx = radiusPx,
        density = d,
        isDark = isDark,
        opticalMode = OneUiSemanticColors.opticalMode(layoutStyle, surfaceMode),
        isCircle = false
    )

    private fun applyOverlayShadow(view: View, isDark: Boolean, layoutStyle: Int, surfaceMode: Int) {
        val elev = OneUiSemanticColors.shadowElevationDp(layoutStyle, surfaceMode) + 12f
        val alpha = (OneUiSemanticColors.shadowAlpha(isDark, layoutStyle, surfaceMode) + (if (isDark) 52 else 28)).coerceIn(32, 118)
        applyIosShadow(view, elev, alpha)
    }

    private fun showCardDialog(
        context: Context,
        anchorRect: Rect?,
        isDark: Boolean = true,
        tag: String = "OneUiOverlay",
        useActivityWindow: Boolean = false,
        onDismiss: () -> Unit = {},
        cardBuilder: (dismissWithAnim: () -> Unit) -> View
    ): Dialog? {
        val openAtMs = android.os.SystemClock.uptimeMillis()
        dismissActive()
        val d = context.resources.displayMetrics.density
        val candidates = if (useActivityWindow) {
            intArrayOf(WindowManager.LayoutParams.TYPE_APPLICATION)
        } else {
            intArrayOf(2009, 2020, 2008, 2038)
        }

        for (winType in candidates) {
            val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen).apply {
                requestWindowFeature(Window.FEATURE_NO_TITLE)
                setCanceledOnTouchOutside(true)
            }
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setWindowAnimations(0)
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(if (isDark) 0.42f else 0.24f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply {
                            blurBehindRadius = (52f * d).roundToInt().coerceIn(36, 96)
                        }
                    }
                }
            }

            val rootOverlay = FrameLayout(context).apply {
                setBackgroundColor(
                    if (isDark) Color.argb(105, 0, 0, 0)
                    else Color.argb(72, 224, 232, 242)
                )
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
                    val dismissDur = 215L
                    if (mv != null) {
                        mv.animate().cancel()
                        mv.animate()
                            .translationX(startTx * 0.72f)
                            .translationY(startTy * 0.72f + 14f * d)
                            .scaleX((startSx * 0.96f).coerceAtLeast(0.55f))
                            .scaleY((startSy * 0.96f).coerceAtLeast(0.55f))
                            .alpha(0f)
                            .setDuration(dismissDur)
                            .setInterpolator(BentoMotion.emphasizedAccel)
                            .withEndAction { runCatching { dialog.dismiss() } }
                            .start()
                    } else {
                        runCatching { dialog.dismiss() }
                    }
                    rootOverlay.animate().cancel()
                    rootOverlay.animate()
                        .alpha(0f)
                        .setDuration(dismissDur)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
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
                val shownMs = (android.os.SystemClock.uptimeMillis() - openAtMs).coerceAtLeast(0L)
                com.qsstudio.app.config.MicroLogger.log("POPUP", "DISMISS tag=$tag shownMs=${shownMs}ms")
                if (activeRef?.get() === dialog) activeRef = null
                runCatching { onDismiss() }
            }

            val ok = runCatching {
                dialog.setContentView(rootOverlay)
                if (!useActivityWindow) dialog.window?.setType(winType)
                dialog.show()
                true
            }.getOrDefault(false)

            if (ok) {
                activeRef = WeakReference(dialog)
                val dm = context.resources.displayMetrics
                val ancStr = anchorRect?.let { "(${it.left},${it.top}-${it.right},${it.bottom} ${it.width()}x${it.height()})" } ?: "none"
                card.post {
                    com.qsstudio.app.config.MicroLogger.log(
                        "POPUP",
                        "OPEN tag=$tag winType=$winType dark=$isDark card=${card.width}x${card.height} screen=${dm.widthPixels}x${dm.heightPixels} anchor=$ancStr"
                    )
                }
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
                            startTx = 0f; startTy = 18f * d; startSx = 0.86f; startSy = 0.86f
                        }
                        card.translationX = startTx * 0.85f
                        card.translationY = startTy * 0.85f
                        card.scaleX = startSx
                        card.scaleY = startSy
                        card.alpha = 0f

                        rootOverlay.animate().cancel()
                        rootOverlay.animate()
                            .alpha(1f)
                            .setDuration(240L)
                            .setInterpolator(BentoMotion.emphasizedDecel)
                            .start()
                        card.animate().cancel()
                        card.animate()
                            .translationX(0f)
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setDuration(290L)
                            .setInterpolator(BentoMotion.emphasizedDecel)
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
        layoutStyle: Int = 1,
        surfaceMode: Int = 0,
        activeStyle: Int = 0,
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
        val optMode = OneUiSemanticColors.opticalMode(layoutStyle, surfaceMode)
        val cardFill = overlayCardFill(isDark, layoutStyle, surfaceMode)
        val cardW = if (isLand) {
            (dm.widthPixels * 0.66f).roundToInt().coerceAtMost(dp(480f))
        } else {
            (dm.widthPixels * 0.90f).roundToInt().coerceAtMost(dp(384f))
        }
        val innerW = cardW - dp(36f)

        showCardDialog(context, anchorRect, isDark = isDark, tag = "OneUiBrightness") { dismissWithAnim ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = makeCardSurface(cardFill, dpF(30f), isDark, d, layoutStyle, surfaceMode)
                setPadding(dp(18f), dp(18f), dp(18f), dp(16f))
                isClickable = true
                applyOverlayShadow(this, isDark, layoutStyle, surfaceMode)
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
                oneUiOpticalMode = optMode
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
        layoutStyle: Int = 1,
        surfaceMode: Int = 0,
        activeStyle: Int = 0,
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
        val optMode = OneUiSemanticColors.opticalMode(layoutStyle, surfaceMode)
        val cardFill = overlayCardFill(isDark, layoutStyle, surfaceMode)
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

        showCardDialog(context, anchorRect, isDark = isDark, tag = "OneUiVolume") { dismissWithAnim ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = makeCardSurface(cardFill, dpF(30f), isDark, d, layoutStyle, surfaceMode)
                setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
                isClickable = true
                applyOverlayShadow(this, isDark, layoutStyle, surfaceMode)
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
                    oneUiOpticalMode = optMode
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

    /**
     * Samsung One UI 7 / 8.5 Native Expanded Media Player Overlay:
     * - Clean frosted 30dp card with rounded album artwork, marquee title/artist & Media Output pill
     * - Live draggable scrubber + timestamps, transport buttons, and inline One UI volume slider
     */
    fun showMedia(
        context: Context,
        bridge: SystemUiBridge,
        anchorView: View?,
        isDark: Boolean,
        accentColor: Int,
        useAccentSliders: Boolean = false,
        trimLetterbox: Boolean = true,
        hapticsEnabled: Boolean = true,
        layoutStyle: Int = 1,
        surfaceMode: Int = 0,
        activeStyle: Int = 0,
        onChanged: () -> Unit = {}
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val isLand = dm.widthPixels > dm.heightPixels
        fun dp(v: Float): Int = (v * d).roundToInt()
        fun dpF(v: Float): Float = v * d

        val anchorRect = captureScreenRect(anchorView)
        val primaryTxt = OneUiSemanticColors.primaryText(isDark)
        val secondaryTxt = OneUiSemanticColors.secondaryText(isDark)
        val optMode = OneUiSemanticColors.opticalMode(layoutStyle, surfaceMode)
        val cardFill = overlayCardFill(isDark, layoutStyle, surfaceMode)
        val cardW = if (isLand) {
            (dm.widthPixels * 0.66f).roundToInt().coerceAtMost(dp(460f))
        } else {
            (dm.widthPixels * 0.90f).roundToInt().coerceAtMost(dp(380f))
        }
        val innerW = cardW - dp(36f)

        var alive = true
        var lastArtGen = -1
        var curDurationMs = 0L
        var syncNow: (() -> Unit)? = null
        val ticker = object : Runnable {
            override fun run() {
                if (!alive) return
                runCatching { syncNow?.invoke() }
                mainHandler.postDelayed(this, 800L)
            }
        }

        fun fmtMs(ms: Long): String {
            val sec = (ms.coerceAtLeast(0L) / 1000L)
            return String.format(java.util.Locale.US, "%d:%02d", sec / 60L, sec % 60L)
        }

        showCardDialog(
            context = context,
            anchorRect = anchorRect,
            isDark = isDark,
            tag = "OneUiMedia",
            onDismiss = {
                alive = false
                mainHandler.removeCallbacks(ticker)
            }
        ) { dismissWithAnim ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = makeCardSurface(cardFill, dpF(30f), isDark, d, layoutStyle, surfaceMode)
                setPadding(dp(18f), dp(18f), dp(18f), dp(16f))
                isClickable = true
                applyOverlayShadow(this, isDark, layoutStyle, surfaceMode)
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val artSz = dp(if (isLand) 54f else 66f)
            val artView = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    setColor(OneUiSemanticColors.inactiveTileFill(isDark))
                    cornerRadius = dpF(16f)
                }
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                setOnClickListener {
                    if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    dismissWithAnim()
                    mainHandler.postDelayed({ bridge.openMediaApp() }, 120L)
                }
            }
            val titleTv = TextView(context).apply {
                text = "No media playing"
                setTextColor(primaryTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MARQUEE
                marqueeRepeatLimit = -1
                isSelected = true
            }
            val artistTv = TextView(context).apply {
                text = "Tap to open player"
                setTextColor(secondaryTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2f), 0, 0)
            }
            val metaCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), 0, dp(8f), 0)
                addView(titleTv)
                addView(artistTv)
                setOnClickListener {
                    if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    dismissWithAnim()
                    mainHandler.postDelayed({ bridge.openMediaApp() }, 120L)
                }
            }
            val outBtn = TextView(context).apply {
                text = "Media output"
                setTextColor(primaryTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
                background = GradientDrawable().apply {
                    setColor(OneUiSemanticColors.inactiveTileFill(isDark))
                    cornerRadius = 999f
                }
                BentoMotion.attachOneUiSpringPress(this)
                setOnClickListener {
                    if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    dismissWithAnim()
                    mainHandler.postDelayed({ bridge.openMediaOutput() }, 120L)
                }
            }
            topRow.addView(artView, LinearLayout.LayoutParams(artSz, artSz))
            topRow.addView(metaCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            topRow.addView(outBtn)
            card.addView(topRow, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))

            val elapsedTv = TextView(context).apply {
                text = "0:00"
                setTextColor(secondaryTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                fontFeatureSettings = "tnum"
            }
            val totalTv = TextView(context).apply {
                text = "0:00"
                setTextColor(secondaryTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                fontFeatureSettings = "tnum"
                gravity = Gravity.END
            }
            val scrubBar = OneUiWaveformBar(context, isDark, accentColor).apply {
                this.hapticsEnabled = hapticsEnabled
                onProgressPreview = { frac ->
                    if (curDurationMs > 0L) {
                        elapsedTv.text = fmtMs((curDurationMs * frac).toLong())
                    }
                }
                onSeek = { frac ->
                    if (curDurationMs > 0L) {
                        bridge.seekMedia((curDurationMs * frac).toLong())
                        mainHandler.postDelayed({ syncNow?.invoke(); onChanged() }, 160L)
                    }
                }
            }
            card.addView(scrubBar, LinearLayout.LayoutParams(innerW, dp(26f)).apply { topMargin = dp(14f) })
            val timeRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            timeRow.addView(elapsedTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            timeRow.addView(totalTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(timeRow, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f) })

            val transport = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            fun makeBtn(icon: BentoIcon, onClick: () -> Unit): ImageView =
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setImageDrawable(BentoIconDrawable.forContext(context, icon, primaryTxt))
                    val p = dp(10f)
                    setPadding(p, p, p, p)
                    BentoMotion.attachOneUiSpringPress(this)
                    setOnClickListener {
                        if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                        onClick()
                    }
                }
            val prevBtn = makeBtn(BentoIcon.PREV) {
                bridge.mediaPrev()
                mainHandler.postDelayed({ syncNow?.invoke(); onChanged() }, 180L)
            }
            val playBtn = makeBtn(BentoIcon.PLAY) {
                bridge.mediaPlayPause()
                mainHandler.postDelayed({ syncNow?.invoke(); onChanged() }, 160L)
            }
            val nextBtn = makeBtn(BentoIcon.NEXT) {
                bridge.mediaNext()
                mainHandler.postDelayed({ syncNow?.invoke(); onChanged() }, 180L)
            }
            transport.addView(prevBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
            transport.addView(playBtn, LinearLayout.LayoutParams(dp(58f), dp(52f)).apply { marginStart = dp(18f); marginEnd = dp(18f) })
            transport.addView(nextBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
            card.addView(transport, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(if (isLand) 6f else 12f) })

            val volSlider = VerticalSliderView(context, BentoIcon.VOLUME).apply {
                oneUiStyle = true
                oneUiOpticalMode = optMode
                oneUiDark = isDark
                oneUiAccentColor = accentColor
                oneUiUseAccentFill = useAccentSliders
                showOneUiPercent = false
                cornerRadiusPx = dpF(21f)
                iconSizePx = dpF(19f)
                this.hapticsEnabled = hapticsEnabled
                accidentalTouchGuard = false
                progress = bridge.getVolumeProgress()
                onProgressChange = { p, fromUser ->
                    if (fromUser) {
                        bridge.setVolumeProgress(p)
                        onChanged()
                    }
                }
                onProgressCommit = { p ->
                    bridge.setVolumeProgress(p)
                    onChanged()
                }
            }
            card.addView(volSlider, LinearLayout.LayoutParams(innerW, dp(42f)).apply { topMargin = dp(if (isLand) 8f else 14f) })

            var lastPlay: Boolean? = null
            syncNow = {
                val m = bridge.readMediaState()
                val hasTrack = !m.title.isNullOrBlank()
                titleTv.text = if (hasTrack) m.title else "No media playing"
                artistTv.text = m.artist?.takeIf { it.isNotBlank() } ?: if (hasTrack) "" else "Tap to open player"
                curDurationMs = m.durationMs
                if (m.playing != lastPlay) {
                    lastPlay = m.playing
                    playBtn.setImageDrawable(BentoIconDrawable.forContext(context, if (m.playing) BentoIcon.PAUSE else BentoIcon.PLAY, primaryTxt))
                }
                val art = m.art
                val gen = if (art != null && !art.isRecycled) runCatching { art.generationId }.getOrDefault(System.identityHashCode(art)) else 0
                if (gen != lastArtGen) {
                    lastArtGen = gen
                    val proc = art?.takeIf { !it.isRecycled }?.let { MediaArtUtils.process(it, trimLetterbox, cardFill) }
                    val bmp = proc?.croppedThumb
                    if (proc != null && bmp != null && !bmp.isRecycled) {
                        artView.setPadding(0, 0, 0, 0)
                        artView.setImageBitmap(bmp)
                        scrubBar.setPalette(proc.vibrantColor, proc.dominantColor)
                    } else {
                        val p = dp(15f)
                        artView.setPadding(p, p, p, p)
                        artView.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, primaryTxt))
                        scrubBar.setPalette(accentColor, accentColor)
                    }
                }
                scrubBar.isPlaying = hasTrack && m.playing
                if (!scrubBar.isDragging) {
                    if (hasTrack && m.durationMs > 0L) {
                        scrubBar.progress = (m.positionMs.toFloat() / m.durationMs.toFloat()).coerceIn(0f, 1f)
                        elapsedTv.text = fmtMs(m.positionMs)
                        totalTv.text = fmtMs(m.durationMs)
                    } else {
                        scrubBar.progress = 0f
                        elapsedTv.text = "0:00"
                        totalTv.text = "0:00"
                    }
                }
                if (!volSlider.isUserDragging) {
                    volSlider.progress = bridge.getVolumeProgress()
                }
            }

            syncNow?.invoke()
            mainHandler.postDelayed(ticker, 800L)
            card
        }
    }

    /**
     * Samsung One UI 7 / 8.5 Dedicated Flashlight Intensity Dialog:
     * - Borderless frosted 32dp focus card expanding from the long-pressed Torch circle
     * - Header with animated Torch badge, live "Level X of Y" status, and One UI ON/OFF switch
     * - 52dp stepped stadium intensity slider + 1..5 quick-tap level pills (scaled to hardware maxLevel)
     * - Authentic One UI warm-temperature notice at high intensity (>= 80%)
     */
    fun showTorchDialog(
        context: Context,
        anchorView: View?,
        isDark: Boolean,
        accentColor: Int,
        maxLevel: Int,
        initialLevel: Int,
        isCurrentlyOn: () -> Boolean,
        onSetLevel: (Int) -> Unit,
        onSavePreferredPercent: (Int) -> Unit = {},
        hapticsEnabled: Boolean = true,
        useActivityWindow: Boolean = false,
        layoutStyle: Int = 1,
        surfaceMode: Int = 0,
        activeStyle: Int = 0,
        onDismiss: () -> Unit = {}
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
        val cardFill = overlayCardFill(isDark, layoutStyle, surfaceMode)
        val cardW = if (isLand) {
            (dm.widthPixels * 0.64f).roundToInt().coerceAtMost(dp(460f))
        } else {
            (dm.widthPixels * 0.90f).roundToInt().coerceAtMost(dp(376f))
        }
        val innerW = cardW - dp(36f)

        val safeMax = maxLevel.coerceAtLeast(1)
        val hasLevels = safeMax > 1
        var isOn = isCurrentlyOn()
        var savedLevel = initialLevel.coerceIn(1, safeMax)
        val actVis = OneUiSemanticColors.resolveActiveVisual("flashlight", accentColor, activeStyle, isDark)
        val activeFill = actVis.fill
        val activeInk = actVis.icon
        val activeStroke = actVis.stroke

        // Map 1..5 preset pills cleanly onto 1..safeMax
        val presetCount = if (hasLevels) safeMax.coerceAtMost(5) else 0
        val presetLevels: List<Int> = if (presetCount >= 2) {
            (0 until presetCount).map { i ->
                (1f + (i.toFloat() / (presetCount - 1).toFloat()) * (safeMax - 1)).roundToInt().coerceIn(1, safeMax)
            }
        } else emptyList()

        showCardDialog(context, anchorRect, isDark = isDark, tag = "OneUiTorch", useActivityWindow = useActivityWindow, onDismiss = onDismiss) { dismissWithAnim ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = makeCardSurface(cardFill, dpF(30f), isDark, d, layoutStyle, surfaceMode)
                setPadding(dp(18f), dp(18f), dp(18f), dp(16f))
                isClickable = true
                applyOverlayShadow(this, isDark, layoutStyle, surfaceMode)
            }

            // ---- Header: Torch badge + Title/Subtitle + One UI ON/OFF switch ----
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), 0, dp(2f), dp(16f))
            }

            val badgeBg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (isOn) accentColor else OneUiSemanticColors.inactiveTileFill(isDark))
            }
            val badgeIcon = BentoIconDrawable.forContext(
                context,
                BentoIcon.FLASHLIGHT,
                if (isOn) activeInk else primaryTxt
            )
            val badge = FrameLayout(context).apply {
                background = badgeBg
                addView(ImageView(context).apply { setImageDrawable(badgeIcon) }, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
            }
            hdr.addView(badge, LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { marginEnd = dp(12f) })

            val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(TextView(context).apply {
                text = "Flashlight"
                setTextColor(primaryTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                includeFontPadding = false
            })
            val subTv = TextView(context).apply {
                setTextColor(secondaryTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                includeFontPadding = false
                setPadding(0, dp(3f), 0, 0)
            }
            titleCol.addView(subTv)
            hdr.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) })

            val powerSwitch = OneUiToggleSwitch(context, accentColor, isDark).apply {
                setChecked(isOn, animate = false)
            }
            hdr.addView(powerSwitch, LinearLayout.LayoutParams(dp(48f), dp(28f)))
            card.addView(hdr, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))

            // Dynamic views updated by syncUi()
            var stepSlider: OneUiTorchStepSlider? = null
            val presetViews = mutableListOf<Triple<Int, TextView, GradientDrawable>>()
            var hintTv: TextView? = null
            var singleToggleBtn: TextView? = null
            var singleToggleBg: GradientDrawable? = null

            fun percentFor(lvl: Int): Int =
                ((lvl.toFloat() / safeMax.toFloat()) * 100f).roundToInt().coerceIn(10, 100)

            fun syncUi(animateSwitch: Boolean) {
                badgeBg.setColor(if (isOn) activeFill else OneUiSemanticColors.inactiveTileFill(isDark))
                badgeBg.setStroke(if (isOn && activeStroke != Color.TRANSPARENT) dp(1.6f).coerceAtLeast(2) else 0, if (isOn) activeStroke else Color.TRANSPARENT)
                badgeIcon.iconTint = if (isOn) activeInk else primaryTxt
                badgeIcon.invalidateSelf()
                powerSwitch.setChecked(isOn, animate = animateSwitch)

                val pct = percentFor(savedLevel)
                subTv.text = when {
                    !isOn -> "Off"
                    hasLevels -> "Level $savedLevel of $safeMax · $pct%"
                    else -> "On"
                }

                stepSlider?.setTorchState(savedLevel, isOn)

                if (presetViews.isNotEmpty()) {
                    var closestIdx = 0
                    var bestDist = Int.MAX_VALUE
                    presetLevels.forEachIndexed { idx, pLvl ->
                        val dist = abs(pLvl - savedLevel)
                        if (dist < bestDist) {
                            bestDist = dist
                            closestIdx = idx
                        }
                    }
                    presetViews.forEachIndexed { idx, (_, tv, bg) ->
                        val sel = isOn && idx == closestIdx
                        bg.setColor(if (sel) activeFill else OneUiSemanticColors.inactiveTileFill(isDark))
                        bg.setStroke(if (sel && activeStroke != Color.TRANSPARENT) dp(1.5f).coerceAtLeast(2) else 0, if (sel) activeStroke else Color.TRANSPARENT)
                        tv.setTextColor(if (sel) activeInk else primaryTxt)
                        tv.typeface = Typeface.create("sans-serif-medium", if (sel) Typeface.BOLD else Typeface.NORMAL)
                        tv.alpha = if (isOn) 1f else 0.65f
                    }
                }

                hintTv?.let { hv ->
                    val highBeam = isOn && hasLevels && (savedLevel.toFloat() / safeMax.toFloat()) >= 0.78f
                    hv.text = when {
                        !hasLevels -> "This device's camera flash supports on/off only."
                        highBeam -> "High brightness may make your phone feel warm."
                        !isOn -> "Turn on or drag the slider to adjust brightness."
                        else -> "Drag the slider or tap a level below."
                    }
                    hv.setTextColor(if (highBeam) Color.parseColor("#FF9F2E") else secondaryTxt)
                }

                singleToggleBtn?.let { btn ->
                    btn.text = if (isOn) "Turn off flashlight" else "Turn on flashlight"
                    btn.setTextColor(if (isOn) activeInk else primaryTxt)
                    singleToggleBg?.setColor(if (isOn) accentColor else OneUiSemanticColors.inactiveTileFill(isDark))
                }
            }

            fun applyPower(turnOn: Boolean) {
                isOn = turnOn
                if (turnOn) {
                    val lvl = savedLevel.coerceIn(1, safeMax)
                    onSetLevel(lvl)
                    if (hasLevels) onSavePreferredPercent(percentFor(lvl))
                } else {
                    onSetLevel(0)
                }
                if (hapticsEnabled) {
                    BentoMotion.performHaptic(card, if (turnOn) BentoMotion.HapticKind.TOGGLE_ON else BentoMotion.HapticKind.TICK)
                }
                syncUi(animateSwitch = true)
            }

            powerSwitch.setOnClickListener { applyPower(!isOn) }
            badge.setOnClickListener { applyPower(!isOn) }

            if (hasLevels) {
                // ---- 52dp Stepped One UI Stadium Slider ----
                val slider = OneUiTorchStepSlider(
                    context = context,
                    isDark = isDark,
                    accentColor = accentColor,
                    maxLevel = safeMax,
                    enableHaptics = hapticsEnabled
                ).apply {
                    setTorchState(savedLevel, isOn)
                    onLevelChanged = { newLvl ->
                        savedLevel = newLvl.coerceIn(1, safeMax)
                        isOn = true
                        onSetLevel(savedLevel)
                        syncUi(animateSwitch = true)
                    }
                    onCommit = { finalLvl ->
                        savedLevel = finalLvl.coerceIn(1, safeMax)
                        onSavePreferredPercent(percentFor(savedLevel))
                    }
                }
                stepSlider = slider
                card.addView(slider, LinearLayout.LayoutParams(innerW, dp(52f)).apply { bottomMargin = dp(12f) })

                // ---- 1..5 Quick-Tap Level Pills ----
                val pillRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                presetLevels.forEachIndexed { idx, mappedLvl ->
                    val bg = GradientDrawable().apply {
                        setColor(OneUiSemanticColors.inactiveTileFill(isDark))
                        cornerRadius = 999f
                    }
                    val tv = TextView(context).apply {
                        text = "${idx + 1}"
                        setTextColor(primaryTxt)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        background = bg
                        BentoMotion.attachOneUiSpringPress(this)
                        setOnClickListener {
                            savedLevel = mappedLvl
                            isOn = true
                            onSetLevel(mappedLvl)
                            onSavePreferredPercent(percentFor(mappedLvl))
                            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                            syncUi(animateSwitch = true)
                        }
                    }
                    presetViews.add(Triple(mappedLvl, tv, bg))
                    pillRow.addView(tv, LinearLayout.LayoutParams(0, dp(36f), 1f).apply {
                        if (idx < presetLevels.lastIndex) marginEnd = dp(8f)
                    })
                }
                card.addView(pillRow, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12f)
                })
            } else {
                // Single-level LED fallback button
                val btnBg = GradientDrawable().apply { cornerRadius = 999f }
                val btn = TextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = btnBg
                    setOnClickListener { applyPower(!isOn) }
                }
                singleToggleBg = btnBg
                singleToggleBtn = btn
                card.addView(btn, LinearLayout.LayoutParams(innerW, dp(48f)).apply { bottomMargin = dp(10f) })
            }

            // ---- Contextual Tip / Heat Notice ----
            val note = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(dp(4f), 0, dp(4f), dp(14f))
            }
            hintTv = note
            card.addView(note, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))

            // ---- Bottom One UI "Done" Pill ----
            val doneBtn = TextView(context).apply {
                text = "Done"
                setTextColor(primaryTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(OneUiSemanticColors.inactiveTileFill(isDark))
                    cornerRadius = 999f
                }
                BentoMotion.attachOneUiSpringPress(this)
                setOnClickListener {
                    if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                    dismissWithAnim()
                }
            }
            card.addView(doneBtn, LinearLayout.LayoutParams(innerW, dp(44f)))

            syncUi(animateSwitch = false)
            card
        }
    }

    /** Borderless One UI stepped stadium Torch intensity slider with tick dots & tabular readout. */
    private class OneUiTorchStepSlider(
        context: Context,
        private val isDark: Boolean,
        private val accentColor: Int,
        private val maxLevel: Int,
        private val enableHaptics: Boolean
    ) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val clipPath = Path()
        private val rect = RectF()
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 12f * d
            fontFeatureSettings = "tnum"
        }
        private val torchIcon = BentoIconDrawable.forContext(context, BentoIcon.FLASHLIGHT, Color.WHITE)

        private var curLevel = 1
        private var torchOn = false
        private var visualFrac = 0.5f
        private var anim: ValueAnimator? = null
        private var dragging = false

        var onLevelChanged: ((Int) -> Unit)? = null
        var onCommit: ((Int) -> Unit)? = null

        fun setTorchState(level: Int, isOn: Boolean) {
            curLevel = level.coerceIn(1, maxLevel)
            torchOn = isOn
            val target = fractionForLevel(curLevel)
            if (dragging) {
                visualFrac = target
                invalidate()
            } else {
                anim?.cancel()
                val start = visualFrac
                anim = ValueAnimator.ofFloat(start, target).apply {
                    duration = 150L
                    interpolator = DecelerateInterpolator(1.5f)
                    addUpdateListener {
                        visualFrac = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

        private fun fractionForLevel(lvl: Int): Float =
            if (maxLevel <= 1) 1f else ((lvl - 1).toFloat() / (maxLevel - 1).toFloat()).coerceIn(0f, 1f)

        private fun levelForX(x: Float): Int {
            val h = height.toFloat().coerceAtLeast(1f)
            val pad = h * 0.5f
            val span = (width.toFloat() - pad * 2f).coerceAtLeast(1f)
            val f = ((x - pad) / span).coerceIn(0f, 1f)
            return (1f + f * (maxLevel - 1)).roundToInt().coerceIn(1, maxLevel)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val next = levelForX(event.x)
                    if (next != curLevel || !torchOn) {
                        curLevel = next
                        torchOn = true
                        visualFrac = fractionForLevel(curLevel)
                        if (enableHaptics) {
                            val hk = if (curLevel == 1 || curLevel == maxLevel) BentoMotion.HapticKind.TOGGLE_ON else BentoMotion.HapticKind.TICK
                            BentoMotion.performHaptic(this, hk)
                        }
                        onLevelChanged?.invoke(curLevel)
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val next = levelForX(event.x)
                    if (next != curLevel || !torchOn) {
                        curLevel = next
                        torchOn = true
                        visualFrac = fractionForLevel(curLevel)
                        if (enableHaptics) {
                            val hk = if (curLevel == 1 || curLevel == maxLevel) BentoMotion.HapticKind.TOGGLE_ON else BentoMotion.HapticKind.TICK
                            BentoMotion.performHaptic(this, hk)
                        }
                        onLevelChanged?.invoke(curLevel)
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onCommit?.invoke(curLevel)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val r = h * 0.5f

            clipPath.reset()
            clipPath.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)

            val trackCol = OneUiSemanticColors.sliderTrack(isDark)
            val baseFill = if (isDark) {
                if (curLevel == maxLevel && torchOn) Color.argb(248, 255, 248, 226) else Color.argb(244, 245, 247, 250)
            } else accentColor
            val fillCol = if (torchOn) baseFill else Color.argb(82, Color.red(baseFill), Color.green(baseFill), Color.blue(baseFill))
            val fillLight = QsConfig.isLightColor(baseFill)
            val onFillInk = if (fillLight) Color.parseColor("#1A1E24") else Color.WHITE
            val onTrackInk = if (isDark) Color.argb(225, 255, 255, 255) else Color.parseColor("#1A1E24")

            canvas.save()
            canvas.clipPath(clipPath)
            trackPaint.color = trackCol
            canvas.drawRect(0f, 0f, w, h, trackPaint)

            val minPillW = h.coerceAtMost(w)
            val fillRight = (minPillW + (w - minPillW) * visualFrac.coerceIn(0f, 1f)).coerceIn(minPillW, w)
            fillPaint.color = fillCol
            rect.set(0f, 0f, fillRight, h)
            canvas.drawRoundRect(rect, r, r, fillPaint)

            // Subtle One UI step dots along the track (skipped on the far-left icon spot)
            val ticks = maxLevel.coerceIn(2, 5)
            val usableSpan = (w - h).coerceAtLeast(1f)
            val cy = h * 0.5f
            for (i in 1 until ticks) {
                val tx = r + usableSpan * (i.toFloat() / (ticks - 1).toFloat())
                val inside = tx <= fillRight - 6f * d
                dotPaint.color = if (inside && torchOn) {
                    Color.argb(64, Color.red(onFillInk), Color.green(onFillInk), Color.blue(onFillInk))
                } else {
                    Color.argb(84, Color.red(onTrackInk), Color.green(onTrackInk), Color.blue(onTrackInk))
                }
                canvas.drawCircle(tx, cy, 2.2f * d, dotPaint)
            }

            // Left Torch icon inside stadium head
            val iconHalf = (10.5f * d).roundToInt()
            torchIcon.iconTint = if (torchOn) onFillInk else onTrackInk
            torchIcon.setBounds(
                r.roundToInt() - iconHalf, cy.roundToInt() - iconHalf,
                r.roundToInt() + iconHalf, cy.roundToInt() + iconHalf
            )
            torchIcon.draw(canvas)

            // Tabular percentage readout
            val pct = "${((curLevel.toFloat() / maxLevel.toFloat()) * 100f).roundToInt()}%"
            val textW = textPaint.measureText(pct)
            val placeInside = torchOn && fillRight >= r + iconHalf + textW + 24f * d
            val tx = if (placeInside) (fillRight - 14f * d - textW * 0.5f) else (w - 16f * d - textW * 0.5f)
            val ink = if (placeInside) onFillInk else onTrackInk
            textPaint.color = Color.argb(if (torchOn) 195 else 135, Color.red(ink), Color.green(ink), Color.blue(ink))
            val baseline = cy - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(pct, tx, baseline, textPaint)

            canvas.restore()
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            super.onDetachedFromWindow()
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
