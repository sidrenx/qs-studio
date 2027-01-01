package com.qsstudio.app.ui

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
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
import com.qsstudio.app.config.IosControlSpec
import com.qsstudio.app.config.IosSemanticColors
import com.qsstudio.app.config.ThemePresets
import com.qsstudio.app.hook.SystemUiBridge
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Screen 2 — iOS 18–26 Expanded Detail Overlay (Long-Press Context Morph):
 * - Shared-bounds scale + translation spring morph (~280 ms) from source tile rect to center.
 * - 80 dp cross-window blur + #000000 45% scrim.
 * - Dismisses via tap outside OR downward swipe > 40 dp with reverse morph.
 * - Includes:
 *   1) Connectivity Expanded Card (336 x 420 dp, G2 Squircle r=38 dp, 6 live 54 dp rows, 44 dp badges)
 *   2) Brightness / Volume Expanded Slider (130 x 320 dp capsule r=44 dp + 3x 56 dp circular toggles)
 */
object IosExpandedOverlay {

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

    private fun showMorphDialog(
        context: Context,
        anchorRect: Rect?,
        contentBuilder: (dismissWithAnim: () -> Unit) -> View
    ): Dialog? {
        dismissActive()
        val d = context.resources.displayMetrics.density
        val candidates = intArrayOf(
            2009, // TYPE_KEYGUARD_DIALOG
            2020, // TYPE_VOLUME_OVERLAY
            2008, // TYPE_SYSTEM_DIALOG
            2038  // TYPE_APPLICATION_OVERLAY
        )

        for (winType in candidates) {
            val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen).apply {
                requestWindowFeature(Window.FEATURE_NO_TITLE)
                setCanceledOnTouchOutside(true)
            }
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.45f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply {
                            blurBehindRadius = (80f * d).roundToInt().coerceIn(56, 130)
                        }
                    }
                }
            }

            val rootOverlay = FrameLayout(context).apply {
                setBackgroundColor(Color.argb(115, 0, 0, 0)) // #000000 45% scrim
                alpha = 0f
                isClickable = true
                isFocusable = true
            }

            var morphView: View? = null
            var startTx = 0f
            var startTy = 0f
            var startSx = 0.72f
            var startSy = 0.72f
            var dismissing = false

            val dismissWithAnim: () -> Unit = {
                if (!dismissing) {
                    dismissing = true
                    val mv = morphView
                    if (mv != null) {
                        mv.animate().cancel()
                        mv.animate()
                            .translationX(startTx)
                            .translationY(startTy)
                            .scaleX(startSx)
                            .scaleY(startSy)
                            .alpha(0f)
                            .setDuration(IosControlSpec.MORPH_DISMISS_MS)
                            .setInterpolator(DecelerateInterpolator(1.6f))
                            .withEndAction { runCatching { dialog.dismiss() } }
                            .start()
                    } else {
                        runCatching { dialog.dismiss() }
                    }
                    rootOverlay.animate()
                        .alpha(0f)
                        .setDuration(IosControlSpec.MORPH_DISMISS_MS)
                        .start()
                }
            }

            val content = contentBuilder(dismissWithAnim)
            morphView = content
            rootOverlay.addView(
                content,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )

            // Tap backdrop OR swipe down > 40dp to dismiss
            var downY = 0f
            var swiping = false
            val dismissDistPx = IosControlSpec.DISMISS_SWIPE_DP * d
            rootOverlay.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downY = ev.rawY
                        swiping = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = ev.rawY - downY
                        if (dy > 10f * d) {
                            swiping = true
                            content.translationY = dy * 0.65f
                            rootOverlay.alpha = (1f - (dy / (dismissDistPx * 3.5f))).coerceIn(0.35f, 1f)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dy = ev.rawY - downY
                        if (swiping && dy >= dismissDistPx) {
                            dismissWithAnim()
                        } else if (!swiping && abs(dy) < 12f * d) {
                            dismissWithAnim()
                        } else {
                            content.animate().translationY(0f).setDuration(180L).start()
                            rootOverlay.animate().alpha(1f).setDuration(180L).start()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        content.animate().translationY(0f).setDuration(180L).start()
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
                content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        if (content.viewTreeObserver.isAlive) {
                            content.viewTreeObserver.removeOnPreDrawListener(this)
                        }
                        if (anchorRect != null && content.width > 0 && content.height > 0) {
                            val loc = IntArray(2)
                            content.getLocationOnScreen(loc)
                            val cx = loc[0] + content.width * 0.5f
                            val cy = loc[1] + content.height * 0.5f
                            startTx = anchorRect.exactCenterX() - cx
                            startTy = anchorRect.exactCenterY() - cy
                            startSx = (anchorRect.width().toFloat() / content.width.toFloat()).coerceIn(0.38f, 1.0f)
                            startSy = (anchorRect.height().toFloat() / content.height.toFloat()).coerceIn(0.38f, 1.0f)
                        } else {
                            startTx = 0f
                            startTy = 16f * d
                            startSx = 0.82f
                            startSy = 0.82f
                        }
                        content.translationX = startTx
                        content.translationY = startTy
                        content.scaleX = startSx
                        content.scaleY = startSy
                        content.alpha = 0.6f

                        rootOverlay.animate()
                            .alpha(1f)
                            .setDuration(220L)
                            .setInterpolator(DecelerateInterpolator())
                            .start()
                        content.animate()
                            .translationX(0f)
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setDuration(IosControlSpec.MORPH_DURATION_MS)
                            .setInterpolator(OvershootInterpolator(0.75f))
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
     * Connectivity Expanded Card (336 x 420 dp, G2 Squircle r=38 dp, 6 live 54 dp rows).
     */
    fun showConnectivity(
        context: Context,
        bridge: SystemUiBridge,
        anchorView: View?,
        hapticsEnabled: Boolean = true,
        onChanged: () -> Unit = {}
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val isLandscape = dm.widthPixels > dm.heightPixels
        val shortDp = minOf(dm.widthPixels, dm.heightPixels) / d
        val scale = IosControlSpec.scaleForWidth(shortDp)
        fun dp(v: Float): Int = (v * d * scale).roundToInt()
        fun dpF(v: Float): Float = v * d * scale

        val tokens = ThemePresets.Ios26
        val anchorRect = captureScreenRect(anchorView)

        data class ConnRowDef(val spec: String, val fallbackTitle: String, val icon: BentoIcon)
        val rowDefs = listOf(
            ConnRowDef("airplane", "Airplane Mode", BentoIcon.AIRPLANE),
            ConnRowDef("quickshare", "Quick Share", BentoIcon.QUICK_SHARE),
            ConnRowDef("wifi", "Wi-Fi", BentoIcon.WIFI),
            ConnRowDef("bt", "Bluetooth", BentoIcon.BLUETOOTH),
            ConnRowDef("cell", "Cellular Data", BentoIcon.CELL),
            ConnRowDef("hotspot", "Personal Hotspot", BentoIcon.HOTSPOT)
        )

        showMorphDialog(context, anchorRect) { dismissWithAnim ->
            val maxCardW = if (isLandscape) {
                (dm.widthPixels * 0.84f).roundToInt().coerceAtMost((620f * d).roundToInt())
            } else {
                dp(IosControlSpec.EXPANDED_CARD_W_DP).coerceAtMost((dm.widthPixels * 0.90f).roundToInt())
            }
            val innerW = maxCardW - dp(if (isLandscape) 28f else 32f)
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = IosGlassDrawable(
                    fillColor = Color.argb(66, 36, 38, 44),
                    radiusPx = dpF(if (isLandscape) 30f else IosControlSpec.RADIUS_EXPANDED_CARD_DP),
                    smoothing = IosControlSpec.SQUIRCLE_SMOOTHING,
                    tokens = tokens,
                    density = d
                )
                setPadding(
                    dp(if (isLandscape) 14f else 16f),
                    dp(if (isLandscape) 12f else 16f),
                    dp(if (isLandscape) 14f else 16f),
                    dp(if (isLandscape) 12f else 14f)
                )
                isClickable = true
                applyIosShadow(this, IosControlSpec.SHADOW_EXPANDED_ELEV_DP, 102)
            }

            card.addView(TextView(context).apply {
                text = "Connectivity"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) 14.5f else 15f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(if (isLandscape) 8f else 10f))
            }, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))

            data class RowHolder(
                val def: ConnRowDef,
                val badgeBg: IosGlassDrawable,
                val iconDrawable: BentoIconDrawable,
                val titleTv: TextView,
                val subTv: TextView
            )
            val holders = mutableListOf<RowHolder>()

            fun syncRows() {
                holders.forEach { h ->
                    val st = runCatching { bridge.readTileState(h.def.spec) }.getOrNull()
                    val active = st?.active == true
                    val sem = IosSemanticColors.activeFor(h.def.spec)
                    h.badgeBg.fillColor = if (active) sem.fill else Color.argb(46, 255, 255, 255)
                    h.badgeBg.invalidateSelf()
                    h.iconDrawable.iconTint = if (active) sem.icon else Color.WHITE
                    h.iconDrawable.invalidateSelf()
                    h.titleTv.text = h.def.fallbackTitle
                    val sub = st?.subtitle?.takeIf { it.isNotBlank() } ?: if (active) "On" else "Off"
                    h.subTv.text = sub
                }
            }

            fun makeRowView(def: ConnRowDef): LinearLayout {
                val badgeSz = dp(if (isLandscape) 40f else IosControlSpec.EXPANDED_BADGE_DP)
                val badgeBg = IosGlassDrawable(Color.argb(46, 255, 255, 255), badgeSz * 0.5f, 0f, tokens, d)
                val iconDr = BentoIconDrawable.forContext(context, def.icon, Color.WHITE)
                val iconSz = dp(if (isLandscape) 19f else 21f)

                val badge = FrameLayout(context).apply {
                    background = badgeBg
                    addView(ImageView(context).apply { setImageDrawable(iconDr) },
                        FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER))
                    BentoMotion.attachIosPress(this, 1.07f, { hapticsEnabled }, BentoMotion.IosHapticKind.light)
                    setOnClickListener {
                        if (def.spec == "quickshare") {
                            dismissWithAnim()
                            mainHandler.postDelayed({ bridge.openQuickShare() }, 120L)
                            return@setOnClickListener
                        }
                        runCatching { bridge.toggleTileDirect(def.spec) }
                        if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                        mainHandler.postDelayed({ syncRows(); onChanged() }, 160L)
                        mainHandler.postDelayed({ syncRows(); onChanged() }, 500L)
                    }
                }

                val titleTv = TextView(context).apply {
                    text = def.fallbackTitle
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) 13.5f else 15f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                }
                val subTv = TextView(context).apply {
                    text = "Off"
                    setTextColor(Color.argb(166, 235, 235, 245))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) 11f else 12f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    setPadding(0, dp(2f), 0, 0)
                }

                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10f), 0, dp(4f), 0)
                    addView(titleTv)
                    addView(subTv)
                }

                holders.add(RowHolder(def, badgeBg, iconDr, titleTv, subTv))
                return LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                    addView(badge, LinearLayout.LayoutParams(badgeSz, badgeSz))
                    addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    setOnClickListener {
                        if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                        dismissWithAnim()
                        mainHandler.postDelayed({
                            when (def.spec) {
                                "quickshare" -> bridge.openQuickShare()
                                "wifi", "bt", "cell" -> bridge.openTileDialog(def.spec)
                                else -> bridge.openTileSettings(def.spec)
                            }
                        }, 140L)
                    }
                }
            }

            if (isLandscape) {
                // Landscape 2-column x 3-row grid so all 6 controls fit cleanly inside landscape height!
                val rowH = dp(48f)
                var i = 0
                while (i < rowDefs.size) {
                    if (i > 0) {
                        val divider = View(context).apply { setBackgroundColor(IosSemanticColors.hairlineDivider()) }
                        card.addView(divider, LinearLayout.LayoutParams(innerW, (0.5f * d).roundToInt().coerceAtLeast(1)))
                    }
                    val pairRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    pairRow.addView(makeRowView(rowDefs[i]), LinearLayout.LayoutParams(0, rowH, 1f).apply { marginEnd = dp(8f) })
                    if (i + 1 < rowDefs.size) {
                        pairRow.addView(makeRowView(rowDefs[i + 1]), LinearLayout.LayoutParams(0, rowH, 1f).apply { marginStart = dp(8f) })
                    }
                    card.addView(pairRow, LinearLayout.LayoutParams(innerW, rowH))
                    i += 2
                }
            } else {
                rowDefs.forEachIndexed { idx, def ->
                    if (idx > 0) {
                        val divider = View(context).apply {
                            setBackgroundColor(IosSemanticColors.hairlineDivider())
                        }
                        card.addView(divider, LinearLayout.LayoutParams(
                            innerW,
                            (0.5f * d).roundToInt().coerceAtLeast(1)
                        ).apply { marginStart = dp(56f) })
                    }
                    card.addView(makeRowView(def), LinearLayout.LayoutParams(innerW, dp(IosControlSpec.EXPANDED_ROW_H_DP)))
                }
            }

            syncRows()
            card
        }
    }

    /**
     * Brightness or Volume Expanded Slider (130 x 320 dp capsule r=44 dp + 3x 56 dp circular toggles).
     */
    fun showSlider(
        context: Context,
        bridge: SystemUiBridge,
        isVolume: Boolean,
        anchorView: View?,
        hapticsEnabled: Boolean = true,
        onChanged: () -> Unit = {}
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val isLandscape = dm.widthPixels > dm.heightPixels
        val shortDp = minOf(dm.widthPixels, dm.heightPixels) / d
        val scale = IosControlSpec.scaleForWidth(shortDp)
        fun dp(v: Float): Int = (v * d * scale).roundToInt()

        val tokens = ThemePresets.Ios26
        val anchorRect = captureScreenRect(anchorView)

        showMorphDialog(context, anchorRect) { dismissWithAnim ->
            val initProg = if (isVolume) bridge.getVolumeProgress() else bridge.getBrightnessProgress()

            val iconView = ImageView(context).apply {
                setImageDrawable(
                    BentoIconDrawable.forContext(
                        context,
                        if (isVolume) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS,
                        Color.WHITE
                    )
                )
            }
            val titleTv = TextView(context).apply {
                text = if (isVolume) "Volume" else "Brightness"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) 16.5f else 18f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
            }
            val pctTv = TextView(context).apply {
                text = "${(initProg * 100f).roundToInt()}%"
                setTextColor(Color.argb(166, 235, 235, 245))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
            }

            val capScale = if (isLandscape) scale * 0.72f else scale
            val capsule = ExpandedIosCapsuleSlider(
                context = context,
                isVolume = isVolume,
                initialProgress = initProg,
                scaleFactor = capScale,
                hapticsEnabled = hapticsEnabled,
                onProgress = { p, commit ->
                    pctTv.text = "${(p * 100f).roundToInt()}%"
                    if (isVolume) bridge.setVolumeProgress(p)
                    else bridge.setBrightnessProgress(p, forceWrite = commit)
                    onChanged()
                }
            )

            val toggleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }

            data class ToggleButton(
                val icon: BentoIcon,
                val label: String,
                val activeFill: Int,
                val activeIconColor: Int,
                val isActive: () -> Boolean,
                val onTap: () -> Unit
            )

            val defs = if (isVolume) {
                listOf(
                    ToggleButton(
                        BentoIcon.VOLUME_MUTE, "Mute", IosControlSpec.COLOR_RED, Color.WHITE,
                        { bridge.isVolumeMuted() },
                        {
                            bridge.toggleVolumeMute()
                            capsule.setExternalProgress(bridge.getVolumeProgress())
                            pctTv.text = "${(bridge.getVolumeProgress() * 100f).roundToInt()}%"
                            onChanged()
                        }
                    ),
                    ToggleButton(
                        BentoIcon.VIBRATE, "Ringer", IosControlSpec.COLOR_INDIGO, Color.WHITE,
                        { bridge.getRingerModeIndex() != 2 },
                        {
                            val next = (bridge.getRingerModeIndex() + 1) % 3
                            bridge.setRingerModeIndex(next)
                            onChanged()
                        }
                    ),
                    ToggleButton(
                        BentoIcon.PHONE_DEVICE, "Output", IosControlSpec.COLOR_BLUE, Color.WHITE,
                        { false },
                        {
                            dismissWithAnim()
                            mainHandler.postDelayed({ bridge.openMediaOutput() }, 140L)
                        }
                    )
                )
            } else {
                listOf(
                    ToggleButton(
                        BentoIcon.DARK_MODE, "Dark Mode", Color.argb(235, 255, 255, 255), IosControlSpec.COLOR_DARK_INK,
                        { bridge.readTileState("dark").active },
                        { bridge.clickTile("dark"); onChanged() }
                    ),
                    ToggleButton(
                        BentoIcon.NIGHT_LIGHT, "Night Light", IosControlSpec.COLOR_ORANGE, Color.WHITE,
                        { bridge.readTileState("night").active },
                        { bridge.clickTile("night"); onChanged() }
                    ),
                    ToggleButton(
                        BentoIcon.AUTO_BRIGHTNESS, "Auto", IosControlSpec.COLOR_BLUE, Color.WHITE,
                        { bridge.isAutoBrightnessEnabled() },
                        { bridge.toggleAutoBrightness(); onChanged() }
                    )
                )
            }

            val btnSz = dp(if (isLandscape) 48f else IosControlSpec.EXPANDED_TOGGLE_DP)
            val refreshers = mutableListOf<() -> Unit>()
            defs.forEachIndexed { idx, tb ->
                val itemCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                val bg = IosGlassDrawable(Color.argb(41, 255, 255, 255), btnSz * 0.5f, 0f, tokens, d)
                val dr = BentoIconDrawable.forContext(context, tb.icon, Color.WHITE)
                val circle = FrameLayout(context).apply {
                    background = bg
                    addView(ImageView(context).apply { setImageDrawable(dr) },
                        FrameLayout.LayoutParams(dp(if (isLandscape) 21f else 24f), dp(if (isLandscape) 21f else 24f), Gravity.CENTER))
                    BentoMotion.attachIosPress(this, 1.06f, { hapticsEnabled }, BentoMotion.IosHapticKind.light)
                }
                val lbl = TextView(context).apply {
                    text = tb.label
                    setTextColor(Color.argb(220, 255, 255, 255))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6f), 0, 0)
                }
                val syncOne = {
                    val on = runCatching { tb.isActive() }.getOrDefault(false)
                    bg.fillColor = if (on) tb.activeFill else Color.argb(41, 255, 255, 255)
                    bg.invalidateSelf()
                    dr.iconTint = if (on) tb.activeIconColor else Color.WHITE
                    dr.invalidateSelf()
                }
                refreshers.add(syncOne)
                circle.setOnClickListener {
                    tb.onTap()
                    if (hapticsEnabled) BentoMotion.performIosHaptic(circle, BentoMotion.IosHapticKind.light)
                    syncOne()
                    mainHandler.postDelayed({ refreshers.forEach { it() } }, 180L)
                }
                itemCol.addView(circle, LinearLayout.LayoutParams(btnSz, btnSz))
                itemCol.addView(lbl)
                toggleRow.addView(itemCol, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) marginStart = dp(if (isLandscape) 14f else 20f)
                })
            }
            refreshers.forEach { it() }

            if (isLandscape) {
                val hRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = false
                }
                val capW = (IosControlSpec.EXPANDED_SLIDER_W_DP * d * capScale).roundToInt()
                val capH = ((IosControlSpec.EXPANDED_SLIDER_H_DP + 20f) * d * capScale).roundToInt()
                hRow.addView(capsule, LinearLayout.LayoutParams(capW, capH))

                val rightCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(24f), 0, 0, 0)
                }
                rightCol.addView(iconView, LinearLayout.LayoutParams(dp(30f), dp(30f)))
                rightCol.addView(titleTv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6f) })
                rightCol.addView(pctTv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2f); bottomMargin = dp(18f) })
                rightCol.addView(toggleRow)
                hRow.addView(rightCol)
                hRow
            } else {
                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    isClickable = false
                }
                col.addView(iconView, LinearLayout.LayoutParams(dp(34f), dp(34f)))
                col.addView(titleTv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6f) })
                col.addView(pctTv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2f); bottomMargin = dp(24f) })
                col.addView(
                    capsule,
                    LinearLayout.LayoutParams(
                        dp(IosControlSpec.EXPANDED_SLIDER_W_DP),
                        dp(IosControlSpec.EXPANDED_SLIDER_H_DP) + dp(20f)
                    )
                )
                col.addView(toggleRow, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(22f) })
                col
            }
        }
    }

    /** 130 x 320 dp iOS expanded capsule slider (r = 44 dp) with rubber-band stretch. */
    private class ExpandedIosCapsuleSlider(
        context: Context,
        private val isVolume: Boolean,
        initialProgress: Float,
        private val scaleFactor: Float,
        private val hapticsEnabled: Boolean,
        private val onProgress: (Float, Boolean) -> Unit
    ) : View(context) {

        private val d = context.resources.displayMetrics.density
        private fun dp(v: Float): Float = v * d * scaleFactor

        private var progress = initialProgress.coerceIn(0f, 1f)
        private val maxStretchY = dp(10f)
        private val maxShrinkX = dp(2f)
        private var stretchY = 0f
        private var stretchAnim: ValueAnimator? = null
        private var downY = 0f
        private var startProg = progress
        private var lastStep = -1

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(41, 255, 255, 255) }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 255, 255, 255) }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f).coerceAtLeast(1f)
        }
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = dp(2.0f)
        }
        private val clipPath = Path()
        private val boundsRect = RectF()
        private val iconDrawable = BentoIconDrawable(
            if (isVolume) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS,
            Color.WHITE,
            density = d
        )

        init {
            isClickable = true
            isFocusable = true
        }

        fun setExternalProgress(p: Float) {
            progress = p.coerceIn(0f, 1f)
            invalidate()
        }

        private fun computeCapsuleBounds(): RectF {
            val baseH = dp(IosControlSpec.EXPANDED_SLIDER_H_DP).coerceAtMost(height - maxStretchY * 2f).coerceAtLeast(dp(160f))
            val baseW = dp(IosControlSpec.EXPANDED_SLIDER_W_DP).coerceAtMost(width.toFloat()).coerceAtLeast(dp(80f))
            val frac = (abs(stretchY) / maxStretchY).coerceIn(0f, 1f)
            val w = baseW - maxShrinkX * frac
            val h = baseH + abs(stretchY)
            val l = (width - w) * 0.5f
            val t = (height - h) * 0.5f - stretchY * 0.35f
            boundsRect.set(l, t, l + w, t + h)
            return boundsRect
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val b = computeCapsuleBounds()
            val w = b.width()
            val h = b.height()
            if (w <= 0f || h <= 0f) return
            val inset = rimPaint.strokeWidth * 0.5f
            val r = (dp(IosControlSpec.RADIUS_EXPANDED_SLIDER_DP) - inset).coerceIn(0f, minOf(w, h) * 0.5f)
            buildSquirclePath(clipPath, b.left + inset, b.top + inset, b.right - inset, b.bottom - inset, r, 0.6f)

            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawRect(b, trackPaint)
            val fillTop = b.bottom - h * progress
            if (fillTop < b.bottom) {
                canvas.drawRect(b.left, fillTop, b.right, b.bottom, fillPaint)
            }
            canvas.restore()

            rimPaint.shader = LinearGradient(
                b.left, b.top, b.right, b.bottom,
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

            val iconCol = if (progress > 0.28f) IosControlSpec.COLOR_SLIDER_DARK_ICON else Color.argb(230, 255, 255, 255)
            val iconSz = dp(28f)
            val half = (iconSz * 0.5f).roundToInt()
            val cx = b.centerX()
            val cy = b.bottom - dp(28f) - iconSz * 0.5f
            iconDrawable.iconTint = iconCol
            iconDrawable.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
            iconDrawable.draw(canvas)

            if (isVolume) {
                val waves = when {
                    progress <= 0.02f -> 0
                    progress < 0.34f -> 1
                    progress < 0.67f -> 2
                    else -> 3
                }
                wavePaint.color = iconCol
                val sx = cx + iconSz * 0.40f
                for (i in 0 until waves) {
                    val rr = iconSz * (0.28f + i * 0.22f)
                    canvas.drawArc(RectF(sx - rr * 0.2f, cy - rr, sx + rr * 1.1f, cy + rr), -42f, 84f, false, wavePaint)
                }
            }
        }

        private fun settleStretch() {
            stretchAnim?.cancel()
            if (abs(stretchY) < 0.2f) {
                stretchY = 0f
                invalidate()
                return
            }
            val start = stretchY
            stretchAnim = ValueAnimator.ofFloat(start, 0f).apply {
                duration = 260L
                interpolator = OvershootInterpolator(1.3f)
                addUpdateListener { va ->
                    stretchY = va.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    stretchAnim?.cancel()
                    downY = event.y
                    startProg = progress
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val baseH = dp(IosControlSpec.EXPANDED_SLIDER_H_DP).coerceAtLeast(160f)
                    val raw = startProg + (downY - event.y) / baseH
                    val next = raw.coerceIn(0f, 1f)
                    progress = next
                    val over = when {
                        raw > 1f -> (raw - 1f) * baseH
                        raw < 0f -> raw * baseH
                        else -> 0f
                    }
                    stretchY = (over * 0.24f).coerceIn(-maxStretchY, maxStretchY)
                    onProgress(next, false)
                    val step = (next * 12f).roundToInt()
                    if (hapticsEnabled && step != lastStep) {
                        lastStep = step
                        val h = if (step == 0 || step == 12) {
                            if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
                            else HapticFeedbackConstants.VIRTUAL_KEY
                        } else {
                            if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                            else HapticFeedbackConstants.CLOCK_TICK
                        }
                        runCatching { performHapticFeedback(h) }
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    settleStretch()
                    onProgress(progress, true)
                    lastStep = -1
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDetachedFromWindow() {
            stretchAnim?.cancel()
            super.onDetachedFromWindow()
        }
    }
}
